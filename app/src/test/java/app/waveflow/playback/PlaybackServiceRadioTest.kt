package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.RadioStation
import app.waveflow.testing.mkv
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import app.waveflow.testing.wav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Une radio jouée par l'application, du contrôleur jusqu'à la station, sur la
 * vraie chaîne : le service, sa session, son compteur d'écoutes et
 * l'historique, avec un compte WaveFlow ouvert. Les renvois D1 à D17 pointent
 * vers `docs/radios.md`.
 *
 * Le serveur factice tient les deux rôles : le serveur WaveFlow (connexion,
 * écoutes) et la station, sous `/radio/`.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceRadioTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container get() = (app as WaveFlowApp).container

    private lateinit var server: MockWebServer

    private val requetes: MutableList<RecordedRequest> = CopyOnWriteArrayList()
    private val fluxDeLaStation get() = requetes.filter { it.requestUrl!!.encodedPath.startsWith("/radio/") }

    private var service: ServiceController<PlaybackService>? = null
    private var controller: Media3PlaybackController? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requetes += request
                val chemin = request.requestUrl!!.encodedPath
                return when {
                    chemin == "/api/v2/auth/login" -> MockResponse().setBody(CONNEXION)
                    chemin.endsWith("/stream-ticket") ->
                        MockResponse().setBody("""{"url":"/api/v2/stream/ticket-1","expires_at":4102444800000}""")
                    chemin.startsWith("/api/v2/stream/") ->
                        MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(wav(DUREE_S)))
                    chemin == "/api/v2/scrobbles" -> MockResponse().setResponseCode(204)
                    // La station renvoie vers son flux, comme le font souvent
                    // les adresses publiées.
                    chemin == "/radio/$STATION" ->
                        MockResponse().setResponseCode(HTTP_FOUND).setHeader("Location", "/radio/$STATION/flux")
                    chemin == "/radio/$STATION/flux" ->
                        MockResponse()
                            .setHeader("Content-Type", "audio/x-matroska")
                            .setChunkedBody(Buffer().write(mkv(DUREE_S)), TAILLE_DES_MORCEAUX)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        runBlocking { container.serverSessionRepository.connect(adresse(), "alice", "secret") }
    }

    @After
    fun tearDown() {
        controller?.release()
        service?.destroy()
        // La session vit dans un DataStore propre au processus : laissée
        // ouverte, la classe suivante la trouverait.
        runBlocking { container.serverSessionRepository.disconnect() }
        server.shutdown()
    }

    private fun station() =
        RadioStation(
            id = STATION,
            name = "Station",
            streamUrl = server.url("/radio/$STATION").toString(),
            artworkUri = null,
        )

    @Test
    fun `le flux d'une radio ne recoit aucun jeton WaveFlow, meme apres une redirection`() {
        // D5 : la station est un hôte tiers. Le compte est ouvert : un jeton
        // existe, et il ne doit pas partir.
        val controleur = controleurConnecte()

        controleur.playRadio(station())
        attendre("le flux ouvert après la redirection", avancerHorloge = true) {
            fluxDeLaStation.any { it.requestUrl!!.encodedPath.endsWith("/flux") }
        }

        assertEquals(
            listOf("/radio/$STATION", "/radio/$STATION/flux"),
            fluxDeLaStation.map {
                it.requestUrl!!.encodedPath
            },
        )
        fluxDeLaStation.forEach { requete ->
            assertNull("Authorization vers ${requete.path}", requete.getHeader("Authorization"))
            assertNull("Cookie vers ${requete.path}", requete.getHeader("Cookie"))
            assertNull("ticket vers ${requete.path}", requete.requestUrl!!.queryParameter("ticket"))
        }
        assertTrue("aucun ticket demandé", requetes.none { it.requestUrl!!.encodedPath.endsWith("/stream-ticket") })
    }

    @Test
    fun `une radio choisie avant la liaison au service se joue des qu'elle est etablie`() {
        // L'écran Serveur n'est pas gardé par la permission audio : sans elle,
        // rien n'a lié le service quand on touche la station.
        val controleur = controleurNonLie()

        controleur.playRadio(station())
        attendre("la station posée") { controleur.state.value.current?.source == TrackSource.Radio }

        assertEquals(listOf("radio:$STATION"), controleur.state.value.queue.map { it.mediaId })
        attendre("le flux ouvert") { fluxDeLaStation.isNotEmpty() }
    }

    @Test
    fun `une file du serveur jouee avant la liaison au service se joue des qu'elle est etablie`() {
        // PL1 de `docs/playlists-du-serveur.md` : la section du serveur des
        // playlists se montre sans la permission audio ; rien n'a lié le service.
        val controleur = controleurNonLie()

        controleur.playRemote(pistes(), startIndex = 1)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        assertEquals(1, controleur.state.value.queueIndex)
        attendre("la lecture demandée") { controleur.state.value.playWhenReady }
    }

    @Test
    fun `une file reprise avant la liaison au service se joue des qu'elle est etablie`() {
        // PL1, PL23 : « Reprendre » depuis la section, sans la permission.
        val controleur = controleurNonLie()

        controleur.reprendreLaFile(pistes(), startIndex = 2, positionMs = 0L)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        assertEquals(2, controleur.state.value.queueIndex)
        attendre("la lecture demandée") { controleur.state.value.playWhenReady }
    }

    @Test
    fun `une file reprise avant la liaison au service repart de sa position`() {
        // PL23 : la reprise part du rang et de la position laissés ailleurs ;
        // sans le saut, elle repartirait du début de la piste.
        val controleur = controleurNonLie()

        controleur.reprendreLaFile(pistes(), startIndex = 2, positionMs = POSITION_REPRISE_MS)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }
        assertEquals(2, controleur.state.value.queueIndex)

        // Sans avancer l'horloge : la position vient du saut, pas de la lecture.
        attendre("la position reprise") { controleur.state.value.positionMs >= POSITION_REPRISE_MS }
    }

    @Test
    fun `une file melangee avant la liaison au service se joue des qu'elle est etablie`() {
        // PL1 : « Aléatoire » depuis la page d'une playlist du serveur.
        val controleur = controleurNonLie()

        controleur.playRemoteShuffled(pistes())
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        assertTrue(controleur.state.value.shuffleEnabled)
        attendre("la lecture demandée") { controleur.state.value.playWhenReady }
    }

    private fun pistes() = List(3) { remoteSong(id = "piste-$it", durationMs = DUREE_S * 1_000L) }

    @Test
    fun `une liaison ratee se dit, et la station touchee de nouveau la retente`() {
        // D10 : la tentative ratée ne verrouille pas la suivante, et l'appui
        // perdu ne reste pas sans nouvelles.
        val controleur = controleurNonLie()
        shadowOf(app).setThrowInBindService(SecurityException("liaison refusée"))

        controleur.playRadio(station())
        attendre("l'échec dit") { controleur.state.value.failure == PlaybackFailure.ServiceUnavailable }
        assertTrue("rien demandé à la station", fluxDeLaStation.isEmpty())

        // Un second échec se dit de nouveau : l'écran ne relaie qu'un
        // changement, la nouvelle tentative efface donc le premier.
        controleur.playRadio(station())
        assertNull("effacé dès la nouvelle tentative", controleur.state.value.failure)
        attendre("le second échec dit") { controleur.state.value.failure == PlaybackFailure.ServiceUnavailable }

        shadowOf(app).setThrowInBindService(null)
        controleur.playRadio(station())
        attendre("la station posée") { controleur.state.value.current?.source == TrackSource.Radio }

        assertNull(controleur.state.value.failure)
        attendre("le flux ouvert") { fluxDeLaStation.isNotEmpty() }
    }

    @Test
    fun `une liaison relachee puis refaite aussitot n'est pas defaite par l'ancienne`() {
        // L'ancienne tentative, annulée par `release`, se termine après le
        // nouvel appel : elle ne doit pas être prise pour la liaison en cours.
        val controleur = controleurNonLie()

        controleur.connect()
        controleur.release()
        controleur.connect()
        attendre("la liaison au service") { controleur.state.value.isConnected }

        controleur.playRadio(station())
        attendre("la station posée") { controleur.state.value.current?.source == TrackSource.Radio }
    }

    @Test
    fun `jouer une radio remplace la file par la station seule`() {
        // D10.
        val controleur = controleurConnecte()
        controleur.playRemote(List(3) { remoteSong(id = "piste-$it", durationMs = DUREE_S * 1_000L) }, startIndex = 1)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        controleur.playRadio(station())
        attendre("la station posée") { controleur.state.value.current?.source == TrackSource.Radio }

        val etat = controleur.state.value
        assertEquals(listOf("radio:$STATION"), etat.queue.map { it.mediaId })
        assertEquals(0, etat.queueIndex)
    }

    @Test
    fun `une radio ne laisse ni historique, ni ecoute, ni signal en cours`() {
        // D8 : une radio écoutée longtemps, puis une piste de l'appareil. La
        // piste notée par l'historique, la radio l'aurait été avant elle.
        val controleur = controleurConnecte()
        controleur.playRadio(station())
        attendre("le flux ouvert") { fluxDeLaStation.size == 2 }
        // La radio jouée au-delà du seuil d'écoute, et pas seulement demandée :
        // sans cela, la piste suivante la remplacerait avant qu'elle ait pu
        // compter, et le test passerait sans l'exclusion.
        attendre("la radio jouée au-delà du seuil d'écoute", avancerHorloge = true) {
            controleur.currentPositionMs() > SEUIL_D_ECOUTE_MS
        }

        val fichier = File.createTempFile("silence", ".wav").apply {
            deleteOnExit()
            writeBytes(wav(DUREE_S))
        }
        controleur.play(
            listOf(song(1L).copy(uri = Uri.fromFile(fichier), durationMs = DUREE_S * 1_000L)),
            startIndex = 0,
        )
        attendre("la piste de l'appareil notée", avancerHorloge = true) {
            historique().any { it.mediaId == "local:1" }
        }
        repeat(TOURS_SILENCE) { ecouler(avancerHorloge = true) }

        assertEquals(emptyList<String>(), historique().map { it.mediaId }.filter(::estUneRadio))
        val ecoutes = requetes.filter { it.requestUrl!!.encodedPath == "/api/v2/scrobbles" }
            .map { JSONObject(it.body.clone().readUtf8()) }
        assertEquals("ni écoute ni signal", emptyList<JSONObject>(), ecoutes)
    }

    private fun historique() = runBlocking { container.playHistoryRepository.observeRecent(LIMITE).first() }

    private fun adresse() = server.url("/").toString().trimEnd('/')

    /** Voir `PlaybackServiceEcoutesTest.controleurConnecte`. */
    private fun controleurConnecte(): Media3PlaybackController =
        controleurNonLie().also {
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }

    /** Un contrôleur que rien n'a encore lié au service démarré. */
    private fun controleurNonLie(): Media3PlaybackController {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))

        return Media3PlaybackController(app).also { controller = it }
    }

    /** Voir `PlaybackServiceHistoryTest.attendre`. */
    private fun attendre(quoi: String, avancerHorloge: Boolean = false, condition: () -> Boolean) {
        repeat(TOURS_MAX) {
            ecouler(avancerHorloge)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    private fun ecouler(avancerHorloge: Boolean) {
        if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    private companion object {
        const val STATION = "4"

        /** Une position de reprise dans le fichier, qui dure [DUREE_S] secondes. */
        const val POSITION_REPRISE_MS = 60_000L
        const val LIMITE = 10
        const val DUREE_S = 120
        const val HTTP_FOUND = 302
        const val TAILLE_DES_MORCEAUX = 4_096
        const val TOURS_MAX = 3_000
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L

        /** Le seuil d'une écoute, `PlaybackService.DELAI_ECOUTE_MS`, plus une marge. */
        const val SEUIL_D_ECOUTE_MS = 25_000L

        /** Une absence ne s'attend pas : un temps borné, au-delà de l'envoi d'une écoute. */
        const val TOURS_SILENCE = 100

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
