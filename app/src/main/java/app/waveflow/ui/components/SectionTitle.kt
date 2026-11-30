package app.waveflow.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le titre d'une section de Sonic Editorial : la taille de section, et une
 * action à droite quand la section mène plus loin. Pas d'onde dessous : elle
 * marque l'onglet ouvert et ce qui joue, elle ne décore pas chaque titre.
 *
 * La rangée tient 48 dp au moins, la cible de l'action qu'elle peut porter.
 * Le titre est un en-tête pour le lecteur d'écran, comme celui de
 * [SectionHeader] : on saute d'une section à l'autre.
 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SECTION_TITLE_MIN_HEIGHT),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        action?.invoke()
    }
}

/** La hauteur minimale d'un titre de section : la cible de son action. */
internal val SECTION_TITLE_MIN_HEIGHT = 48.dp
