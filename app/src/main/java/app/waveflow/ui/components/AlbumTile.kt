package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Une tuile d'album de Sonic Editorial : la pochette sans conteneur, le titre
 * et l'artiste dessous. Ni carte autour ni ombre : la pochette est l'objet.
 *
 * La largeur vient du [modifier] de l'appelant — une colonne de grille, une
 * place de carrousel ; la pochette est carrée.
 *
 * @param coverSeed la graine de la pochette de secours (voir [Artwork]) ; le
 *   titre par défaut. Un identifiant d'album évite que deux albums du même
 *   nom prennent la même teinte.
 */
@Composable
fun AlbumTile(
    title: String,
    subtitle: String,
    artworkUri: Uri?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSeed: String = title,
) {
    Column(
        modifier = modifier
            .clip(WaveFlowTheme.shapes.tile)
            .clickable(role = Role.Button, onClickLabel = "Ouvrir", onClick = onClick),
    ) {
        Artwork(
            artworkUri = artworkUri,
            seed = coverSeed,
            shape = WaveFlowTheme.shapes.tile,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = WaveFlowTheme.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = WaveFlowTheme.colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
    }
}
