package app.waveflow.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.test.core.app.ApplicationProvider
import app.waveflow.R
import app.waveflow.horsligne.MagasinHorsLigne
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * La base de la copie du catalogue, dans son vrai fichier : ce qu'elle garde,
 * et ce qu'elle devient quand elle ne s'ouvre pas (C1 à C5 de
 * `docs/bibliotheque-unifiee.md`).
 */
@RunWith(RobolectricTestRunner::class)
class CatalogueDatabaseTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fichier: File get() = context.getDatabasePath(CatalogueDatabase.NAME)
    private var ouverte: CatalogueDatabase? = null

    private fun base(): CatalogueDatabase = CatalogueDatabase.build(context).also { ouverte = it }

    @Before
    fun effacer() {
        val _ = context.deleteDatabase(CatalogueDatabase.NAME)
        val _ = context.deleteDatabase(PRINCIPALE)
    }

    @After
    fun fermer() {
        ouverte?.close()
        effacer()
    }

    @Test
    fun `un fichier illisible se recree vide, et la base principale garde tout`() = runTest {
        val principale = WaveFlowDatabase.build(context)
        principale.playHistoryDao().record("local:1", playedAtMs = 10L)
        fichier.parentFile!!.mkdirs()
        fichier.writeText("ceci n'est pas une base ".repeat(500))

        val dao = base().catalogueDao()

        assertEquals(emptyList<BibliothequeDuCatalogueEntity>(), dao.bibliotheques(COMPTE))
        dao.aligner(COMPTE, mapOf("b1" to "Jazz"))
        assertEquals("Jazz", dao.bibliotheques(COMPTE).single().nom)
        assertEquals(1, principale.playHistoryDao().observeRecent(10).first().size)
        principale.close()
    }

    @Test
    fun `une base d'une autre version se recree vide`() = runTest {
        remplirPuisFermer()
        modifier { it.version = 7 }

        assertEquals(emptyList<BibliothequeDuCatalogueEntity>(), base().catalogueDao().bibliotheques(COMPTE))
    }

    @Test
    fun `une base aux tables inconnues se recree vide`() = runTest {
        remplirPuisFermer()
        modifier { it.execSQL("UPDATE room_master_table SET identity_hash = 'une autre'") }

        assertEquals(emptyList<BibliothequeDuCatalogueEntity>(), base().catalogueDao().bibliotheques(COMPTE))
    }

    @Test
    fun `une base saine se rouvre avec ce qu'elle avait`() = runTest {
        remplirPuisFermer()

        assertEquals("Jazz", base().catalogueDao().bibliotheques(COMPTE).single().nom)
    }

    @Test
    fun `la sauvegarde et le transfert d'appareil laissent la copie et la musique gardee`() {
        val bases = listOf(
            CatalogueDatabase.NAME,
            HorsLigneDatabase.NAME,
            MagasinHorsLigne.INDEX,
            StandaloneDatabaseProvider.DATABASE_NAME,
        )
        val attendus = bases.flatMap { base -> listOf("", "-wal", "-shm", "-journal").map { base + it } }.toSet()

        assertEquals(mapOf("full-backup-content" to attendus), exclusions(R.xml.backup_rules))
        assertEquals(
            mapOf("cloud-backup" to attendus, "device-transfer" to attendus),
            exclusions(R.xml.data_extraction_rules),
        )
    }

    @Test
    fun `un releve en cours ne se lit pas, et sa publication remplace la copie`() = runTest {
        val dao = base().catalogueDao()
        dao.aligner(COMPTE, mapOf("b1" to "Jazz"))
        val premier = dao.commencer(dao.bibliotheques(COMPTE).single(), tete = 5)
        dao.ecrireLaPage(
            premier.avancee(ListeDuCatalogue.TITRES, Avancement(lus = 1)),
            lignes(premier, titres = listOf("t1"), album = "a1"),
        )

        assertEquals(emptyList<TitreDuCatalogueEntity>(), dao.copie(COMPTE).lignes.titres)
        dao.publier(dao.bibliotheques(COMPTE).single())
        assertEquals(listOf("t1"), dao.copie(COMPTE).lignes.titres.map { it.id })
        assertEquals(5L, dao.bibliotheques(COMPTE).single().curseur)

        val second = dao.commencer(dao.bibliotheques(COMPTE).single(), tete = 9)
        dao.ecrireLaPage(second, lignes(second, titres = listOf("t2"), album = "a2"))
        assertEquals(listOf("t1"), dao.copie(COMPTE).lignes.titres.map { it.id })
        dao.publier(dao.bibliotheques(COMPTE).single())

        val copie = dao.copie(COMPTE).lignes
        assertEquals(listOf("t2"), copie.titres.map { it.id })
        assertEquals(listOf("a2"), copie.albums.map { it.id })
        // L'ancienne copie n'est pas seulement cachée : elle ne prend plus de place.
        assertEquals(1, compter("titres_du_catalogue"))
    }

    @Test
    fun `une publication retire l'album sans titre et l'artiste que rien ne cite, pas le compositeur`() = runTest {
        val dao = base().catalogueDao()
        dao.aligner(COMPTE, mapOf("b1" to "Jazz"))
        val releve = dao.commencer(dao.bibliotheques(COMPTE).single(), tete = 1)
        val titre = titre(releve, "t1", album = "a1").copy(artistes = "p1 p2", autresCredits = "compositeur")
        dao.ecrireLaPage(
            releve,
            LignesDuCatalogue(
                titres = listOf(titre),
                albums = listOf(album(releve, "a1").copy(artisteId = "p3", artistes = "p3"), album(releve, "vide")),
                artistes = listOf("p1", "p2", "p3", "compositeur", "oublie").map { artiste(releve, it) },
            ),
        )

        dao.publier(releve)

        val copie = dao.copie(COMPTE).lignes
        assertEquals(listOf("a1"), copie.albums.map { it.id })
        assertEquals(setOf("p1", "p2", "p3", "compositeur"), copie.artistes.map { it.id }.toSet())
    }

    @Test
    fun `un titre ne cite jamais un album ou un artiste absent de la copie`() = runTest {
        val dao = base().catalogueDao()
        dao.aligner(COMPTE, mapOf("b1" to "Jazz"))
        val releve = dao.commencer(dao.bibliotheques(COMPTE).single(), tete = 1)
        dao.ecrireLaPage(
            releve,
            LignesDuCatalogue(titres = listOf(titre(releve, "t1", album = "absent").copy(artisteId = "absent"))),
        )

        dao.publier(releve)

        val titre = dao.copie(COMPTE).lignes.titres.single()
        assertNull(titre.albumId)
        assertNull(titre.artisteId)
        assertEquals("Album absent", titre.album)
    }

    @Test
    fun `une bibliotheque quittee part avec ses lignes, et les autres restent`() = runTest {
        val dao = base().catalogueDao()
        dao.aligner(COMPTE, mapOf("b1" to "Jazz", "b2" to "Rock"))
        publier(dao, "b1", "t1")
        publier(dao, "b2", "t2")

        dao.aligner(COMPTE, mapOf("b2" to "Rock et pop"))

        assertEquals(listOf("Rock et pop"), dao.bibliotheques(COMPTE).map { it.nom })
        assertEquals(listOf("t2"), dao.copie(COMPTE).lignes.titres.map { it.id })
        assertEquals(1, compter("titres_du_catalogue"))
    }

    @Test
    fun `l'effacement d'un compte laisse la copie de l'autre`() = runTest {
        val dao = base().catalogueDao()
        listOf(COMPTE, AUTRE).forEach { compte ->
            dao.aligner(compte, mapOf("b1" to "Jazz"))
            publier(dao, "b1", "t1", compte)
        }

        dao.effacerLeCompte(COMPTE)

        assertEquals(CopieDuCompte(emptyList(), LignesDuCatalogue()), dao.copie(COMPTE))
        assertEquals(1, dao.copie(AUTRE).lignes.titres.size)
        listOf("titres", "albums", "artistes", "bibliotheques").forEach {
            assertEquals(it, 1, compter("${it}_du_catalogue"))
        }
    }

    @Test
    fun `plus d'identifiants que SQLite n'en accepte se retirent quand meme`() = runTest {
        val dao = base().catalogueDao()
        dao.aligner(COMPTE, mapOf("b1" to "Jazz"))
        val ids = (1..2_500).map { "t$it" }
        val releve = dao.commencer(dao.bibliotheques(COMPTE).single(), tete = 1)
        dao.ecrireLaPage(releve, lignes(releve, ids, "a1"))
        dao.publier(releve)

        dao.appliquer(
            dao.bibliotheques(COMPTE).single().copy(curseur = 2),
            LignesDuCatalogue(),
            RetraitsDuCatalogue(titres = ids.drop(1)),
            derniere = true,
        )

        assertEquals(listOf("t1"), dao.copie(COMPTE).lignes.titres.map { it.id })
        assertTrue(dao.albumsPresents(COMPTE, releve.brouillon!!, ids + "a1") == setOf("a1"))
    }

    private suspend fun publier(dao: CatalogueDao, bibliotheque: String, titre: String, compte: String = COMPTE) {
        val releve = dao.commencer(dao.bibliotheques(compte).single { it.id == bibliotheque }, tete = 1)
        dao.ecrireLaPage(releve, lignes(releve, listOf(titre), "album de $titre"))
        dao.publier(releve)
    }

    private fun lignes(releve: BibliothequeDuCatalogueEntity, titres: List<String>, album: String) = LignesDuCatalogue(
        titres = titres.map { titre(releve, it, album) },
        albums = listOf(album(releve, album)),
        artistes = listOf(artiste(releve, "p1")),
    )

    private fun titre(releve: BibliothequeDuCatalogueEntity, id: String, album: String) = TitreDuCatalogueEntity(
        compte = releve.compte, releve = releve.brouillon!!, id = id, titre = "Titre $id",
        album = "Album $album", albumId = album, artiste = "Artiste", artisteId = "p1",
        artistes = "p1", autresCredits = "", numero = 1, dureeMs = 1_000, ajouteLeMs = 1, fullHash = "h$id",
        pochette = null, gainDePiste = null, picDePiste = null, gainDAlbum = null, picDAlbum = null,
    )

    private fun album(releve: BibliothequeDuCatalogueEntity, id: String) = AlbumDuCatalogueEntity(
        compte = releve.compte, releve = releve.brouillon!!, id = id, titre = "Album $id",
        artiste = null, artisteId = null, artistes = "", annee = null, ajouteLeMs = null, pochette = null,
    )

    private fun artiste(releve: BibliothequeDuCatalogueEntity, id: String) =
        ArtisteDuCatalogueEntity(releve.compte, releve.brouillon!!, id, "Artiste $id", pochette = null)

    private suspend fun remplirPuisFermer() {
        base().run {
            catalogueDao().aligner(COMPTE, mapOf("b1" to "Jazz"))
            close()
        }
    }

    private fun modifier(geste: (SQLiteDatabase) -> Unit) {
        SQLiteDatabase.openDatabase(fichier.path, null, SQLiteDatabase.OPEN_READWRITE).use(geste)
    }

    private fun compter(table: String): Int =
        ouverte!!.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
            it.moveToFirst()
            it.getInt(0)
        }

    /** Les bases exclues, par balise qui les porte. */
    private fun exclusions(ressource: Int): Map<String, Set<String>> {
        val exclues = mutableMapOf<String, MutableSet<String>>()
        val balises = mutableMapOf<Int, String>()
        context.resources.getXml(ressource).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                balises[xml.depth] = xml.name
                if (xml.name == "exclude" && xml.getAttributeValue(null, "domain") == "database") {
                    exclues.getOrPut(balises.getValue(xml.depth - 1)) { mutableSetOf() } +=
                        xml.getAttributeValue(null, "path")
                }
            }
        }
        return exclues
    }

    private companion object {
        const val COMPTE = "https://musique.test#admin"
        const val AUTRE = "https://musique.test#lea"
        const val PRINCIPALE = "waveflow.db"
    }
}
