package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.data.PreferencesStore
import app.waveflow.model.RadioStation
import app.waveflow.model.StreamQuality
import app.waveflow.testing.mkv
import app.waveflow.testing.remoteSong
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Le déplacement dans un transcodage, vu par un vrai `MediaController`.
 *
 * `TranscodeSeekingPlayerTest` éprouve l'enveloppe seule. Il reste à montrer que
 * c'est bien elle que la **session** tient : la notification et Android Auto ne
 * lisent que la session, et une enveloppe posée à côté ne les corrigerait pas
 * (R1 de `docs/deplacement-dans-un-transcodage.md`).
 *
 * Le vrai magasin de l'application, remis à l'origine après chaque test : le
 * délégué `preferencesDataStore` mémorise son instance pour toute la machine
 * virtuelle, et ce qu'on laisse derrière soi, un autre test le relira.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceSeekTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val preferences: PreferencesStore get() = (app as WaveFlowApp).container.preferencesStore

    private var service: ServiceController<PlaybackService>? = null
    private var controleur: MediaController? = null
    private var server: MockWebServer? = null

    @After
    fun tearDown() {
        controleur?.release()
        service?.destroy()
        server?.let {
            // Comme le réglage, la session du compte survit à la classe.
            runBlocking { (app as WaveFlowApp).container.serverSessionRepository.disconnect() }
            it.shutdown()
        }
        SessionDuSysteme.etat = null
        runBlocking { preferences.setStreamQuality(StreamQuality.Original) }
    }

    @Test
    fun `la session annonce la duree du catalogue et le saut dans un transcodage`() {
        // Sans l'enveloppe, l'ExoPlayer ne connaît ni la durée d'un transcodage
        // en direct ni le moyen de s'y déplacer : le contrôleur n'aurait ni l'une
        // ni l'autre.
        runBlocking { preferences.setStreamQuality(StreamQuality.Economie) }
        demarrerLeService()
        val controleur = controleurConnecte()

        controleur.setMediaItems(listOf(remoteSong(id = "c07f8d98", durationMs = DUREE_MS).toMediaItem()))
        attendre("la durée du catalogue côté contrôleur") { controleur.duration == DUREE_MS }

        assertTrue(controleur.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }

    @Test
    @Config(shadows = [SessionDuSysteme::class])
    fun `le systeme recoit la position d'un transcodage en direct, sa vitesse et le saut`() {
        // R4 : la notification, l'écran externe et la voiture ne lisent que
        // l'état remis à la session du système. Un flux sans longueur ni durée
        // y passait pour un direct : position inconnue, vitesse nulle, et pas
        // de saut. Il le devient une fois le flux ouvert, d'où le serveur.
        val controleur = jouerSurLeServeur { remoteSong(id = "c07f8d98", durationMs = DUREE_MS).toMediaItem() }
        attendre("la lecture", avancerHorloge = true) { controleur.isPlaying && controleur.currentPosition > 500L }

        // L'état du dernier événement, que le système extrapole ensuite : une
        // position inconnue y vaut -1. Une relance en ferait publier une même
        // sans le correctif : on n'en demande aucune.
        val etat = SessionDuSysteme.etat!!
        assertEquals(PlaybackState.STATE_PLAYING, etat.state)
        assertTrue("position ${etat.position}", etat.position >= 0L)
        assertTrue("tampon ${etat.bufferedPosition}", etat.bufferedPosition >= 0L)
        assertEquals(1f, etat.playbackSpeed, 0f)
        assertTrue("le saut est offert", etat.actions and PlaybackState.ACTION_SEEK_TO != 0L)
        assertTrue("« précédent » aussi", etat.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
    }

    @Test
    @Config(shadows = [SessionDuSysteme::class])
    fun `une radio reste un direct pour le systeme`() {
        val controleur = jouerSurLeServeur { adresse ->
            RadioStation("a", "Station", "${adresse}radio", null).toMediaItem()
        }
        attendre("la lecture", avancerHorloge = true) { controleur.isPlaying }

        assertTrue(controleur.isCurrentMediaItemLive)
        val etat = SessionDuSysteme.etat!!
        assertEquals(PlaybackState.STATE_PLAYING, etat.state)
        assertEquals(PlaybackState.PLAYBACK_POSITION_UNKNOWN, etat.position)
        assertEquals(0f, etat.playbackSpeed, 0f)
        assertEquals("aucun saut", 0L, etat.actions and PlaybackState.ACTION_SEEK_TO)
    }

    /**
     * Joue par la session, en qualité « Économie », l'élément que rend [element]
     * pour l'adresse d'un serveur factice. Tout flux y est servi en Matroska
     * PCM sans longueur ni durée, comme un Opus en direct.
     */
    private fun jouerSurLeServeur(element: (String) -> MediaItem): MediaController {
        val serveur = MockWebServer().also { server = it }
        serveur.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val chemin = request.requestUrl!!.encodedPath
                return when {
                    chemin == "/api/v2/auth/login" -> MockResponse().setBody(CONNEXION)
                    chemin.endsWith("/stream-ticket") ->
                        MockResponse().setBody("""{"url":"/api/v2/stream/ticket-1","expires_at":4102444800000}""")
                    chemin.startsWith("/api/v2/stream/") || chemin == "/radio" ->
                        MockResponse()
                            .setHeader("Accept-Ranges", "none")
                            .setChunkedBody(Buffer().write(mkv(FLUX_S)), TAILLE_DES_MORCEAUX)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        serveur.start()
        val adresse = serveur.url("/").toString()
        runBlocking {
            preferences.setStreamQuality(StreamQuality.Economie)
            (app as WaveFlowApp).container.serverSessionRepository.connect(adresse.trimEnd('/'), "alice", "secret")
        }
        demarrerLeService()
        return controleurConnecte().apply {
            setMediaItems(listOf(element(adresse)))
            prepare()
            play()
        }
    }

    /** Le service tel qu'Android le crée. */
    private fun demarrerLeService() {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        // Robolectric ne démarre pas de vrai service sur `bindService` : on lui
        // donne le `Binder` que le service rend lui-même, pour les deux actions
        // que le manifeste déclare.
        val composant = ComponentName(app, PlaybackService::class.java)
        listOf(MediaLibraryService.SERVICE_INTERFACE, MediaSessionService.SERVICE_INTERFACE)
            .forEach { action ->
                val intent = Intent(action).setComponent(composant)
                shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
                    intent,
                    composant,
                    demarre.get().onBind(intent),
                )
            }
        checkNotNull(demarre.get().onGetSession(appelant()))
    }

    /** Un contrôleur lié au service, par le même chemin que l'application. */
    private fun controleurConnecte(): MediaController {
        val composant = ComponentName(app, PlaybackService::class.java)
        return MediaController.Builder(app, SessionToken(app, composant))
            .buildAsync()
            .attendu("la liaison au service")
            .also { controleur = it }
    }

    private fun appelant(): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            /* packageName = */ "app.waveflow",
            /* pid = */ 0,
            /* uid = */ 0,
            /* libraryVersion = */ 0,
            /* interfaceVersion = */ 0,
            /* trusted = */ true,
            /* connectionHints = */ Bundle.EMPTY,
            /* isPackageNameVerified = */ true,
        )

    /**
     * Attend un futur en écoulant les messages entre deux essais.
     *
     * Un `get()` bloquant depuis le fil de test figerait la boucle principale,
     * dont dépend justement la réponse de la session.
     */
    private fun <T> ListenableFuture<T>.attendu(quoi: String): T {
        attendre(quoi) { isDone }
        return get()
    }

    /**
     * Bornée : un état qui n'arriverait plus doit faire échouer le test, pas le
     * faire attendre indéfiniment.
     */
    private fun attendre(quoi: String, avancerHorloge: Boolean = false, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (true) {
            if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
            ecouler()
            if (condition()) return
            if (System.nanoTime() >= echeance) break
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    /**
     * Écoule les messages de toutes les boucles encore vivantes : ExoPlayer
     * tient sa machine à états sur un `HandlerThread` à lui, et le DataStore
     * lit sur son propre dispatcher.
     */
    private fun ecouler() {
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    private companion object {
        const val DUREE_MS = 245_000L
        const val TIMEOUT_S = 15L
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L
        const val FLUX_S = 245
        const val TAILLE_DES_MORCEAUX = 4_096

        /** Voir `PlaybackServiceEcoutesTest.CONNEXION`. */
        val CONNEXION = """
            {
              "access_token": "wfa_alice",
              "refresh_token": "wfr_rafraichir",
              "token_type": "Bearer",
              "expires_in": 900,
              "user": {"id": "10cafbdc-282f-4783-98c1-7a4139c269d6", "username": "alice", "role": "user"},
              "device_id": "da5adeb0-2eb7-4904-94fd-97c1e5534be2"
            }
        """.trimIndent()
    }
}

/**
 * La session du système, qui retient le dernier état que Media3 lui remet :
 * celui que lisent la notification, l'écran externe et `dumpsys media_session`.
 */
@Implements(android.media.session.MediaSession::class)
class SessionDuSysteme {

    @Implementation
    fun setPlaybackState(state: PlaybackState?) {
        etat = state
    }

    companion object {
        @Volatile
        var etat: PlaybackState? = null
    }
}
