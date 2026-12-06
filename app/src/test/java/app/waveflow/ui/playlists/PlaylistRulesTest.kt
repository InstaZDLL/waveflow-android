package app.waveflow.ui.playlists

import app.waveflow.model.Playlist
import app.waveflow.testing.song
import app.waveflow.ui.components.RowAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Les règles des pages de playlists, sans composer d'écran. */
// Robolectric pour `Uri`, que porte chaque titre.
@RunWith(RobolectricTestRunner::class)
class PlaylistRulesTest {

    private val playlist = Playlist(id = 7L, name = "Route")
    private val pleine = PlaylistsUiState(
        isLoading = false,
        playlists = listOf(playlist),
        songsByPlaylist = mapOf(7L to listOf(song(id = 1L))),
    )

    @Test
    fun `la page montre les titres d'une playlist lue`() {
        assertEquals(PlaylistBody.Songs, playlistBodyOf(pleine, 7L, libraryError = null))
    }

    @Test
    fun `pendant la lecture, la page attend, la playlist n'est pas encore introuvable`() {
        assertEquals(PlaylistBody.Waiting, playlistBodyOf(PlaylistsUiState(), 7L, libraryError = null))
    }

    @Test
    fun `une playlist absente de la base est introuvable, une playlist sans titre est vide`() {
        assertEquals(PlaylistBody.Missing, playlistBodyOf(pleine, 8L, libraryError = null))
        assertEquals(
            PlaylistBody.Empty,
            playlistBodyOf(pleine.copy(songsByPlaylist = emptyMap()), 7L, libraryError = null),
        )
    }

    @Test
    fun `un echec de la bibliotheque l'emporte, sans elle, une playlist pleine se dirait vide`() {
        val sansTitres = pleine.copy(songsByPlaylist = emptyMap())

        assertEquals(PlaylistBody.Failed, playlistBodyOf(sansTitres, 7L, libraryError = "MediaStore muet"))
        assertEquals(
            PlaylistBody.Failed,
            playlistBodyOf(PlaylistsUiState(isLoading = false, errorMessage = "Base illisible"), 7L, null),
        )
    }

    @Test
    fun `le nom de la page n'est introuvable que quand la playlist l'est`() {
        assertEquals("Route", playlistTitleOf("Route", PlaylistBody.Songs))
        assertEquals("Playlist introuvable", playlistTitleOf(null, PlaylistBody.Missing))
        assertEquals("", playlistTitleOf(null, PlaylistBody.Waiting))
        assertEquals("", playlistTitleOf(null, PlaylistBody.Failed))
    }

    @Test
    fun `la ligne de compte dit ce qu'est la page et ce qu'elle tient`() {
        val titres = listOf(song(id = 1L, durationMs = 61 * 60_000L), song(id = 2L, durationMs = 11 * 60_000L))

        assertEquals("Playlist · 2 titres · 1 h 12 min", playlistMetaLine(titres))
    }

    @Test
    fun `le compte des playlists ne se dit qu'une fois lues, et au singulier pour une`() {
        assertNull(playlistCountLabel(PlaylistsUiState()))
        assertNull(playlistCountLabel(PlaylistsUiState(isLoading = false)))
        assertNull(playlistCountLabel(PlaylistsUiState(isLoading = false, errorMessage = "x")))
        assertEquals("1 playlist", playlistCountLabel(pleine))
        assertEquals(
            "2 playlists",
            playlistCountLabel(pleine.copy(playlists = listOf(playlist, Playlist(id = 8L, name = "Nuit")))),
        )
    }

    @Test
    fun `le retrait vient apres les actions de toute ligne de titre et les deplacements`() {
        val actions = playlistRowActions(
            songActions = listOf(RowAction("Ajouter à une playlist") {}),
            moveActions = listOf(RowAction("Monter") {}, RowAction("Descendre") {}),
        ) {}

        assertEquals(
            listOf("Ajouter à une playlist", "Monter", "Descendre", "Retirer de la playlist"),
            actions.map { it.label },
        )
    }
}
