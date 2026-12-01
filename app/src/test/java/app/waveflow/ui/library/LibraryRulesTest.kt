package app.waveflow.ui.library

import app.waveflow.model.Library
import app.waveflow.testing.song
import app.waveflow.ui.navigation.LibraryTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les règles de la bibliothèque de Sonic : le sélecteur, les tris, les
 * comptes. Robolectric pour `Uri.parse`, que demande la fabrique de morceaux.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryRulesTest {

    private val songs = listOf(
        song(id = 1L, title = "Aube", artist = "zoé", artistId = 10L, album = "Mer", albumId = 100L, addedAtMs = 30L),
        song(id = 2L, title = "Brume", artist = "Alba", artistId = 20L, album = "Été", albumId = 200L, addedAtMs = 10L),
        song(id = 3L, title = "Ciel", artist = "Alba", artistId = 20L, album = "Azur", albumId = 300L, addedAtMs = 20L),
    )
    private val library = Library(isLoading = false, songs = songs)

    // --- Le sélecteur ----------------------------------------------------------

    @Test
    fun `le selecteur suit l'ordre de Sonic et garde le serveur en cinquieme pastille`() {
        assertEquals(
            listOf("Albums", "Artistes", "Titres", "Playlists", "Serveur"),
            LIBRARY_SELECTOR.map { it.label },
        )
        assertEquals(
            "chaque vue de la bibliothèque a sa pastille",
            LibraryTab.entries.toSet(),
            LIBRARY_SELECTOR.toSet(),
        )
    }

    // --- Les ordres ------------------------------------------------------------

    @Test
    fun `chaque vue ne propose que les ordres que ses donnees permettent`() {
        val attendus = listOf(SortOrder.Titre, SortOrder.Artiste, SortOrder.Ajout)
        assertEquals(attendus, sortOrdersFor(LibraryTab.Albums))
        assertEquals(attendus, sortOrdersFor(LibraryTab.Songs))
        assertEquals(listOf(SortOrder.Nom, SortOrder.Pistes), sortOrdersFor(LibraryTab.Artists))
        assertEquals(emptyList<SortOrder>(), sortOrdersFor(LibraryTab.Playlists))
        assertEquals(emptyList<SortOrder>(), sortOrdersFor(LibraryTab.Server))
    }

    @Test
    fun `l'ordre retenu est celui choisi, sinon le premier de la vue`() {
        assertEquals(SortOrder.Titre, sortOrderOf(LibraryTab.Albums, chosen = null))
        assertEquals(SortOrder.Ajout, sortOrderOf(LibraryTab.Albums, chosen = SortOrder.Ajout))
        assertEquals(SortOrder.Nom, sortOrderOf(LibraryTab.Artists, chosen = null))
        assertNull(sortOrderOf(LibraryTab.Playlists, chosen = null))
    }

    @Test
    fun `un ordre d'une autre vue ne s'applique pas`() {
        // Un état restauré qui ne correspond plus à la vue : les artistes
        // n'ont pas de date d'ajout.
        assertEquals(SortOrder.Nom, sortOrderOf(LibraryTab.Artists, chosen = SortOrder.Ajout))
        assertEquals(SortOrder.Titre, sortOrderOf(LibraryTab.Songs, chosen = SortOrder.Pistes))
    }

    // --- Les tris --------------------------------------------------------------

    @Test
    fun `par artiste, les titres se rangent par artiste sans casse puis par titre`() {
        val vue = libraryViewOf(library, LibraryTab.Songs, SortOrder.Artiste) as LibraryView.Songs

        // « Alba » avant « zoé », malgré la minuscule ; Brume avant Ciel chez Alba.
        assertEquals(listOf(2L, 3L, 1L), vue.songs.map { it.id })
    }

    @Test
    fun `par ajout, les plus recents d'abord`() {
        val titres = libraryViewOf(library, LibraryTab.Songs, SortOrder.Ajout) as LibraryView.Songs
        val albums = libraryViewOf(library, LibraryTab.Albums, SortOrder.Ajout) as LibraryView.Albums

        assertEquals(listOf(1L, 3L, 2L), titres.songs.map { it.id })
        assertEquals(listOf(100L, 300L, 200L), albums.albums.map { it.id })
    }

    @Test
    fun `par artiste, les albums d'un meme artiste se rangent par titre`() {
        val vue = libraryViewOf(library, LibraryTab.Albums, SortOrder.Artiste) as LibraryView.Albums

        assertEquals(listOf("Azur", "Été", "Mer"), vue.albums.map { it.title })
    }

    @Test
    fun `par nombre de titres, l'artiste le plus fourni d'abord`() {
        val vue = libraryViewOf(library, LibraryTab.Artists, SortOrder.Pistes) as LibraryView.Artists

        assertEquals(listOf(20L, 10L), vue.artists.map { it.id })
    }

    @Test
    fun `l'ordre par defaut est celui de la bibliotheque, sans copie`() {
        val vue = libraryViewOf(library, LibraryTab.Songs, SortOrder.Titre) as LibraryView.Songs

        assertSame(library.songs, vue.songs)
    }

    @Test
    fun `les playlists et le serveur n'ont pas de vue dans cet ecran`() {
        assertNull(libraryViewOf(library, LibraryTab.Playlists, null))
        assertNull(libraryViewOf(library, LibraryTab.Server, null))
    }

    // --- Les comptes -----------------------------------------------------------

    @Test
    fun `le compte est celui de la vue ouverte`() {
        assertEquals("3 albums", countLabelOf(library, LibraryTab.Albums))
        assertEquals("2 artistes", countLabelOf(library, LibraryTab.Artists))
        assertEquals("3 titres", countLabelOf(library, LibraryTab.Songs))
        assertEquals("1 artiste", artistCountLabel(1))
    }

    @Test
    fun `aucun compte tant que la bibliotheque se lit, a echoue ou est vide`() {
        assertNull(countLabelOf(Library(isLoading = true), LibraryTab.Albums))
        assertNull(countLabelOf(Library(isLoading = false, errorMessage = "illisible"), LibraryTab.Albums))
        assertNull(countLabelOf(Library(isLoading = false), LibraryTab.Songs))
    }

    @Test
    fun `le total d'une collection se dit en minutes, puis en heures`() {
        assertEquals("0 min", formatTotal(0L))
        assertEquals("1 min", formatTotal(20_000L))
        assertEquals("42 min", formatTotal(42 * 60_000L))
        assertEquals("1 h", formatTotal(60 * 60_000L))
        assertEquals("1 h 12 min", formatTotal(72 * 60_000L))
    }

    // --- Le menu d'une ligne ---------------------------------------------------

    @Test
    fun `le menu d'une ligne propose ses trois actions, sauf celle de la page ouverte`() {
        val appels = mutableListOf<String>()
        val menu = SongMenu(
            onAddToPlaylist = { appels += "playlist ${it.id}" },
            onOpenAlbum = { appels += "album ${it.albumId}" },
            onOpenArtist = { appels += "artiste ${it.artistId}" },
        )

        assertEquals(
            listOf("Ajouter à une playlist", "Voir l'album", "Voir l'artiste"),
            menu.actionsFor(songs[0]).map { it.label },
        )
        assertEquals(
            listOf("Ajouter à une playlist", "Voir l'artiste"),
            menu.withoutAlbum().actionsFor(songs[0]).map {
                it.label
            },
        )
        assertEquals(
            listOf("Ajouter à une playlist", "Voir l'album"),
            menu.withoutArtist().actionsFor(songs[0]).map {
                it.label
            },
        )

        menu.actionsFor(songs[1]).forEach { it.onClick() }
        assertEquals(listOf("playlist 2", "album 200", "artiste 20"), appels)
    }
}
