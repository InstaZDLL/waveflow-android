package app.waveflow.ui.server

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.components.CategorySelector
import app.waveflow.ui.library.LIBRARY_SELECTOR
import app.waveflow.ui.library.bleed
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * L'en-tête de la vue Serveur : celui de la bibliothèque, « Bibliothèque » en
 * titre d'écran puis le sélecteur, sa pastille Serveur ouverte. Le serveur y
 * est une source parmi les vues (plan d'intégration, 2.3) : on le quitte en
 * touchant une autre pastille.
 *
 * @param gutter la gouttière de la page, où commence le titre et la première
 *   pastille.
 * @param inset la marge que le conteneur pose déjà autour de l'en-tête (la
 *   grille des tuiles) : le titre ne la reprend pas, et les pastilles la
 *   débordent pour défiler jusqu'au bord de l'écran.
 */
@Composable
internal fun ServerLibraryHeader(
    onSelectTab: (LibraryTab) -> Unit,
    gutter: Dp,
    modifier: Modifier = Modifier,
    inset: Dp = 0.dp,
) {
    Column(modifier) {
        Text(
            "Bibliothèque",
            style = MaterialTheme.typography.displaySmall,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .padding(start = gutter - inset, top = 20.dp)
                .semantics { heading() },
        )
        CategorySelector(
            entries = LIBRARY_SELECTOR,
            selected = LibraryTab.Server,
            label = { it.label },
            onSelect = onSelectTab,
            gutter = gutter,
            modifier = Modifier
                .bleed(inset)
                .padding(vertical = 4.dp),
        )
    }
}
