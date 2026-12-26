package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.session.MediaConstants
import app.waveflow.model.Library
import app.waveflow.model.Playlist
import app.waveflow.model.PlaylistEntry
import app.waveflow.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L'arbre que voit Android Auto.
 *
 * Ce qui se joue ici n'est pas l'affichage mais le **contrat** : un hôte
 * extérieur pose des questions par identifiant et n'a aucun moyen de deviner ce
 * qu'on a voulu dire. Un identifiant qui ne se retrouve pas, une feuille sans
 * source, et la voiture reste muette sans rien signaler.
 *
 * Robolectric parce que `Uri` et `MediaItem` viennent du cadre Android.
 */
@RunWith(RobolectricTestRunner::class)
class BrowseTreeTest {

    private fun song(
        id: Long,
        title: String,
        album: String = "Album",
        albumId: Long = 10L,
        artist: String = "Artiste",
        artistId: Long = 100L,
        albumArtist: String? = null,
        trackNumber: Int? = null,
    ) = Song(
        id = id,
        uri = "content://media/external/audio/media/$id".toUri(),
        title = title,
        artist = artist,
        artistId = artistId,
        album = album,
        albumId = albumId,
        durationMs = 180_000L,
        artworkUri = null,
        albumArtist = albumArtist,
        trackNumber = trackNumber,
    )

    private fun tree(
        songs: List<Song> = emptyList(),
        playlists: List<Playlist> = emptyList(),
        entries: List<PlaylistEntry> = emptyList(),
    ) = BrowseTree {
        BrowseSnapshot(
            library = Library(isLoading = false, songs = songs),
            playlists = playlists,
            playlistEntries = entries,
        )
    }

    private fun titlesOf(items: List<androidx.media3.common.MediaItem>) =
        items.map { it.mediaMetadata.title.toString() }

    @Test
    fun `la racine repond meme sans bibliotheque`() {
        // Android Auto demande la racine avant tout le reste et n'attend pas.
        // Rendre un échec ou rien tant que le chargement n'est pas fini
        // laisserait la voiture sans musique jusqu'au prochain balayage.
        val root = tree().root()

        assertEquals(BrowseTree.ROOT_ID, root.mediaId)
        assertTrue(root.mediaMetadata.isBrowsable == true)
        assertFalse(root.mediaMetadata.isPlayable == true)
    }

    @Test
    fun `la racine offre les sections de la bibliotheque`() {
        val items = tree(songs = listOf(song(1, "Un"))).children(BrowseTree.ROOT_ID)

        assertEquals(listOf("Albums", "Artistes", "Toutes les pistes"), titlesOf(items))
    }

    @Test
    fun `la section des playlists n'apparait que s'il y en a`() {
        // Une section vide n'apprend rien et occupe une place que la voiture
        // n'a pas.
        val avec = tree(
            songs = listOf(song(1, "Un")),
            playlists = listOf(Playlist(id = 7L, name = "Route")),
        ).children(BrowseTree.ROOT_ID)

        assertTrue("Playlists" in titlesOf(avec))
    }

    @Test
    fun `un album ne rend que ses propres pistes`() {
        val songs = listOf(
            song(1, "Une", album = "Bleu", albumId = 10L, trackNumber = 1),
            song(2, "Deux", album = "Bleu", albumId = 10L, trackNumber = 2),
            song(3, "Trois", album = "Rouge", albumId = 20L),
        )
        val arbre = tree(songs)

        val albums = arbre.children("${BrowseTree.BROWSE_PREFIX}albums")
        val bleu = albums.first { it.mediaMetadata.title.toString() == "Bleu" }

        assertEquals(listOf("Une", "Deux"), titlesOf(arbre.children(bleu.mediaId)))
    }

    @Test
    fun `un album rend ses pistes dans l'ordre du disque, a lire comme a jouer`() {
        val arbre = tree(listOf(song(1, "Allée", trackNumber = 2), song(2, "Balade", trackNumber = 1)))
        val album = arbre.children("${BrowseTree.BROWSE_PREFIX}albums").single()

        assertEquals(listOf("Balade", "Allée"), titlesOf(arbre.children(album.mediaId)))
        assertEquals(listOf("Balade", "Allée"), titlesOf(arbre.resolve(album.mediaId)))
    }

