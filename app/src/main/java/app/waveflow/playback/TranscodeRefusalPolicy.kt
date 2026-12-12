package app.waveflow.playback

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Retente un transcodage refusé quand le serveur le demande, et pas autrement.
 *
 * Le serveur borne les transcodages simultanés, par compte et pour lui-même.
 * Au-delà, la requête du flux répond `429` avec `Retry-After`, avant le premier
 * octet. C'est la source HTTP de Media3 qui le reçoit — le ticket, lui, n'est
 * jamais refusé —, et c'est donc ici, là où Media3 décide de retenter un
 * chargement, qu'il se traite (R17 de `docs/deplacement-dans-un-transcodage.md`).
 *
 * La politique par défaut retentait déjà un 429, mais sans lire l'en-tête :
 * aussitôt, puis à 1 s et 2 s. Revenir avant l'heure, c'est se faire refuser à
 * coup sûr. On attend donc le délai annoncé (R18), plus une gigue (R19), et
 * l'on cesse après [RELANCES_MAX] relances (R20). Ce qui suit l'abandon — le
 * repli sur l'original — se décide plus haut, voir [TranscodeRefusalFallback].
 *
 * Un transcodage **coupé en route** n'est pas retenté du tout (R25) : Media3
 * le rouvrirait à l'octet atteint, ce que le serveur refuse, ou du début, ce
 * qui rejouerait ce qu'on a déjà entendu. L'erreur remonte, et
 * [TranscodeCutRecovery] le reprend où le son s'est tu.
 *
 * Le flux d'une radio garde la reprise de Media3 (D15 de `docs/radios.md`),
 * à une borne près : Media3 remet son compte à zéro dès qu'une liaison a
 * livré du son, si bien qu'une station qui coupe chaque seconde serait
 * rouverte sans fin. Les coupures rapprochées d'une même station se comptent
 * donc ici, et la huitième rend la panne ([coupureDeRadioDeTrop]). Ce compte
 * appartient à une lecture : la station choisie de nouveau, ou relancée après
 * sa panne, repart avec un compte neuf ([lectures]). Seuls les chargements de
 * son (`DATA_TYPE_MEDIA`) comptent, pas les relectures de la liste d'une
 * station HLS (D24).
 *
 * Toute autre erreur garde le comportement de Media3, délais et abandon compris.
 *
 * Media3 appelle la politique depuis le fil du lecteur, un seul : le compte
 * des coupures n'a pas besoin d'autre garde. Seul le numéro de la lecture
 * vient d'ailleurs, du fil de l'application ([lectures]) : il est atomique.
 *
 * @param hasard la source de la gigue ; remplaçable pour qu'un test en
 *   connaisse les bornes.
 * @param horloge l'heure, en millisecondes, qui mesure l'écart entre deux
 *   coupures d'une radio ; celle du lecteur.
 */
