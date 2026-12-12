package app.waveflow.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Ce que devient une base déjà remplie quand l'application se met à jour.
 *
 * Une migration ratée ne se voit pas en développement — la base y est toujours
 * neuve — mais efface les playlists de qui utilisait la version précédente.
 * C'est le seul chemin du dépôt où une erreur détruit des données que personne
 * ne peut reconstruire.
 *
 * Le test ne passe pas par `MigrationTestHelper` : celui-ci cherche les schémas
 * dans les ressources d'un APK de test instrumenté, qui n'existe pas ici. Il
 * fait la même chose autrement — bâtir une base à l'ancienne version, puis
 * laisser Room migrer. **Room valide le schéma qu'il trouve à l'ouverture** :
 * une migration qui créerait une table même légèrement différente échouerait
 * ici, exactement comme elle échouerait chez l'utilisateur.
 */
@RunWith(RobolectricTestRunner::class)
class WaveFlowDatabaseMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fichier: File get() = context.getDatabasePath(BASE)

    @Before
    fun setUp() {
        listOf("", "-shm", "-wal").forEach { File(fichier.path + it).delete() }
    }

    @After
    fun tearDown() = setUp()

    @Test
    fun `la migration vers l'historique garde les playlists`() = runTest {
        creerBaseVersion(1)

        val base = migree()

        try {
            // La playlist d'avant la mise à jour est toujours là...
            assertEquals(NOM, base.playlistDao().observePlaylists().first().single().name)
            // ...et la table neuve répond, donc la migration est bien passée.
            base.playHistoryDao().record("local:1", playedAtMs = 10L)
            assertEquals(1, base.playHistoryDao().observeRecent(10).first().size)
        } finally {
            base.close()
        }
    }

    @Test
    fun `la migration vers la file des ecoutes garde l'historique et les playlists`() = runTest {
        creerBaseVersion(2) { base ->
            base.execSQL(
                "INSERT INTO play_history (media_id, last_played_at, play_count) VALUES ('remote:a', 20, 3)",
            )
        }

        val base = migree()

        try {
            assertEquals(NOM, base.playlistDao().observePlaylists().first().single().name)
            assertEquals(3, base.playHistoryDao().observeRecent(10).first().single().playCount)
            // La file neuve répond, son index d'unicité compris.
            val dao = base.ecoutesEnAttenteDao()
            val ecoute = EcouteEnAttenteEntity(operationId = "op", compte = "c", trackId = "t", playedAtMs = 1L)
            dao.ajouter(ecoute, plafond = 10)
            dao.ajouter(ecoute, plafond = 10)
            assertEquals(1, dao.toutes().size)
        } finally {
            base.close()
        }
    }

    @Test
    fun `la migration vers les donnees personnelles garde la file des ecoutes et les playlists`() = runTest {
        creerBaseVersion(3) { base ->
            base.execSQL(
                "INSERT INTO ecoutes_en_attente (operation_id, compte, track_id, played_at, essais) " +
                    "VALUES ('op', 'c', 't', 5, 0)",
            )
        }

        val base = migree()

        try {
            assertEquals(NOM, base.playlistDao().observePlaylists().first().single().name)
            assertEquals("t", base.ecoutesEnAttenteDao().toutes().single().trackId)
            // Les tables neuves répondent, l'index d'unicité de la file d'écritures compris.
            val perso = base.donneesPersoDao()
            perso.insererFavoris(listOf(FavoriEntity("c", "track", "a", poseLeMs = 1L)))
            assertEquals("a", perso.observerFavoris("c").first().single().entiteId)
            val ecritures = base.ecrituresEnAttenteDao()
            val ecriture = EcritureEnAttenteEntity(
                compte = "c",
                operationId = "op",
                methode = "PUT",
                chemin = "api/v2/favorites/track/a",
                corps = null,
                cible = "favorite:track:a",
                essayee = true,
            )
            ecritures.ajouter(ecriture, plafond = 10)
            ecritures.ajouter(ecriture, plafond = 10)
            assertEquals(1, ecritures.toutes().size)
        } finally {
            base.close()
        }
    }

    @Test
    fun `la migration vers les playlists du serveur force un instantane et garde le reste`() = runTest {
        creerBaseVersion(4) { base ->
            base.execSQL("INSERT INTO synchro_curseurs (compte, curseur) VALUES ('c', 42)")
            base.execSQL(
                "INSERT INTO favoris_du_serveur (compte, sorte, entite_id, pose_le) VALUES ('c', 'track', 'a', 1)",
            )
            base.execSQL(
                "INSERT INTO ecritures_en_attente (compte, operation_id, methode, chemin, corps, cible, " +
                    "essayee, essais, remise) VALUES ('c', 'op', 'PUT', 'api/v2/favorites/track/b', NULL, " +
                    "'favorite:track:b', 0, 0, 0)",
            )
        }

        val base = migree()

        try {
            val perso = base.donneesPersoDao()
            // Le curseur est oublié : la relève suivante repart d'un instantané,
            // qui ramène les playlists que le journal avait sautées (PL6).
            assertNull(perso.curseur("c"))
            // La projection et les écritures en attente restent.
            assertEquals("a", perso.observerFavoris("c").first().single().entiteId)
            assertEquals("op", base.ecrituresEnAttenteDao().toutes().single().operationId)
            assertEquals(NOM, base.playlistDao().observePlaylists().first().single().name)
            // Les tables neuves répondent.
            perso.insererPlaylist(
                PlaylistRecue(
                    PlaylistDuServeurEntity("c", "p", "Route", null, publique = false, majLeMs = 1L),
                    listOf(PisteDePlaylistEntity("c", "p", 0, "t")),
                    emptyList(),
                ),
            )
            val lue = base.playlistsDuServeurDao().lire("c") { emptyList() }
            assertEquals("Route", lue.playlists.single().nom)
            assertEquals("t", lue.pistes.single().trackId)
        } finally {
            base.close()
        }
    }

    @Test
    fun `la migration vers la revision de la file garde la file d'ecritures et les playlists du serveur`() = runTest {
        creerBaseVersion(5) { base ->
            base.execSQL(
                "INSERT INTO ecritures_en_attente (compte, operation_id, methode, chemin, corps, cible, " +
                    "essayee, essais, remise) VALUES ('c', 'op', 'PUT', 'api/v2/queue', '{\"track_ids\":[]}', " +
                    "'queue', 1, 0, 0)",
            )
            base.execSQL(
                "INSERT INTO playlists_du_serveur (compte, id, nom, commentaire, publique, maj_le) " +
                    "VALUES ('c', 'p', 'Route', NULL, 0, 1)",
            )
        }

        val base = migree()

        try {
            // L'écriture de file garde son corps, sans révision : elle repart telle quelle (PL31).
            val ecritures = base.ecrituresEnAttenteDao()
            assertEquals("{\"track_ids\":[]}", ecritures.toutes().single().corps)
            assertEquals("Route", base.playlistsDuServeurDao().lire("c") { emptyList() }.playlists.single().nom)
            assertEquals(NOM, base.playlistDao().observePlaylists().first().single().name)
            // La table neuve répond, vide : aucun compte ne tient de révision (PL37).
            assertNull(ecritures.revisionDeLaFile("c"))
            ecritures.retenirLaRevision(RevisionDeLaFileEntity("c", 3L))
            assertEquals(3L, ecritures.revisionDeLaFile("c"))
        } finally {
            base.close()
        }
    }

    /** La base du fichier, ouverte comme l'application l'ouvre : toutes les migrations. */
    private fun migree(): WaveFlowDatabase = Room.databaseBuilder(context, WaveFlowDatabase::class.java, BASE)
        .avecLesMigrations()
        .build()

    /**
     * Bâtit une base à la [version] donnée, d'après le schéma que Room a
     * exporté, avec une playlist ; [remplir] y ajoute ce que le test veut voir
     * survivre.
     *
     * Recopier ce schéma à la main dans le test le ferait diverger le jour où
     * une version serait relue de travers ; le lire là où le compilateur
     * l'écrit garantit qu'on part bien de ce que l'utilisateur a sur son
     * appareil.
     */
    private fun creerBaseVersion(version: Int, remplir: (android.database.sqlite.SQLiteDatabase) -> Unit = {}) {
        val schema = JSONObject(File(dossierDesSchemas(), "$version.json").readText())
            .getJSONObject("database")
        val entites = schema.getJSONArray("entities")

        fichier.parentFile?.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(fichier, null).use { base ->
            for (i in 0 until entites.length()) {
                val entite = entites.getJSONObject(i)
                val table = entite.getString("tableName")
                base.execSQL(entite.getString("createSql").pour(table))

                // Les index sont décrits à part du `createSql`. Les oublier
                // produit une base que Room refuse après migration : il compare
                // ce qu'il trouve à ce qu'il attend, index compris.
                val index = entite.optJSONArray("indices") ?: continue
                for (j in 0 until index.length()) {
                    base.execSQL(index.getJSONObject(j).getString("createSql").pour(table))
                }
            }
            // La table dont Room se sert pour reconnaître la version d'une base.
            // Sans elle, il croirait ouvrir une base neuve et ne migrerait rien.
            base.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            base.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?)",
                arrayOf(schema.getString("identityHash")),
            )
            base.execSQL(
                "INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, ?, 10, 10)",
                arrayOf(NOM),
            )
            remplir(base)
            base.version = version
        }
    }

    private fun String.pour(table: String): String = replace("\${TABLE_NAME}", table)

    private fun dossierDesSchemas(): File {
        val chemin = checkNotNull(System.getProperty("waveflow.schemas")) {
            "Le chemin des schémas Room manque : voir testOptions dans build.gradle.kts"
        }
        return File(chemin, WaveFlowDatabase::class.java.canonicalName!!)
    }

    private companion object {
        const val BASE = "migration-test.db"
        const val NOM = "Sur la route"
    }
}
