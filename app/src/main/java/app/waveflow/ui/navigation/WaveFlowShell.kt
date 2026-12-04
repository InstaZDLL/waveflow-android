package app.waveflow.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldLayout
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import app.waveflow.ui.player.MiniPlayer
import app.waveflow.ui.player.MiniPlayerActions
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La composition de la coquille pour la fenêtre où elle est posée, relue à
 * chaque changement de taille ou de posture : une rotation, un pliable qu'on
 * déplie, une fenêtre partagée. Elle change ce qui est affiché, pas la pile de
 * navigation, que le `NavHost` tient à part.
 *
 * La classe de fenêtre et la posture viennent de `currentWindowAdaptiveInfoV2`,
 * la hauteur de la taille réelle de la fenêtre (voir [showsPlaybackPanel]). La
 * posture « sur table » n'est pas lue : rien n'en dépend (section 2.4 du plan).
 */
@Composable
fun currentShellLayout(hasTrack: Boolean, panelHidden: Boolean): ShellLayout {
    val adaptatif = currentWindowAdaptiveInfoV2()
    val fenetre = LocalWindowInfo.current.containerDpSize
    val density = LocalDensity.current
    val sens = LocalLayoutDirection.current
    val charnieres = adaptatif.windowPosture.hingeList
        .filter { it.isVertical && it.isSeparating }
        .map { charniere ->
            val gauche = with(density) { charniere.bounds.left.toDp() }
            val droite = with(density) { charniere.bounds.right.toDp() }
            verticalHingeFromLeft(left = gauche, right = droite, windowWidth = fenetre.width, layoutDirection = sens)
        }
    return shellLayout(ShellWindow(adaptatif.windowSizeClass, fenetre, charnieres), hasTrack, panelHidden)
}

/**
 * La composition de la coquille dans [window] : la navigation, puis le
 * panneau, que la règle place en connaissant la largeur réelle du rail
 * ([railOuterWidth] : la police courante et le bord du système qu'il évite).
 * Sans rail, le panneau n'a pas sa place : la largeur passée ne compte pas.
 */
@Composable
internal fun shellLayout(window: ShellWindow, hasTrack: Boolean, panelHidden: Boolean): ShellLayout {
    val navigation = navigationSuiteTypeFor(window.sizeClass)
    val rail = if (navigation == NavigationSuiteType.NavigationRail) railOuterWidth() else RAIL_MIN_WIDTH
    return ShellLayout(
        navigation = navigation,
        panel = playbackPanel(window, hasTrack = hasTrack, hidden = panelHidden, railWidth = rail),
    )
}

/**
 * La coquille de l'application, celle du prototype : la navigation, la page,
 * et la lecture, selon [layout].
 *
 * - **Le dock**, sous 600 dp de large : le mini-lecteur et la barre de
 *   navigation d'un seul tenant, sur le fond levé ;
 * - **le rail**, au-delà : la navigation et les réglages à gauche, le
 *   mini-lecteur seul au pied de la page ;
 * - **le panneau de lecture**, quand la fenêtre en a la place
 *   ([playbackPanel]) : il porte la lecture, et le mini-lecteur s'efface.
 *   La coquille lui fait sa place ; [panel] le compose dedans.
 *
 * `NavigationSuiteScaffoldLayout` place la navigation (en bas ou au bord de
 * début) ; le dock et le rail restent ceux de Sonic. **La page s'arrête
 * au-dessus du dock** et du mini-lecteur : rien ne passe dessous, ni la fin
 * d'une liste ni une Snackbar posée par [page].
 *
 * @param showPlayback faux sous le lecteur plein écran, qui recouvre la
 *   coquille : inutile d'y composer le mini-lecteur ou le panneau, ni de les
 *   redessiner aux tics de position. Le panneau garde sa place, vide.
 * @param panel le panneau de lecture, composé dans la place que la coquille
 *   lui fait : il reçoit sa largeur dans le `Modifier`. `MainActivity` y met
 *   [PlaybackPanel].
 * @param page la page, qui reçoit les bords du système qu'elle doit encore
 *   éviter : le dock, le rail et le panneau prennent les leurs.
 */
