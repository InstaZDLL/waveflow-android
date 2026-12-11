package app.waveflow.ui.playlists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.TITRES_MAX
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.remoteSong
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La page d'une playlist du serveur (`docs/playlists-du-serveur.md`, PL14, PL19, PL21). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PlaylistDuServeurScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val actions = ActionsDePlaylist(
        onPlayAt = { _, _ -> },
        onShuffle = {},
        onRenommer = {},
        onSupprimer = {},
        onPartager = {},
        onRetirer = { _, _ -> },
        onDeplacer = { _, _, _ -> },
    )

    @Test
    fun `une playlist vide ne propose pas de lien de partage`() {
        var playlist by mutableStateOf(PlaylistAffichee("p", "Route", pistes = emptyList(), majLeMs = 1L))
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistDuServeurScreen(playlist = playlist, nowPlayingMediaId = null, onBack = {}, actions = actions)
            }
        }
        val partage = { compose.onAllNodesWithContentDescription("Partager le lien").fetchSemanticsNodes().size }
        assertEquals(0, partage())

        playlist = playlist.copy(pistes = listOf(remoteSong(id = "a")))
        compose.waitForIdle()

        assertEquals(1, partage())
    }

    @Test
    fun `une playlist pleine ne recoit plus de titre, et le dit`() {
        val pleine = PlaylistAffichee("p", "Route", List(TITRES_MAX) { remoteSong(id = "a$it") }, majLeMs = 1L)

        assertEquals("Pleine : 10 000 titres au plus", refusDAjout(pleine, "neuf"))
        assertEquals("Déjà dans la playlist", refusDAjout(pleine, "a0"))
        assertNull(refusDAjout(pleine.copy(pistes = pleine.pistes.drop(1)), "neuf"))
    }
}
