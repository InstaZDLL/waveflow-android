package app.waveflow.playback

import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.suggestion.pisteDuServeurDe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * Les seuils des signets (`docs/donnees-personnelles.md`, D29), en fonctions
 * pures.
 */
object ReglesDesSignets {

    /** Une piste longue dure 10 minutes au moins. */
    const val PISTE_LONGUE_MS = 10 * 60_000L

    /** Une piste « commence » tant qu'elle est à 5 s au plus de son début. */
    const val DEBUT_MS = 5_000L

    /** Plus près du début, ni reprise ni signet. */
    const val DEPUIS_LE_DEBUT_MS = 30_000L

    /** À 60 s de la fin ou moins, la piste est écoutée. */
    const val AVANT_LA_FIN_MS = 60_000L

    /** Ce que la position atteinte fait du signet. */
    sealed interface Ecriture {
        data class Poser(val positionMs: Long) : Ecriture
        data object Effacer : Ecriture
        data object Rien : Ecriture
    }

    fun estLongue(dureeMs: Long): Boolean = dureeMs >= PISTE_LONGUE_MS

    /**
     * Où reprendre une piste de [dureeMs] qui commence à [positionMs], son
     * signet étant à [signetMs] ; `null` si elle ne reprend pas.
     */
    fun repriseA(dureeMs: Long, positionMs: Long, signetMs: Long?): Long? = signetMs?.takeIf {
        estLongue(dureeMs) &&
            positionMs <= DEBUT_MS &&
            it >= DEPUIS_LE_DEBUT_MS &&
            it < dureeMs - AVANT_LA_FIN_MS
    }

    /**
     * Le signet d'une piste de [dureeMs] quittée, mise en pause ou arrêtée à
     * [positionMs].
     */
    fun aLaPosition(dureeMs: Long, positionMs: Long): Ecriture = when {
        !estLongue(dureeMs) -> Ecriture.Rien
        positionMs >= dureeMs - AVANT_LA_FIN_MS -> Ecriture.Effacer
        positionMs >= DEPUIS_LE_DEBUT_MS -> Ecriture.Poser(positionMs)
        else -> Ecriture.Rien
    }
}

/**
 * Une reprise au signet, que l'écran annonce avec « Depuis le début » (D29).
 *
 * @property compte le compte de la piste, sous lequel son signet s'efface si
 *   l'on demande le début.
 * @property epoque celle du compte quand la piste a commencé (D8 bis).
 * @property lecture le numéro de la lecture reprise ([LectureEnCours]) :
 *   « Depuis le début » ne vaut que pour elle, pas pour le même titre relancé.
 */
data class RepriseAuSignet(
    val mediaId: String,
    val trackId: String,
    val compte: String,
    val epoque: Int,
    val positionMs: Long,
    val lecture: Long,
)

/**
 * La lecture en cours au lecteur, telle que le service la tient : son
 * [numero], que chaque changement de piste, chaque répétition et l'arrêt
 * avancent, la piste [mediaId], et le [compte] ouvert quand elle a commencé
 * (N3) — `null` si la session n'était pas encore relue.
 */
data class LectureEnCours(val numero: Long, val mediaId: String, val compte: String?)

/**
 * Ce que les signets demandent aux données personnelles : les lire et les
 * écrire sous un compte. Une interface, pour éprouver [SignetsDuLecteur] sans
 * base ni serveur.
 *
 * Une écriture porte l'[epoque] du compte lue quand la piste a commencé : si
 * ses données ont été effacées depuis, elle est refusée (D8 bis).
 */
interface MagasinDeSignets {
    fun epoque(compte: String): Int
    suspend fun signet(compte: String, trackId: String): Long?
    suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long): Boolean
    suspend fun effacerSignet(compte: String, epoque: Int, trackId: String): Boolean
}

