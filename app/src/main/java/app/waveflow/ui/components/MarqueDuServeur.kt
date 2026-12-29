package app.waveflow.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le nuage d'un élément du serveur, dans une liste qui mêle les deux sources
 * (`docs/bibliotheque-unifiee.md`, U16). Un élément de l'appareil n'a pas de marque.
 */
@Composable
internal fun MarqueDuServeur(modifier: Modifier = Modifier) {
    Icon(
        Icons.Rounded.Cloud,
        contentDescription = "Sur le serveur",
        tint = WaveFlowTheme.colors.ink2,
        modifier = modifier.size(14.dp),
    )
}

/** Le sous-titre d'une ligne, suivi du nuage si [surLeServeur] : un texte long se coupe avant lui. */
@Composable
internal fun SousTitre(texte: String, style: TextStyle, surLeServeur: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = texte,
            style = style,
            color = WaveFlowTheme.colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (surLeServeur) {
            Spacer(Modifier.width(6.dp))
            MarqueDuServeur()
        }
    }
}
