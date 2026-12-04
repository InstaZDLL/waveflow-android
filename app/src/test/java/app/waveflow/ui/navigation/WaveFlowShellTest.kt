package app.waveflow.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.TrackSource
import app.waveflow.testing.texteEntier
import app.waveflow.ui.player.LyricsUiState
import app.waveflow.ui.player.MiniPlayerActions
import app.waveflow.ui.player.NowPlayingScreenTest
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La coquille dans la fenêtre où elle est posée : le dock du téléphone, le rail
 * des fenêtres moyennes, le panneau de lecture des grandes, et ce que TalkBack
 * en lit. La composition vient de [currentShellLayout] sur la taille réelle de
 * la fenêtre de test, comme dans `MainActivity`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class WaveFlowShellTest {

    @get:Rule
    val compose = createComposeRule()

    private val appels = mutableListOf<String>()

    private val actions = MiniPlayerActions(
        onExpand = { appels += "ouvrir" },
        onTogglePlayPause = { appels += "lecture" },
        onSkipNext = { appels += "suivant" },
        onSkipPrevious = { appels += "précédent" },
    )

    private val charge = PlayerUiState(
        track = PlayingTrack(
            mediaId = "local:1",
            title = "Résonance",
            artist = "Bruit de Fond",
            album = "Écho",
            artworkUri = null,
            localSongId = 1L,
            source = TrackSource.Local,
        ),
    )

    private fun afficher(player: PlayerUiState = charge, lecture: Boolean = true) {
        compose.setContent { Coquille(player, lecture) }
    }

    @Composable
    private fun Coquille(player: PlayerUiState, lecture: Boolean) {
        var masque by remember { mutableStateOf(false) }
        WaveFlowTheme {
            WaveFlowShell(
                layout = currentShellLayout(hasTrack = player.track != null, panelHidden = masque),
                selectedTab = TopLevelDestination.Home,
                onSelectTab = { appels += "onglet ${it.label}" },
                onOpenSettings = { appels += "réglages" },
                onShowPanel = { masque = false },
                player = player,
                playerActions = actions,
                showPlayback = lecture,
                panel = { largeur -> Panneau(player, onHide = { masque = true }, modifier = largeur) },
            ) { insets ->
                Box(Modifier.fillMaxSize().windowInsetsPadding(insets).testTag(PAGE))
            }
        }
    }

    /** Le panneau tel que `MainActivity` le compose dans la place que la coquille lui fait. */
    @Composable
    private fun Panneau(player: PlayerUiState, onHide: () -> Unit, modifier: Modifier) {
        PlaybackPanel(
            state = player,
            actions = NowPlayingScreenTest.ACTIONS,
            lyrics = LyricsUiState(),
            onExpand = actions.onExpand,
            onOpenQueue = {},
            onHide = onHide,
            modifier = modifier,
        )
    }

    private val onglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val groupe = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)

    /** Le mini-lecteur : le seul nœud que son appui ouvre et qui n'est pas la pochette du panneau. */
    private fun miniLecteur(): SemanticsNodeInteraction = compose.onNode(
        SemanticsMatcher("le mini-lecteur") { node ->
            node.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Ouvrir le lecteur" &&
                node.config.getOrElseNullable(SemanticsActions.CustomActions) { null } != null
        },
    )

    private fun miniLecteurs() = compose.onAllNodes(
        SemanticsMatcher("le mini-lecteur") { node ->
            node.config.getOrElseNullable(SemanticsActions.CustomActions) { null }
                ?.any { it.label == "Morceau précédent" } == true
        },
    )

    private fun pageAuDessusDe(noeud: SemanticsNodeInteraction) {
        val page = compose.onNodeWithTag(PAGE).getUnclippedBoundsInRoot()
        val dessous = noeud.getUnclippedBoundsInRoot()
        assertTrue("la page (${page.bottom}) passe sous le mini-lecteur (${dessous.top})", page.bottom <= dessous.top)
    }

    // --- Le dock ---

    @Test
    fun `sur un telephone, le dock porte trois onglets que TalkBack lit comme tels`() {
        afficher()

        compose.onAllNodes(onglet and hasParent(groupe)).assertCountEquals(3)
        compose.onNodeWithText("Accueil").assert(onglet).assertIsSelected()
        compose.onNodeWithText("Bibliothèque").assertIsNotSelected().performClick()

        assertEquals(listOf("onglet Bibliothèque"), appels)
    }

    @Test
    fun `sur un telephone, les reglages ne sont pas dans la coquille`() {
        // Le salut de l'accueil les porte, à côté du dock.
        afficher()

        compose.onNodeWithContentDescription("Réglages").assertDoesNotExist()
        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
    }

    @Test
    fun `la page s'arrete au-dessus du dock`() {
        afficher()

        pageAuDessusDe(miniLecteur())
    }

    @Test
    fun `sans morceau, le dock ne garde que la barre et la page s'arrete au-dessus`() {
        afficher(PlayerUiState())

        miniLecteurs().assertCountEquals(0)
        pageAuDessusDe(compose.onNodeWithText("Accueil"))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a police doublee, les etiquettes du dock tiennent entieres`() {
        afficher()

        TopLevelDestination.entries.forEach { destination ->
            assertTrue(
                destination.label,
                compose.onNodeWithText(destination.label, useUnmergedTree = true).texteEntier(),
            )
        }
        pageAuDessusDe(miniLecteur())
    }

    // --- Le rail ---

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun `une fenetre moyenne a le rail, les reglages a son pied, et le mini-lecteur sous la page`() {
        afficher()

        compose.onAllNodes(onglet and hasParent(groupe)).assertCountEquals(3)
        compose.onNodeWithText("Accueil").assertIsSelected()
        compose.onNodeWithContentDescription("Réglages").performClick()
        assertEquals(listOf("réglages"), appels)
        // Pas de panneau à cette largeur, rien à rouvrir.
        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
        compose.onNodeWithContentDescription("Afficher le panneau de lecture").assertDoesNotExist()
        pageAuDessusDe(miniLecteur())
    }

    @Test
    @Config(qualifiers = "w915dp-h411dp-xhdpi")
    fun `un telephone en paysage a le rail, et pas de panneau, trop bas`() {
        afficher()

        compose.onNodeWithContentDescription("Réglages").assertExists()
        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
        miniLecteurs().assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi", fontScale = 2.0f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a police doublee, les etiquettes du rail tiennent entieres`() {
        afficher()

        TopLevelDestination.entries.forEach { destination ->
            assertTrue(
                destination.label,
                compose.onNodeWithText(destination.label, useUnmergedTree = true).texteEntier(),
            )
        }
        compose.onNodeWithContentDescription("Réglages").assertExists()
    }

    // --- Le panneau de lecture ---

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `une tablette en paysage a le panneau, et le mini-lecteur s'efface`() {
        afficher()

        compose.onNodeWithText("EN PAUSE").assert(isHeading())
        compose.onNodeWithContentDescription("Pochette").performClick()
        assertEquals(listOf("ouvrir"), appels)
        miniLecteurs().assertCountEquals(0)
        compose.onAllNodesWithText("Résonance").assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `masque, le panneau rend le mini-lecteur, et le rail sait le rouvrir`() {
        afficher()

        compose.onNodeWithContentDescription("Masquer le panneau").performClick()

        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
        miniLecteurs().assertCountEquals(1)
        compose.onNodeWithContentDescription("Afficher le panneau de lecture").performClick()

        compose.onNodeWithContentDescription("Masquer le panneau").assertExists()
        miniLecteurs().assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `sous le lecteur plein ecran, ni panneau ni mini-lecteur ne se composent`() {
        // Recouverts, ils se redessineraient à chaque tic de position.
        afficher(lecture = false)

        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
        compose.onAllNodesWithText("Résonance").assertCountEquals(0)
        miniLecteurs().assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `sans morceau, ni panneau ni rien a rouvrir`() {
        afficher(PlayerUiState())

        compose.onNodeWithContentDescription("Masquer le panneau").assertDoesNotExist()
        compose.onNodeWithContentDescription("Afficher le panneau de lecture").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Morceau suivant").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `a cote d'une charniere epaisse, la page s'arrete a son bord de debut`() {
        // Un écran double déplié : la charnière de 620 à 640 dp, le panneau
        // sur le volet qui la suit. La composition est donnée telle que
        // `playbackPanel` la rend pour cette charnière.
        val layout = ShellLayout(
            navigation = NavigationSuiteType.NavigationRail,
            panel = PlaybackPanel(possible = true, width = 640.dp, hingeWidth = 20.dp),
        )
        compose.setContent {
            WaveFlowTheme {
                WaveFlowShell(
                    layout = layout,
                    selectedTab = TopLevelDestination.Home,
                    onSelectTab = {},
                    onOpenSettings = {},
                    onShowPanel = {},
                    player = charge,
                    playerActions = actions,
                    showPlayback = true,
                    panel = { largeur -> Panneau(charge, onHide = {}, modifier = largeur.testTag(PANNEAU)) },
                ) { insets ->
                    Box(Modifier.fillMaxSize().windowInsetsPadding(insets).testTag(PAGE))
                }
            }
        }

        assertEquals(620.dp, compose.onNodeWithTag(PAGE).getUnclippedBoundsInRoot().right)
        // Le panneau reçoit la largeur que la coquille lui fait, après la charnière.
        val panneau = compose.onNodeWithTag(PANNEAU).getUnclippedBoundsInRoot()
        assertEquals(640.dp, panneau.right - panneau.left)
        assertEquals(640.dp, panneau.left)
    }

    /** La composition que la coquille tire de [window], dans une vraie composition : le rail y est mesuré. */
    private fun composition(window: ShellWindow): ShellLayout {
        var vu: ShellLayout? = null
        compose.setContent { WaveFlowTheme { vu = shellLayout(window, hasTrack = true, panelHidden = false) } }
        compose.waitForIdle()
        return checkNotNull(vu)
    }

    private fun fenetreAvecCharniere(largeur: Dp, hauteur: Dp, charniere: Dp) = ShellWindow(
        sizeClass = WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(
            widthDp = largeur.value,
            heightDp = hauteur.value,
        ),
        size = DpSize(largeur, hauteur),
        hinges = listOf(VerticalHinge(start = charniere, end = charniere)),
    )

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 2.0f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a police doublee, le rail elargi ne laisse plus sa place a la page avant la charniere`() {
        // 408 dp suffisent à un rail de 88 dp et une page de 320 ; à police
        // doublée, « Bibliothèque » élargit le rail, et la page n'aurait plus
        // ses 320 dp.
        val vu = composition(fenetreAvecCharniere(1_280.dp, 800.dp, charniere = 408.dp))

        assertFalse(vu.panel.possible)
    }

    @Test
    @Config(qualifiers = "w841dp-h701dp-xhdpi")
    fun `un pliable deplie, a police normale, garde son panneau a cote du rail`() {
        // Un Pixel Fold déplié : la charnière à 420 dp, 332 dp de page à côté
        // d'un rail de 88 dp.
        val vu = composition(fenetreAvecCharniere(841.dp, 701.dp, charniere = 420.dp))

        assertEquals(PlaybackPanel(possible = true, width = 421.dp, hingeWidth = 0.dp), vu.panel)
    }

    private companion object {
        const val PAGE = "page"
        const val PANNEAU = "panneau"
    }
}
