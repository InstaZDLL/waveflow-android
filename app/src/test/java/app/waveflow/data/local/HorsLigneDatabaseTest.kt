package app.waveflow.data.local

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
        batir(version = 5)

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
    fun `la migration vers le journal des playlists garde les pistes`() = runTest {
        batir(version = 3)

        val dao = base().horsLigneDao()

        assertEquals("t1", dao.toutes().single().pisteId)
        dao.garder(playlist("p1"), listOf("t1"), "raw")
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1")))
        assertEquals("t1", dao.liste(dao.playlistsGardees(COMPTE).single().id)?.pistes)
        assertEquals(emptyList<RetraitADireEntity>(), dao.observerLesRetraits(COMPTE).first())
    }

    // Ce que disent les relèves (HO4, HO32)

    @Test
    fun `ce qu'un geste prend d'une playlist compte comme vu, si le serveur l'y a montre`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1", "t2", "t1"), "raw", montrees = setOf("t1", "t9"))
        dao.garder(geste("a1"), listOf("t1"), "raw", montrees = setOf("t1"))
        val suivie = dao.playlistsGardees(COMPTE).single().id

        assertEquals(listOf(ListeDuJournalEntity(suivie, pistes = null, vues = "t1")), dao.listesDe(COMPTE))
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t3")))
        assertEquals(ListeDuJournalEntity(suivie, "t3", "t1 t3", recue = 1), dao.liste(suivie))
    }

    @Test
    fun `le bout du journal ne vaut que pour la liste d'avant lui, et pas pour une playlist en avance`() = runTest {
        val dao = base().horsLigneDao()
        listOf("p1", "p2").forEach { dao.garder(playlist(it), listOf("t1"), "raw") }
        suspend fun auBout() = dao.playlistsGardees(COMPTE).filter { dao.liste(it.id)!!.auBout }.map { it.cibleId }

        dao.noterLeBout(COMPTE, sauf = setOf("p2"))
        assertEquals(listOf("p1"), auBout())
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1")))
        assertEquals(emptyList<String>(), auBout())
    }

    @Test
    fun `une piste d'une playlist gardee n'est vue que par son journal`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1", "t2"), "raw")
        dao.garder(playlist("p1", compte = "autre"), listOf("t1"), "raw")
        dao.garder(geste("p2"), listOf("t3"), "raw")
        val suivie = dao.playlistsGardees(COMPTE).single().id

        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t2", "t4"), "p2" to listOf("t9"), "p9" to listOf("t1")))
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t4", "t4")))

        assertEquals(ListeDuJournalEntity(suivie, "t4 t4", "t2 t4"), dao.liste(suivie)?.copy(recue = 0))
        assertEquals(null, dao.liste(dao.playlistsGardees("autre").single().id)?.pistes)
    }

    @Test
    fun `les listes d'une meme page se rangent toutes, une illisible rompant ce qui la precede`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1"), "raw")
        val suivie = dao.playlistsGardees(COMPTE).single().id

        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1", "t2"), "p1" to listOf("t1")))
        assertEquals(ListeDuJournalEntity(suivie, "t1", "t1 t2"), dao.liste(suivie)?.copy(recue = 0))

        dao.noterLesListes(COMPTE, listOf("p1" to null, "p1" to listOf("t3")))
        assertEquals(ListeDuJournalEntity(suivie, "t3", "t3"), dao.liste(suivie)?.copy(recue = 0))
    }

    /** Le suivi compare la liste lue à celle d'à présent : pareille ne veut pas dire la même. */
    @Test
    fun `une liste revenue pareille n'est pas celle d'avant`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1"), "raw")
        val suivie = dao.playlistsGardees(COMPTE).single().id
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1"), "p1" to emptyList()))
        val avant = dao.liste(suivie)!!

        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1"), "p1" to emptyList()))
        val apres = dao.liste(suivie)!!
        assertEquals(avant, apres.copy(recue = avant.recue))
        assertNotEquals(avant, apres)

        dao.rompreLeJournal(COMPTE)
        assertNotEquals(apres.recue, dao.liste(suivie)!!.recue)
    }

    @Test
    fun `une nouvelle copie attend derriere ce qui n'en a aucune`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1", "t2"), "raw")
        val ancienne = dao.pistesDe(COMPTE, "t1").single()
        dao.modifier(ancienne.copy(etat = EtatDePiste.GARDEE.name, cle = "ancienne", empreinte = "h1"))
        dao.insererPistes(listOf(PisteGardeeEntity(compte = COMPTE, pisteId = "t1", rendu = "raw", cle = "neuve")))

        assertEquals(listOf("t2", "t1"), dao.enAttente(COMPTE, nombre = 10, rang = 0).map { it.pisteId })
    }

    @Test
    fun `un trou du journal oublie ce qu'on y avait vu, et la suite en repart`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("p1"), listOf("t1"), "raw")
        val suivie = dao.playlistsGardees(COMPTE).single().id
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t1", "t2")))

        dao.rompreLeJournal(COMPTE)
        assertEquals(ListeDuJournalEntity(suivie, pistes = null, vues = ""), dao.liste(suivie)?.copy(recue = 0))
        dao.noterLesListes(COMPTE, listOf("p1" to listOf("t2")))
        // Rien ne dit que t1 a été retirée : elle a pu partir pendant le trou.
        assertEquals(ListeDuJournalEntity(suivie, "t2", "t2"), dao.liste(suivie)?.copy(recue = 0))

        dao.noterLesListes(COMPTE, listOf("p1" to null))
        assertEquals(ListeDuJournalEntity(suivie, pistes = null, vues = ""), dao.liste(suivie)?.copy(recue = 0))
    }

    @Test
    fun `une playlist disparue se dit, et sa mention part si elle revient`() = runTest {
        val dao = base().horsLigneDao()
        listOf("p1", "p2").forEach { dao.garder(playlist(it), listOf("t1"), "raw") }
        listOf("p1", "p3").forEach { dao.garder(playlist(it, compte = "autre"), listOf("t1"), "raw") }
        suspend fun introuvables(compte: String = COMPTE) =
            dao.gestesDe(compte).filter { it.introuvable }.map { it.cibleId }

        dao.noterLesPlaylists(COMPTE, presentes = emptySet(), disparues = setOf("p1", "p9"))
        assertEquals(listOf("p1"), introuvables())
        assertEquals(emptyList<String>(), introuvables("autre"))
        dao.noterLesPlaylists(COMPTE, presentes = setOf("p1"), disparues = emptySet())
        assertEquals(emptyList<String>(), introuvables())

        dao.noterLInstantane(COMPTE, setOf("p1"))
        assertEquals(listOf("p2"), introuvables())
        assertEquals(emptyList<String>(), introuvables("autre"))
        assertEquals("Rien ne part avec elle", listOf("t1"), dao.pistesDe(COMPTE).map { it.pisteId })
    }

    @Test
    fun `la migration vers le suivi garde les gestes, et ne croit vu que ce que dit la derniere liste`() = runTest {
        batir(version = 4) {
            execSQL(
                "INSERT INTO gestes (id, compte, sorte, cible_id, fait_le) VALUES (7, '$COMPTE', 'PLAYLIST', 'p1', 1)",
            )
            execSQL(
                "INSERT INTO gestes (id, compte, sorte, cible_id, fait_le) VALUES (8, '$COMPTE', 'PLAYLIST', 'p2', 1)",
            )
            execSQL("INSERT INTO contenus_des_gestes (geste_id, position, piste_id) VALUES (7, 0, 't1')")
            execSQL("INSERT INTO listes_du_journal (geste_id, pistes, vues) VALUES (7, 't2', 't1 t2')")
            execSQL("INSERT INTO disparitions (compte, piste_id) VALUES ('$COMPTE', 't1')")
        }

        val photo = base().horsLigneDao().photo(COMPTE)!!

        assertEquals(listOf("p1" to false, "p2" to false), photo.gestes.map { it.cibleId to it.introuvable })
        assertEquals(mapOf(7L to listOf("t1")), photo.contenus)
        val attendues = listOf(ListeDuJournalEntity(7, "t2", "t2"), ListeDuJournalEntity(8, pistes = null, vues = ""))
        assertEquals(attendues, photo.listes.values.sortedBy { it.gesteId })
        assertEquals(listOf("t1" to false), photo.pistes.map { it.pisteId to it.introuvable })
        assertEquals(emptyMap<String, SuiviEntity>(), photo.suivis)
    }

    @Test
    fun `une bibliotheque retiree emporte ses pistes, et laisse le reste des gestes`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(playlist("melee"), listOf("t1", "t2", "t3"), "raw")
        dao.garder(geste("jazz"), listOf("t1", "t2"), "raw")
        dao.garder(geste("jazz", compte = "autre"), listOf("t1"), "raw")
        listOf("t1" to "b2", "t2" to "b2").forEach { (piste, bibliotheque) -> dao.ficher(piste, bibliotheque) }

        // La fiche de t3 n'est pas encore lue : rien ne dit d'où elle vient.
        val perdues = dao.garderLesBibliotheques(COMPTE, setOf("b1"), mapOf("b2" to "Jazz"))

        assertEquals(setOf("t1", "t2"), perdues.map { it.pisteId }.toSet())
        assertEquals(listOf("t3"), dao.pistesDe(COMPTE).map { it.pisteId })
        assertEquals(listOf("t1"), dao.pistesDe("autre").map { it.pisteId })
        assertEquals(listOf("melee"), dao.observerGestes(COMPTE).first().map { it.cibleId })
        val annonce = dao.observerLesRetraits(COMPTE).first().single()
        assertEquals("Jazz" to 2, annonce.bibliotheque to annonce.titres)
        assertEquals(emptyList<RetraitADireEntity>(), dao.observerLesRetraits("autre").first())

        assertEquals(emptyList<PisteGardeeEntity>(), dao.garderLesBibliotheques(COMPTE, setOf("b1"), emptyMap()))
        dao.oublierLeRetrait(annonce.id)
        assertEquals(emptyList<RetraitADireEntity>(), dao.observerLesRetraits(COMPTE).first())
    }

    @Test
    fun `un acces perdu a des milliers de pistes tient dans les requetes de SQLite`() = runTest {
        val dao = base().horsLigneDao()
        val ids = List(2_500) { "t$it" }
        dao.garder(playlist("longue"), ids, "raw")
        dao.pistesDe(COMPTE).forEach { dao.modifier(it.copy(fiche = FICHE.copy(bibliotheque = "b2"))) }

        assertEquals(2_500, dao.garderLesBibliotheques(COMPTE, emptySet(), emptyMap()).size)

        assertEquals(emptyList<PisteGardeeEntity>(), dao.toutes())
        assertEquals(emptyList<GesteEntity>(), dao.observerGestes(COMPTE).first())
    }

    @Test
    fun `l'accord sur les donnees mobiles ne vaut que pour ce qui attend`() = runTest {
        val dao = base().horsLigneDao()
        dao.garder(geste("a1"), listOf("t1", "t2"), "raw")
        dao.garder(geste("a1", compte = "autre"), listOf("t9"), "raw")
        dao.modifier(dao.pistesDe(COMPTE, "t2").single().copy(etat = EtatDePiste.ECHEC.name))

        // « t3 » s'est ajoutée pendant que l'écran montrait les deux autres.
        dao.garder(geste("a2"), listOf("t3"), "raw")
        dao.accorderLesMobiles(COMPTE, listOf("t1", "t2"))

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

    private suspend fun HorsLigneDao.ficher(piste: String, bibliotheque: String) =
        modifier(pistesDe(COMPTE, piste).single().copy(fiche = FICHE.copy(bibliotheque = bibliotheque)))

    private fun playlist(cible: String, compte: String = COMPTE) =
        GesteEntity(compte = compte, sorte = SorteDeGeste.PLAYLIST.name, cibleId = cible, faitLeMs = 1)

    private fun geste(cible: String, compte: String = COMPTE) =
        GesteEntity(compte = compte, sorte = SorteDeGeste.ALBUM.name, cibleId = cible, faitLeMs = 1)

    /** Une base remplie, bâtie comme l'aurait laissée la [version] installée. */
    private fun batir(version: Int, remplir: SQLiteDatabase.() -> Unit = {}) {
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
            base.remplir()
            base.version = version
        }
    }

    private fun <T> surLeFichier(geste: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openDatabase(fichier.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.geste() }

    private companion object {
        const val COMPTE = "https://musique.test#alice"
        val FICHE = FicheGardee(titre = "Titre", dureeMs = 180_000, bibliotheque = "b1")
    }
}
