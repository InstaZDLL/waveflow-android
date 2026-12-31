package app.waveflow.horsligne

import android.net.Uri
import androidx.media3.exoplayer.offline.DownloadRequest
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.playback.REMOTE_SCHEME
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Ce que chaque demande confiée à Media3 porte avec elle, dans
 * `DownloadRequest.data` : de quoi refaire les fiches si `hors_ligne.db` est
 * perdue (HO11 de `docs/hors-ligne.md`).
 *
 * Écrite sur le disque : un champ ajouté doit avoir une valeur par défaut.
 *
 * @property remise voir [PisteGardeeEntity.remise].
 */
@Serializable
internal data class DemandeDeTelechargement(
    val compte: String,
    val piste: String,
    val rendu: String,
    val empreinte: String,
    val taille: Long,
    val fiche: FicheGardee,
    val remise: String,
) {
    val cle: String get() = cleDeLaCopie(compte, piste, rendu, empreinte)

    fun pourMedia3(): DownloadRequest = DownloadRequest.Builder(cle, marqueur(piste))
        .setCustomCacheKey(cle)
        .setData(json.encodeToString(serializer(), this).encodeToByteArray())
        .build()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** La demande que portent [octets] ; `null` s'ils ne se lisent pas. */
        fun lire(octets: ByteArray): DemandeDeTelechargement? = try {
            json.decodeFromString(serializer(), octets.decodeToString())
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun marqueur(piste: String): Uri =
            Uri.Builder().scheme(REMOTE_SCHEME).authority("track").appendPath(piste).build()
    }
}

/**
 * La clé d'une copie : le compte, la piste, le rendu et l'empreinte (HO9).
 * Deux comptes, deux qualités ou deux versions du fichier ne se mêlent jamais.
 *
 * Le compte y est haché : il contient l'adresse du serveur, et Media3 écrit
 * cette clé dans le journal quand un téléchargement échoue.
 */
internal fun cleDeLaCopie(compte: String, piste: String, rendu: String, empreinte: String): String {
    val hache = MessageDigest.getInstance("SHA-256").digest(compte.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }
    return "$hache:$piste:$rendu:$empreinte"
}

/** Cette ligne, pour le fichier que le serveur rend à présent. */
internal fun PisteGardeeEntity.avec(version: VersionDuServeur) = copy(
    empreinte = version.empreinte,
    taille = version.taille,
    cle = cleDeLaCopie(compte, pisteId, rendu, version.empreinte),
    fiche = version.fiche,
)

/** La demande à confier à Media3 ; `null` si la fiche n'est pas encore lue. */
internal fun PisteGardeeEntity.demande(remise: String): DemandeDeTelechargement? {
    val empreinte = empreinte
    val taille = taille
    val fiche = fiche
    if (empreinte == null || taille == null || fiche == null) return null
    return DemandeDeTelechargement(compte, pisteId, rendu, empreinte, taille, fiche, remise)
}
