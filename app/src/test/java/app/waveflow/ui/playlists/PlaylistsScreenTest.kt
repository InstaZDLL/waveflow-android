package app.waveflow.ui.playlists

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.waveflow.model.Playlist
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.song
import app.waveflow.testing.texteEntier
import app.waveflow.ui.navigation.LibraryTab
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
 * La liste des playlists, une vue de la bibliothèque de Sonic : le même
 * sélecteur que les autres vues, et « Nouvelle playlist » à la place du tri.
 * `NATIVE` pour que le texte se mesure (la police doublée).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PlaylistsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val route = Playlist(id = 1L, name = "Route")
    private val nuit = Playlist(id = 2L, name = "Nuit")
    private val lue = PlaylistsUiState(
        isLoading = false,
        playlists = listOf(route, nuit),
        songsByPlaylist = mapOf(1L to listOf(song(id = 1L), song(id = 2L))),
    )

    private val ouvertes = mutableListOf<Playlist>()
    private val creees = mutableListOf<String>()
    private val vues = mutableListOf<LibraryTab>()

    private val estUnOnglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun afficher(state: PlaylistsUiState = lue) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistsScreen(
                    state = state,
                    onSelectTab = { vues += it },
                    onPlaylistClick = { ouvertes += it },
                    onCreatePlaylist = { creees += it },
                )
            }
        }
    }

    @Test
    fun `l'en-tete est celui de la bibliotheque, la pastille des playlists ouverte`() {
        afficher()

        compose.onNode(hasText("Bibliothèque") and isHeading()).assertExists()
        compose.onNode(hasText("Playlists") and estUnOnglet).assertIsSelected()

        compose.onNode(hasText("Albums") and estUnOnglet).performClick()
        assertEquals(listOf(LibraryTab.Albums), vues)
    }

    @Test
    fun `chaque playlist dit son compte, et s'ouvre d'un appui`() {
        afficher()

        compose.onNodeWithText("2 playlists").assertExists()
        compose.onNodeWithText("2 titres").assertExists()
        compose.onNodeWithText("0 titre").assertExists()

        compose.onNodeWithText("Nuit").performClick()
        assertEquals(listOf(nuit), ouvertes)
    }

    @Test
    fun `nouvelle playlist est une action, a cote du compte`() {
        afficher()

        // On s'arrête au seuil de la boîte : un champ de saisie dans une
        // boîte de dialogue ne laisse jamais Robolectric au repos, horloge
        // figée ou non (AppNotIdleException). La boîte elle-même, inchangée
        // depuis le lot des playlists, s'éprouve à l'émulateur.
        compose.onNodeWithText("Nouvelle playlist").assertHasClickAction()
        assertEquals(emptyList<String>(), creees)
    }

    @Test
    fun `sans playlist, la page le dit et propose toujours d'en creer une`() {
        afficher(PlaylistsUiState(isLoading = false))

        compose.onNodeWithText("Aucune playlist.").assertExists()
        compose.onNodeWithText("Nouvelle playlist").assertExists()
    }

    @Test
    fun `pendant la lecture, ni compte ni creation, mais l'attente`() {
        afficher(PlaylistsUiState())

        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        compose.onAllNodesWithText("Nouvelle playlist").assertCountEquals(0)
        // Le sélecteur reste : on peut changer de vue sans attendre.
        compose.onNode(hasText("Playlists") and estUnOnglet).assertIsSelected()
    }

    @Test
    fun `une base illisible le dit, sans proposer une creation qui echouerait de meme`() {
        afficher(PlaylistsUiState(isLoading = false, errorMessage = "Base illisible"))

        compose.onNodeWithText("Les playlists n'ont pas pu être lues.").assertExists()
        compose.onAllNodesWithText("Nouvelle playlist").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee, nouvelle playlist se lit entiere`() {
        afficher()

        assertTrue(compose.onAllNodesWithText("Nouvelle playlist", useUnmergedTree = true)[0].texteEntier())
    }
}
