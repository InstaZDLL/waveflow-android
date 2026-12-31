package app.waveflow.playback

import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/**
 * La politique d'erreur d'**une** piste du serveur : celle de tous, sauf qu'un
 * réseau qui se tait ne l'arrête pas quatre fois son délai (HO28 de
 * `docs/hors-ligne.md`).
 *
 * Media3 rend l'erreur de la piste en cours au quatrième échec. Quand chacun est
 * immédiat, cela prend moins de quatre secondes. Quand chacun attend, une
 * quarantaine. Passé [PATIENCE_MS] sans rien recevoir, l'échec suivant suffit.
 *
 * L'erreur n'est jamais déclarée définitive : elle tuerait le chargement d'une
 * piste préparée d'avance, qui doit pouvoir repartir quand le réseau revient.
 * Seul le nombre d'échecs tolérés change, et Media3 ne le regarde que pour la
 * piste en cours.
 *
 * Une par source, parce que Media3 demande ce nombre sans dire pour laquelle :
 * partagée, l'attente d'une piste à venir écourterait celle qui joue. Appelée
 * depuis le seul fil du lecteur.
 */
internal class PatienceDUnePiste(
    private val commune: LoadErrorHandlingPolicy,
) : LoadErrorHandlingPolicy by commune {

    /** Quand l'attente a commencé, dans la durée du chargement, et ce qu'il avait reçu alors. */
    private var debutMs = 0L
    private var recus = 0L
    private var attenduMs = 0L

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val chargement = loadErrorInfo.loadEventInfo
        if (loadErrorInfo.errorCount == 1) {
            debutMs = 0L
            recus = 0L
        }
        // La durée court depuis le début du chargement, essais compris : elle
        // compte aussi le temps de recevoir. Des octets nouveaux, ou un refus,
        // sont une réponse, et l'attente repart de là. Media3 ne le dit pas par
        // son compte : après un progrès, l'échec suivant est le deuxième.
        if (chargement.bytesLoaded != recus || !loadErrorInfo.exception.estUnePanneDeReseau()) {
            debutMs = chargement.loadDurationMs
            recus = chargement.bytesLoaded
        }
        attenduMs = chargement.loadDurationMs - debutMs
        return commune.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (attenduMs >= PATIENCE_MS) 0 else commune.getMinimumLoadableRetryCount(dataType)

    // Kotlin ne délègue pas les méthodes par défaut d'une interface Java.
    override fun onLoadTaskConcluded(loadTaskId: Long) = commune.onLoadTaskConcluded(loadTaskId)

    companion object {
        const val PATIENCE_MS = 10_000L
    }
}
