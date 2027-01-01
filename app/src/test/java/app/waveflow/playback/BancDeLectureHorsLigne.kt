package app.waveflow.playback

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.HttpCatalogApi
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.compteHache
import app.waveflow.horsligne.BancHorsLigne
import app.waveflow.horsligne.FichierServi
import app.waveflow.model.StreamRendering
import app.waveflow.testing.remoteSong
import app.waveflow.testing.wav
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * La lecture entière face au moteur hors ligne : la vraie chaîne Media3, le vrai
 * moteur et ses fichiers, le vrai résolveur de tickets, et un seul faux serveur
 * au bout. Branchés comme dans [PlaybackService], sans la session de Media3.
 *
 * Les pistes sont des WAV de quelques secondes : leur durée dit lesquels de
 * deux fichiers on entend.
 */
internal abstract class BancDeLectureHorsLigne : BancHorsLigne() {

    protected lateinit var cacheDeLecture: RemoteMediaCache
    protected lateinit var lecture: LectureAssemblee
    protected lateinit var copies: CopiesDuLecteur
    private lateinit var portee: CoroutineScope
    private lateinit var entree: BrowseCallback

    protected val lecteur: TranscodeSeekingPlayer get() = lecture.lecteur

    /** Ce que le réglage et le réseau demandent en ce moment. */
    protected var rendu: StreamRendering = StreamRendering.ORIGINAL

    /** Ce que le lecteur croit entier dans le cache de lecture ; dit vrai par défaut. */
    protected var entiereEnCache: (String) -> Boolean = { cacheDeLecture.estEntiere(it) }

    /** Faux pour éprouver ce qui retient une piste quand la file, elle, la porte encore. */
    protected var fileTenueAuCompte = true

    protected val estAssemble: Boolean get() = ::lecture.isInitialized

    /** Le téléphone n'a aucun réseau, et le sait. */
    @Volatile
    protected var sansReseau = false

    /** Les ouvertures que [sansReseau] a refusées. */
    protected val essaisSansReseau = AtomicInteger()

    /** Combien de temps, en vrai, un ticket peut se faire attendre. */
    protected var attenteDuTicket: kotlin.time.Duration = 7.seconds

    /** Les annonces de titres sautés, dans l'ordre. */
    protected val annonces: MutableList<Int> = CopyOnWriteArrayList()

    /**
     * L'identifiant de chaque piste devenue la courante, dans l'ordre où
     * l'ExoPlayer l'a dit. Pris dans l'événement, et non relu ensuite : quand une
     * piste arrive à son tour déjà en erreur, le passage et l'erreur viennent
     * ensemble, et le saut a changé la courante avant qu'on la relise.
     * L'enveloppe, elle, ne montre que la dernière.
     */
    protected val passages: MutableList<String> = CopyOnWriteArrayList()

    /** Les pistes jouées jusqu'à leur fin depuis [jouer], et pas encore demandées à [entendre]. */
    private val finies: MutableList<String> = CopyOnWriteArrayList()

    /** Les erreurs que la session de Media3 aurait vues. */
    protected val erreurs: MutableList<Int> = CopyOnWriteArrayList()

    @Before
    fun viderLeCacheDeLecture() {
        val _ = File(context.cacheDir, "media-serveur").deleteRecursively()
    }