    @Test
    fun `une playlist rend ses pistes dans l'ordre voulu`() {
        // L'ordre d'une playlist est le sien, pas celui de la bibliothèque :
        // les entrées portent une position, et c'est elle qui décide.
        //
        // Les entrées sont volontairement données **à rebours de leur
        // position** : rangées dans le bon ordre, elles rendraient le tri
        // invisible et ce test passerait sans lui.
        val songs = listOf(song(1, "Une"), song(2, "Deux"), song(3, "Trois"))
        val arbre = tree(
            songs = songs,
            playlists = listOf(Playlist(id = 7L, name = "Route")),
            entries = listOf(
                PlaylistEntry(playlistId = 7L, songId = 1L, position = 1),
                PlaylistEntry(playlistId = 7L, songId = 3L, position = 0),
            ),
        )

        val pistes = arbre.children("${BrowseTree.BROWSE_PREFIX}playlist/7")

        assertEquals(listOf("Trois", "Une"), titlesOf(pistes))
    }

    @Test
    fun `une entree de playlist dont le fichier a disparu est ignoree`() {
        // Une playlist garde la mémoire d'un morceau que le MediaStore ne
        // connaît plus. La sauter vaut mieux que rendre une entrée sans source,
        // que le lecteur ne saurait pas ouvrir.
        val arbre = tree(
            songs = listOf(song(1, "Une")),
            playlists = listOf(Playlist(id = 7L, name = "Route")),
            entries = listOf(
                PlaylistEntry(playlistId = 7L, songId = 1L, position = 0),
                PlaylistEntry(playlistId = 7L, songId = 404L, position = 1),
            ),
        )

        assertEquals(listOf("Une"), titlesOf(arbre.children("${BrowseTree.BROWSE_PREFIX}playlist/7")))
    }

    @Test
    fun `une feuille sans artiste ni album connus ne les invente pas`() {
        // « <unknown> » est ce que le MediaStore écrit quand le tag manque.
        val feuille = tree(songs = listOf(song(1, "Une", album = "<unknown>", artist = "<unknown>")))
            .children("${BrowseTree.BROWSE_PREFIX}songs")
            .single()

        assertNull(feuille.mediaMetadata.artist)
        assertNull(feuille.mediaMetadata.albumTitle)
    }

    @Test
    fun `les feuilles listees n'ont pas de source`() {
        // L'hôte les affiche, il ne les ouvre pas. C'est `resolve` qui leur rend
        // une URI au moment de jouer — sinon le lecteur recevrait des éléments
        // sans source et ne jouerait rien.
        val items = tree(songs = listOf(song(1, "Une"))).children("${BrowseTree.BROWSE_PREFIX}songs")

        val feuille = items.single()
        assertNull("une feuille de navigation ne porte pas d'URI", feuille.localConfiguration)
        assertTrue(feuille.mediaMetadata.isPlayable == true)
    }

    @Test
    fun `resoudre une feuille lui rend sa source`() {
        val arbre = tree(songs = listOf(song(1, "Une")))
        val feuille = arbre.children("${BrowseTree.BROWSE_PREFIX}songs").single()

        val jouable = arbre.resolve(feuille.mediaId).single()

        assertEquals("local:1", jouable.mediaId)
        assertNotNull("le lecteur doit recevoir une source", jouable.localConfiguration)
    }

    @Test
    fun `resoudre un album rend toutes ses pistes dans l'ordre`() {
        // Demander un album, c'est demander ses pistes : l'hôte propose de
        // jouer un nœud entier, et le lecteur doit recevoir la file complète.
        val songs = listOf(song(1, "Une", trackNumber = 1), song(2, "Deux", trackNumber = 2))
        val arbre = tree(songs)
        val album = arbre.children("${BrowseTree.BROWSE_PREFIX}albums").single()

        val file = arbre.resolve(album.mediaId)

        assertEquals(listOf("Une", "Deux"), titlesOf(file))
        assertTrue(file.all { it.localConfiguration != null })
    }

    @Test
    fun `resoudre une section de navigation ne verse pas la bibliotheque entiere`() {
        // `resolve` distingue un nœud qui contient des pistes d'un nœud qui
        // contient d'autres nœuds. Confondre les deux ferait de « Albums » un
        // raccourci vers toute la bibliothèque, alors que l'hôte n'a demandé
        // qu'à ouvrir une section.
        val arbre = tree(songs = listOf(song(1, "Une"), song(2, "Deux")))

        assertEquals(emptyList<Any>(), arbre.resolve("${BrowseTree.BROWSE_PREFIX}albums"))
        assertEquals(emptyList<Any>(), arbre.resolve("${BrowseTree.BROWSE_PREFIX}artists"))
        assertEquals(emptyList<Any>(), arbre.resolve(BrowseTree.ROOT_ID))
    }