internal class TranscodeRefusalPolicy(
    private val hasard: Random = Random.Default,
    private val horloge: () -> Long = SystemClock::elapsedRealtime,
) : DefaultLoadErrorHandlingPolicy() {

    /** La lecture en cours, numérotée ; avancée par [lectures]. */
    private val lecture = AtomicInteger()

    /** La lecture et la station des dernières coupures, leur nombre et l'heure de la dernière. */
    private var lectureCoupee = -1
    private var stationCoupee: Uri? = null
    private var coupuresRapprochees = 0
    private var derniereCoupureMs = 0L

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val refus = loadErrorInfo.exception.refusDeTranscodage()
        val uri = loadErrorInfo.loadEventInfo.dataSpec.uri
        return when {
            // D15 : une station qui coupe sans cesse finit en panne, comme une
            // station muette, au lieu d'être rouverte sans fin. Seul son flux
            // compte : la liste d'une station HLS, relue sans cesse sous la
            // même adresse, prendrait des refus isolés pour des coupures (D24).
            estUnFluxDeRadio(uri) &&
                loadErrorInfo.mediaLoadData.dataType == C.DATA_TYPE_MEDIA &&
                coupureDeRadioDeTrop(uri) -> C.TIME_UNSET

            // R25 : un transcodage coupé en route ne se reprend ni à l'octet
            // atteint — le serveur refuse la plage — ni du début, ce que Media3
            // ferait d'un flux sans longueur ni durée. L'erreur est définitive
            // pour lui ; la reprise la répare plus haut, voir [TranscodeCutRecovery].
            // Un transcodage que le serveur avait entier se rouvre comme un
            // fichier, à l'octet atteint : rien à reprendre.
            loadErrorInfo.exception.estUneLectureCoupee() &&
                loadErrorInfo.loadEventInfo.dataSpec.uri.estUnTranscodage() &&
                !loadErrorInfo.loadEventInfo.responseHeaders.acceptentLesPlages() -> C.TIME_UNSET

            refus == null -> super.getRetryDelayMsFor(loadErrorInfo)

            // Media3 rendrait de toute façon l'erreur au lecteur à ce compte-là ;
            // dire qu'on renonce évite de laisser une relance en suspens derrière.
            loadErrorInfo.errorCount > RELANCES_MAX -> C.TIME_UNSET

            else -> refus.delaiAnnonceMs().let { delaiMs -> delaiMs + hasard.nextLong(delaiMs / 2 + 1) }
        }
    }

    /**
     * Ce qui dit à la politique qu'une lecture commence, à poser sur l'ExoPlayer :
     * le lecteur quitte l'arrêt — premier lancement, ou station relancée après
     * sa panne —, ou sa file change — une station choisie, même celle qui
     * jouait. Une lecture qui commence remet à zéro le compte des coupures.
     *
     * Les réouvertures de Media3 ne font ni l'un ni l'autre : le lecteur va du
     * tampon à la lecture sans repasser par l'arrêt, et une mise à jour du flux
     * n'est pas un changement de file. Le compte tient donc pendant elles.
     */
    val lectures: Player.Listener = object : Player.Listener {
        private var etat = Player.STATE_IDLE

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (etat == Player.STATE_IDLE && playbackState != Player.STATE_IDLE) lecture.incrementAndGet()
            etat = playbackState
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) lecture.incrementAndGet()
        }
    }

    /**
     * Compte une coupure du flux de la radio [uri], et dit si elle est de trop.
     *
     * Rapprochée, elle suit la précédente de la même station, dans la même
     * lecture, de moins de [ECART_DES_COUPURES_MS] : la liaison n'a pas tenu,
     * qu'elle ait livré une seconde de son ou rien. Une liaison qui a tenu plus
     * longtemps, ou une nouvelle lecture, remet le compte à un. La huitième coupure rapprochée est de trop : le moment
     * même où Media3 renonce à un direct qui ne rend rien, à sa septième réouverture
     * manquée (`DEFAULT_MIN_LOADABLE_RETRY_COUNT_PROGRESSIVE_LIVE`, six, dépassé), si bien qu'une
     * station muette finit au même moment qu'avant.
     */
    private fun coupureDeRadioDeTrop(uri: Uri): Boolean {
        val maintenant = horloge()
        val enCours = lecture.get()
        val rapprochee = enCours == lectureCoupee &&
            uri == stationCoupee &&
            maintenant - derniereCoupureMs < ECART_DES_COUPURES_MS
        coupuresRapprochees = if (rapprochee) coupuresRapprochees + 1 else 1
        lectureCoupee = enCours
        stationCoupee = uri
        derniereCoupureMs = maintenant
        return coupuresRapprochees > COUPURES_DE_RADIO_MAX
    }

    companion object {
        /**
         * La coupure, puis sept réouvertures qui coupent aussitôt : huit coupures,
         * la panne à la huitième, comme Media3 pour un direct qui ne rend rien (D15).
         */
        const val COUPURES_DE_RADIO_MAX =
            DefaultLoadErrorHandlingPolicy.DEFAULT_MIN_LOADABLE_RETRY_COUNT_PROGRESSIVE_LIVE + 1

        /**
         * Trente secondes entre deux coupures : au-delà, la liaison a tenu et
         * la station a joué. En deçà se rangent les sept réouvertures de Media3,
         * espacées de cinq secondes au plus.
         */
        const val ECART_DES_COUPURES_MS = 30_000L

        /**
         * Trois relances, quatre demandes : de 3 à 4,5 s avec `Retry-After: 1`.
         *
         * Le seuil même où Media3 rend une erreur de chargement au lecteur
         * (`getMinimumLoadableRetryCount`), et ce n'est pas un hasard : le
         * relever pour le 429 le relèverait pour toute panne, et changerait le
         * moment où une coupure réseau devient fatale — ce compte n'est remis à
         * zéro qu'après la relance d'un flux qui avait progressé.
         */
        const val RELANCES_MAX = DefaultLoadErrorHandlingPolicy.DEFAULT_MIN_LOADABLE_RETRY_COUNT

        /** Ce que le serveur envoie toujours, et ce qu'on suppose s'il ne dit rien. */
        const val DELAI_PAR_DEFAUT_MS = 1_000L

        /** Garde-fou : au-delà, l'application paraîtrait figée. */
        const val DELAI_MAX_MS = 30_000L
    }
}

