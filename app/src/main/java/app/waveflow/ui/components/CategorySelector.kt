package app.waveflow.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.flow.first

/**
 * Le sélecteur de catégorie de Sonic Editorial : des pastilles qui défilent.
 * Celle qui est ouverte est **pleine d'encre** — encre claire sur le sombre,
 * encre sombre sur le clair : on sait toujours où l'on est, sans soulignement
 * serré.
 *
 * Chaque pastille est un onglet pour le lecteur d'écran, dans un groupe
 * sélectionnable : il annonce l'ouverte « sélectionnée ». Elles défilent, si
 * bien qu'à police doublée les dernières s'atteignent encore ; l'ouverte se
 * montre en entier, à l'arrivée comme au changement, faute de quoi la
 * dernière (« Serveur » dans la bibliothèque) serait coupée au bord, ou hors
 * de l'écran à police doublée.
 *
 * @param label le libellé d'une entrée ; il en est aussi la clé, et doit donc
 *   être unique.
 * @param gutter la marge de la page avant la première pastille et après la
 *   dernière ; les pastilles défilent jusqu'au bord de la rangée.
 */
@Composable
fun <T> CategorySelector(
    entries: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    gutter: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    val rangee = rememberLazyListState()
    val index = entries.indexOf(selected)
    var arrivee by remember { mutableStateOf(true) }
    LaunchedEffect(index) {
        // La première mesure faite, rien ne bouge si l'ouverte se voit déjà en
        // entier : choisir une pastille visible ne fait pas glisser la rangée.
        val infos = snapshotFlow { rangee.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val vue = infos.visibleItemsInfo.firstOrNull { it.index == index }
        val entiere = vue != null &&
            vue.offset >= infos.viewportStartOffset &&
            vue.offset + vue.size <= infos.viewportEndOffset
        if (index >= 0 && !entiere) {
            // À l'arrivée, la rangée s'ouvre déjà en place ; ensuite, elle glisse.
            if (arrivee) rangee.scrollToItem(index) else rangee.animateScrollToItem(index)
        }
        arrivee = false
    }
    LazyRow(
        state = rangee,
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.selectableGroup(),
    ) {
        items(entries, key = { label(it) }) { entree ->
            val ouverte = entree == selected
            // La cible fait 48 dp de haut ; la pastille qu'on voit, 34 — le
            // sélecteur ne pèse pas plus que ce qu'il désigne.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = ouverte, role = Role.Tab, onClick = { onSelect(entree) }),
            ) {
                Text(
                    text = label(entree),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (ouverte) colors.canvas else colors.ink2,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(WaveFlowTheme.shapes.pill)
                        .background(if (ouverte) colors.ink else colors.surface)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}
