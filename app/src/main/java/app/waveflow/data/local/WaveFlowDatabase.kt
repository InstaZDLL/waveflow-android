package app.waveflow.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Base locale de l'application.
 *
 * Ne contient que ce que le MediaStore ne sait pas stocker. Les morceaux, eux,
 * ne sont pas dupliqués ici : les playlists ne retiennent que leurs
 * identifiants.
 */
@Database(
    entities = [
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        PlayHistoryEntity::class,
        EcouteEnAttenteEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class WaveFlowDatabase : RoomDatabase() {

    abstract fun playlistDao(): PlaylistDao

    abstract fun playHistoryDao(): PlayHistoryDao

    abstract fun ecoutesEnAttenteDao(): EcoutesEnAttenteDao

    companion object {
        private const val NAME = "waveflow.db"

        /**
         * Ajoute l'historique d'écoute.
         *
         * Une migration écrite plutôt qu'une reconstruction destructive : les
         * playlists de l'utilisateur vivent dans cette base, et il n'y a aucune
         * raison de les lui reprendre pour ajouter une table à côté.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_history` (" +
                        "`media_id` TEXT NOT NULL, " +
                        "`last_played_at` INTEGER NOT NULL, " +
                        "`play_count` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`media_id`))",
                )
            }
        }

        /**
         * Ajoute la file des écoutes à envoyer au serveur
         * (`docs/ecoutes-vers-le-serveur.md`, N5). Une table à côté des autres,
         * qui ne touche à rien de ce qui existait.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ecoutes_en_attente` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`operation_id` TEXT NOT NULL, " +
                        "`compte` TEXT NOT NULL, " +
                        "`track_id` TEXT NOT NULL, " +
                        "`played_at` INTEGER NOT NULL, " +
                        "`essais` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_ecoutes_en_attente_operation_id` " +
                        "ON `ecoutes_en_attente` (`operation_id`)",
                )
            }
        }

        fun build(context: Context): WaveFlowDatabase =
            Room.databaseBuilder(context.applicationContext, WaveFlowDatabase::class.java, NAME)
                .avecLesMigrations()
                .build()
    }
}

/**
 * Toutes les migrations, de la plus ancienne à la plus récente. L'application
 * et le test de migration ouvrent la base par elles, et une migration ajoutée
 * ici vaut pour les deux.
 */
internal fun RoomDatabase.Builder<WaveFlowDatabase>.avecLesMigrations(): RoomDatabase.Builder<WaveFlowDatabase> =
    addMigrations(WaveFlowDatabase.MIGRATION_1_2, WaveFlowDatabase.MIGRATION_2_3)