/**
 * Les signets des pistes longues du serveur, au fil de la lecture (D29) :
 * le service lui dit quand une piste commence, est mise en pause, quittée ou
 * finie ; il lit et écrit les signets du compte de la piste.
 *
 * Les écritures partent dans [portee], celle de l'application : la dernière,
 * faite à l'arrêt du service, lui survit. Elles partent l'une après l'autre,
 * dans l'ordre où le lecteur les demande : une pause à 2:00 puis un arrêt à
 * 4:00 laissent le signet à 4:00, même si la base tarde sur la première.
 *
 * @param filDuLecteur où le saut se fait : le lecteur ne se touche que de son
 *   fil.
 * @param magasinDesEpisodes celui des épisodes de podcast, aux mêmes seuils
 *   (P8 de `docs/podcasts.md`) : le serveur garde leur position à part, et
 *   ne la rend pas avec les signets des pistes. Sans lui, un épisode n'a
 *   pas de signet.
 */
class SignetsDuLecteur(
    private val magasin: MagasinDeSignets,
    private val portee: CoroutineScope,
    private val filDuLecteur: CoroutineContext = Dispatchers.Main.immediate,
    private val magasinDesEpisodes: MagasinDeSignets? = null,
) {

    private val _reprises = MutableSharedFlow<RepriseAuSignet>(extraBufferCapacity = 1)

    private val numeros = AtomicLong()
    private val _lecture = MutableStateFlow<LectureEnCours?>(null)

    /**
     * La lecture en cours, que le service publie ici, dans le processus qu'il
     * partage avec l'écran : celui-ci y lit le compte de la piste, même rouvert
     * pendant la lecture (D24), et la lecture que vise un avis « Depuis le
     * début » (D29).
     */
    val lecture: StateFlow<LectureEnCours?> = _lecture.asStateFlow()

    /**
     * La dernière écriture lancée : la suivante l'attend. Lue et écrite sur le
     * fil du lecteur, d'où viennent toutes les demandes.
     */
    private var derniere: Job? = null

    /** Les reprises, pour l'avis de l'écran ; sans rejeu, comme les autres avis du lecteur. */
    val reprises: SharedFlow<RepriseAuSignet> = _reprises.asSharedFlow()

    /** L'époque de [compte], à lire quand une piste commence (D8 bis). */
    fun epoque(compte: String): Int = magasin.epoque(compte)

    /**
     * Le lecteur passe à [mediaId] (ou à rien), sous [compte], le compte ouvert
     * à l'instant : une nouvelle lecture.
     *
     * @return son numéro.
     */
    fun lectureCommencee(mediaId: String?, compte: String?): Long {
        val numero = numeros.incrementAndGet()
        _lecture.value = mediaId?.let { LectureEnCours(numero, it, compte) }
        return numero
    }

    /**
     * Le service s'arrête : plus de lecture en cours.
     *
     * @return le numéro qui la remplace, qu'aucune reprise ne porte.
     */
    fun lectureArretee(): Long = numeros.incrementAndGet().also { _lecture.value = null }

    /**
     * Une piste commence : si son signet le dit, [sauter] la ramène à lui,
     * par l'enveloppe (R16). [toujoursLa] dit, au retour du signet, si la même
     * piste est encore au début : sinon on ne saute pas — l'utilisateur est
     * passé à autre chose pendant la lecture.
     *
     * [toujoursLa] et [sauter] sont appelés sur [filDuLecteur]. La reprise
     * annoncée porte le numéro de [lecture].
     */
    fun pisteCommencee(
        lecture: Long,
        piste: PisteJouee,
        toujoursLa: () -> Boolean,
        sauter: (Long) -> Unit,
    ) {
        val trackId = piste.trackId ?: return
        val sien = magasinDe(piste.mediaId) ?: return
        if (!ReglesDesSignets.estLongue(piste.dureeMs) || piste.positionMs > ReglesDesSignets.DEBUT_MS) return
        // Les écritures déjà demandées passent d'abord : une piste finie puis
        // reprise aussitôt (répétition d'un titre) ne relit pas le signet
        // qu'on vient d'effacer.
        val enCours = derniere
        portee.launch {
            enCours?.join()
            val signet = auMieux { sien.signet(piste.compte, trackId) } ?: return@launch
            val reprise = ReglesDesSignets.repriseA(piste.dureeMs, piste.positionMs, signet) ?: return@launch
            // Vérifié et fait d'un seul tenant, sur le fil du lecteur : rien ne
            // peut changer de piste entre les deux. Des données effacées
            // pendant la lecture du signet (D8 bis) l'ont emporté : on ne saute
            // pas à une position qui n'existe plus.
            val saute = withContext(filDuLecteur) {
                (sien.epoque(piste.compte) == piste.epoque && toujoursLa()).also { if (it) sauter(reprise) }
            }
            if (saute) {
                _reprises.tryEmit(RepriseAuSignet(piste.mediaId, trackId, piste.compte, piste.epoque, reprise, lecture))
            }
        }
    }

    /** La piste est mise en pause, quittée ou arrêtée à la position de [piste]. */
    fun pisteLaissee(piste: PisteJouee) {
        val trackId = piste.trackId ?: return
        val sien = magasinDe(piste.mediaId) ?: return
        when (val ecriture = ReglesDesSignets.aLaPosition(piste.dureeMs, piste.positionMs)) {
            is ReglesDesSignets.Ecriture.Poser -> apres {
                sien.poserSignet(piste.compte, piste.epoque, trackId, ecriture.positionMs)
            }
            ReglesDesSignets.Ecriture.Effacer -> pisteFinie(piste)
            ReglesDesSignets.Ecriture.Rien -> Unit
        }
    }

    /** La piste est allée à son terme : elle est écoutée, son signet s'efface. */
    fun pisteFinie(piste: PisteJouee) {
        val trackId = piste.trackId ?: return
        val sien = magasinDe(piste.mediaId) ?: return
        if (!ReglesDesSignets.estLongue(piste.dureeMs)) return
        apres { sien.effacerSignet(piste.compte, piste.epoque, trackId) }
    }

    /**
     * « Depuis le début » : le signet de la reprise s'efface (D29).
     *
     * @return vrai une fois l'effacement en file ; faux si la base l'a refusé,
     *   et le signet reste : l'écran le dit et propose de réessayer.
     */
    fun depuisLeDebut(reprise: RepriseAuSignet): Deferred<Boolean> =
        apres { magasinDe(reprise.mediaId)?.effacerSignet(reprise.compte, reprise.epoque, reprise.trackId) ?: false }

    /**
     * Le magasin des signets de [mediaId] : celui des épisodes pour un épisode
     * de podcast (P9 de `docs/podcasts.md`), celui des pistes sinon.
     */
    private fun magasinDe(mediaId: String): MagasinDeSignets? =
        if (estUnEpisode(mediaId)) magasinDesEpisodes else magasin

    /** Lance [ecriture] une fois la précédente finie ; faux si elle a échoué. */
    private fun apres(ecriture: suspend () -> Boolean): Deferred<Boolean> {
        val precedente = derniere
        return portee.async {
            precedente?.join()
            auMieux(ecriture) ?: false
        }.also { derniere = it }
    }

    private suspend fun <T> auMieux(lire: suspend () -> T): T? = try {
        lire()
    } catch (annule: CancellationException) {
        throw annule
    } catch (panne: Exception) {
        // La lecture continue : un signet perdu ne vaut pas une piste arrêtée.
        Log.w(TAG, "Signet non lu ou non écrit", panne)
        null
    }

    private companion object {
        const val TAG = "SignetsDuLecteur"
    }
}

