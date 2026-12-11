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
 * d'une sauvegarde — vide la file, puis pose la marque. Room appelle [onOpen]
 * avant de servir la moindre requête : une écriture restaurée ne part ni ne
 * s'affiche.
 *
 * Une purge que la base refuse fait échouer l'ouverture : la file ne part pas
 * plus que le reste. Une marque qui ne se pose pas refait la purge à
 * l'ouverture suivante ; seules se perdent les écritures pas encore parties
 * d'ici là.
 */
internal class OubliDeLaFileRestauree(private val dossierHorsSauvegarde: () -> File) : RoomDatabase.Callback() {

    override fun onOpen(db: SupportSQLiteDatabase) {
        val marque = File(dossierHorsSauvegarde(), MARQUE)
        if (marque.exists()) return
        val retirees = db.delete(TABLE, null, null)
        if (retirees > 0) Log.i(TAG, "$retirees écritures d'avant cette installation retirées sans partir")
        try {
            marque.parentFile?.mkdirs()
            marque.createNewFile()
        } catch (panne: IOException) {
            Log.w(TAG, "Marque d'installation non posée", panne)
        }
    }

    internal companion object {
        private const val TAG = "OubliDeLaFileRestauree"
        private const val TABLE = "ecritures_en_attente"

        /** Le nom du fichier de la marque, dans le dossier hors sauvegarde. */
        const val MARQUE = "installation"
    }
}