    protected fun assembler() {
        demarrer()
        portee = CoroutineScope(SupervisorJob() + Handler(Looper.getMainLooper()).asCoroutineDispatcher())
        cacheDeLecture = RemoteMediaCache(context)
        copies = CopiesDuLecteur(
            sessionRelue = session.restored,
            sessions = session.session,
            compteOuvert = { session.designee()?.compte },
            copiesDe = moteur::copies,
            portee = portee,
        )
        lecture = assemblerLaLecture(
            context = context,
            dataSourceFactory = cacheDeLecture.dataSourceFactory(
                RemoteStreamResolver(
                    CatalogRepository(HttpCatalogApi.pourLaLecture(ServerHttp(), attenteDuTicket), session),
                    sansReseau = {
                        if (sansReseau) essaisSansReseau.incrementAndGet()
                        sansReseau
                    },
                ),
                copies = { moteur.cache },
                compteOuvert = { session.designee()?.compte?.let(::compteHache) },
            ),
            liaisonNonFacturee = { false },
            annoncerRepli = {},
            hasard = Random(1),
            horsLigne = RessourcesHorsLigne(
                copies = copies::aPresent,
                rendu = { rendu },
                entiereEnCache = { entiereEnCache(it) },
                signalerIllisible = { cle, contenu -> portee.launch { moteur.signalerIllisible(cle, contenu) } },
                annoncerLesSauts = { annonces += it },
            ),
        )
        portee.launch { copies.tourner() }
        portee.launch { copies.copies.filterNotNull().collect { lecture.pistesAVenir.marquer(it, rendu) } }
        lecteur.addListener(CopiesTenues(lecteur, moteur::tenir))
        if (fileTenueAuCompte) {
            val file = FileDuCompte(lecteur, compteOuvert = { session.designee()?.compte?.let(::compteHache) })
            lecteur.addListener(file)
            portee.launch { session.session.collect { file.sessionChangee() } }
        }
        entree = BrowseCallback(
            BrowseTree { BrowseSnapshot() },
            { Futures.immediateFuture(rendu) },
            copies = { copies.aLEntree() },
            copiesAPresent = { copies.aPresent() },
        )
        lecture.exoPlayer.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val courante = mediaItem?.mediaId?.removePrefix(REMOTE_PREFIX) ?: return
                    if (passages.lastOrNull() != courante) passages += courante
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
                    oldPosition.mediaItem?.mediaId?.removePrefix(REMOTE_PREFIX)?.let(finies::add)
                }
            },
        )
        lecteur.addListener(
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.contains(Player.EVENT_PLAYER_ERROR)) player.playerError?.let { erreurs += it.errorCode }
                }
            },
        )
    }

    @After
    fun rangerLaLecture() {
        if (!::lecture.isInitialized) return
        lecteur.release()
        portee.cancel()
        ecouler()
        cacheDeLecture.release()
    }

    /** Un WAV muet de [secondes] secondes, sous une empreinte à lui. */
    protected fun son(piste: String, secondes: Int = 3, empreinte: String = "h-$piste-$secondes") {
        serveur.fichiers[piste] = FichierServi(wav(secondes), empreinte)
    }

    /**
     * Garde [pistes], et attend que le lecteur le sache : il l'apprend de la
     * base en différé, une fois la piste gardée. Attend aussi la dernière
     * demande du moteur, celle des paroles : un test peut ensuite compter les
     * requêtes de la lecture.
     */
    protected fun garderEtConnaitre(vararg pistes: String) {
        garder(*pistes)
        attendreGardees(*pistes)
        attendre("les copies connues du lecteur") { copies.aPresent().cles.keys.containsAll(pistes.toList()) }
        attendre("les paroles demandées") { pistes.all { "paroles $it" in serveur.complements } }
    }

    protected fun distante(id: String, secondes: Int = 0): MediaItem =
        remoteSong(id = id, durationMs = secondes * 1_000L).toMediaItem()

    /** Une piste de l'appareil : un fichier, hors du serveur. */
    protected fun locale(numero: Int, secondes: Int = 3): MediaItem {
        val fichier = File(context.filesDir, "locale-$numero.wav").apply { writeBytes(wav(secondes)) }
        return MediaItem.Builder().setMediaId("local:$numero").setUri(Uri.fromFile(fichier)).build()
    }

    /**
     * Fait entrer [items] dans la file par la vraie traduction, puis lance la
     * lecture.
     *
     * Sans décodeur, la position en lecture saute parfois jusqu'à la fin : un
     * test qui tient à elle, ou à ce qui n'est pas encore lu d'avance, passe
     * [enPause].
     */
    protected fun jouer(vararg items: MediaItem, depuis: Int = 0, aMs: Long = 0L, enPause: Boolean = false) {
        val file = entree.addMediaItems(items.toList())
        tourner("la file résolue") { file.isDone }
        finies.clear()
        lecteur.setMediaItems(file.get(), depuis, aMs)
        lecteur.prepare()
        // Le lecteur garde son envie de jouer d'une file à l'autre.
        lecteur.playWhenReady = !enPause
    }

    /**
     * Le serveur ne répond plus : chaque connexion se ferme sans réponse. La
     * coupure « au départ » de MockWebServer ne vaut pas ici : posée par un
     * aiguillage, elle rend une réponse vide.
     */
    protected fun couper() {
        serveur.avant = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
    }

    /** Le serveur, ou le réseau devant lui, ne répond plus rien, et ne refuse rien non plus. */
    protected fun taire() {
        serveur.avant = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
    }

    protected fun retablir() {
        serveur.avant = { null }
    }

    /** Tout ce que le serveur a reçu jusqu'ici. */
    protected val requetes: Int get() = serveur.web.requestCount

    protected val courante: String? get() = lecteur.currentMediaItem?.mediaId?.removePrefix(REMOTE_PREFIX)

    protected val joueSaCopie: Boolean
        get() = lecteur.currentMediaItem?.localConfiguration?.uri?.let(::copieOfRemoteUri) != null

    protected fun ecouler() {
        shadowOf(Looper.getMainLooper()).idle()
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    /** Avance l'horloge du lecteur par petits pas jusqu'à [condition], bornée en temps réel. */
    protected fun tourner(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (System.nanoTime() < echeance) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(PAS_MS))
            ecouler()
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail(
            "Délai dépassé en attendant : $quoi (piste $courante, position ${lecteur.currentPosition}, " +
                "durée ${lecteur.duration}, état ${lecteur.playbackState}, " +
                "erreur ${lecteur.playerError?.cause}, passages $passages)",
        )
    }

    /**
     * Attend que [id] s'entende : la position avance, ou la piste a déjà fini,
     * peut-être en laissant la place à la suivante. Qui relit ensuite la piste
     * courante la joue en pause, voir [jouer].
     */
    protected fun entendre(id: String) = tourner("$id entendue") {
        val enCours = lecteur.playbackState == Player.STATE_READY && lecteur.currentPosition > 0L
        (courante == id && (enCours || lecteur.playbackState == Player.STATE_ENDED)) || finies.remove(id)
    }

    private companion object {
        const val TIMEOUT_S = 12L
        const val PAS_MS = 50L
        const val PAUSE_MS = 3L
    }
}
