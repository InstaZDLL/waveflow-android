package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastEpisode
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
 * Un épisode de podcast joué par l'application, du contrôleur jusqu'au flux,
 * sur la vraie chaîne : le service, sa session, son compteur d'écoutes,
 * l'envoi des écoutes et l'historique, avec un compte WaveFlow ouvert. Les
 * renvois P5 à P7 pointent vers `docs/podcasts.md`.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServicePodcastTest {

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

    private fun episode() = PodcastEpisode(
        id = EPISODE,
        channelId = ABONNEMENT,
        channelTitle = "Les Pieds sur terre",
        title = "Un récit",
        publishedAtMs = null,
        durationMs = DUREE_S * 1_000L,
        etat = EtatDEpisode.Pret,
        positionMs = null,
        artworkUri = null,
    )

    @Test
    fun `jouer un episode remplace la file par lui seul, et son flux passe par le ticket des pistes`() {
        // P5 : rien avant ni après lui ; la chaîne d'une piste du serveur.
        val controleur = controleurConnecte()
        controleur.playRemote(List(3) { remoteSong(id = "piste-$it", durationMs = DUREE_S * 1_000L) }, startIndex = 1)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        controleur.playEpisode(episode())
        attendre("l'épisode posé") { controleur.state.value.current?.source == TrackSource.Episode }
        attendre("le ticket de l'épisode demandé") {
            requetes.any { it.requestUrl!!.encodedPath == "/api/v2/tracks/$EPISODE/stream-ticket" }
        }

        val etat = controleur.state.value
        assertEquals(listOf("episode:$EPISODE"), etat.queue.map { it.mediaId })
        assertEquals(0, etat.queueIndex)
        assertEquals("Un récit", etat.current?.title)
        assertEquals("Les Pieds sur terre", etat.current?.artist)
        attendre("le flux ouvert") { requetes.any { it.requestUrl!!.encodedPath.startsWith("/api/v2/stream/") } }
    }

    @Test
    fun `un episode ne laisse ni historique, ni ecoute, ni signal en cours`() {
        // P7 : un épisode écouté au-delà du seuil, puis une piste de
        // l'appareil. La piste notée par l'historique, l'épisode l'aurait été
        // avant elle.
        val controleur = controleurConnecte()
        controleur.playEpisode(episode())
        attendre("l'épisode joué au-delà du seuil d'écoute", avancerHorloge = true) {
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

        assertEquals(emptyList<String>(), historique().map { it.mediaId }.filter(::estUnEpisode))
        val ecoutes = requetes.filter { it.requestUrl!!.encodedPath == "/api/v2/scrobbles" }
            .map { JSONObject(it.body.clone().readUtf8()) }
        assertEquals("ni écoute ni signal", emptyList<JSONObject>(), ecoutes)
        assertTrue("l'épisode a bien joué depuis le serveur", requetes.any { it.path!!.contains(EPISODE) })
    }

    @Test
    fun `la position d'un episode long part a la pause, par la route des signets`() {
        // P8 et P9, de bout en bout : la durée que le flux annonce fait
        // l'épisode long ; le fichier de test, plus court, suffit à passer
        // les 30 s. L'écriture va au serveur par la file du lot 18.
        val controleur = controleurConnecte()
        controleur.playEpisode(episode().copy(durationMs = EPISODE_LONG_MS))
        porterAuDelaDes30s()

        controleur.playPause()
        attendre("la position reçue par le serveur", avancerHorloge = true) { signetsRecus().isNotEmpty() }

        val recu = signetsRecus().single()
        assertEquals("PUT", recu.method)
        val position = JSONObject(recu.body.clone().readUtf8()).getLong("position_ms")
        assertTrue("la position atteinte, et non le début : $position", position >= POSITION_ECRITE_MS)
    }

    @Test
    fun `un episode choisi avant la liaison au service se joue des qu'elle est etablie`() {
        // L'écran Serveur n'est pas gardé par la permission audio : sans elle,
        // rien n'a lié le service quand on touche l'épisode.
        val controleur = controleurNonLie()

        controleur.playEpisode(episode())
        attendre("l'épisode posé") { controleur.state.value.current?.source == TrackSource.Episode }

        assertEquals(listOf("episode:$EPISODE"), controleur.state.value.queue.map { it.mediaId })
        attendre("le ticket de l'épisode demandé") {
            requetes.any { it.requestUrl!!.encodedPath == "/api/v2/tracks/$EPISODE/stream-ticket" }
        }
    }

    /** Le lecteur de la session : l'enveloppe, dont [SuiviDesSignets] lit la position. */
    private fun lecteurDuService(): Player = checkNotNull(service).get().sessions.single().player

    /**
     * Porte la lecture au-delà des 30 s sous lesquelles rien ne s'écrit (D29),
     * par un saut du lecteur de la session. L'attendre de la lecture ne vaut
     * rien sous Robolectric : la position y bondit au gré des octets reçus,
     * ou suit le temps réel, trop lent pour la borne de [attendre]. Celle du
     * contrôleur s'extrapole, et peut devancer de plusieurs secondes le
     * lecteur, dont le suivi des signets lit la position.
     *
     * Le saut vaut dès cet appel. On n'attend pas que la lecture reprenne :
     * la position pourrait bondir jusqu'à la fin du fichier servi.
     */
    private fun porterAuDelaDes30s() {
        val lecteur = lecteurDuService()
        attendre("l'épisode en lecture", avancerHorloge = true) { lecteur.isPlaying }
        lecteur.seekTo(POSITION_ECRITE_MS)
    }

    private fun signetsRecus() = requetes.filter { it.requestUrl!!.encodedPath == "/api/v2/bookmarks/$EPISODE" }

    private fun historique() = runBlocking { container.playHistoryRepository.observeRecent(LIMITE).first() }

    private fun adresse() = server.url("/").toString().trimEnd('/')

    /** Voir `PlaybackServiceEcoutesTest.controleurConnecte`. */
    private fun controleurConnecte(): Media3PlaybackController = controleurNonLie().also {
        it.connect()
        attendre("la liaison au service") { it.state.value.isConnected }
    }

    /** Le service prêt à être lié, mais que rien n'a encore lié. */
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
        /** Des UUID : sans eux, l'envoi des écoutes les écarterait de lui-même (N2). */
        const val EPISODE = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
        const val ABONNEMENT = "0b6f3c2e-5c1a-4f4e-9a57-3e1f2d9c8b10"
        const val LIMITE = 10
        const val DUREE_S = 120

        /** Un épisode long, à la durée que son flux annonce (P8). */
        const val EPISODE_LONG_MS = 40 * 60_000L

        /** Au-delà des 30 s sous lesquelles rien ne s'écrit (D29). */
        const val POSITION_ECRITE_MS = 35_000L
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
