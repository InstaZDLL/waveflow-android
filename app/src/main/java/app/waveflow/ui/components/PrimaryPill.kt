package app.waveflow.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * L'action principale d'une page de Sonic Editorial : une pilule pleine
 * d'accent (« Lire »). Les secondaires sont des [SonicPill] tonales.
 *
 * Comme [PlayButton], elle prend l'accent de Sonic ([WaveFlowTheme.colors]),
 * et non le `primary` de Material.
 *
 * Le lecteur d'écran lit son libellé, une fois, et l'annonce comme un bouton :
 * le `Surface(onClick)` de material3 ne pose pas le rôle. Le libellé n'est pas
 * reposé en description, que le lecteur d'écran lirait en plus du texte.
 *
 * @param maxLines les lignes que peut prendre un libellé venu d'ailleurs,
 *   comme le nom d'un fournisseur d'identité.
 */
@Composable
fun PrimaryPill(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val colors = WaveFlowTheme.colors
    Surface(
        onClick = onClick,
        shape = WaveFlowTheme.shapes.pill,
        color = colors.accent,
        modifier = modifier.semantics { role = Role.Button },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 22.dp),
        ) {
            Icon(icon, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, color = colors.onAccent, maxLines = maxLines)
        }
    }
}
