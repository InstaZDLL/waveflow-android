package app.waveflow.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le sélecteur de catégorie de Sonic Editorial : des pastilles qui défilent.
 * Celle qui est ouverte est **pleine d'encre** — encre claire sur le sombre,
 * encre sombre sur le clair : on sait toujours où l'on est, sans soulignement
 * serré.
 *
 * Chaque pastille est un onglet pour le lecteur d'écran, dans un groupe
 * sélectionnable : il annonce l'ouverte « sélectionnée ». Elles défilent, si
 * bien qu'à police doublée les dernières s'atteignent encore.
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
    LazyRow(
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
