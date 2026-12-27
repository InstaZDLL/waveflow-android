package app.waveflow.model

import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroupingTest {

    private val library = listOf(
        song(id = 1L, title = "B", artist = "Zoe", artistId = 10L, album = "Nuit", albumId = 100L, durationMs = 1_000L),
        song(id = 2L, title = "A", artist = "Zoe", artistId = 10L, album = "Nuit", albumId = 100L, durationMs = 2_000L),
        song(id = 3L, title = "C", artist = "Zoe", artistId = 10L, album = "Aube", albumId = 200L, durationMs = 3_000L),
        song(id = 4L, title = "D", artist = "Alba", artistId = 20L, album = "Mer", albumId = 300L, durationMs = 4_000L),
    )

    @Test
    fun `les albums agregent titres et duree`() {
        val albums = library.toAlbums()

        assertEquals(3, albums.size)
        val nuit = albums.first { it.id == 100L }
        assertEquals("Nuit", nuit.title)
        assertEquals(2, nuit.trackCount)
        assertEquals(3_000L, nuit.durationMs)
    }

    @Test
    fun `les albums sont tries par titre sans tenir compte de la casse`() {
        val titles = library.toAlbums().map { it.title }

        assertEquals(listOf("Aube", "Mer", "Nuit"), titles)
    }

    @Test
    fun `les artistes comptent leurs albums distincts`() {
        val artists = library.toArtists()

        assertEquals(2, artists.size)
        val zoe = artists.first { it.id == 10L }
        assertEquals(2, zoe.albumCount)
        assertEquals(3, zoe.trackCount)
    }

    @Test
    fun `les artistes sont tries par nom`() {
        assertEquals(listOf("Alba", "Zoe"), library.toArtists().map { it.name })
    }

    @Test
    fun `les titres se rangent par FOLD, l'article compris, les egaux par identifiant`() {
        val titres = listOf(
            song(id = 5L, title = "Zoé"),
            song(id = 4L, title = "Émilie"),
            song(id = 3L, title = "The End"),
            song(id = 2L, title = "Même"),
            song(id = 1L, title = "Même"),
            song(id = 6L, title = "ecole"),
        )

        assertEquals(listOf(6L, 4L, 1L, 2L, 3L, 5L), titres.parTitre().map { it.id })
    }

    @Test
    fun `les albums et les artistes se rangent par NAME, les egaux par identifiant`() {
        val noms = listOf("Zoé", "The Beatles", "bjork", "Björk", "Émilie", "Les Rita Mitsouko", "Sade")
        // Les identifiants vont à rebours de la liste : « Björk » (4) avant « bjork » (5).
        val morceaux = noms.mapIndexed { i, nom ->
            val id = (noms.size - i).toLong()
            song(id = id, artist = nom, artistId = id, album = nom, albumId = id)
        }
        val attendus = listOf("The Beatles", "Björk", "bjork", "Émilie", "Les Rita Mitsouko", "Sade", "Zoé")

        assertEquals(attendus, morceaux.toArtists().map { it.name })
        assertEquals(attendus, morceaux.toAlbums().map { it.title })
    }

    @Test
    fun `un artiste sans tag retombe sur le libelle inconnu`() {
        val artists = listOf(song(id = 1L, artist = "<unknown>", artistId = 0L)).toArtists()

        assertEquals("Artiste inconnu", artists.single().name)
    }

    @Test
    fun `un album sans tag retombe sur le libelle inconnu`() {
        val albums = listOf(song(id = 1L, album = "<unknown>", albumId = 0L)).toAlbums()

        assertEquals("Album inconnu", albums.single().title)
    }

    @Test
    fun `un album prend son artiste d album plutot que celui de sa premiere piste`() {
        // « A » vient avant « B » dans l'ordre des titres : sans l'artiste
        // d'album, l'invité de la première piste nommait l'album.
        val album = listOf(
            song(id = 1L, title = "A", artist = "Invité", artistId = 2L, albumId = 7L, albumArtist = "Groupe"),
            song(id = 2L, title = "B", artist = "Groupe", artistId = 1L, albumId = 7L, albumArtist = "Groupe"),
        ).toAlbums().single()

        assertEquals("Groupe", album.artist)
    }

    @Test
    fun `l artiste d album d une seule piste suffit a nommer l album`() {
        val album = listOf(
            song(id = 1L, title = "A", artist = "Invité", artistId = 2L, albumId = 7L, albumArtist = null),
            song(id = 2L, title = "B", artist = "Groupe", artistId = 1L, albumId = 7L, albumArtist = " groupe "),
        ).toAlbums().single()

        assertEquals("groupe", album.artist)
    }

    @Test
    fun `des artistes d album differents font des artistes varies`() {
        val album = listOf(
            song(id = 1L, artist = "Un", artistId = 1L, albumId = 7L, albumArtist = "Un"),
            song(id = 2L, artist = "Deux", artistId = 2L, albumId = 7L, albumArtist = "Deux"),
        ).toAlbums().single()

        assertEquals(VARIOUS_ARTISTS, album.artist)
    }

    @Test
    fun `les artistes d album se comparent sans la casse`() {
        val album = listOf(
            song(id = 1L, albumId = 7L, albumArtist = "Groupe"),
            song(id = 2L, albumId = 7L, albumArtist = "GROUPE"),
        ).toAlbums().single()

        assertEquals("Groupe", album.artist)
    }

    @Test
    fun `sans artiste d album une compilation est aux artistes varies`() {
        val album = listOf(
            song(id = 1L, title = "A", artist = "Un", artistId = 1L, albumId = 7L),
            song(id = 2L, title = "B", artist = "Deux", artistId = 2L, albumId = 7L),
        ).toAlbums().single()

        assertEquals(VARIOUS_ARTISTS, album.artist)
        assertEquals("Artistes variés", album.displayArtist)
    }

    @Test
    fun `sans artiste d album l artiste commun a toutes les pistes nomme l album`() {
        val album = listOf(
            song(id = 1L, artist = "Zoe", artistId = 10L, albumId = 7L),
            song(id = 2L, artist = "Zoe", artistId = 10L, albumId = 7L),
        ).toAlbums().single()

        assertEquals("Zoe", album.artist)
    }

    @Test
    fun `une piste sans artiste ne fait pas d un album une compilation`() {
        val album = listOf(
            song(id = 1L, title = "A", artist = "<unknown>", artistId = 0L, albumId = 7L),
            song(id = 2L, title = "B", artist = "Zoe", artistId = 10L, albumId = 7L),
            song(id = 3L, title = "C", artist = null, artistId = 0L, albumId = 7L),
        ).toAlbums().single()

        assertEquals("Zoe", album.artist)
    }

    @Test
    fun `un album dont aucune piste n a d artiste reste a l artiste inconnu`() {
        val album = listOf(
            song(id = 1L, artist = "<unknown>", artistId = 0L, albumId = 7L, albumArtist = "<unknown>"),
            song(id = 2L, artist = " ", artistId = 0L, albumId = 7L),
        ).toAlbums().single()

        assertEquals(null, album.artist)
        assertEquals("Artiste inconnu", album.displayArtist)
    }

    @Test
    fun `deux albums homonymes restent deux albums`() {
        val albums = listOf(
            song(id = 1L, artist = "Un", artistId = 1L, album = "Best of", albumId = 7L),
            song(id = 2L, artist = "Deux", artistId = 2L, album = "Best of", albumId = 8L),
        ).toAlbums()

        assertEquals(listOf("Un", "Deux"), albums.sortedBy { it.id }.map { it.artist })
    }

    @Test
    fun `l artiste d album ne change pas le rangement des pistes par artiste`() {
        val artists = listOf(
            song(id = 1L, artist = "Invité", artistId = 2L, albumId = 7L, albumArtist = "Groupe"),
            song(id = 2L, artist = "Groupe", artistId = 1L, albumId = 7L, albumArtist = "Groupe"),
        ).toArtists()

        assertEquals(listOf("Groupe" to 1, "Invité" to 1), artists.map { it.name to it.trackCount })
    }

    @Test
    fun `une bibliotheque vide ne produit aucun regroupement`() {
        assertEquals(emptyList<Album>(), emptyList<Song>().toAlbums())
        assertEquals(emptyList<Artist>(), emptyList<Song>().toArtists())
    }
}
