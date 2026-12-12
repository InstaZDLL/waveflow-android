package app.waveflow.playback

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.ResolvingDataSource
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.RadioStation
import app.waveflow.testing.initHls
import app.waveflow.testing.listeHlsEnDirect
import app.waveflow.testing.segmentHls
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Une station HLS sur la vraie chaîne de lecture, telle que [PlaybackService]
 * l'assemble (`assemblerLeLecteur`), face à une station factice
 * (`MockWebServer`). Les renvois pointent vers `docs/radios.md`.
 *
 * La station sert un direct : une liste de lecture sans `#EXT-X-ENDLIST`, dont
 * la fenêtre de trois segments glisse avec l'horloge du lecteur, et des
 * segments fMP4 de PCM, que le moteur audio lit sous Robolectric sans décodeur
 * (`FluxHls.kt`).
 */
@RunWith(RobolectricTestRunner::class)
class RadioHlsChainTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private lateinit var server: MockWebServer
    private lateinit var mediaCache: RemoteMediaCache
    private lateinit var lecteur: TranscodeSeekingPlayer

    /** Une demande reçue par la station : son chemin, et l'heure du lecteur à son arrivée. */
    private data class Demande(val chemin: String, val heureMs: Long)

    private val demandes: MutableList<Demande> = CopyOnWriteArrayList()

    /** L'heure du lecteur à la première demande de la liste : le direct commence là. */
    @Volatile
    private var debutMs: Long? = null

    /** Vrai si la station refuse une relecture de sa liste sur deux (503). */
    @Volatile
    private var listeCapricieuse = false

    /** Les demandes de la liste reçues, pour en refuser une sur deux. */
    private val relectures = AtomicInteger()

    /** L'adresse de l'initialisation que la liste donne. */
    @Volatile
    private var initialisation = "init.mp4"

    /** De combien de segments la fenêtre du direct a sauté en avant. */
    @Volatile
    private var saut: Long = 0

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val demande = Demande(request.requestUrl!!.encodedPath, SystemClock.uptimeMillis())
                demandes += demande
                return repondre(demande)
            }
        }
        server.start()

        File(app.cacheDir, "media-serveur").deleteRecursively()
        mediaCache = RemoteMediaCache(app)
        lecteur = assemblerLeLecteur(
            context = app,
            dataSourceFactory = mediaCache.dataSourceFactory(ResolvingDataSource.Resolver { it }),
            liaisonNonFacturee = { false },
            annoncerRepli = {},
            hasard = Random(SEMENCE),
        )
    }

    @After
    fun tearDown() {
        lecteur.release()
        ecouler()
        mediaCache.release()
        server.shutdown()
    }

    /** La station : sa liste, son initialisation et ses segments, sous `/radio/7/`. */
    private fun repondre(demande: Demande): MockResponse {
        val nom = demande.chemin.substringAfterLast('/')
        return when {
            listeCapricieuse && nom == LISTE && relectures.incrementAndGet() % 2 == 0 ->
                MockResponse().setResponseCode(HTTP_INDISPONIBLE)
            nom == LISTE || nom == LISTE_SANS_SUFFIXE -> {
                val debut = debutMs ?: demande.heureMs.also { debutMs = it }
                val premier = (demande.heureMs - debut) / SEGMENT_MS + saut
                MockResponse()
                    .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                    .setBody(listeHlsEnDirect(premier, SEGMENTS_DE_LA_FENETRE, SEGMENT_S, initialisation))
            }
            nom == "init.mp4" -> MockResponse().setHeader(
                "Content-Type",
                "video/mp4",
            ).setBody(Buffer().write(initHls()))
            nom.startsWith("seg") -> {
                val numero = nom.removePrefix("seg").removeSuffix(".m4s").toLong()
                MockResponse().setHeader(
                    "Content-Type",
                    "video/mp4",
                ).setBody(Buffer().write(segmentHls(numero, SEGMENT_S)))
            }
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun station(liste: String = LISTE) =
        RadioStation(
            id = STATION,
            name = "Station",
            streamUrl = server.url("/radio/$STATION/$liste").toString(),
            artworkUri = null,
        )

    private fun jouer(item: MediaItem = station().toMediaItem()) {
        lecteur.setMediaItems(listOf(item))
        lecteur.prepare()
        lecteur.play()
    }

    private fun segmentsDemandes(): List<Long> = segmentsDe(demandes)

    private fun segmentsDe(liste: List<Demande>): List<Long> =
        liste.map { it.chemin.substringAfterLast('/') }
            .filter { it.startsWith("seg") }
            .map { it.removePrefix("seg").removeSuffix(".m4s").toLong() }

    private fun listesDemandees(): Int = demandes.count { it.chemin.endsWith("/$LISTE") }

    /**
     * La position de la lecture dans la période du direct. Celle du lecteur se
     * compte depuis le début de la fenêtre, qui glisse avec le direct : elle
     * reste entre 0 et la durée de la fenêtre. Après un saut sans recouvrement
     * entre deux listes, Media3 recolle la nouvelle fenêtre au bout de
     * l'ancienne : cette position ne dit alors plus l'heure de la station, et
     * les tests de la reprise lisent les segments demandés.
     */
    private fun positionDansLeDirect(): Long {
        val fenetre = lecteur.currentTimeline.getWindow(lecteur.currentMediaItemIndex, Timeline.Window())
        return fenetre.positionInFirstPeriodMs + lecteur.currentPosition
    }

    /** Le premier segment de la fenêtre que la station publie maintenant. */
    private fun premierDeLaFenetre(): Long {
        val debut = checkNotNull(debutMs) { "liste jamais demandée" }
        return (SystemClock.uptimeMillis() - debut) / SEGMENT_MS + saut
    }

    private fun segmentsDemandesDepuis(rang: Int): List<Long> = segmentsDe(demandes.drop(rang))

    private fun octetsDansLeCache(): Long =
        File(app.cacheDir, "media-serveur").walk().filter {
            it.isFile && it.name.endsWith(".exo")
        }.sumOf { it.length() }

    // --- Le flux (D24, D5, D6) ---

    @Test
    fun `une station hls joue son direct, segment apres segment, liste relue`() {
        jouer()
        attendre("dix secondes jouées") { positionDansLeDirect() > 10_000L }

        assertNull(lecteur.playerError)
        assertEquals(Player.STATE_READY, lecteur.playbackState)
        assertTrue("segments au-delà de la première fenêtre : ${segmentsDemandes()}", segmentsDemandes().max() >= 5)
        assertTrue("liste relue : ${listesDemandees()}", listesDemandees() > 2)
    }

    @Test
    fun `ni la liste ni les segments d'une station hls n'entrent dans le cache`() {
        // D6 : chaque segment annonce sa longueur ; seule la source des
        // radios le tient à l'écart du cache des pistes du serveur.
        jouer()
        attendre("dix secondes jouées") { positionDansLeDirect() > 10_000L }

        assertEquals("octets écrits dans le cache", 0L, octetsDansLeCache())
    }

    @Test
    fun `une liste hls ne fait ouvrir aucun fichier de l'appareil`() {
        // D24 : la liste vient d'un hôte tiers. Une initialisation en file://
        // — ici un vrai segment, que le lecteur saurait lire — ne s'ouvre pas
        // par la source des radios : la station tombe en panne d'entrée-sortie,
        // sans rien lire, et rien ne joue.
        val fichier = File(app.cacheDir, "fichier-de-l-appareil.mp4").apply { writeBytes(initHls()) }
        initialisation = fichier.toURI().toString()
        jouer()
        attendre("la panne") { lecteur.playerError != null }

        val erreur = checkNotNull(lecteur.playerError)
        assertTrue("une erreur d'entrée-sortie : ${erreur.errorCodeName}", erreur.errorCode in ERREURS_D_ENTREE_SORTIE)
        assertEquals("aucun segment demandé", emptyList<Long>(), segmentsDemandes())
    }

    @Test
    fun `un hls sans identifiant de station ne fait ouvrir aucun fichier de l'appareil`() {
        // D24 : un autre contrôleur pose un HLS sous un identifiant quelconque.
        // Il est lu comme une station : son initialisation en file:// ne
        // s'ouvre pas non plus.
        val fichier = File(app.cacheDir, "fichier-de-l-appareil.mp4").apply { writeBytes(initHls()) }
        initialisation = fichier.toURI().toString()
        jouer(MediaItem.Builder().setMediaId("d-un-autre-controleur").setUri(station().streamUrl).build())
        attendre("la panne") { lecteur.playerError != null }

        val erreur = checkNotNull(lecteur.playerError)
        assertTrue("une erreur d'entrée-sortie : ${erreur.errorCodeName}", erreur.errorCode in ERREURS_D_ENTREE_SORTIE)
        assertEquals("aucun segment demandé", emptyList<Long>(), segmentsDemandes())
    }

    @Test
    fun `un hls de l'appareil ne se joue pas`() {
        // D24 : l'application ne joue aucun HLS hors d'une station. Une liste
        // posée en file:// par un autre contrôleur, avec ses segments à côté,
        // n'est pas lue par les sources locales : elle échoue sans rien jouer.
        val dossier = File(app.cacheDir, "hls-de-l-appareil").apply { mkdirs() }
        File(dossier, "init.mp4").writeBytes(initHls())
        (0L until SEGMENTS_LOCAUX).forEach { File(dossier, "seg$it.m4s").writeBytes(segmentHls(it, SECONDES_LOCALES)) }
        val liste = File(dossier, "direct.m3u8").apply {
            writeText(listeHlsEnDirect(0L, SEGMENTS_LOCAUX.toInt(), SECONDES_LOCALES) + "#EXT-X-ENDLIST\n")
        }
        jouer(MediaItem.Builder().setMediaId("d-un-autre-controleur").setUri(liste.toURI().toString()).build())
        attendre("la panne") { lecteur.playerError != null }

        val erreur = checkNotNull(lecteur.playerError)
        assertTrue("une erreur d'entrée-sortie : ${erreur.errorCodeName}", erreur.errorCode in ERREURS_D_ENTREE_SORTIE)
    }

    // --- La lecture (D11, D14) ---

    @Test
    fun `une station hls ne se deplace pas, meme dans la fenetre de son direct`() {
        jouer()
        attendre("la station joue") { positionDansLeDirect() > 1_000L }

        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_BACK))
    }

    @Test
    fun `reprendre une station hls apres une pause revient au direct`() {
        // D14 : en pause, le lecteur continue de relire la liste et de charger
        // les segments qui paraissent. Repris tel quel, il jouerait son tampon,
        // vingt secondes derrière le direct. La reprise rouvre la fenêtre que
        // la station publie, et redemande donc ses segments, déjà chargés.
        jouer()
        attendre("la station joue") { positionDansLeDirect() > 2_000L }
        lecteur.pause()
        repeat((PAUSE_LONGUE_MS / PAS_MS).toInt()) {
            avancer(PAS_MS)
            Thread.sleep(PAUSE_MS)
        }
        val fenetre = premierDeLaFenetre()
        assertTrue("segment $fenetre chargé pendant la pause : ${segmentsDemandes()}", fenetre in segmentsDemandes())
        val avant = demandes.size

        lecteur.play()
        attendre("le premier segment de la fenêtre redemandé") { fenetre in segmentsDemandesDepuis(avant) }
        attendre("la lecture reprend") { lecteur.isPlaying }
    }

    // --- Les coupures (D15) ---

    @Test
    fun `une liste refusee une fois sur deux ne met pas la station en panne`() {
        // Chaque relecture refusée réussit à la relance : la station joue.
        // Le compte des coupures rapprochées d'une station (D15) ne doit pas
        // prendre ces refus, tous sous la même adresse, pour une station qui
        // coupe sans cesse.
        listeCapricieuse = true
        jouer()
        attendre("quarante secondes de direct", timeoutS = LONG_TIMEOUT_S) {
            segmentsDemandes().maxOrNull()?.let { it >= SEGMENTS_EN_QUARANTE_S } == true || lecteur.playerError != null
        }

        assertNull(lecteur.playerError)
        assertTrue("relectures refusées : ${relectures.get() / 2}", relectures.get() / 2 > 8)
    }

    // --- Le retard sur la fenêtre (D24) ---

    @Test
    fun `un direct hls laisse filer repart pres du direct, sans erreur`() {
        jouer()
        attendre("la station joue") { positionDansLeDirect() > 1_000L }

        // La station saute loin devant : le segment suivant n'est plus dans sa liste.
        saut = SAUT
        attendre("trois segments joués dans la nouvelle fenêtre") {
            lecteur.isPlaying && segmentsDemandes().max() >= SAUT + SEGMENTS_DE_LA_FENETRE
        }

        assertNull(lecteur.playerError)
    }

    // --- Une liste .m3u qui est du HLS (D24) ---

    @Test
    fun `une liste m3u qui est du hls se joue en hls`() {
        val item = station(LISTE_SANS_SUFFIXE).toMediaItem().depuisSaListe(fluxDesRadios())

        jouer(item)
        attendre("six secondes jouées") { positionDansLeDirect() > 6_000L }

        assertNull(lecteur.playerError)
        assertTrue("segments au-delà de la première fenêtre : ${segmentsDemandes()}", segmentsDemandes().max() >= 3)
    }

    private fun ecouler() {
        shadowOf(Looper.getMainLooper()).idle()
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    /** Avance l'horloge du lecteur, puis écoule ce qu'elle a rendu dû. */
    private fun avancer(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        ecouler()
    }

    private fun attendre(quoi: String, timeoutS: Long = TIMEOUT_S, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutS)
        while (System.nanoTime() < echeance) {
            avancer(PAS_MS)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail(
            "Délai dépassé en attendant : $quoi (position ${lecteur.currentPosition}, " +
                "chargé jusqu'à ${lecteur.bufferedPosition}, état ${lecteur.playbackState}, " +
                "erreur ${lecteur.playerError}, demandes : ${demandes.toList()})",
        )
    }

    private companion object {
        const val STATION = "7"
        const val LISTE = "direct.m3u8"
        const val LISTE_SANS_SUFFIXE = "direct.m3u"

        /** La liste de l'appareil : trois segments d'une seconde, finie. */
        const val SEGMENTS_LOCAUX = 3L
        const val SECONDES_LOCALES = 1
        const val SEMENCE = 24
        const val SEGMENT_S = 2
        const val SEGMENT_MS = SEGMENT_S * 1_000L
        const val SEGMENTS_DE_LA_FENETRE = 3
        const val TIMEOUT_S = 30L
        const val LONG_TIMEOUT_S = 60L
        const val SEGMENTS_EN_QUARANTE_S = 20L
        const val HTTP_INDISPONIBLE = 503

        /** Les erreurs d'entrée-sortie de Media3, de 2000 à 2999. */
        val ERREURS_D_ENTREE_SORTIE = 2_000..2_999
        const val PAUSE_LONGUE_MS = 20_000L

        const val SAUT = 50L
        const val PAS_MS = 50L
        const val PAUSE_MS = 5L
    }
}
