package app.waveflow.ui.search

import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.search
import app.waveflow.testing.albumCopie
import app.waveflow.testing.artisteCopie
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.library.ElementDeListe
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.Rangee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Une seule règle, celle de l'appareil, sur les deux sources (`docs/bibliotheque-unifiee.md`, U20 et U22). */
@RunWith(RobolectricTestRunner::class)
class IndexDeRechercheTest {

    private val appareil = Library(
        isLoading = false,
        // Rangés par titre, comme les rend le dépôt de l'appareil.
        songs = listOf(
            song(3L, "Aube", artist = null, artistId = 3L, album = null, albumId = 30L),
            song(2L, "Minuit", artist = "Alba", artistId = 2L, album = "Nuit", albumId = 20L),
            song(1L, "Nuit d'été", artist = "Zoé", artistId = 1L, album = "Mer", albumId = 10L),
        ),
    )
    private val copie = copieDe(
        titres = listOf(
            titreCopie("s1", "Nuit d'été", "Zoé", album = "Mer"),
            titreCopie("s2", "Ciel", "Beyoncé", album = "Nuits"),
            titreCopie("s3", "Dune", artiste = null, album = null),
        ),
        albums = listOf(albumCopie("a1", "Nuit", "Alba"), albumCopie("a2", "Mer", "Zoé")),
        artistes = listOf(artisteCopie("p1", "Zoé"), artisteCopie("p2", "Zoélie", titres = 0)),
    )
    private val listes = ListesMelees(appareil, copie)

    private fun chercher(requete: String, source: FiltreDeSource = FiltreDeSource.Tout) =
        IndexDeRecherche(listes, source).chercher(requete)

    private fun <A, S> Rangee<A, S>.ids(appareil: (A) -> Any, serveur: (S) -> Any) =
        sous(FiltreDeSource.Tout).map {
            when (it) {
                is ElementDeListe.DeLAppareil -> "${appareil(it.element)}"
                is ElementDeListe.DuServeur -> "${serveur(it.element)}"
            }
        }

    private fun ResultatsMeles.titres() = titres.ids({ it.id }, { it.titre.id })

    @Test
    fun `une seule liste, les debuts d'abord, puis l'ordre commun, sans dedoublonner`() {
        // « Ciel » est sur l'album « Nuits » : un début aussi, rangé par son titre.
        assertEquals(listOf("s2", "2", "1", "s1"), chercher("nuit").titres())
        assertEquals(listOf("20", "a1"), chercher("nuit").albums.ids({ it.id }, { it.album.id }))
    }

    @Test
    fun `sans accents ni casse, au milieu d'un mot, sur les deux sources`() {
        assertEquals(listOf("1", "s1"), chercher("ETE").titres())
        assertEquals(listOf("s2"), chercher("yonce").titres())
    }

    @Test
    fun `l'inconnu se cherche par le nom affiche, des deux cotes`() {
        assertEquals(listOf("3", "s3"), chercher("artiste inconnu").titres())
        assertEquals(listOf("3", "s3"), chercher("album inconnu").titres())
    }

    @Test
    fun `un artiste sans titre a lui ne se trouve pas`() {
        assertEquals(listOf("1", "p1"), chercher("zoe").artistes.ids({ it.id }, { it.artiste.id }))
    }

    @Test
    fun `sous une source, l'autre ne se trouve pas`() {
        assertEquals(listOf("2", "1"), chercher("nuit", FiltreDeSource.Appareil).titres())
        assertEquals(listOf("s2", "s1"), chercher("nuit", FiltreDeSource.Serveur).titres())
    }

    @Test
    fun `sous appareil, ce que trouvait la recherche de l'appareil, dans le meme ordre`() {
        for (requete in listOf("nuit", "zoe", "a", "inconnu", "mer", "zzz", " ", "")) {
            val avant = appareil.search(requete)
            val apres = chercher(requete, FiltreDeSource.Appareil)
            assertEquals(requete, avant.songs, apres.titres.fileDeLAppareil())
            assertEquals(requete, avant.albums, apres.albums.fileDeLAppareil())
            assertEquals(requete, avant.artists, apres.artistes.fileDeLAppareil())
        }
    }

    @Test
    fun `une file ne tient que les titres trouves de sa source`() {
        val titres = chercher("nuit").titres

        assertEquals(listOf(2L, 1L), titres.fileDeLAppareil().map { it.id })
        assertEquals(listOf("s2", "s1"), titres.fileDuServeur().map { it.titre.id })
    }

    @Test
    fun `une requete sans rien a comparer ne trouve rien`() {
        assertTrue(chercher("  ").vide)
        assertTrue(chercher("\u0301").vide)
    }
}