/**
 * Une piste au moment où le lecteur en parle : son identifiant, le compte
 * ouvert quand elle a commencé (N3) et l'époque de ce compte à cet instant
 * (D8 bis), sa durée et sa position.
 */
data class PisteJouee(
    val mediaId: String,
    val compte: String,
    val epoque: Int,
    val dureeMs: Long,
    val positionMs: Long,
) {

    /**
     * La piste ou l'épisode du serveur, ou `null` : une piste de l'appareil n'a
     * pas de signet (D23). Un épisode garde sa position par la même porte du
     * serveur (P8 de `docs/podcasts.md`).
     */
    val trackId: String? = (pisteDuServeurDe(mediaId) ?: episodeDe(mediaId))
        ?.takeIf { compte != EnvoiDesEcoutes.SANS_COMPTE }
}

/**
 * Ce que le lecteur dit des pistes, traduit pour [SignetsDuLecteur] (D29) :
 * une piste commence, est mise en pause, quittée pour une autre ou relancée,
 * finie, ou le service s'arrête ([arreter]).
 *
 * Le lecteur est l'enveloppe : la position est logique, et le saut de la
 * reprise passe par elle (R16 de `docs/deplacement-dans-un-transcodage.md`).
 *
 * @param compteOuvert le compte ouvert à l'instant, lu quand une piste
 *   commence : le signet est celui de ce compte (N3).
 */
