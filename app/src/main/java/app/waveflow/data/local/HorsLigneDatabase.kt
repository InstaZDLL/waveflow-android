package app.waveflow.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * La musique gardée sur le téléphone : les gestes, les pistes et leurs fiches
 * (HO7 de `docs/hors-ligne.md`).
 *
 * À l'inverse de [CatalogueDatabase], elle **ne se recrée jamais pour changer
 * de version** : tout changement de schéma vient avec sa migration. Sans elle,
 * Room refuse d'ouvrir la base, et rien n'est effacé. Un fichier que SQLite
 * dit corrompu, lui, est recréé vide par Android : les fiches se relisent
 * alors de l'index de Media3 (HO11).
 *
 * Elle est exclue de la sauvegarde avec les fichiers qu'elle décrit (HO8).
 */
@Database(
    entities = [
        GesteEntity::class,
        ContenuDeGesteEntity::class,
        PisteGardeeEntity::class,
        MarqueEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class HorsLigneDatabase : RoomDatabase() {

    abstract fun horsLigneDao(): HorsLigneDao

    companion object {
        /** Le nom du fichier, que les règles de sauvegarde nomment aussi. */
        const val NAME = "hors_ligne.db"

        fun build(context: Context): HorsLigneDatabase =
            Room.databaseBuilder(context.applicationContext, HorsLigneDatabase::class.java, NAME).build()
    }
}
