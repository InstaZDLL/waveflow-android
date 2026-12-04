package app.waveflow.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.waveflow.ui.components.WaveMark
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La barre de navigation du téléphone, au pied du dock : les trois
 * destinations, et **l'onde** sous l'onglet ouvert, l'ornement du bureau
 * devenu indicateur. L'onglet ouvert : son icône pleine en première encre, son
 * étiquette ; les autres : l'icône au trait en troisième encre. Pas de pastille
 * Material.
 *
 * 56 dp plus l'encart du système : avec le mini-lecteur au-dessus, le dock ne
 * prend pas plus que ce qu'il sert. Elle n'a pas de fond à elle : le dock la
 * porte, d'un seul tenant avec le mini-lecteur.
 *
 * @param selected l'onglet ouvert ; `null` n'en allume aucun.
 */
@Composable
fun SonicNavigationBar(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .selectableGroup(),
    ) {
        TopLevelDestination.entries.forEach { destination ->
            // Chaque onglet a sa hauteur minimale et grandit avec la police ;
            // la barre prend celle du plus haut. Pas de `fillMaxHeight` : sous
            // une hauteur minimale, il réclamerait tout l'écran.
            NavItem(
                destination = destination,
                selected = destination == selected,
                onSelect = { onSelect(destination) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BAR_HEIGHT),
            )
        }
    }
}

/**
 * Le rail des fenêtres moyennes et étendues : les mêmes trois destinations, la
 * même onde sous l'onglet ouvert, et au pied l'entrée des réglages. Il remplace
 * la barre du bas, qu'une tablette étirerait sur toute sa largeur.
 *
 * Il évite lui-même les barres du système et l'encoche, en haut, en bas et sur
 * son bord de début : la page à côté de lui n'a plus à le faire de ce côté.
 *
 * Il a 88 dp de large, et s'élargit quand la police agrandie ne laisse plus
 * tenir une étiquette, même rétrécie à 9 sp : « Bibliothèque » à police
 * doublée ne tient pas dans 88 dp, et une étiquette coupée ne nomme plus sa
 * destination.
 *
 * @param onShowPanel rouvre le panneau de lecture masqué ; `null` quand il n'y
 *   a rien à rouvrir.
 */
@Composable
fun SonicRail(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onShowPanel: (() -> Unit)? = null,
) {
    val largeur = railWidth()
    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            // La largeur que voit la règle du panneau : la sienne et le bord du
            // système qu'il évite, d'une seule source.
            .width(railOuterWidth())
            // Les barres du système, et la barre de titre d'une fenêtre de
            // bureau : la page, à côté, évite les mêmes.
            .windowInsetsPadding(railInsets().only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
    ) {
        // Les réglages au pied du rail quand il a la hauteur ; dans une fenêtre
        // trop basse, ou à police agrandie, le rail défile plutôt que de les
        // pousser hors de l'écran.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(vertical = 16.dp),
        ) {
            Column(Modifier.selectableGroup()) {
                TopLevelDestination.entries.forEach { destination ->
                    NavItem(
                        destination = destination,
                        selected = destination == selected,
                        onSelect = { onSelect(destination) },
                        modifier = Modifier
                            .width(largeur)
                            .heightIn(min = RAIL_ITEM_HEIGHT),
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Le panneau de lecture masqué se rouvre d'ici, à côté des réglages.
                onShowPanel?.let { rouvrir ->
                    IconButton(onClick = rouvrir) {
                        Icon(
                            Icons.Rounded.KeyboardDoubleArrowLeft,
                            contentDescription = "Afficher le panneau de lecture",
                            tint = WaveFlowTheme.colors.ink2,
                        )
                    }
                }
                SettingsButton(onOpenSettings)
            }
        }
    }
}

/**
 * L'entrée des réglages : une icône au trait, qui dit ce qu'elle ouvre. Au
 * pied du rail, ou à droite du salut de l'accueil quand le dock est affiché.
 */
@Composable
fun SettingsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.Outlined.Settings, contentDescription = "Réglages", tint = WaveFlowTheme.colors.ink2)
    }
}

@Composable
private fun NavItem(destination: TopLevelDestination, selected: Boolean, onSelect: () -> Unit, modifier: Modifier) {
    val colors = WaveFlowTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.selectable(selected = selected, role = Role.Tab, onClick = onSelect),
    ) {
        Icon(
            imageVector = if (selected) destination.selectedIcon else destination.icon,
            contentDescription = null,
            tint = if (selected) colors.ink else colors.ink3,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(2.dp))
        // À police agrandie, « Bibliothèque » ne tient plus dans un tiers
        // d'écran : l'étiquette rétrécit, jusqu'à 9 sp, plutôt que d'être coupée,
        // elle nomme la destination.
        BasicText(
            text = destination.label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = LABEL_SIZE,
                lineHeight = 16.sp,
                color = if (selected) colors.ink else colors.ink3,
            ),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = LABEL_MIN_SIZE, maxFontSize = LABEL_SIZE),
            modifier = Modifier.padding(horizontal = LABEL_PADDING),
        )
        Box(Modifier.height(6.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (selected) WaveMark(modifier = Modifier.size(20.dp, 5.dp), color = colors.accent)
        }
    }
}

/** La barre du bas : assez pour l'icône, l'étiquette et l'onde, sans plus. */
private val BAR_HEIGHT = 56.dp
private val RAIL_ITEM_HEIGHT = 64.dp
private val LABEL_SIZE = 12.sp
private val LABEL_MIN_SIZE = 9.sp
private val LABEL_PADDING = 4.dp

/** Un peu de jeu, pour qu'un arrondi de pixel ne coupe pas l'étiquette à sa plus petite taille. */
private val LABEL_SLACK = 2.dp

/** Les bords du système que le rail évite : les barres et l'encoche. */
@Composable
private fun railInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/**
 * La largeur que le rail prend dans la fenêtre : la sienne ([railWidth]), plus
 * le bord du système qu'il évite à son bord de début. [SonicRail] la prend, et
 * la coquille la donne à la règle du panneau : les deux ne peuvent pas
 * diverger.
 */
@Composable
internal fun railOuterWidth(): Dp {
    val debut = railInsets().only(WindowInsetsSides.Start).asPaddingValues()
    return railWidth() + debut.calculateStartPadding(LocalLayoutDirection.current)
}

/**
 * La largeur du rail : [RAIL_MIN_WIDTH], ou ce qu'il faut pour que l'étiquette la plus
 * longue tienne sur une ligne à la plus petite taille où elle peut rétrécir.
 * Mesurée avec le style de [NavItem], à la densité et à la police courantes.
 */
@Composable
private fun railWidth(): Dp {
    val mesureur = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = LABEL_MIN_SIZE, lineHeight = 16.sp)
    val density = LocalDensity.current
    return remember(mesureur, style, density) {
        val plusLongue = TopLevelDestination.entries.maxOf { destination ->
            mesureur.measure(destination.label, style, maxLines = 1, softWrap = false).size.width
        }
        maxOf(RAIL_MIN_WIDTH, with(density) { plusLongue.toDp() } + LABEL_PADDING * 2 + LABEL_SLACK)
    }
}