/**
 * Le refus de transcodage que porte cette erreur, s'il y en a un.
 *
 * Cherché sous les couches d'emballage : le lecteur range l'erreur de la source
 * dans une `PlaybackException`, et la chaîne de cache peut l'avoir enveloppée.
 */
internal fun Throwable.refusDeTranscodage(): InvalidResponseCodeException? =
    generateSequence(this) { it.cause.takeIf { suivante -> suivante !== it } }
        .take(PROFONDEUR_MAX)
        .filterIsInstance<InvalidResponseCodeException>()
        .firstOrNull { it.responseCode == HTTP_TOO_MANY_REQUESTS }

/**
 * Le délai que le serveur a annoncé, en millisecondes (R18).
 *
 * `Retry-After` en secondes. La forme date de l'en-tête, absente du serveur, se
 * lit comme un en-tête illisible : une seconde. Les noms d'en-tête ne sont pas
 * sensibles à la casse, et la pile HTTP les rend comme elle les a reçus.
 *
 * `HttpURLConnection` range la ligne de statut sous une clé `null`, que le type
 * Kotlin de la carte ne laisse pas voir : chaque nom se lit donc comme nullable.
 */
internal fun InvalidResponseCodeException.delaiAnnonceMs(): Long {
    val valeur = headerFields.entries
        .firstOrNull { entree -> (entree.key as String?)?.equals(RETRY_AFTER, ignoreCase = true) == true }
        ?.value?.firstOrNull()
    val secondes = valeur?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
        ?: return TranscodeRefusalPolicy.DELAI_PAR_DEFAUT_MS
    // Borné avant la multiplication : un en-tête aberrant la ferait déborder.
    return secondes.coerceAtMost(TranscodeRefusalPolicy.DELAI_MAX_MS / MS_PAR_SECONDE) * MS_PAR_SECONDE
}

/**
 * Vrai si la réponse a dit accepter les plages (`Accept-Ranges: bytes`) : le
 * serveur la dit d'un fichier entier, l'original ou un transcodage qu'il avait
 * déjà en cache, et `none` d'un transcodage en direct. Sans en-tête, faux :
 * c'est le transcodage en direct qu'on suppose, celui qu'on sait reprendre.
 *
 * Les noms se lisent sans casse et comme nullables, pour la même raison que
 * dans [delaiAnnonceMs].
 */
internal fun Map<String, List<String>>.acceptentLesPlages(): Boolean =
    entries.any { (nom, valeurs) ->
        (nom as String?)?.equals(ACCEPT_RANGES, ignoreCase = true) == true &&
            valeurs.any { it.trim().equals(OCTETS, ignoreCase = true) }
    }

private const val ACCEPT_RANGES = "Accept-Ranges"
private const val OCTETS = "bytes"
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val RETRY_AFTER = "Retry-After"
private const val MS_PAR_SECONDE = 1_000L

/** Garde-fou : une chaîne de causes circulaire ne doit pas figer le lecteur. */
private const val PROFONDEUR_MAX = 10
