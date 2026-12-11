package app.waveflow.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Une bascule du lecteur (aléatoire, répétition) : l'accent **et** un point
 * sous l'icône quand elle est allumée — l'état ne repose pas sur la couleur
 * seule. La seconde encre au repos.
 *
 * @param enabled faux, la bascule reste à sa place, grisée et éteinte, et ne
 *   répond plus : une radio n'a ni aléatoire ni répétition (`docs/radios.md`).
 */
@Composable
fun ToggleIcon(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = WaveFlowTheme.colors
    val forme = WaveFlowTheme.shapes.pill
    val allumee = active && enabled
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(forme)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                stateDescription = if (allumee) "Activé" else "Désactivé"
            }
            .padding(8.dp),
    ) {
        // Le pendant du point, au-dessus : l'icône reste au centre de la
        // rangée, alignée sur ses voisines.
        Spacer(Modifier.height(7.dp))
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                allumee -> colors.accent
                enabled -> colors.ink2
                else -> colors.ink3
            },
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .size(4.dp)
                .clip(forme)
                .background(if (allumee) colors.accent else Color.Transparent),
        )
    }
}
