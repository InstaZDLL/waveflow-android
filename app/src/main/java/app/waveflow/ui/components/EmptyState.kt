package app.waveflow.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Un état vide de Sonic Editorial : ce qui manque, et ce qu'on peut faire.
 * Jamais une page blanche, jamais un contenu inventé.
 *
 * Le titre et le détail se lisent d'une traite au lecteur d'écran ; l'action,
 * un bouton, reste un arrêt à part.
 *
 * @param action ce qu'on peut faire — « Réessayer », « Choisir un dossier » ;
 *   rien quand il n'y a rien à faire.
 */
@Composable
fun EmptyState(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    horizontalPadding: Dp = 20.dp,
) {
    Column(
        horizontalAlignment = Alignment.Start,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 24.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = WaveFlowTheme.colors.ink)
        Spacer(Modifier.height(4.dp))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = WaveFlowTheme.colors.ink2)
        action?.let {
            Spacer(Modifier.height(12.dp))
            it()
        }
    }
}
