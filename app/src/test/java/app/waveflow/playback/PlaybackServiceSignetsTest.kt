package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.StreamQuality
import app.waveflow.testing.mkv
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    /** Tant qu'il est fermé, le flux attend : la source relancée reste à préparer. */
    @Volatile
    private var fluxRetenu: CountDownLatch? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requetes += request
                val chemin = request.requestUrl!!.encodedPath
                if (chemin.startsWith("/api/v2/stream/") && !chemin.endsWith("/stream-ticket")) {
                    fluxRetenu?.await(RETENUE_MAX_S, TimeUnit.SECONDS)
                }
                return when {
                    chemin == "/api/v2/auth/login" -> MockResponse().setBody(CONNEXION)
                    chemin.endsWith("/stream-ticket") ->
                        MockResponse().setBody("""{"url":"/api/v2/stream/ticket-1","expires_at":4102444800000}""")
                    // Un transcodage en direct, sans durée ni index, comme dans
                    // `TranscodeRelaunchChainTest` ; l'original, en WAV.
                    chemin.startsWith("/api/v2/stream/") && request.requestUrl!!.queryParameter("format") != null ->
                        MockResponse()
                            .setHeader("Content-Type", "audio/x-matroska")
                            .setChunkedBody(Buffer().write(mkv(DUREE_S)), TAILLE_DES_MORCEAUX)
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
        fluxRetenu?.countDown()
        controller?.release()
        service?.destroy()
        // La session vit dans un DataStore propre au processus : laissée
        // ouverte, la classe suivante la trouverait.
        runBlocking { container.serverSessionRepository.disconnect() }
        server.shutdown()
        // Le magasin des préférences vit autant que la machine virtuelle : un
        // autre test relirait la qualité laissée ici.
        runBlocking { container.preferencesStore.setStreamQuality(StreamQuality.Original) }
    }

    @Test
    fun `relancer la meme piste longue du serveur ecrit d'abord la position atteinte, et la reprend`() =
        relancer(PISTE) { it.playRemote(listOf(remoteSong(id = PISTE, durationMs = LONGUE_MS)), startIndex = 0) }

    @Test
    fun `relancer le meme episode long ecrit d'abord la position atteinte, et la reprend`() =
        relancer(EPISODE) { it.playEpisode(episode()) }

    @Test
    fun `un saut dans une piste longue transcodee n'ecrit ni n'efface de signet`() {
        // Le saut relance le flux à son décalage : l'ExoPlayer remplace la
        // source, sous une période neuve. L'enveloppe rend aux écouteurs celle
        // d'avant (R5) : pour le suivi des signets, ce n'est pas une relance.
        runBlocking { container.preferencesStore.setStreamQuality(StreamQuality.Economie) }
        val controleur = controleurConnecte()
        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = LONGUE_MS)), startIndex = 0)
        porterAuDelaDes30s()
        // Ce premier saut relance déjà le flux, après un délai (R9) : fini
        // avant le second, qui sinon le remplacerait.
        attendre("le flux relancé au-delà de 30 s", avancerHorloge = true) {
            fluxRelanceA(POSITION_ECRITE_MS) && lecteurDuService().isPlaying
        }

        controleur.seekTo(CIBLE_DU_SAUT_MS)
        // Le flux redemandé dit la relance faite, et vue du suivi : le service
        // remplace la source sur son fil, et l'ExoPlayer prévient aussitôt ses
        // écouteurs, enveloppe et suivi compris ; il ne charge la nouvelle
        // source qu'ensuite.
        attendre("le flux relancé au décalage du saut", avancerHorloge = true) { fluxRelanceA(CIBLE_DU_SAUT_MS) }
        // Une barrière plutôt qu'une durée : une écriture témoin, demandée après
        // la relance. Le suivi passe ses écritures l'une après l'autre, la file
        // les remet au serveur dans cet ordre, une à une : quand le témoin est
        // reçu, une écriture faite à tort pour la relance l'a été avant lui.
        // Une autre piste, sans quoi la file fondrait les deux (D17).
        ecrireLeTemoin()
        attendre("l'écriture témoin reçue par le serveur", avancerHorloge = true) {
            signetsRecus(TEMOIN).isNotEmpty()
        }

        assertEquals(emptyList<String>(), signetsDe(PISTE).map { "${it.method} ${it.path}" })
        assertTrue(
            "la lecture reste au saut : ${controleur.currentPositionMs()}",
            controleur.currentPositionMs() >= CIBLE_DU_SAUT_MS,
        )
    }

    /**
     * [jouer] une première fois, au-delà des 30 s sous lesquelles rien ne
     * s'écrit, puis une seconde, sans pause ni autre piste entre les deux.
     */
    private fun relancer(trackId: String, jouer: (Media3PlaybackController) -> Unit) {
        val controleur = controleurConnecte()
        jouer(controleur)
        porterAuDelaDes30s()
        // Le témoin reçu, une écriture faite à tort avant la relance l'aurait
        // été avant lui. L'horloge arrêtée : avancée, la position pourrait
        // bondir jusqu'à la fin du fichier.
        ecrireLeTemoin()
        attendre("l'écriture témoin reçue par le serveur") { signetsRecus(TEMOIN).isNotEmpty() }
        assertTrue("rien d'écrit avant la relance", signetsRecus(trackId).isEmpty())
        // Lue sur le lecteur du service, comme le suivi : celle du contrôleur
        // s'extrapole, et peut le devancer.
        val atteinte = positionDuService()
        val reprises = CopyOnWriteArrayList<RepriseAuSignet>()
        val ecoute = CoroutineScope(Dispatchers.Unconfined).launch {
            container.signetsDuLecteur.reprises.collect { reprises += it }
        }

        // La source relancée reste à préparer jusqu'à la reprise : le signet
        // revient avant elle, comme sur un réseau plus lent que la base.
        val retenu = CountDownLatch(1).also { fluxRetenu = it }
        jouer(controleur)

        // D29 : la piste relancée commence, et reprend à la position qui
        // vient de s'écrire, plutôt qu'au début ou à un signet plus ancien. La
        // reprise attend l'écriture locale, pas sa remise au serveur : tout se
        // vérifie l'horloge arrêtée, la lecture n'avance pas d'elle-même.
        attendre("la reprise annoncée") { reprises.isNotEmpty() }
        ecoute.cancel()
        val reprise = reprises.single().positionMs
        assertTrue("la position atteinte, $atteinte, et non une autre : $reprise", reprise >= atteinte)
        // Le saut se lit sur le lecteur de la session, où il se fait. Le
        // contrôleur de l'écran n'accepte une position de la session que si
        // elle date d'après son dernier play() : l'horloge arrêtée, les deux
        // portent la même heure, et il garderait le début de la relance. Le
        // flux retenu, la lecture n'avance pas, et le saut se lit exact ;
        // servie, elle courrait au rythme des octets reçus, sous Robolectric,
        // et non à celui de l'horloge.
        assertEquals("le saut à la reprise, avant la source", reprise, positionDuService())
        retenu.countDown()
        fluxRetenu = null

        // Puis la même position remise au serveur.
        attendre("la position atteinte reçue par le serveur", avancerHorloge = true) {
            signetsRecus(trackId).isNotEmpty()
        }
        val recu = signetsRecus(trackId).single()
        assertEquals(reprise, JSONObject(recu.body.clone().readUtf8()).getLong("position_ms"))
    }

    /** Le lecteur de la session : l'enveloppe, que [SuiviDesSignets] fait sauter. */
    private fun lecteurDuService(): Player = checkNotNull(service).get().sessions.single().player

    private fun positionDuService(): Long = lecteurDuService().currentPosition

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
        attendre("la piste en lecture", avancerHorloge = true) { lecteurDuService().isPlaying }
        lecteurDuService().seekTo(POSITION_ECRITE_MS)
    }

    /** Une position posée pour [TEMOIN], par le même suivi que les pistes jouées. */
    private fun ecrireLeTemoin() {
        val compte = checkNotNull(container.envoiDesEcoutes.compteOuvert())
        container.signetsDuLecteur.pisteLaissee(
            PisteJouee(
                mediaId = "remote:$TEMOIN",
                compte = compte,
                epoque = container.signetsDuLecteur.epoque(compte),
                dureeMs = LONGUE_MS,
                positionMs = POSITION_ECRITE_MS,
            ),
        )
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

    private fun signetsRecus(trackId: String) = signetsDe(trackId).filter { it.method == "PUT" }

    /** Les écritures du signet de [trackId], poses et effacements. */
    private fun signetsDe(trackId: String) =
        requetes.filter { it.requestUrl!!.encodedPath == "/api/v2/bookmarks/$trackId" }

    private fun fluxTranscodes() = requetes.filter {
        it.requestUrl!!.encodedPath.startsWith("/api/v2/stream/") && it.requestUrl!!.queryParameter("format") != null
    }

    /** Le flux transcodé, redemandé à [positionMs] ou au-delà. */
    private fun fluxRelanceA(positionMs: Long) = fluxTranscodes().any {
        (it.requestUrl!!.queryParameter("offset_ms")?.toLong() ?: 0L) >= positionMs - MARGE_DU_SAUT_MS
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

        /** La piste de l'écriture témoin, qu'aucun test ne joue. */
        const val TEMOIN = "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b"
        const val EPISODE = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
        const val ABONNEMENT = "0b6f3c2e-5c1a-4f4e-9a57-3e1f2d9c8b10"

        /** Le fichier servi ; plus court que la durée annoncée, il suffit à passer les 30 s. */
        const val DUREE_S = 120

        /** Une piste longue, à la durée que le catalogue annonce (D29). */
        const val LONGUE_MS = 40 * 60_000L

        /** Au-delà des 30 s sous lesquelles rien ne s'écrit (D29). */
        const val POSITION_ECRITE_MS = 35_000L

        /** Un saut au milieu de la piste longue, loin de sa fin (D29). */
        const val CIBLE_DU_SAUT_MS = 10 * 60_000L

        /** Ce que le saut de la reprise peut laisser de jeu, l'horloge arrêtée. */
        const val MARGE_DU_SAUT_MS = 1_000L
        const val RETENUE_MAX_S = 10L

        const val TAILLE_DES_MORCEAUX = 4_096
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
