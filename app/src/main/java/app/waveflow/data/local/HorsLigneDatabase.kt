package app.waveflow.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * La musique gardée sur le téléphone : les gestes, les pistes, leurs fiches et
 * leurs paroles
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
        ComplementEntity::class,
        CommandeEntity::class,
        ListeDuJournalEntity::class,
        DisparitionEntity::class,
        RetraitADireEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class HorsLigneDatabase : RoomDatabase() {

    abstract fun horsLigneDao(): HorsLigneDao

    companion object {
        /** Le nom du fichier, que les règles de sauvegarde nomment aussi. */
        const val NAME = "hors_ligne.db"

        fun build(context: Context): HorsLigneDatabase =
            Room.databaseBuilder(context.applicationContext, HorsLigneDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()

        /** Ajoute les pochettes et les paroles gardées avec les pistes (HO27). */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `complements` (" +
                        "`compte` TEXT NOT NULL, `sorte` TEXT NOT NULL, `cible` TEXT NOT NULL, " +
                        "`etat` TEXT NOT NULL, `essais` INTEGER NOT NULL, `contenu` TEXT, " +
                        "PRIMARY KEY(`compte`, `sorte`, `cible`))",
                )
            }
        }

        /** Ajoute la pause, les réglages et l'accord sur les données mobiles (HO15, HO16, HO23). */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `commandes` " +
                        "(`nom` TEXT NOT NULL, `valeur` INTEGER NOT NULL, PRIMARY KEY(`nom`))",
                )
                db.execSQL("ALTER TABLE `pistes_gardees` ADD COLUMN `accord_mobile` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Ajoute ce que les relèves apprennent des playlists et des bibliothèques gardées (HO4, HO32). */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listes_du_journal` (" +
                        "`geste_id` INTEGER NOT NULL, `pistes` TEXT, `vues` TEXT NOT NULL, " +
                        "PRIMARY KEY(`geste_id`), FOREIGN KEY(`geste_id`) REFERENCES `gestes`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `disparitions` " +
                        "(`compte` TEXT NOT NULL, `piste_id` TEXT NOT NULL, PRIMARY KEY(`compte`, `piste_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `retraits_a_dire` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `compte` TEXT NOT NULL, " +
                        "`bibliotheque` TEXT, `titres` INTEGER NOT NULL)",
                )
            }
        }
    }
}
