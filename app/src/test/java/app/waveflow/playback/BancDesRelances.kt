package app.waveflow.playback

import android.content.Context
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.StreamRendering
import app.waveflow.testing.mkv
import app.waveflow.testing.remoteSong
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * La vraie chaîne de lecture face à un serveur factice, que partagent les tests
 * des relances : [TranscodeRelaunchChainTest], qui dit ce que ce banc rend de la
 * production, et [RepetitionPrepareeTest].
 */
internal abstract class BancDesRelances {

    protected val app: Context = ApplicationProvider.getApplicationContext()

    protected lateinit var server: MockWebServer
    protected lateinit var mediaCache: RemoteMediaCache
    protected lateinit var lecteur: TranscodeSeekingPlayer

    /** Une demande de flux reçue par le serveur factice, avec la plage demandée s'il y en a une. */
    protected data class Demande(val piste: String, val format: String?, val decalageMs: Long, val plage: String?)

    protected val demandes: MutableList<Demande> = CopyOnWriteArrayList()

    /** Ce que le serveur répond à une demande de flux ; ne répond jamais par défaut. */
    @Volatile
    protected var repondre: (Demande) -> MockResponse = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }

    @Volatile
    protected var nonFacturee = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val demande = Demande(
                    piste = url.pathSegments.last().removePrefix("ticket-"),
                    format = url.queryParameter("format"),
                    decalageMs = url.queryParameter("offset_ms")?.toLong() ?: 0L,
                    plage = request.getHeader("Range"),
                )
                demandes += demande
                return repondre(demande)
            }
        }
        server.start()

        File(app.cacheDir, "media-serveur").deleteRecursively()
        mediaCache = RemoteMediaCache(app)
        lecteur = assemblerLeLecteur(
            context = app,
            dataSourceFactory = mediaCache.dataSourceFactory(resolveur),
            liaisonNonFacturee = { nonFacturee },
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

    /** Le marqueur vers le serveur factice, rendu et décalage compris, comme le vrai résolveur. */
    protected val resolveur = ResolvingDataSource.Resolver { dataSpec ->
        val trackId = trackIdOfRemoteUri(dataSpec.uri) ?: return@Resolver dataSpec
        val rendu = dataSpec.uri.query?.let { "?$it" }.orEmpty()
        dataSpec.withUri(server.url("/api/v2/stream/ticket-$trackId$rendu").toString().toUri())
    }

    protected fun transcode(id: String = PISTE): MediaItem =
        remoteSong(id = id, durationMs = DUREE_MS).toMediaItem().depuisLeServeur(COMPTE, StreamRendering("opus", 96))

    protected fun original(id: String = PISTE): MediaItem =
        remoteSong(id = id, durationMs = DUREE_MS).toMediaItem().depuisLeServeur(COMPTE, StreamRendering.ORIGINAL)

    protected val transcodees get() = demandes.toList().filter { it.format != null }

    /** Les demandes de reprise, sans les réouvertures à l'octet atteint que Media3 y ajoute. */
    protected val reprises get() = transcodees.filter { it.decalageMs > 0L && it.plage == null }

    /** Un transcodage en direct : ni longueur ni plages, comme le serveur. */
    protected fun flux(secondes: Int, coupe: Boolean): MockResponse =
        MockResponse()
            .setHeader("Accept-Ranges", "none")
            .setChunkedBody(Buffer().write(mkv(secondes)), TAILLE_DES_MORCEAUX)
            .apply { if (coupe) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }

    /** Les flux demandés pour [piste] à partir de [decalageMs]. */
    protected fun fluxDemandes(decalageMs: Long, piste: String = PISTE): Int =
        demandes.count { it.piste == piste && it.decalageMs == decalageMs }

    /**
     * Écoule les messages de toutes les boucles encore vivantes, sans avancer
     * l'horloge : ExoPlayer tient sa machine à états sur un fil à lui.
     */
    protected fun ecouler() {
        shadowOf(Looper.getMainLooper()).idle()
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    /** Avance l'horloge du lecteur, puis écoule ce qu'elle a rendu dû. */
    protected fun avancer(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        ecouler()
    }

    /**
     * Laisse au lecteur et aux fils réels le temps d'agir encore : une demande
     * de trop arriverait là. Vingt secondes d'horloge du lecteur — au-delà du
     * plus long délai de relance de Media3 (5 s) — et deux secondes réelles,
     * pour que le réseau ait le temps de porter une demande partie au dernier
     * pas. Une borne de temps, pas un signal : une demande plus lente encore
     * échapperait à l'assertion.
     */
    protected fun laisserPartir() {
        repeat(LAISSER_PARTIR_TOURS) {
            avancer(LAISSER_PARTIR_PAS_MS)
            Thread.sleep(LAISSER_PARTIR_PAUSE_MS)
        }
    }

    /**
     * Fait tourner le lecteur, son horloge par petits pas, jusqu'à [condition].
     * Bornée en temps réel : un état qui n'arriverait plus fait échouer le test.
     */
    protected fun attendre(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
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

    protected companion object {
        const val DUREE_MS = 245_000L
        const val PISTE = "c07f8d98"

        /** Le compte, haché, sous lequel ces pistes entrent en file. */
        const val COMPTE = "0c0a"
        const val SEMENCE = 60
        const val TIMEOUT_S = 20L
        const val PAS_MS = 50L
        const val PAUSE_MS = 5L
        const val LAISSER_PARTIR_TOURS = 40
        const val LAISSER_PARTIR_PAS_MS = 500L
        const val LAISSER_PARTIR_PAUSE_MS = 50L
        const val TAILLE_DES_MORCEAUX = 4_096
    }
}
