package app.waveflow.data.local

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/**
 * La copie du catalogue du serveur, dans un fichier à elle (C1 de
 * `docs/bibliotheque-unifiee.md`).
 *
 * Rien ici ne vient de l'utilisateur : tout se redemande au serveur. La base
 * n'a donc pas de migration, elle se recrée vide, et elle est exclue de la
 * sauvegarde (`backup_rules.xml`, `data_extraction_rules.xml`). Ce qui ne se
 * redemande à personne reste dans [WaveFlowDatabase].
 */
@Database(
    entities = [
        BibliothequeDuCatalogueEntity::class,
        TitreDuCatalogueEntity::class,
        AlbumDuCatalogueEntity::class,
        ArtisteDuCatalogueEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class CatalogueDatabase : RoomDatabase() {

    abstract fun catalogueDao(): CatalogueDao

    companion object {
        /** Le nom du fichier, que les règles de sauvegarde nomment aussi. */
        const val NAME = "catalogue.db"

        /** La base de l'application ; illisible ou d'une autre version, elle se recrée vide. */
        fun build(context: Context): CatalogueDatabase =
            Room.databaseBuilder(context.applicationContext, CatalogueDatabase::class.java, NAME)
                .openHelperFactory(OuvertureQuiRecree)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}

/**
 * Ouvre la base, et la supprime pour la recréer quand elle ne s'ouvre pas.
 *
 * Android ne recrée que ce que SQLite dit illisible. Un fichier lisible dont
 * les tables ne sont pas celles que Room attend lève, lui, une
 * `IllegalStateException` : elle est rendue en [SQLiteException], que la même
 * reprise traite.
 */
private object OuvertureQuiRecree : SupportSQLiteOpenHelper.Factory {

    private val fabrique = FrameworkSQLiteOpenHelperFactory()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        fabrique.create(
            SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(SchemaInconnuEnPanne(configuration.callback))
                .allowDataLossOnRecovery(true)
                .build(),
        )
}

private class SchemaInconnuEnPanne(
    private val rappel: SupportSQLiteOpenHelper.Callback,
) : SupportSQLiteOpenHelper.Callback(rappel.version) {

    override fun onConfigure(db: SupportSQLiteDatabase) = rappel.onConfigure(db)

    override fun onCreate(db: SupportSQLiteDatabase) = rappel.onCreate(db)

    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
        rappel.onUpgrade(db, oldVersion, newVersion)

    override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
        rappel.onDowngrade(db, oldVersion, newVersion)

    override fun onOpen(db: SupportSQLiteDatabase) = try {
        rappel.onOpen(db)
    } catch (inconnu: IllegalStateException) {
        throw SQLiteException("Schéma inconnu : la copie se recrée", inconnu)
    }

    override fun onCorruption(db: SupportSQLiteDatabase) = rappel.onCorruption(db)
}
