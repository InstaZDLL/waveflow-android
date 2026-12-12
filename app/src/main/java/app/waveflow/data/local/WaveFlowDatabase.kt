package app.waveflow.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        CurseurDeSynchroEntity::class,
        FavoriEntity::class,
        NoteEntity::class,
        EcouteDuServeurEntity::class,
        SignetEntity::class,
        FicheEntity::class,
        EcritureEnAttenteEntity::class,
        PlaylistDuServeurEntity::class,
        PisteDePlaylistEntity::class,
        RevisionDeLaFileEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class WaveFlowDatabase : RoomDatabase() {

    abstract fun playlistDao(): PlaylistDao

    abstract fun playHistoryDao(): PlayHistoryDao

    abstract fun ecoutesEnAttenteDao(): EcoutesEnAttenteDao

    abstract fun donneesPersoDao(): DonneesPersoDao

    abstract fun ecrituresEnAttenteDao(): EcrituresEnAttenteDao

    abstract fun playlistsDuServeurDao(): PlaylistsDuServeurDao

    /** L'oubli de la file restaurée que [build] branche ; aucun pour une base en mémoire. */
    private var oubli: OubliDeLaFileRestauree? = null

    /**
     * Vrai si la file d'écritures peut prendre une écriture : la marque
     * d'installation est posée (D21 bis de `docs/donnees-personnelles.md`).
     * Ouvre la base au besoin, pour que la purge de l'ouverture soit passée.
     * Faux pour une base sans l'oubli.
     */
    suspend fun fileDEcrituresOuverte(): Boolean = withContext(Dispatchers.IO) {
        openHelper.writableDatabase
        oubli?.fileOuverte() == true
    }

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

        /**
         * Ajoute les données personnelles synchronisées avec le serveur
         * (`docs/donnees-personnelles.md`, D30) : la première des deux
         * migrations de la vague 7. Des tables à côté des autres, qui ne
         * touchent à rien de ce qui existait. Les playlists du serveur ont la
         * leur ([MIGRATION_4_5]).
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `synchro_curseurs` (" +
                        "`compte` TEXT NOT NULL, `curseur` INTEGER NOT NULL, PRIMARY KEY(`compte`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favoris_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `sorte` TEXT NOT NULL, `entite_id` TEXT NOT NULL, " +
                        "`pose_le` INTEGER NOT NULL, PRIMARY KEY(`compte`, `sorte`, `entite_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notes_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `sorte` TEXT NOT NULL, `entite_id` TEXT NOT NULL, " +
                        "`note` INTEGER NOT NULL, PRIMARY KEY(`compte`, `sorte`, `entite_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `historique_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `track_id` TEXT NOT NULL, `joue_le` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`compte`, `track_id`, `joue_le`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `signets_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `track_id` TEXT NOT NULL, `position_ms` INTEGER NOT NULL, " +
                        "`commentaire` TEXT, `maj_le` INTEGER NOT NULL, PRIMARY KEY(`compte`, `track_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `fiches_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `sorte` TEXT NOT NULL, `entite_id` TEXT NOT NULL, " +
                        "`titre` TEXT NOT NULL, `artiste` TEXT, `artiste_id` TEXT, `album` TEXT, " +
                        "`album_id` TEXT, `numero` INTEGER, `annee` INTEGER, `duree_ms` INTEGER NOT NULL, " +
                        "`pochette` TEXT, `gain_piste` REAL, `crete_piste` REAL, `gain_album` REAL, " +
                        "`crete_album` REAL, `absente` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`compte`, `sorte`, `entite_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ecritures_en_attente` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `compte` TEXT NOT NULL, " +
                        "`operation_id` TEXT NOT NULL, `methode` TEXT NOT NULL, `chemin` TEXT NOT NULL, " +
                        "`corps` TEXT, `cible` TEXT NOT NULL, `essayee` INTEGER NOT NULL, " +
                        "`essais` INTEGER NOT NULL, `remise` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_ecritures_en_attente_operation_id` " +
                        "ON `ecritures_en_attente` (`operation_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ecritures_en_attente_compte_cible` " +
                        "ON `ecritures_en_attente` (`compte`, `cible`)",
                )
            }
        }

        /**
         * Ajoute les playlists du serveur (`docs/playlists-du-serveur.md`,
         * PL28), à côté des autres tables, et **efface tous les curseurs de
         * la relève** (PL6) : la version 4 les faisait avancer en ignorant les
         * playlists, que le journal ne redonnerait donc jamais. Un compte sans
         * curseur reprend un instantané complet à sa prochaine relève (D2),
         * qui remplace toute sa projection ; la file d'écritures et les
         * écoutes en attente n'en sont pas touchées.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `id` TEXT NOT NULL, `nom` TEXT NOT NULL, " +
                        "`commentaire` TEXT, `publique` INTEGER NOT NULL, `maj_le` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`compte`, `id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pistes_des_playlists_du_serveur` (" +
                        "`compte` TEXT NOT NULL, `playlist_id` TEXT NOT NULL, `rang` INTEGER NOT NULL, " +
                        "`track_id` TEXT NOT NULL, PRIMARY KEY(`compte`, `playlist_id`, `rang`))",
                )
                db.execSQL("DELETE FROM synchro_curseurs")
            }
        }

        /**
         * Ajoute la révision de la file de lecture que le téléphone tient,
         * par compte (`docs/playlists-du-serveur.md`, PL36 et PL37). Rien
         * d'autre ne change : une écriture de file porte sa révision dans son
         * corps. Sans ligne, un compte n'en tient aucune, et sa prochaine
         * file la relit (PL29).
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `revisions_de_la_file` (" +
                        "`compte` TEXT NOT NULL, `revision` INTEGER NOT NULL, PRIMARY KEY(`compte`))",
                )
            }
        }

        /**
         * La base de l'application. Ouverte, elle oublie la file d'écritures
         * d'une sauvegarde restaurée (D21 bis de `docs/donnees-personnelles.md`).
         */
        fun build(context: Context): WaveFlowDatabase {
            val oubli = OubliDeLaFileRestauree { context.applicationContext.noBackupFilesDir }
            return Room.databaseBuilder(context.applicationContext, WaveFlowDatabase::class.java, NAME)
                .avecLesMigrations()
                .addCallback(oubli)
                .build()
                .also { it.oubli = oubli }
        }
    }
}

/**
 * Toutes les migrations, de la plus ancienne à la plus récente. L'application
 * et le test de migration ouvrent la base par elles, et une migration ajoutée
 * ici vaut pour les deux.
 */
internal fun RoomDatabase.Builder<WaveFlowDatabase>.avecLesMigrations(): RoomDatabase.Builder<WaveFlowDatabase> =
    addMigrations(
        WaveFlowDatabase.MIGRATION_1_2,
        WaveFlowDatabase.MIGRATION_2_3,
        WaveFlowDatabase.MIGRATION_3_4,
        WaveFlowDatabase.MIGRATION_4_5,
        WaveFlowDatabase.MIGRATION_5_6,
    )
