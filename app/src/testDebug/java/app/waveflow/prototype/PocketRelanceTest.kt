package app.waveflow.prototype

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.waveflow.model.Library
import app.waveflow.ui.home.HomeUiState
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.playlists.PlaylistsUiState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Une bibliothèque qui n'a pas pu être lue se relit d'un appui, partout où
 * l'échec se dit : l'accueil, la bibliothèque, la page d'un album — comme
 * `LibraryStateContainer` en production.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PocketRelanceTest {

    @get:Rule
    val compose = createComposeRule()

    private var relances = 0
    private val enPanne = Library(isLoading = false, errorMessage = "Accès refusé")

    private fun afficher(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { WaveFlowTheme { PocketTheme(dark = true) { content() } } }
    }

    @Test
    fun `l'accueil en echec propose de relire la bibliotheque`() {
        afficher {
            PocketHome(
                state = HomeUiState(isLoading = false),
                library = enPanne,
                player = PlayerUiState(),
                actions = HomeActions({ _, _ -> }, {}, {}, {}, {}, {}, onRetry = { relances++ }),
            )
        }

        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, relances)
    }

    @Test
    fun `la bibliotheque en echec propose de la relire`() {
        afficher {
            PocketLibrary(
                library = enPanne,
                playlists = PlaylistsUiState(isLoading = false),
                player = PlayerUiState(),
                category = LibraryCategory.Albums,
                onCategory = {},
                actions = LibraryActions({ _, _ -> }, {}, {}, {}, { emptyList() }, onRetry = { relances++ }),
            )
        }

        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, relances)
    }

    @Test
    fun `la page d'un album en echec propose de relire la bibliotheque`() {
        afficher {
            PageDeCollection(
                page = Page.Album(7L),
                library = enPanne,
                playlists = PlaylistsUiState(isLoading = false),
                player = PlayerUiState(),
                verbs = verbes,
                menu = { emptyList() },
                onBack = {},
            )
        }

        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, relances)
    }

    @Test
    fun `une playlist que la base n'a pas pu lire ne promet pas de relance`() {
        afficher {
            PageDeCollection(
                page = Page.Playlist(1L),
                library = Library(isLoading = false),
                playlists = PlaylistsUiState(isLoading = false, errorMessage = "Impossible de lire les playlists."),
                player = PlayerUiState(),
                verbs = verbes,
                menu = { emptyList() },
                onBack = {},
            )
        }

        compose.onNodeWithText("Cette page n'a pas pu être lue.").assertExists()
        compose.onAllNodesWithText("Réessayer").assertCountEquals(0)
    }

    private val verbes
        get() = PocketVerbs({ _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, onRetryLibrary = { relances++ })
}
