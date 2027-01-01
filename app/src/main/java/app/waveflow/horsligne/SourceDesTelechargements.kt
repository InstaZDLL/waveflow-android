package app.waveflow.horsligne

import android.net.Uri
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.waveflow.data.local.HorsLigneDao
import app.waveflow.data.local.PisteGardeeEntity
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Le réseau des téléchargements, sous le cache.
 *
 * Media3 garde le marqueur de la piste dans la demande et rouvre cette source
 * à chaque essai, relances comprises, sans nous prévenir. C'est donc ici, et
 * nulle part ailleurs, que chaque ouverture vérifie que la piste est encore
 * demandée, que le réseau de cet instant lui convient, que son compte est ouvert
 * et que le fichier n'a pas changé, puis prend un ticket neuf (HO15, HO24 et
 * HO30 de `docs/hors-ligne.md`).
 *
 * Elle ne laisse voir l'adresse du serveur à personne : le cache écrit dans son
 * index l'adresse d'où viennent les octets quand elle diffère de celle
 * demandée, ticket compris, et `DownloadManager` journalise les échecs qu'il
 * reçoit. L'un reçoit donc le marqueur, l'autre une raison.
 *
 * Une source sert à tous les essais d'un même téléchargement. Passé
 * [SILENCE_AU_PLUS] sans un octet, elle dit à Media3 de ne plus retenter : sur un
 * réseau présent mais muet, chaque essai attend son délai entier, et le service
 * resterait au premier plan à attendre (HO20).
 *
 * @param convient voir [DroitDePartir.reseauConvient].
 */
internal class SourceDesTelechargements(
    private val dao: HorsLigneDao,
    private val serveur: ServeurHorsLigne,
    private val reseau: DataSource,
    private val convient: (PisteGardeeEntity) -> Boolean,
) : DataSource {

    private var marqueur: Uri? = null

    /** Les octets que la réponse doit encore ; `C.LENGTH_UNSET` si elle ne le dit pas. */
    private var dus = C.LENGTH_UNSET.toLong()

    /** Le dernier octet reçu, ou le premier essai. */
    private var dernierSigneMs: Long? = null

    override fun open(dataSpec: DataSpec): Long = sansInsister {
        if (dernierSigneMs == null) dernierSigneMs = SystemClock.elapsedRealtime()
        ouvrir(dataSpec)
    }

    private fun ouvrir(dataSpec: DataSpec): Long {
        val adresse = try {
            runBlocking {
                val piste = piste(dataSpec.key)
                // Le moteur l'apprendra aussi, mais Media3 a pu rouvrir avant.
                if (!convient(piste)) throw RefusDeTelechargement(RaisonDEchec.RESEAU_NON_PERMIS)
                serveur.adresse(piste)
            }
        } catch (_: InterruptedException) {
            // Media3 interrompt le fil d'un téléchargement qu'il annule.
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
        marqueur = dataSpec.uri
        dus = sansAdresse { reseau.open(dataSpec.withUri(adresse.toUri())) }
        return dus
    }

    /**
     * Une réponse qui finit avant la longueur annoncée est une coupure. La
     * prendre pour la fin ferait consigner au cache une longueur fausse, et le
     * début déjà reçu serait à refaire au lieu de se compléter.
     */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = sansInsister {
        val lus = sansAdresse { reseau.read(buffer, offset, length) }
        if (lus == C.RESULT_END_OF_INPUT) {
            if (dus > 0L) throw PanneDeTelechargement(RaisonDEchec.RESEAU_PERDU)
        } else {
            dernierSigneMs = SystemClock.elapsedRealtime()
            if (dus != C.LENGTH_UNSET.toLong()) dus -= lus
        }
        lus
    }

    override fun getUri(): Uri? = marqueur

    override fun close() {
        marqueur = null
        sansAdresse { reseau.close() }
    }

    override fun addTransferListener(transferListener: TransferListener) = reseau.addTransferListener(transferListener)

    /** Après un long silence, une panne que Media3 retenterait devient un refus. */
    @Suppress("SwallowedException") // Le refus reprend sa raison, qui est tout ce qu'elle dit.
    private inline fun <T> sansInsister(essai: () -> T): T = try {
        essai()
    } catch (panne: PanneDeTelechargement) {
        val silence = SystemClock.elapsedRealtime() - (dernierSigneMs ?: throw panne)
        if (silence < SILENCE_AU_PLUS) throw panne
        throw RefusDeTelechargement(panne.raison)
    }

    /** La ligne de cette copie : absente, plus rien ne la demande. */
    private suspend fun piste(cle: String?): PisteGardeeEntity =
        cle?.let { dao.pisteParCle(it) } ?: throw RefusDeTelechargement(RaisonDEchec.RETIREE)

    @Suppress("SwallowedException") // La perdre est le but : elle porte l'adresse.
    private inline fun <T> sansAdresse(lecture: () -> T): T = try {
        lecture()
    } catch (reponse: HttpDataSource.InvalidResponseCodeException) {
        throw panneDuCode(reponse.responseCode)
    } catch (_: IOException) {
        throw PanneDeTelechargement(RaisonDEchec.RESEAU_PERDU)
    }

    internal companion object {
        const val SILENCE_AU_PLUS = 45_000L
    }
}
