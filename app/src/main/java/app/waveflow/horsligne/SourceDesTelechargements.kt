package app.waveflow.horsligne

import android.net.Uri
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
 * demandée, que son compte est ouvert et que le fichier n'a pas changé, puis
 * prend un ticket neuf (HO24 et HO30 de `docs/hors-ligne.md`).
 *
 * Elle ne laisse voir l'adresse du serveur à personne : le cache écrit dans son
 * index l'adresse d'où viennent les octets quand elle diffère de celle
 * demandée, ticket compris, et `DownloadManager` journalise les échecs qu'il
 * reçoit. L'un reçoit donc le marqueur, l'autre une raison.
 */
internal class SourceDesTelechargements(
    private val dao: HorsLigneDao,
    private val serveur: ServeurHorsLigne,
    private val reseau: DataSource,
) : DataSource {

    private var marqueur: Uri? = null

    /** Les octets que la réponse doit encore ; `C.LENGTH_UNSET` si elle ne le dit pas. */
    private var dus = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        val adresse = try {
            runBlocking { serveur.adresse(piste(dataSpec.key)) }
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
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val lus = sansAdresse { reseau.read(buffer, offset, length) }
        if (lus == C.RESULT_END_OF_INPUT) {
            if (dus > 0L) throw PanneDeTelechargement(RaisonDEchec.RESEAU_PERDU)
        } else if (dus != C.LENGTH_UNSET.toLong()) {
            dus -= lus
        }
        return lus
    }

    override fun getUri(): Uri? = marqueur

    override fun close() {
        marqueur = null
        sansAdresse { reseau.close() }
    }

    override fun addTransferListener(transferListener: TransferListener) = reseau.addTransferListener(transferListener)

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
}
