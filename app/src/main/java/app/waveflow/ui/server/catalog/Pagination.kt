package app.waveflow.ui.server.catalog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Demande la page suivante quand le bas de la grille approche.
 *
 * [PREFETCH_DISTANCE] éléments d'avance, pour que la page arrive avant que le
 * doigt n'atteigne le vide. L'approche se lit sur tous les éléments de la
 * grille, l'en-tête et le pied compris : c'est la fin de ce qui défile qui
 * compte, quelle que soit la colonne où tombe le dernier visible.
 *
 * @param gridState la grille qui défile ; en changer relance la lecture. Une
 *   grille déjà mesurée garde ses dernières mesures : revenir sur une vue
 *   arrêtée près de sa fin, au même nombre d'entrées, ne changerait sinon rien
 *   de ce que l'effet observe.
 * @param itemCount le nombre d'entrées chargées : l'arrivée d'une page relance
 *   la lecture, si bien qu'une page trop courte pour remplir l'écran en appelle
 *   une autre.
 */
@Composable
fun LoadMoreOnApproachingEnd(
    gridState: LazyGridState,
    itemCount: Int,
    onLoadMore: () -> Unit,
) {
    val demander by rememberUpdatedState(onLoadMore)
    val shouldLoad by remember(gridState, itemCount) {
        derivedStateOf {
            val infos = gridState.layoutInfo
            val last = infos.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= infos.totalItemsCount - PREFETCH_DISTANCE
        }
    }

    LaunchedEffect(gridState, shouldLoad, itemCount) {
        if (shouldLoad) demander()
    }
}

/** La page suivante en route, au pied de la liste. */
@Composable
internal fun PageProgress() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .semantics { contentDescription = "Chargement de la suite" },
    ) {
        CircularProgressIndicator(
            strokeWidth = 2.dp,
            color = WaveFlowTheme.colors.accent,
            modifier = Modifier.size(24.dp),
        )
    }
}

private const val PREFETCH_DISTANCE = 5