@Composable
fun WaveFlowShell(
    layout: ShellLayout,
    selectedTab: TopLevelDestination?,
    onSelectTab: (TopLevelDestination) -> Unit,
    onOpenSettings: () -> Unit,
    onShowPanel: () -> Unit,
    player: PlayerUiState,
    playerActions: MiniPlayerActions,
    showPlayback: Boolean,
    panel: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    page: @Composable (insets: WindowInsets) -> Unit,
) {
    val colors = WaveFlowTheme.colors
    val panneau = layout.panel
    // Le panneau, à côté, porte déjà la lecture.
    val lecteur = player.takeIf { showPlayback && !panneau.shown }
    Box(modifier.fillMaxSize().background(colors.canvas)) {
        NavigationSuiteScaffoldLayout(
            navigationSuite = {
                if (layout.rail) {
                    SonicRail(
                        selected = selectedTab,
                        onSelect = onSelectTab,
                        onOpenSettings = onOpenSettings,
                        onShowPanel = onShowPanel.takeIf { panneau.possible && !panneau.shown },
                        modifier = Modifier.background(colors.raised),
                    )
                } else {
                    Dock(player = lecteur, actions = playerActions) {
                        SonicNavigationBar(selected = selectedTab, onSelect = onSelectTab)
                    }
                }
            },
            navigationSuiteType = layout.navigation,
        ) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f)) { page(pageInsets(layout)) }
                    // À côté du rail, le mini-lecteur seul, au pied de la page.
                    if (layout.rail) Dock(player = lecteur, actions = playerActions, navigationBar = null)
                }
                panneau.width?.let { largeur ->
                    // L'épaisseur de la charnière, à fond nu : ni la page ni le
                    // panneau ne passent dessous.
                    if (panneau.hingeWidth > 0.dp) Spacer(Modifier.width(panneau.hingeWidth))
                    if (showPlayback) {
                        panel(Modifier.width(largeur))
                    } else {
                        Spacer(Modifier.width(largeur).fillMaxHeight().background(colors.raised))
                    }
                }
            }
        }
    }
}

/**
 * Le dock : le mini-lecteur, et sous lui, d'un seul tenant, la barre de
 * navigation du téléphone : un fond, aucune marge en double.
 *
 * Sans barre ([navigationBar] nul : le rail porte la navigation), il s'écarte
 * lui-même de la barre du système. Sans morceau, il ne garde que la barre ;
 * sans morceau ni barre (ou [player] nul : le panneau porte la lecture, ou le
 * lecteur plein écran le recouvre), il ne garde que l'écart de la barre du
 * système, pour que la fin de la page n'y passe pas dessous.
 */
@Composable
private fun Dock(
    player: PlayerUiState?,
    actions: MiniPlayerActions,
    navigationBar: (@Composable () -> Unit)?,
) {
    if (player?.track == null && navigationBar == null) {
        Spacer(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(WaveFlowTheme.colors.raised)
            // Le fond court d'un bord à l'autre ; le contenu évite une barre du
            // système posée sur le côté, ou une encoche. À côté du rail, qui
            // tient déjà le bord de début, il n'évite que la fin et le bas ; sur
            // un téléphone, la barre de navigation garde le bas pour elle.
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(
                    if (navigationBar == null) {
                        WindowInsetsSides.Bottom + WindowInsetsSides.End
                    } else {
                        WindowInsetsSides.Horizontal
                    },
                ),
            ),
    ) {
        if (player != null) MiniPlayer(state = player, actions = actions)
        navigationBar?.invoke()
    }
}

/**
 * Ce que la page évite des bords du système : la barre d'état en haut, et sur
 * les côtés ce que le dock, le rail ou le panneau ne tiennent pas déjà. Le rail
 * tient le bord de début ; le panneau, quand il est là, celui de fin.
 */
@Composable
private fun pageInsets(layout: ShellLayout): WindowInsets {
    val cotes = when {
        !layout.rail -> WindowInsetsSides.Horizontal
        layout.panel.shown -> null
        else -> WindowInsetsSides.End
    }
    val bords = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return bords.only(cotes?.let { WindowInsetsSides.Top + it } ?: WindowInsetsSides.Top)
}