    @Test
    fun `les albums et les artistes demandent la grille, le reste la liste`() {
        // #111 : sans ces extras, Android Auto montre tout en liste.
        val arbre = tree(
            songs = listOf(song(1, "Une")),
            playlists = listOf(Playlist(id = 7L, name = "Route")),
        )
        val sections = arbre.children(BrowseTree.ROOT_ID).associateBy { it.mediaMetadata.title.toString() }

        assertEquals(GRILLE, sections.getValue("Albums").styleNavigable())
        assertEquals(GRILLE, sections.getValue("Artistes").styleNavigable())
        assertEquals(LISTE, sections.getValue("Playlists").styleNavigable())
        assertEquals(LISTE, sections.getValue("Toutes les pistes").styleJouable())
    }

    @Test
    fun `les pistes d un album, d un artiste ou d une playlist s affichent en liste`() {
        val arbre = tree(
            songs = listOf(song(1, "Une")),
            playlists = listOf(Playlist(id = 7L, name = "Route")),
        )
        val noeuds = listOf("albums", "artists", "playlists")
            .map { arbre.children("${BrowseTree.BROWSE_PREFIX}$it").single() }

        assertEquals(listOf(LISTE, LISTE, LISTE), noeuds.map { it.styleJouable() })
        // Le même nœud, redemandé par son identifiant, garde son style.
        assertEquals(noeuds.map { it.styleJouable() }, noeuds.map { arbre.item(it.mediaId)?.styleJouable() })
    }

    @Test
    fun `la racine propose la liste par defaut`() {
        val racine = tree().root()

        assertEquals(LISTE, racine.styleNavigable())
        assertEquals(LISTE, racine.styleJouable())
    }

    private fun androidx.media3.common.MediaItem.styleNavigable(): Int? =
        mediaMetadata.extras?.takeIf { it.containsKey(STYLE_NAVIGABLE) }?.getInt(STYLE_NAVIGABLE)

    private fun androidx.media3.common.MediaItem.styleJouable(): Int? =
        mediaMetadata.extras?.takeIf { it.containsKey(STYLE_JOUABLE) }?.getInt(STYLE_JOUABLE)

    @Test
    fun `un album se sous-titre de son artiste d album`() {
        // La première piste dans l'ordre des titres est celle de l'invité :
        // c'est elle qui nommait l'album avant #107.
        val arbre = tree(
            listOf(
                song(1, "A", artist = "Invité", artistId = 2L, albumArtist = "Groupe"),
                song(2, "B", artist = "Groupe", artistId = 1L, albumArtist = "Groupe"),
            ),
        )

        val album = arbre.children("${BrowseTree.BROWSE_PREFIX}albums").single()

        assertEquals("Groupe", album.mediaMetadata.subtitle.toString())
    }

    @Test
    fun `un identifiant inconnu ne rend rien plutot que d'echouer`() {
        val arbre = tree(songs = listOf(song(1, "Une")))

        assertEquals(emptyList<Any>(), arbre.children("${BrowseTree.BROWSE_PREFIX}album/999"))
        assertEquals(emptyList<Any>(), arbre.children("n'importe quoi"))
        assertNull(arbre.item("n'importe quoi"))
    }

    @Test
    fun `F1 une feuille dit son noeud, et se retrouve sous le meme identifiant`() {
        val arbre = arbreDesNoeuds()

        val feuilles = NOEUDS.map { arbre.children(it).first { feuille -> feuille.titre == "Deux" } }

        assertEquals("un identifiant par nœud", NOEUDS.size, feuilles.map { it.mediaId }.distinct().size)
        // L'hôte redemande l'élément par l'identifiant qu'il a reçu : une autre
        // réponse que la sienne ne lui dirait plus sous quel nœud il était.
        assertEquals(feuilles, feuilles.map { arbre.item(it.mediaId) })
    }

    @Test
    fun `F2 une feuille mene a la file de son noeud, a son rang`() {
        // La même piste, « Deux », sous quatre nœuds : quatre files.
        val arbre = arbreDesNoeuds()

        val files = NOEUDS.map { noeud ->
            val feuille = arbre.children(noeud).first { it.titre == "Deux" }
            val file = arbre.appuiSur(feuille.mediaId) as Appui.FileDuNoeud
            file.pistes.map { it.mediaId } to file.rang
        }

        assertEquals(listOf("local:2", "local:1") to 0, files[0])
        assertEquals(listOf("local:2", "local:1", "local:3") to 0, files[1])
        assertEquals(listOf("local:3", "local:2") to 1, files[2])
        assertEquals(listOf("local:2", "local:4", "local:1", "local:3") to 0, files[3])
    }

