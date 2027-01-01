package app.waveflow.data.local

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** La base de la musique gardée : elle ne se vide jamais pour changer de version (HO7 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HorsLigneDatabaseTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fichier: File get() = context.getDatabasePath(HorsLigneDatabase.NAME)
    private var ouverte: HorsLigneDatabase? = null

    @After
    fun fermer() {
        ouverte?.close()
    }

    /**
     * Le schéma exporté est ce que lira la première migration : s'il ne disait
     * pas la base réelle, elle s'écrirait contre une base qui n'existe pas.
     */
    @Test
    fun `une base batie sur le schema exporte s'ouvre avec ses lignes`() = runTest {
        batir(version = 3)

        val piste = base().horsLigneDao().toutes().single()

        assertEquals("t1", piste.pisteId)
        assertEquals(null, piste.fiche)
    }

    @Test
    fun `la migration vers les pochettes et les paroles garde les pistes`() = runTest {
        // Room compare le schéma obtenu à celui qu'il attend, à l'ouverture.
        batir(version = 1)

        val dao = base().horsLigneDao()

        assertEquals("t1", dao.toutes().single().pisteId)
        val paroles = ComplementEntity(COMPTE, SorteDeComplement.PAROLES.name, "t1", EtatDeComplement.ABSENT.name)
        dao.rangerComplement(paroles)
        assertEquals(paroles, dao.complement(COMPTE, SorteDeComplement.PAROLES.name, "t1"))
    }

    @Test
    fun `la migration vers les causes d'attente garde les pistes, sans pause ni accord`() = runTest {
        batir(version = 2)

        val dao = base().horsLigneDao()

        assertEquals(listOf("t1" to false), dao.toutes().map { it.pisteId to it.accordMobile })
        assertEquals(emptyList<CommandeEntity>(), dao.commandes())
        dao.rangerCommandes(listOf(CommandeEntity("pause", 1)))
        assertEquals(listOf(CommandeEntity("pause", 1)), dao.commandes())
    }

    @Test
    fun `l'accord sur les donnees mobiles ne vaut que pour ce qui attend`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(geste("a1"), listOf("t1", "t2"), "raw")
        dao.garder(geste("a1", compte = "autre"), listOf("t9"), "raw")
        dao.modifier(dao.pistesDe(COMPTE, "t2").single().copy(etat = EtatDePiste.ECHEC.name))

        dao.accorderLesMobiles(COMPTE)
        dao.garder(geste("a2"), listOf("t3"), "raw")

        assertEquals(listOf("t1"), dao.toutes().filter { it.accordMobile }.map { it.pisteId })
    }

    @Test
    fun `une base d'une version inconnue ne s'ouvre pas, et garde ses lignes`() {
        batir(version = 1)
        surLeFichier { version = 9 }

        assertThrows(IllegalStateException::class.java) { runBlocking { base().horsLigneDao().toutes() } }
        ouverte?.close()

        val lignes = surLeFichier {
            rawQuery("SELECT COUNT(*) FROM pistes_gardees", null).use {
                it.moveToFirst()
                it.getInt(0)
            }
        }
        assertEquals(1, lignes)
    }

    @Test
    fun `la file suit l'ordre des gestes, puis celui de leur contenu, page par page`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(geste("a1"), listOf("t3", "t1", "t3"), "raw")
        dao.garder(geste("a2"), listOf("t2", "t1"), "raw")
        dao.garder(geste("a0", compte = "autre"), listOf("t9"), "raw")

        assertEquals(listOf("t3", "t1", "t2"), dao.enAttente(COMPTE, nombre = 10, rang = 0).map { it.pisteId })
        assertEquals(listOf("t2"), dao.enAttente(COMPTE, nombre = 2, rang = 2).map { it.pisteId })
    }

    @Test
    fun `retirer un geste n'oublie que ce que plus rien ne demande`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(geste("a1"), listOf("t1", "t2"), "raw")
        dao.garder(geste("a2"), listOf("t2"), "raw")
        dao.garder(geste("a1", compte = "autre"), listOf("t1"), "raw")

        val oubliees = dao.retirer(COMPTE, SorteDeGeste.ALBUM.name, "a1")

        assertEquals(listOf("t1"), oubliees.map { it.pisteId })
        assertEquals(listOf("t2"), dao.pistesDe(COMPTE).map { it.pisteId })
        assertEquals(listOf("t1"), dao.pistesDe("autre").map { it.pisteId })
    }

    private fun base() = HorsLigneDatabase.build(context).also { ouverte = it }

    private fun geste(cible: String, compte: String = COMPTE) =
        GesteEntity(compte = compte, sorte = SorteDeGeste.ALBUM.name, cibleId = cible, faitLeMs = 1)

    /** Une base remplie, bâtie comme l'aurait laissée la [version] installée. */
    private fun batir(version: Int) {
        val dossier = File(System.getProperty("waveflow.schemas")!!, HorsLigneDatabase::class.java.name)
        val schema = JSONObject(File(dossier, "$version.json").readText()).getJSONObject("database")
        val entites = schema.getJSONArray("entities")
        fichier.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(fichier, null).use { base ->
            for (i in 0 until entites.length()) {
                val entite = entites.getJSONObject(i)
                val table = entite.getString("tableName")
                base.execSQL(entite.getString("createSql").replace("\${TABLE_NAME}", table))
                val index = entite.optJSONArray("indices") ?: continue
                for (j in 0 until index.length()) {
                    base.execSQL(index.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val preparation = schema.getJSONArray("setupQueries")
            for (i in 0 until preparation.length()) base.execSQL(preparation.getString(i))
            base.execSQL(
                "INSERT INTO pistes_gardees (compte, piste_id, rendu, etat, essais) " +
                    "VALUES ('$COMPTE', 't1', 'raw', 'EN_ATTENTE', 0)",
            )
            base.version = version
        }
    }

    private fun <T> surLeFichier(geste: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openDatabase(fichier.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.geste() }

    private companion object {
        const val COMPTE = "https://musique.test#alice"
    }
}
