package app.waveflow.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.model.ThemeChoice
import app.waveflow.model.search
import app.waveflow.testing.song
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La recherche de Sonic, telle que l'utilisateur et le lecteur d'écran la
 * voient : l'appareil d'abord, puis le serveur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SearchScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val library = Library(
        isLoading = false,
        songs = listOf(
            song(id = 1L, title = "Nuit blanche", artist = "Zoé", artistId = 10L, album = "Été", albumId = 100L),
            song(id = 2L, title = "Nuit noire", artist = "Alba", artistId = 20L, album = "Mer", albumId = 200L),
            song(id = 3L, title = "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 200L),
        ),
    )

    private var file: List<Song>? = null
    private var lancee: Song? = null
    private var serveur = 0

    /** La recherche, sa requête tenue comme le fait `SearchViewModel`. */
    private fun poser(depart: String = "", onSearchOnServer: (() -> Unit)? = null) {
        compose.setContent {
            var requete by remember { mutableStateOf(depart) }
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                SearchScreen(
                    query = requete,
                    results = library.search(requete),
                    nowPlayingId = null,
                    onQueryChange = { requete = it },
                    onPlay = { queue, song ->
                        file = queue
                        lancee = song
                    },
                    onOpenAlbum = {},
                    onOpenArtist = {},
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onSearchOnServer = onSearchOnServer,
                )
            }
        }
    }

    @Test
    fun `arrive sur une recherche vide, le champ prend la frappe`() {
        poser()

        compose.onNode(hasText("Recherche") and isHeading()).assertExists()
        compose.onNodeWithContentDescription("Rechercher").assert(isFocused())
        compose.onNodeWithText("Cherchez un titre, un album ou un artiste.", substring = true).assertExists()
    }

    @Test
    fun `les titres trouves se lisent a partir de celui touche`() {
        poser()

        compose.onNodeWithContentDescription("Rechercher").performTextInput("nuit")
        compose.onNode(hasText("Titres · 2") and isHeading()).assertExists()
        compose.onNodeWithText("Nuit noire").performClick()

        assertEquals(listOf(1L, 2L), file?.map { it.id })
        assertEquals(2L, lancee?.id)
    }

    @Test
    fun `effacer vide la requete et ramene l'invite`() {
        poser(depart = "nuit")

        compose.onNodeWithContentDescription("Effacer la recherche").performClick()

        compose.onNodeWithText("Cherchez un titre, un album ou un artiste.", substring = true).assertExists()
    }

    @Test
    fun `rien sur l'appareil et un serveur connecte, on peut chercher sur le serveur`() {
        poser(depart = "zzz", onSearchOnServer = { serveur++ })

        compose.onNodeWithText("Aucun résultat pour « zzz ».", substring = true).assertExists()
        compose.onNode(hasText("Chercher sur le serveur") and hasClickAction()).performClick()

        assertEquals(1, serveur)
    }

    @Test
    fun `sans serveur connecte, aucune promesse de serveur`() {
        poser(depart = "zzz", onSearchOnServer = null)

        compose.onNodeWithText("Aucun résultat pour « zzz ».", substring = true).assertExists()
        compose.onNodeWithText("Chercher sur le serveur").assertDoesNotExist()
    }

    @Test
    fun `l'appareil repond, le serveur n'est pas propose`() {
        poser(depart = "alba", onSearchOnServer = { serveur++ })

        compose.onNodeWithText("Chercher sur le serveur").assertDoesNotExist()
        compose.onNode(hasText("Albums · 1") and isHeading()).assertExists()
    }

    @Test
    fun `une recherche deja tapee ne reprend pas le clavier`() {
        poser(depart = "nuit")

        compose.onNodeWithContentDescription("Rechercher").assert(isFocused().not())
    }
}