    @Test
    fun `F3 une piste partie de son noeud ne rend pas de file, et se joue seule si elle existe encore`() {
        val arbre = arbreDesNoeuds()
        val retiree = "${BrowseTree.BROWSE_PREFIX}playlist/7/local:1"
        val disparue = "${BrowseTree.BROWSE_PREFIX}songs/local:404"

        assertEquals(Appui.ElementSeul, arbre.appuiSur(retiree))
        assertEquals(listOf("local:1"), arbre.resolve(retiree).map { it.mediaId })
        assertEquals(Appui.ElementSeul, arbre.appuiSur(disparue))
        assertEquals(emptyList<Any>(), arbre.resolve(disparue))
    }

    @Test
    fun `F3 un noeud disparu se distingue d'une piste qui l'a quitte`() {
        // « Une » est encore sur l'appareil dans tous les cas.
        val arbre = arbreDesNoeuds()

        listOf("album/99", "artist/999", "playlist/8").forEach { noeud ->
            assertEquals(noeud, Appui.NoeudDisparu, arbre.appuiSur("${BrowseTree.BROWSE_PREFIX}$noeud/local:1"))
        }
        // La playlist 9 est vide ; « Une » n'est ni dans l'album 2, ni sous
        // l'artiste 200.
        listOf("album/2", "artist/200", "playlist/7", "playlist/9").forEach { noeud ->
            assertEquals(noeud, Appui.ElementSeul, arbre.appuiSur("${BrowseTree.BROWSE_PREFIX}$noeud/local:1"))
        }
    }

    @Test
    fun `F4 une feuille resolue ne rend que sa piste`() {
        val arbre = arbreDesNoeuds()

        NOEUDS.forEach { noeud ->
            val feuille = arbre.children(noeud).first { it.titre == "Deux" }
            assertEquals(noeud, listOf("local:2"), arbre.resolve(feuille.mediaId).map { it.mediaId })
        }
    }

    @Test
    fun `ni un noeud ni une piste sans noeud n'ont de file a rendre`() {
        // Un album ou une playlist finissent aussi par un nombre : le prendre
        // pour une piste jouerait un morceau au hasard.
        val arbre = arbreDesNoeuds()

        assertEquals(Appui.ElementSeul, arbre.appuiSur("${BrowseTree.BROWSE_PREFIX}album/1"))
        assertEquals(Appui.ElementSeul, arbre.appuiSur("${BrowseTree.BROWSE_PREFIX}album/99"))
        assertEquals(Appui.ElementSeul, arbre.appuiSur("${BrowseTree.BROWSE_PREFIX}songs"))
        assertEquals(Appui.ElementSeul, arbre.appuiSur("radio:9"))
        assertEquals(Appui.ElementSeul, arbre.appuiSur("local:1"))
        assertEquals(Appui.ElementSeul, arbre.appuiSur(""))
    }

    /**
     * « Deux » est sous un album, un artiste, une playlist et la liste
     * entière, chacun avec ses propres pistes et son ordre.
     */
    private fun arbreDesNoeuds() = tree(
        songs = listOf(
            song(2, "Deux", albumId = 1L, artistId = 100L, trackNumber = 1),
            song(4, "Quatre", albumId = 3L, artistId = 200L),
            song(1, "Une", albumId = 1L, artistId = 100L, trackNumber = 2),
            song(3, "Zéro", albumId = 2L, artistId = 100L),
        ),
        playlists = listOf(Playlist(id = 7L, name = "Route"), Playlist(id = 9L, name = "Vide")),
        entries = listOf(
            PlaylistEntry(playlistId = 7L, songId = 2L, position = 1),
            PlaylistEntry(playlistId = 7L, songId = 3L, position = 0),
        ),
    )

    private val androidx.media3.common.MediaItem.titre: String
        get() = mediaMetadata.title.toString()

    private companion object {
        val NOEUDS = listOf("album/1", "artist/100", "playlist/7", "songs").map { "${BrowseTree.BROWSE_PREFIX}$it" }

        const val STYLE_NAVIGABLE = MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE
        const val STYLE_JOUABLE = MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE
        const val GRILLE = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        const val LISTE = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
    }
}
