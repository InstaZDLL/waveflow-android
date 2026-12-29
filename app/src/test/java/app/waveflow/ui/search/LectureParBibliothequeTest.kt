package app.waveflow.ui.search

import app.waveflow.data.remote.PageDeRecherche
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteSearchResults
import app.waveflow.testing.albumCopie
import app.waveflow.testing.titreCopie
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La recherche du serveur, une requête par bibliothèque sans copie (`docs/bibliotheque-unifiee.md`, U21). */
@OptIn(ExperimentalCoroutinesApi::class)
class LectureParBibliothequeTest {

    private val demandes = mutableListOf<PageDeRecherche>()

    /** Ce que chaque bibliothèque trouve, dans l'ordre du serveur ; la clé `null` sans filtre. */
    private val titres = mutableMapOf<String?, List<String>>()
    private val albums = mutableMapOf<String?, List<RemoteAlbum>>()

    private suspend fun servir(page: PageDeRecherche): RemoteSearchResults {
        demandes += page
        return RemoteSearchResults(
            songs = titres[page.bibliotheque].orEmpty().drop(page.titres).take(page.limite)
                .map { titreCopie("${page.bibliotheque}-$it", it).titre },
            albums = albums[page.bibliotheque].orEmpty().drop(page.albums).take(page.limite),
        )
    }

    private fun lecture(vararg bibliotheques: String, limite: Int = 2) =
        LectureParBibliotheque("q", bibliotheques.toSet().ifEmpty { null }, limite, ::servir)

    private fun TrouveSurLeServeur.titres() = resultats.songs.map { it.title }

    @Test
    fun `sans filtre, une seule requete, sans bibliotheque`() = runTest {
        titres[null] = listOf("Aube")

        assertEquals(listOf("Aube"), lecture().lireLaSuite().titres())
        assertEquals(listOf(PageDeRecherche("q", 2)), demandes)
    }

    @Test
    fun `une requete par bibliotheque, fondues dans l'ordre du serveur`() = runTest {
        titres["b1"] = listOf("alpha", "Écho")
        titres["b2"] = listOf("Bravo", "zoulou")

        // « Écho » après « zoulou » : NOCASE ne replie que l'ASCII.
        assertEquals(listOf("alpha", "Bravo", "zoulou", "Écho"), lecture("b1", "b2", limite = 5).lireLaSuite().titres())
        assertEquals(setOf("b1", "b2"), demandes.map { it.bibliotheque }.toSet())
    }

    @Test
    fun `une suite inconnue retient ce qui pourrait passer apres elle`() = runTest {
        titres["b1"] = listOf("a", "b", "c")
        titres["b2"] = listOf("d", "e")
        val lecture = lecture("b1", "b2")

        val premiere = lecture.lireLaSuite()
        assertEquals("« c » n'est pas encore connu", listOf("a", "b"), premiere.titres())
        assertTrue(premiere.encoreDesTitres)

        val seconde = lecture.lireLaSuite()
        assertEquals("b2 n'a pas dit sa fin non plus, puis la dit", listOf("a", "b", "c", "d", "e"), seconde.titres())
        assertFalse(seconde.encoreDesTitres)
    }

    @Test
    fun `chaque bibliotheque et chaque sorte ont leur decalage, et une finie ne se redemande pas`() = runTest {
        titres["b1"] = listOf("a", "b", "c")
        titres["b2"] = listOf("d")
        albums["b1"] = listOf(albumCopie("a1", "A").album)
        val lecture = lecture("b1", "b2")

        val premiere = lecture.lireLaSuite()
        assertFalse(premiere.encoreDesAlbums)
        demandes.clear()
        val seconde = lecture.lireLaSuite()

        assertEquals(listOf(PageDeRecherche("q", 2, "b1", titres = 2, albums = 1, artistes = 0)), demandes)
        assertEquals("rien ne se répète", 1, seconde.resultats.albums.size)
    }

    @Test
    fun `une ligne qui glisse d'une page a l'autre ne se repete pas`() = runTest {
        titres["b1"] = listOf("a", "b", "c")
        val lecture = lecture("b1")
        lecture.lireLaSuite()
        // Un titre ajouté devant : « b » revient en tête de la seconde page.
        titres["b1"] = listOf("0", "a", "b", "c")

        val suite = lecture.lireLaSuite()

        assertEquals(listOf("a", "b", "c"), suite.titres())
        demandes.clear()
        lecture.lireLaSuite()
        assertEquals("le décalage compte les lignes reçues", 4, demandes.single().titres)
    }

    @Test
    fun `une bibliotheque qui echoue fait echouer la page, et rien n'avance`() = runTest {
        titres["b1"] = listOf("a", "b", "c")
        titres["b2"] = listOf("d", "e", "f")
        var panne = false
        val lecture = LectureParBibliotheque("q", setOf("b1", "b2"), 2) {
            if (panne && it.bibliotheque == "b2") error("panne")
            servir(it)
        }
        lecture.lireLaSuite()

        panne = true
        assertTrue(runCatching { lecture.lireLaSuite() }.isFailure)
        panne = false
        demandes.clear()

        assertEquals(listOf("a", "b", "c", "d", "e", "f"), lecture.lireLaSuite().titres())
        assertEquals(listOf(2, 2), demandes.map { it.titres })
    }

    @Test
    fun `les bibliotheques se demandent ensemble`() = runTest {
        val reprise = CompletableDeferred<Unit>()
        val lecture = LectureParBibliotheque("q", setOf("b1", "b2"), 2) {
            demandes += it
            reprise.await()
            RemoteSearchResults()
        }

        val page = async { lecture.lireLaSuite() }
        runCurrent()

        assertEquals(2, demandes.size)
        reprise.complete(Unit)
        page.await()
    }

    @Test
    fun `a nom egal, l'identifiant departage, quelle que soit la bibliotheque`() {
        fun suite(vararg ids: String) = Suite<Pair<String, String>> { it.second }
            .apply { ajouter(ids.map { "Même" to it }, limite = 9) }

        val fondues = fondre(listOf(suite("2", "3"), suite("1", "4")), { it.first }, { it.second })

        assertEquals(listOf("1", "2", "3", "4"), fondues.map { it.second })
    }

    @Test
    fun `NOCASE replie l'ASCII et lui seul`() {
        assertEquals(0, comparerNocase("ABC", "abc"))
        assertTrue(comparerNocase("É", "é") < 0)
        // « _ » est entre les majuscules et les minuscules : la casse se replie vers le bas.
        assertTrue(comparerNocase("_", "A") < 0)
    }
}
