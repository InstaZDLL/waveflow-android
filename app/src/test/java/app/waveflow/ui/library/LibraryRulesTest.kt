package app.waveflow.ui.library

import app.waveflow.model.Library
import app.waveflow.model.parTitre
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

    /**
     * Rien n'y est déjà dans l'ordre qu'on attend d'un tri, sans quoi le tri
     * retiré passerait encore :
     * - « alba » en minuscule et « Zoé » en capitale : sans la casse ôtée,
     *   « Zoé » passerait devant ;
     * - les titres d'alba arrivent à rebours (Ciel, puis Brume) ;
     * - Zoé, dernier par son nom, a le plus de titres ;
     * - les dates d'ajout ne suivent ni les titres ni l'ordre d'entrée.
     */
    private val songs = listOf(
        song(id = 1L, title = "Ciel", artist = "alba", artistId = 20L, album = "Azur", albumId = 300L, addedAtMs = 20L),
        song(id = 2L, title = "Aube", artist = "Zoé", artistId = 10L, album = "Mer", albumId = 100L, addedAtMs = 30L),
        song(id = 3L, title = "Brume", artist = "alba", artistId = 20L, album = "Été", albumId = 200L, addedAtMs = 10L),
        song(id = 4L, title = "Dune", artist = "Zoé", artistId = 10L, album = "Mer", albumId = 100L, addedAtMs = 5L),
        song(id = 5L, title = "Écho", artist = "Zoé", artistId = 10L, album = "Mer", albumId = 100L, addedAtMs = 1L),
    )
    private val library = Library(isLoading = false, songs = songs.parTitre())

    // --- Le sélecteur ----------------------------------------------------------

    @Test
    fun `le selecteur suit l'ordre de Sonic, les favoris apres les playlists, le serveur en dernier`() {
        assertEquals(
            listOf("Albums", "Artistes", "Titres", "Playlists", "Favoris", "Serveur"),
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
        assertEquals(emptyList<SortOrder>(), sortOrdersFor(LibraryTab.Favorites))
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

        // « alba » avant « Zoé », malgré la capitale ; chez alba, Brume avant
        // Ciel, arrivés à rebours.
        assertEquals(listOf(3L, 1L, 2L, 4L, 5L), vue.songs.map { it.id })
    }

    @Test
    fun `par ajout, les plus recents d'abord`() {
        val titres = libraryViewOf(library, LibraryTab.Songs, SortOrder.Ajout) as LibraryView.Songs
        val albums = libraryViewOf(library, LibraryTab.Albums, SortOrder.Ajout) as LibraryView.Albums

        assertEquals(listOf(2L, 1L, 3L, 4L, 5L), titres.songs.map { it.id })
        // Un album prend la date de sa piste la plus récente : Mer (30), Azur
        // (20), Été (10).
        assertEquals(listOf(100L, 300L, 200L), albums.albums.map { it.id })
    }

    @Test
    fun `par artiste, les albums se rangent par artiste sans casse`() {
        val vue = libraryViewOf(library, LibraryTab.Albums, SortOrder.Artiste) as LibraryView.Albums

        // Par titre, Mer viendrait entre Azur et Été ; par artiste, après eux.
        assertEquals(listOf("Azur", "Été", "Mer"), vue.albums.map { it.title })
    }

    @Test
    fun `par nombre de titres, l'artiste le plus fourni d'abord`() {
        val vue = libraryViewOf(library, LibraryTab.Artists, SortOrder.Pistes) as LibraryView.Artists

        // Par nom, alba (20) viendrait d'abord ; Zoé a trois titres, alba deux.
        assertEquals(listOf(10L, 20L), vue.artists.map { it.id })
    }

    @Test
    fun `une valeur absente se range en dernier dans chaque vue, un disque a plusieurs reste un nom`() {
        val inconnue = Library(
            isLoading = false,
            songs = listOf(
                song(1L, "Aube", artist = null, artistId = 1L, album = "Abri", albumId = 10L),
                song(2L, "Brume", artist = "<unknown>", artistId = 1L, album = null, albumId = 20L),
                song(3L, "Ciel", artist = "Zoé", artistId = 2L, album = "Zénith", albumId = 30L),
                song(4L, "Dune", artist = "Zoé", artistId = 2L, album = "Multiple", albumId = 40L),
                song(5L, "Écho", artist = "Basile", artistId = 3L, album = "Multiple", albumId = 40L),
                song(6L, "Foudre", artist = null, artistId = 1L, album = "Abri", albumId = 10L),
            ),
        )
        fun titres(ordre: SortOrder) =
            (libraryViewOf(inconnue, LibraryTab.Songs, ordre) as LibraryView.Songs).songs.map { it.id }
        fun albums(ordre: SortOrder) =
            (libraryViewOf(inconnue, LibraryTab.Albums, ordre) as LibraryView.Albums).albums.map { it.id }
        fun artistes(ordre: SortOrder) =
            (libraryViewOf(inconnue, LibraryTab.Artists, ordre) as LibraryView.Artists).artists.map { it.name }

        assertEquals(listOf(5L, 3L, 4L, 1L, 2L, 6L), titres(SortOrder.Artiste))
        assertEquals("« Album inconnu » après Zénith", listOf(10L, 40L, 30L, 20L), albums(SortOrder.Titre))
        // « Artistes variés » (40) sous A, avant Zoé ; les deux sans artiste après.
        assertEquals(listOf(40L, 30L, 10L, 20L), albums(SortOrder.Artiste))
        assertEquals(listOf("Basile", "Zoé", "Artiste inconnu"), artistes(SortOrder.Nom))
        // Trois titres pour l'inconnu, deux pour Zoé, un pour Basile.
        assertEquals(listOf("Zoé", "Basile", "Artiste inconnu"), artistes(SortOrder.Pistes))
    }

    @Test
    fun `une egalite de date ou de compte garde l'ordre des noms`() {
        val egaux = Library(
            isLoading = false,
            songs = listOf(
                song(1L, "Zeste", artist = "The Beatles", album = "Zut", addedAtMs = 5L),
                song(2L, "Émilie", artist = "Abba", album = "Les Années", addedAtMs = 5L),
                song(3L, "Frais", artist = "Zoé", album = "Bal", addedAtMs = 9L),
            ).parTitre(),
        )

        val titres = libraryViewOf(egaux, LibraryTab.Songs, SortOrder.Ajout) as LibraryView.Songs
        val albums = libraryViewOf(egaux, LibraryTab.Albums, SortOrder.Ajout) as LibraryView.Albums
        val artistes = libraryViewOf(egaux, LibraryTab.Artists, SortOrder.Pistes) as LibraryView.Artists
        assertEquals(listOf(3L, 2L, 1L), titres.songs.map { it.id })
        assertEquals(listOf("Bal", "Les Années", "Zut"), albums.albums.map { it.title })
        assertEquals(listOf("Abba", "The Beatles", "Zoé"), artistes.artists.map { it.name })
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
        assertEquals("5 titres", countLabelOf(library, LibraryTab.Songs))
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
        assertEquals(listOf("playlist 2", "album 100", "artiste 10"), appels)
    }
}
