package app.waveflow.ui.browse

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.song
import app.waveflow.testing.texteEntier
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Les pages d'album et d'artiste de Sonic, telles que l'utilisateur et le
 * lecteur d'écran les voient. `NATIVE` pour que le texte se mesure (la police
 * doublée).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CollectionScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val songs = listOf(
        song(id = 1L, title = "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 100L),
        song(id = 2L, title = "Brume", artist = "Invité", artistId = 30L, album = "Mer", albumId = 100L),
        song(id = 3L, title = "Ciel", artist = "Alba", artistId = 20L, album = "Azur", albumId = 300L),
    )
    private val library = Library(isLoading = false, songs = songs)

    private var file: List<Song>? = null
    private var lancee: Song? = null
    private var melangee: List<Song>? = null
    private var retours = 0

    private fun poserAlbum(albumId: Long, library: Library = this.library) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                AlbumScreen(
                    library = library,
                    albumId = albumId,
                    nowPlayingId = null,
                    onBack = { retours++ },
                    onPlay = { queue, song ->
                        file = queue
                        lancee = song
                    },
                    onShuffle = { melangee = it },
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onRetry = {},
                )
            }
        }
    }

    @Test
    fun `le nom de l'album est le titre de la page, lu une seule fois`() {
        poserAlbum(100L)

        compose.onNode(hasText("Mer") and isHeading()).assertExists()
        // Le nom de la barre repliée double celui de l'en-tête : le lecteur
        // d'écran ne le lit pas.
        val lus = compose.onAllNodesWithText("Mer").fetchSemanticsNodes()
            .filterNot { SemanticsProperties.HideFromAccessibility in it.config }
        assertEquals(1, lus.size)
    }

    @Test
    fun `lire part de la premiere piste, aleatoire melange l'album`() {
        poserAlbum(100L)

        compose.onNode(hasText("Lire") and hasClickAction()).performClick()
        assertEquals(listOf(1L, 2L), file?.map { it.id })
        assertEquals(1L, lancee?.id)

        compose.onNode(hasText("Aléatoire") and hasClickAction()).performClick()
        assertEquals(listOf(1L, 2L), melangee?.map { it.id })
    }

    @Test
    fun `sur la page d'un album, l'artiste d'une piste ne se dit que s'il differe`() {
        poserAlbum(100L)

        compose.onNodeWithText("Album · 2 titres · 2 min").assertExists()
        // « Alba » est l'artiste de l'album, dit sous son nom ; « Invité » est
        // celui d'une seule piste.
        assertEquals(1, compose.onAllNodesWithText("Alba").fetchSemanticsNodes().size)
        compose.onNodeWithText("Invité").assertExists()
    }

    @Test
    fun `restauree pendant la lecture de la bibliotheque, la page attend`() {
        poserAlbum(100L, Library(isLoading = true))

        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        compose.onNodeWithText("Rien à écouter ici.").assertDoesNotExist()
    }

    @Test
    fun `un album disparu le dit`() {
        poserAlbum(999L)

        compose.onNode(hasText("Album introuvable") and isHeading()).assertExists()
        compose.onNodeWithText("Rien à écouter ici.").assertExists()
        compose.onNode(hasText("Lire") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun `le retour de la page revient en arriere`() {
        poserAlbum(100L)

        compose.onNodeWithContentDescription("Retour").performClick()

        assertEquals(1, retours)
    }

    @Test
    fun `la page d'un artiste montre tous ses titres, chacun avec son album`() {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Light) {
                ArtistScreen(
                    library = library,
                    artistId = 20L,
                    nowPlayingId = 3L,
                    onBack = {},
                    onPlay = { queue, song ->
                        file = queue
                        lancee = song
                    },
                    onShuffle = {},
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onRetry = {},
                )
            }
        }

        compose.onNode(hasText("Alba") and isHeading()).assertExists()
        compose.onNodeWithText("Alba · Mer").assertExists()
        compose.onNode(hasText("Ciel"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Morceau courant"))
        compose.onNodeWithText("Ciel").performClick()
        assertEquals(listOf(1L, 3L), file?.map { it.id })
        assertEquals(3L, lancee?.id)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee les deux actions se lisent entieres`() {
        poserAlbum(100L)

        for (libelle in listOf("Lire", "Aléatoire")) {
            assertTrue(
                "« $libelle » coupée",
                compose.onAllNodesWithText(libelle, useUnmergedTree = true)[0].texteEntier(),
            )
        }
    }
}
