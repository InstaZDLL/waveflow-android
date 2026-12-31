package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.util.concurrent.atomic.AtomicLong

/**
 * La politique d'erreur d'**une** piste du serveur : celle de tous, sauf qu'un
 * réseau qui se tait ne l'arrête pas quatre fois son délai (HO28 de
 * `docs/hors-ligne.md`).
 *
 * Media3 rend l'erreur de la piste en cours au quatrième échec. Quand chacun est
 * immédiat, cela prend moins de quatre secondes. Quand chacun attend, une
 * quarantaine. Passé [PATIENCE_MS] sans rien recevoir, l'échec suivant suffit.
 *
 * Rien ici ne déclare une erreur définitive : elle tuerait le chargement d'une
 * piste préparée d'avance, qui doit pouvoir repartir quand le réseau revient. Ce
 * que [commune] juge définitif le reste, un transcodage coupé en route par exemple
 * (R25 de `docs/deplacement-dans-un-transcodage.md`).
 * Ne changent que le nombre d'échecs tolérés, que Media3 ne regarde que pour la
 * piste en cours, et, passé la patience, le délai de relance : une seconde au
 * moins, pour une piste préparée d'avance aussi.
 *
 * Une par source, parce que Media3 demande ce nombre sans dire pour laquelle :
 * partagée, l'attente d'une piste à venir écourterait celle qui joue. Appelée
 * depuis le seul fil du lecteur ; [ecouter] compte depuis celui du chargement.
 */
internal class PatienceDUnePiste(
    private val commune: LoadErrorHandlingPolicy,
) : LoadErrorHandlingPolicy by commune {

    /**
     * Ce que le réseau a rendu. Le compte de Media3 ne convient pas : pris
     * au-dessus du cache, il monte à chaque essai de ce que l'essai relit sur
     * le disque.
     */
    private val duReseau = AtomicLong()

    /** Quand l'attente a commencé, dans la durée du chargement, et ce que le réseau avait rendu alors. */
    private var debutMs = 0L
    private var recus = 0L
    private var attenduMs = 0L

    private val compteur = object : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

        override fun onBytesTransferred(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
            bytesTransferred: Int,
        ) {
            if (isNetwork) duReseau.addAndGet(bytesTransferred.toLong())
        }

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }

    /** [fabrique], dont les octets venus du réseau se comptent ici. */
    fun ecouter(fabrique: DataSource.Factory) = DataSource.Factory {
        fabrique.createDataSource().apply { addTransferListener(compteur) }
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val delaiMs = commune.getRetryDelayMsFor(loadErrorInfo)
        val chargement = loadErrorInfo.loadEventInfo
        val rendus = duReseau.get()
        if (loadErrorInfo.errorCount == 1) {
            // Ce qui a été lu, même du cache, a pris un temps qui n'est pas de
            // l'attente : le lecteur ne lit d'avance que ce qu'il lui faut.
            debutMs = if (chargement.bytesLoaded == 0L) 0L else chargement.loadDurationMs
            recus = rendus
        }
        // La durée court depuis le début du chargement, essais compris : elle
        // compte aussi le temps de recevoir. Des octets nouveaux, ou un refus,
        // sont une réponse, et l'attente repart de là, une fois passé le délai
        // que le serveur a pu demander. Media3 ne le dit pas par son compte :
        // après un progrès, l'échec suivant est le deuxième.
        if (rendus != recus || !loadErrorInfo.exception.estUnePanneDeReseau()) {
            debutMs = chargement.loadDurationMs + delaiMs.coerceAtLeast(0L)
            recus = rendus
        }
        attenduMs = chargement.loadDurationMs - debutMs
        // Relancer aussitôt effacerait l'erreur avant que le lecteur ne la voie,
        // et l'attente recommencerait. Un échec définitif, lui, le reste.
        val aVoir = attenduMs >= PATIENCE_MS && delaiMs != C.TIME_UNSET
        return if (aVoir) delaiMs.coerceAtLeast(DELAI_POUR_VOIR_MS) else delaiMs
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (attenduMs >= PATIENCE_MS) 0 else commune.getMinimumLoadableRetryCount(dataType)

    // Kotlin ne délègue pas les méthodes par défaut d'une interface Java.
    override fun onLoadTaskConcluded(loadTaskId: Long) = commune.onLoadTaskConcluded(loadTaskId)

    companion object {
        const val PATIENCE_MS = 10_000L
        private const val DELAI_POUR_VOIR_MS = 1_000L
    }
}
