package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import app.waveflow.testing.wav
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

/**
 * La liaison du contrôleur de l'application au service, sur la vraie chaîne :
 * le service, sa session et le `MediaController`, avec un compte WaveFlow
 * ouvert pour les pistes du serveur.
 *
 * Une lecture demandée sans liaison la lance et l'attend, et la dernière
 * demandée l'emporte (#169) ; une session fermée fait oublier le contrôleur,
 * et la lecture suivante relie le service (#162).
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceLiaisonTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container get() = (app as WaveFlowApp).container

    private lateinit var server: MockWebServer

    private var service: ServiceController<PlaybackService>? = null
    private var controller: Media3PlaybackController? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val chemin = request.requestUrl!!.encodedPath
                return when {
                    chemin == "/api/v2/auth/login" -> MockResponse().setBody(CONNEXION)
                    chemin.endsWith("/stream-ticket") ->
                        MockResponse().setBody("""{"url":"/api/v2/stream/ticket-1","expires_at":4102444800000}""")
                    chemin.startsWith("/api/v2/stream/") ->
                        MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(wav(DUREE_S)))
                    else -> MockResponse().setResponseCode(204)
                }
            }
        }
        server.start()
        runBlocking {
            container.serverSessionRepository.connect(server.url("/").toString().trimEnd('/'), "alice", "secret")
        }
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

    @Test
    fun `une file de l'appareil touchee avant la liaison l'emporte sur un contenu du serveur qui l'attendait`() {
        // Un album du serveur touché sans liaison : il attend, et la liaison
        // part. Une file de l'appareil touchée avant qu'elle aboutisse est le
        // dernier choix ; c'est elle qui doit jouer.
        val controleur = controleurNonLie()

        controleur.playRemote(pistesDuServeur(), startIndex = 1)
        controleur.play(listOf(pisteLocale()), startIndex = 0)
        attendre("une file posée") { controleur.state.value.queue.isNotEmpty() }
        repeat(TOURS_SILENCE) { ecouler() }

        assertEquals(listOf("local:1"), controleur.state.value.queue.map { it.mediaId })
        attendre("la lecture demandée") { controleur.state.value.playWhenReady }
    }

    @Test
    fun `une file de l'appareil melangee avant la liaison l'emporte sur un contenu du serveur qui l'attendait`() {
        val controleur = controleurNonLie()

        controleur.playRemote(pistesDuServeur(), startIndex = 1)
        controleur.playShuffled(listOf(pisteLocale()))
        attendre("une file posée") { controleur.state.value.queue.isNotEmpty() }
        repeat(TOURS_SILENCE) { ecouler() }

        assertEquals(listOf("local:1"), controleur.state.value.queue.map { it.mediaId })
        assertTrue(controleur.state.value.shuffleEnabled)
        attendre("la lecture demandée") { controleur.state.value.playWhenReady }
    }

    @Test
    fun `une session fermee fait oublier le lecteur, et la lecture suivante relie le service`() {
        val controleur = controleurNonLie().also {
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }
        controleur.playRemote(pistesDuServeur(), startIndex = 0)
        attendre("la file posée") { controleur.state.value.queue.size == pistesDuServeur().size }

        // Le service s'arrête alors que l'application vit encore : sa session
        // se ferme, et le contrôleur qui la visait est mort.
        service?.destroy()
        attendre("le lecteur oublié") { !controleur.state.value.isConnected }
        assertEquals(PlaybackState(), controleur.state.value)

        // Le service de nouveau prêt à être lié : la lecture suivante le relie.
        // Une lecture du serveur, qui attendait déjà la liaison avant ce
        // correctif : seul l'oubli du contrôleur mort la fait aboutir.
        lierUnService()
        controleur.playRemote(pistesDuServeur(), startIndex = 2)
        attendre("la file posée sur le nouveau service") {
            controleur.state.value.queue.size == pistesDuServeur().size && controleur.state.value.queueIndex == 2
        }

        assertTrue(controleur.state.value.isConnected)
    }

    private fun pistesDuServeur() = List(3) { remoteSong(id = PISTES[it], durationMs = DUREE_S * 1_000L) }

    private fun pisteLocale() = song(1L).copy(
        uri = Uri.fromFile(
            File.createTempFile("silence", ".wav").apply {
                deleteOnExit()
                writeBytes(wav(DUREE_S))
            },
        ),
        durationMs = DUREE_S * 1_000L,
    )

    /** Un contrôleur que rien n'a encore lié au service démarré. */
    private fun controleurNonLie(): Media3PlaybackController {
        lierUnService()
        return Media3PlaybackController(app).also { controller = it }
    }

    /**
     * Démarre un service et le rend joignable : Robolectric ne démarre pas de
     * vrai service sur `bindService`, on lui fournit le `Binder` que le
     * service rend lui-même.
     */
    private fun lierUnService() {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))
    }

    /** Voir `PlaybackServiceHistoryTest.attendre`. */
    private fun attendre(quoi: String, condition: () -> Boolean) {
        repeat(TOURS_MAX) {
            ecouler()
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi (${controller?.state?.value})")
    }

    private fun ecouler() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    private companion object {
        /** Des UUID, comme les pistes du serveur. */
        val PISTES = listOf(
            "3a1f5c7e-2b4d-4e6f-8a9b-0c1d2e3f4a5b",
            "4b2a6d8f-3c5e-4f7a-9b0c-1d2e3f4a5b6c",
            "5c3b7e9a-4d6f-4a8b-8c1d-2e3f4a5b6c7d",
        )
        const val DUREE_S = 120
        const val TOURS_MAX = 3_000
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L

        /**
         * Une absence ne s'attend pas : un temps borné, où un contenu du
         * serveur qui l'emporterait à tort aurait le temps de se poser.
         */
        const val TOURS_SILENCE = 50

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
