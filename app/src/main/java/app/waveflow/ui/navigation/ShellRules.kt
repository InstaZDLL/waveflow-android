package app.waveflow.ui.navigation

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_MEDIUM_LOWER_BOUND

/*
 * Les règles de la coquille de Sonic Editorial, section 2.4 de
 * `docs/design/integration-sonic-editorial.md` : où va la navigation, et quand
 * le panneau de lecture a sa place. Des fonctions pures, sans composition :
 * la coquille ([WaveFlowShell]) les lit, les tests les éprouvent sur les cas du
 * tableau de 2.4.
 */

/**
 * La navigation d'une fenêtre : le rail dès 600 dp de large, le dock (la
 * barre du bas, mini-lecteur compris) en dessous.
 *
 * **La largeur seule décide**, quelle que soit la hauteur et quelle que soit la
 * posture. `NavigationSuiteScaffoldDefaults.navigationSuiteType` n'est pas
 * pris : il rend une barre du bas à une fenêtre large mais basse (un téléphone
 * en paysage, 915 × 411 dp) ou posée « sur table », et le dock y prendrait en
 * hauteur ce qui manque le plus.
 */
fun navigationSuiteTypeFor(windowSizeClass: WindowSizeClass): NavigationSuiteType =
    if (windowSizeClass.isWidthAtLeastBreakpoint(WIDTH_DP_MEDIUM_LOWER_BOUND)) {
        NavigationSuiteType.NavigationRail
    } else {
        NavigationSuiteType.NavigationBar
    }

/**
 * La fenêtre a la place du panneau de lecture : la largeur étendue de Material
 * (840 dp et plus), et au moins [PLAYBACK_PANEL_MIN_HEIGHT] de haut.
 *
 * La hauteur se lit sur la taille réelle de la fenêtre ([windowHeight]), et non
 * sur sa classe : une classe de hauteur ne donne que la borne basse de sa
 * tranche (480 dp pour toute fenêtre de 480 à 899 dp), d'où l'on ne peut pas
 * tirer un seuil à 560.
 */
fun showsPlaybackPanel(windowSizeClass: WindowSizeClass, windowHeight: Dp): Boolean =
    windowSizeClass.isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND) &&
        windowHeight >= PLAYBACK_PANEL_MIN_HEIGHT

/**
 * La composition de la coquille dans une fenêtre : où va la navigation et quel
 * panneau de lecture a sa place.
 */
data class ShellLayout(val navigation: NavigationSuiteType, val panel: PlaybackPanel) {
    val rail: Boolean get() = navigation == NavigationSuiteType.NavigationRail
}

/**
 * Le panneau de lecture d'une fenêtre.
 *
 * @property possible la fenêtre a sa place et un morceau est chargé : le rail
 *   propose de le rouvrir quand il est masqué.
 * @property width sa largeur s'il est affiché, `null` sinon (fenêtre trop
 *   étroite ou trop basse, rien de chargé, panneau masqué).
 * @property hingeWidth l'épaisseur de la charnière qu'il suit, quand il est
 *   affiché à côté d'une charnière qui en a une (celle d'un écran double, qui
 *   n'a pas de pixels) ; `0.dp` sinon. La coquille la laisse vide entre la
 *   page et le panneau : la page s'arrête au bord de début de la charnière.
 */
data class PlaybackPanel(val possible: Boolean, val width: Dp?, val hingeWidth: Dp = 0.dp) {
    val shown: Boolean get() = width != null
}

/**
 * Une charnière verticale qui sépare l'écran d'un pliable, de [start] à [end],
 * mesurés depuis le bord de début de la fenêtre (la gauche, sauf en écriture
 * de droite à gauche).
 */
data class VerticalHinge(val start: Dp, val end: Dp)

/**
 * La charnière dont `WindowLayoutInfo` donne les bornes [left] et [right],
 * comptées depuis la gauche de la fenêtre, comptée depuis son bord de début :
 * la droite, en écriture de droite à gauche.
 */
fun verticalHingeFromLeft(left: Dp, right: Dp, windowWidth: Dp, layoutDirection: LayoutDirection): VerticalHinge =
    if (layoutDirection == LayoutDirection.Ltr) {
        VerticalHinge(start = left, end = right)
    } else {
        VerticalHinge(start = windowWidth - right, end = windowWidth - left)
    }

/**
 * La règle du panneau (`playbackPanel` du plan) : [showsPlaybackPanel], un
 * morceau chargé, et le panneau pas masqué.
 * [windowSize] est la taille réelle de la fenêtre, en dp.
 *
 * Il se place **hors de la charnière**. Une charnière verticale qui sépare
 * l'écran dans la fenêtre : le panneau prend tout le volet qui la suit, de la
 * charnière au bord de fin, plutôt que de se poser à cheval sur elle, et la
 * page garde l'autre volet, jusqu'au bord de début de la charnière : son
 * épaisseur ([PlaybackPanel.hingeWidth]) n'est ni à la page ni au panneau.
 * Un volet plus étroit que [PLAYBACK_PANEL_WIDTH] ne le porte pas : pas de
 * panneau, le mini-lecteur au pied de la page. Sur un
 * pliable, la charnière tombe au milieu d'une fenêtre d'au moins 840 dp : ce
 * second cas ne s'y présente pas.
 *
 * @param hinges les charnières verticales qui séparent l'écran ; les autres
 *   (un pliable posé à plat, une charnière horizontale « sur table ») ne
 *   comptent pas.
 */
fun playbackPanel(
    windowSizeClass: WindowSizeClass,
    windowSize: DpSize,
    hasTrack: Boolean,
    hidden: Boolean,
    hinges: List<VerticalHinge> = emptyList(),
): PlaybackPanel {
    val windowWidth = windowSize.width
    val charniere = hinges.filter { it.end > 0.dp && it.end < windowWidth }.maxByOrNull { it.end }
    val largeur = charniere?.let { windowWidth - it.end } ?: PLAYBACK_PANEL_WIDTH
    val possible = showsPlaybackPanel(windowSizeClass, windowSize.height) &&
        hasTrack &&
        largeur >= PLAYBACK_PANEL_WIDTH
    val affiche = possible && !hidden
    return PlaybackPanel(
        possible = possible,
        width = largeur.takeIf { affiche },
        hingeWidth = charniere?.takeIf { affiche }?.let { it.end - it.start } ?: 0.dp,
    )
}

/** La hauteur que demande le panneau : une pochette, un titre et des commandes. Un seuil à nous. */
val PLAYBACK_PANEL_MIN_HEIGHT = 560.dp

/** La largeur du panneau de lecture, hors charnière. */
val PLAYBACK_PANEL_WIDTH = 360.dp
