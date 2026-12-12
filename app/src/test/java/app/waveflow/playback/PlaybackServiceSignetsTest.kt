package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastEpisode
import app.waveflow.testing.remoteSong
import app.waveflow.testing.wav
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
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
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Les signets d'une piste longue relancée, sur la vraie chaîne : le service,
 * sa session, le suivi des signets et la file d'écritures, avec un compte
 * WaveFlow ouvert (D29 de `docs/donnees-personnelles.md`, P8 de
 * `docs/podcasts.md`).
 *
 * Relancer le même élément remplace la file par lui seul, au même rang :
 * Media3 1.11.1 le dit par une discontinuité `REMOVE` vers une période neuve,
 * puis un changement de piste `PLAYLIST_CHANGED`, sans que le rang ni le
 * `mediaId` ne bougent (#170).
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceSignetsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container get() = (app as WaveFlowApp).container

    private lateinit var server: MockWebServer

    private val requetes: MutableList<RecordedRequest> = CopyOnWriteArrayList()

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
                    chemin.startsWith("/api/v2/bookmarks/") -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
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
        server.shutdown()
    }

    @Test
    fun `relancer la meme piste longue du serveur ecrit d'abord la position atteinte, et la reprend`() =
        relancer(PISTE) { it.playRemote(listOf(remoteSong(id = PISTE, durationMs = LONGUE_MS)), startIndex = 0) }

    @Test
    fun `relancer le meme episode long ecrit d'abord la position atteinte, et la reprend`() =
        relancer(EPISODE) { it.playEpisode(episode()) }

    /**
     * [jouer] une première fois, au-delà des 30 s sous lesquelles rien ne
     * s'écrit, puis une seconde, sans pause ni autre piste entre les deux.
     */
    private fun relancer(trackId: String, jouer: (Media3PlaybackController) -> Unit) {
        val controleur = controleurConnecte()
        jouer(controleur)
        attendre("la piste jouée au-delà de 30 s", avancerHorloge = true) {
            controleur.currentPositionMs() > POSITION_ECRITE_MS
        }
        assertTrue("rien d'écrit avant la relance", signetsRecus(trackId).isEmpty())
        val atteinte = controleur.currentPositionMs()
        val reprises = CopyOnWriteArrayList<RepriseAuSignet>()
        val ecoute = CoroutineScope(Dispatchers.Unconfined).launch {
            container.signetsDuLecteur.reprises.collect { reprises += it }
        }

        jouer(controleur)

        attendre("la position atteinte reçue par le serveur", avancerHorloge = true) {
            signetsRecus(trackId).isNotEmpty()
        }
        val recu = signetsRecus(trackId).first()
        val position = JSONObject(recu.body.clone().readUtf8()).getLong("position_ms")
        assertTrue("la position atteinte, $atteinte, et non une autre : $position", position >= atteinte)
        // D29 : la piste relancée commence, et reprend à la position qui
        // vient de s'écrire, plutôt qu'au début ou à un signet plus ancien.
        attendre("la reprise annoncée") { reprises.isNotEmpty() }
        ecoute.cancel()
        assertEquals(position, reprises.single().positionMs)
    }

    private fun episode() = PodcastEpisode(
        id = EPISODE,
        channelId = ABONNEMENT,
        channelTitle = "Les Pieds sur terre",
        title = "Un récit",
        publishedAtMs = null,
        durationMs = LONGUE_MS,
        etat = EtatDEpisode.Pret,
        positionMs = null,
        artworkUri = null,
    )

    private fun signetsRecus(trackId: String) = requetes.filter {
        it.method == "PUT" && it.requestUrl!!.encodedPath == "/api/v2/bookmarks/$trackId"
    }

    /** Voir `PlaybackServiceEcoutesTest.controleurConnecte`. */
    private fun controleurConnecte(): Media3PlaybackController {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))

        return Media3PlaybackController(app).also {
            controller = it
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }
    }

    /** Voir `PlaybackServiceHistoryTest.attendre`. */
    private fun attendre(quoi: String, avancerHorloge: Boolean = false, condition: () -> Boolean) {
        repeat(TOURS_MAX) {
            ecouler(avancerHorloge)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi (${controller?.state?.value})")
    }

    private fun ecouler(avancerHorloge: Boolean) {
        if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    private companion object {
        /** Des UUID : sans eux, la piste ne serait pas reconnue du serveur. */
        const val PISTE = "3a1f5c7e-2b4d-4e6f-8a9b-0c1d2e3f4a5b"
        const val EPISODE = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
        const val ABONNEMENT = "0b6f3c2e-5c1a-4f4e-9a57-3e1f2d9c8b10"

        /** Le fichier servi ; plus court que la durée annoncée, il suffit à passer les 30 s. */
        const val DUREE_S = 120

        /** Une piste longue, à la durée que le catalogue annonce (D29). */
        const val LONGUE_MS = 40 * 60_000L

        /** Au-delà des 30 s sous lesquelles rien ne s'écrit (D29). */
        const val POSITION_ECRITE_MS = 35_000L
        const val TOURS_MAX = 3_000
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L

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