internal class SuiviDesSignets(
    private val player: Player,
    private val signets: SignetsDuLecteur,
    private val compteOuvert: () -> String?,
) : Player.Listener {

    /** Une piste commencée, son compte et l'époque de ce compte à cet instant. */
    private data class Commencee(val item: MediaItem, val compte: String, val epoque: Int)

    /**
     * La piste en cours et son compte, gardés pour le moment où on la quitte :
     * le lecteur parle alors déjà de la suivante.
     */
    private var enCours: Commencee? = null

    /**
     * Le numéro de la lecture en cours : chaque changement de piste et l'arrêt
     * l'avancent. Une reprise dont le signet revient après un aller-retour
     * A → B → A ne saute pas : ce n'est plus la lecture qui l'a demandée.
     */
    private var occurrence = 0L

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val compte = compteOuvert()
        // Publiée pour l'écran, avec le compte de son début (D24, D29).
        occurrence = signets.lectureCommencee(mediaItem?.mediaId, compte)
        enCours = if (mediaItem != null && compte != null) {
            Commencee(mediaItem, compte, signets.epoque(compte))
        } else {
            null
        }
        val item = enCours?.item ?: return
        val demandee = occurrence
        signets.pisteCommencee(
            lecture = demandee,
            piste = jouee(item, player.currentPosition),
            toujoursLa = {
                occurrence == demandee &&
                    player.currentMediaItem?.mediaId == item.mediaId &&
                    player.currentPosition <= ReglesDesSignets.DEBUT_MS
            },
            // Par le rang, comme la reprise de la file (PL23) : le saut dans
            // la piste courante n'est offert qu'une fois sa source prête, et
            // l'enveloppe ignore en silence une commande absente. Le saut vers
            // un rang l'est toujours ; l'ExoPlayer le garde jusqu'à la
            // préparation.
            sauter = { player.seekTo(player.currentMediaItemIndex, it) },
        )
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        val item = enCours?.item ?: return
        if (oldPosition.mediaItem?.mediaId != item.mediaId) return
        when {
            // Allée à son terme, même rejouée en boucle : écoutée.
            reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> signets.pisteFinie(
                jouee(item, oldPosition.positionMs),
            )
            // Quittée pour une autre, même remplacée à la même place de la
            // file, ou relancée : sa position atteinte. Une file remplacée
            // par le même élément, au même rang, ne change ni l'un ni
            // l'autre ; seule la période le dit, neuve (`REMOVE`, mesuré sur
            // media3 1.11.1). L'enveloppe garde la sienne à une piste
            // transcodée qu'elle relance pour un saut (R5) : ce n'est pas
            // une relance.
            oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
                newPosition.mediaItem?.mediaId != item.mediaId ||
                oldPosition.periodUid != newPosition.periodUid ->
                signets.pisteLaissee(jouee(item, oldPosition.positionMs))
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) laisser()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_ENDED) return
        val item = enCours?.item ?: return
        signets.pisteFinie(jouee(item, player.currentPosition))
    }

    /** Le service s'arrête : la piste en cours garde sa position (D29), et plus rien ne reprend. */
    fun arreter() {
        laisser()
        occurrence = signets.lectureArretee()
    }

    private fun laisser() {
        val item = enCours?.item ?: return
        if (player.currentMediaItem?.mediaId != item.mediaId) return
        signets.pisteLaissee(jouee(item, player.currentPosition))
    }

    private fun jouee(item: MediaItem, positionMs: Long): PisteJouee = PisteJouee(
        mediaId = item.mediaId,
        compte = enCours?.compte.orEmpty(),
        epoque = enCours?.epoque ?: 0,
        dureeMs = item.mediaMetadata.durationMs ?: 0L,
        positionMs = positionMs,
    )
}
