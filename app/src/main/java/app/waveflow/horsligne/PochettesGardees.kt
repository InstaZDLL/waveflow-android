package app.waveflow.horsligne

import android.content.Context
import app.waveflow.data.remote.compteHache
import app.waveflow.data.remote.hacher
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Les images des pochettes gardées, une par compte et par empreinte (HO27 de
 * `docs/hors-ligne.md`).
 *
 * À côté du dossier de la musique et non dedans : `SimpleCache` tient le sien
 * pour lui seul, et y supprime ce qu'il ne reconnaît pas.
 *
 * Tout ici touche au disque : jamais depuis le fil principal.
 */
internal class PochettesGardees(context: Context) {

    private val racine = File(context.noBackupFilesDir, DOSSIER)

    /**
     * Ce que pèsent les images, tenu à jour à chaque écriture pour ne pas
     * relire le disque. Juste après le premier [nettoyer], que fait le contrôle
     * du démarrage.
     */
    @Volatile
    var octetsPris = 0L
        private set

    /** Le fichier de la pochette [empreinte] ; `null` si elle n'est pas gardée. */
    fun fichier(compte: String, empreinte: String): File? = emplacement(compte, empreinte).takeIf { it.isFile }

    /** @throws IOException si le disque n'en veut pas ; rien n'est alors gardé. */
    fun ranger(compte: String, empreinte: String, octets: ByteArray) {
        val fichier = emplacement(compte, empreinte)
        val dossier = checkNotNull(fichier.parentFile)
        if (!dossier.isDirectory && !dossier.mkdirs()) throw IOException("Dossier des pochettes non créé")
        // Écrite à part puis renommée : une pochette présente est entière.
        val brouillon = File(dossier, fichier.name + BROUILLON)
        try {
            FileOutputStream(brouillon).use {
                it.write(octets)
                it.fd.sync()
            }
            val avant = fichier.length()
            if (!brouillon.renameTo(fichier)) throw IOException("Pochette non rangée")
            octetsPris += octets.size - avant
        } finally {
            val _ = brouillon.delete()
        }
    }

    /** Efface tout ce qui n'est pas dans [voulues], brouillons compris : le compte et l'empreinte de chacune. */
    fun nettoyer(voulues: List<Pair<String, String>>) {
        val gardes = voulues.mapTo(mutableSetOf()) { (compte, empreinte) -> emplacement(compte, empreinte) }
        for (dossier in racine.listFiles().orEmpty()) {
            dossier.listFiles().orEmpty().filter { it !in gardes }.forEach { val _ = it.delete() }
            // Ne part que vide.
            val _ = dossier.delete()
        }
        // Ce que le disque a refusé d'effacer pèse encore.
        octetsPris = racine.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** L'empreinte vient du serveur : hachée, elle ne désigne aucun autre fichier. */
    private fun emplacement(compte: String, empreinte: String): File =
        File(File(racine, compteHache(compte)), hacher(empreinte))

    private companion object {
        const val DOSSIER = "hors-ligne-pochettes"
        const val BROUILLON = ".tmp"
    }
}
