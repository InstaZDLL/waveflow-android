package app.waveflow.data.local

import android.util.Log
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.io.IOException

/**
 * Une file d'écritures restaurée ne part pas (`docs/donnees-personnelles.md`,
 * D21 bis). La base suit la sauvegarde d'Android, et une écriture restaurée a
 * pu être abandonnée depuis : par l'effacement de son compte (D8 bis), par
 * exemple.
 *
 * Chaque installation pose une marque dans [dossierHorsSauvegarde]
 * (`noBackupFilesDir`, que la sauvegarde n'emporte jamais). À l'ouverture de
 * la base, une installation sans marque — neuve, ou dont la base revient
 * d'une sauvegarde — vide la file et les révisions de la file de lecture
 * (`docs/playlists-du-serveur.md`, PL36), puis pose la marque. Room appelle [onOpen]
 * avant de servir la moindre requête : une écriture restaurée ne part ni ne
 * s'affiche.
 *
 * Une purge que la base refuse fait échouer l'ouverture : la file ne part pas
 * plus que le reste. Une marque qui ne se pose pas laisse la base ouverte
 * pour tout le reste (playlists, historique), mais ferme la file : tant que
 * [fileOuverte] est faux, aucune écriture n'y entre, et la purge de
 * l'ouverture suivante ne perd rien de ce que l'utilisateur a fait.
 */
internal class OubliDeLaFileRestauree(private val dossierHorsSauvegarde: () -> File) : RoomDatabase.Callback() {

    /** Vrai une fois la purge de l'ouverture passée, ou la marque trouvée. */
    @Volatile
    private var purgee = false

    /** Vrai une fois la marque trouvée ou posée. */
    @Volatile
    private var posee = false

    override fun onOpen(db: SupportSQLiteDatabase) {
        if (marque().isFile) {
            posee = true
            purgee = true
            return
        }
        val retirees = db.delete(TABLE, null, null)
        // La révision tenue disait la file du téléphone sauvegardé (PL36).
        db.delete(TABLE_DES_REVISIONS, null, null)
        if (retirees > 0) Log.i(TAG, "$retirees écritures d'avant cette installation retirées sans partir")
        purgee = true
        posee = poser()
    }

    /**
     * Vrai si la file peut prendre une écriture : la marque est posée. Une
     * marque manquée à l'ouverture se retente ici, la purge passée : rien
     * n'est entré dans la file depuis, la poser maintenant ne cache rien.
     * Faux avant l'ouverture de la base.
     */
    fun fileOuverte(): Boolean {
        if (!posee && purgee) posee = poser()
        return posee
    }

    private fun marque() = File(dossierHorsSauvegarde(), MARQUE)

    private fun poser(): Boolean {
        val marque = marque()
        val posee = try {
            marque.parentFile?.mkdirs()
            marque.createNewFile() || marque.isFile
        } catch (panne: IOException) {
            Log.w(TAG, "Marque d'installation non posée", panne)
            false
        }
        if (!posee) Log.w(TAG, "Sans marque d'installation, la file d'écritures reste fermée")
        return posee
    }

    internal companion object {
        private const val TAG = "OubliDeLaFileRestauree"
        private const val TABLE = "ecritures_en_attente"
        private const val TABLE_DES_REVISIONS = "revisions_de_la_file"

        /** Le nom du fichier de la marque, dans le dossier hors sauvegarde. */
        const val MARQUE = "installation"
    }
}
