package app.waveflow.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import app.waveflow.model.Library
import app.waveflow.model.Song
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
 * La bibliothèque de Sonic telle que l'utilisateur et le lecteur d'écran la
 * voient : le sélecteur, le tri, la file qu'un appui lance. `NATIVE` pour que
 * le texte se mesure (la police doublée).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class LibraryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val songs = listOf(
        song(id = 1L, title = "Aube", artist = "Zoé", artistId = 10L, albumId = 100L, addedAtMs = 10L),
        song(id = 2L, title = "Brume", artist = "Alba", artistId = 20L, albumId = 200L, addedAtMs = 30L),
        song(id = 3L, title = "Ciel", artist = "Alba", artistId = 20L, albumId = 300L, addedAtMs = 20L),
    )

    private var ouverte: LibraryTab? = null
    private var relances = 0
    private var file: List<Song>? = null
    private var lancee: Song? = null

    private fun poser(tab: LibraryTab, library: Library = Library(isLoading = false, songs = songs)) {
        compose.setContent { Ecran(tab, library) }
    }

    @Composable
    private fun Ecran(tab: LibraryTab, library: Library) {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            LibraryScreen(
                etat = EtatDeLaBibliotheque(listes = ListesMelees(library)),
                tab = tab,
                nowPlayingMediaId = null,
                actions = LibraryActions(
                    onSelectTab = { ouverte = it },
                    onPlay = { queue, song ->
                        file = queue
                        lancee = song
                    },
                    onOpenAlbum = {},
                    onOpenArtist = {},
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onRetry = { relances++ },
                ),
            )
        }
    }

    @Test
    fun `apres la mort du processus, la position dans les titres revient une fois la bibliotheque relue`() {
        val beaucoup = Library(isLoading = false, songs = (10L..89L).map { song(id = it, title = "Titre $it") })
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var relue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la page s'ouvre avant que le MediaStore soit relu, comme
            // après la mort du processus : `LibraryStore` repart d'une
            // bibliothèque en cours de lecture.
            val recreee = remember { ++compositions } > 1
            Ecran(LibraryTab.Songs, if (recreee && !relue) Library(isLoading = true) else beaucoup)
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToKey("titre-70")
        compose.onNodeWithText("Titre 70").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        relue = true
        compose.waitForIdle()

        compose.onNodeWithText("Titre 70").assertIsDisplayed()
    }

    @Test
    fun `la bibliotheque en echec propose de la relire`() {
        poser(LibraryTab.Albums, Library(isLoading = false, errorMessage = "Accès refusé"))

        compose.onNodeWithText("La bibliothèque n'a pas pu être lue.").assertExists()
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, relances)
    }

    private val estUnOnglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test
    fun `les pastilles sont des onglets, l'ouverte annoncee selectionnee`() {
        poser(LibraryTab.Artists)

        compose.onNode(hasText("Bibliothèque") and isHeading()).assertExists()
        compose.onNode(hasText("Artistes") and estUnOnglet).assertIsSelected()
        compose.onNode(hasText("Albums") and estUnOnglet)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun `toucher une pastille ouvre sa vue, le serveur compris`() {
        poser(LibraryTab.Songs)

        // Six pastilles depuis les favoris : la dernière déborde de l'écran.
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .performScrollToNode(hasText("Serveur") and estUnOnglet)
        compose.onNode(hasText("Serveur") and estUnOnglet).performClick()

        assertEquals(LibraryTab.Server, ouverte)
    }

    @Test
    fun `un appui sur un titre lance la liste dans l'ordre affiche`() {
        poser(LibraryTab.Songs)

        compose.onNode(hasText("Titre") and hasClickAction()).performClick()
        compose.onNodeWithText("Ajout récent").performClick()
        compose.onNodeWithText("Aube").performClick()

        // Par ajout : Brume (30), Ciel (20), Aube (10).
        assertEquals(listOf(2L, 3L, 1L), file?.map { it.id })
        assertEquals(1L, lancee?.id)
    }

    @Test
    fun `le compte et le tri attendent que la bibliotheque soit lue`() {
        poser(LibraryTab.Songs, Library(isLoading = true))

        compose.onNodeWithText("Lecture de la bibliothèque…", substring = true).assertExists()
        compose.onNode(hasText("Titre") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee chaque pastille s'atteint et se lit entiere`() {
        poser(LibraryTab.Albums)

        for (tab in LIBRARY_SELECTOR) {
            // Les pastilles défilent : celles qui débordent de l'écran
            // s'atteignent sous le doigt, comme au lecteur d'écran.
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
                .performScrollToNode(hasText(tab.label) and estUnOnglet)
            compose.onNode(hasText(tab.label) and estUnOnglet).assertIsDisplayed()
            assertTrue(
                "« ${tab.label} » coupée",
                compose.onAllNodesWithText(tab.label, useUnmergedTree = true)[0].texteEntier(),
            )
        }
    }
}
