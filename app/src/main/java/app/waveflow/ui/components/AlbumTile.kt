package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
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
 * @param surLeServeur pose le nuage du serveur dans le coin de la pochette
 *   ([MarqueDuServeur]).
 */
@Composable
fun AlbumTile(
    title: String,
    subtitle: String,
    artworkUri: Uri?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverSeed: String = title,
    surLeServeur: Boolean = false,
) {
    Column(
        modifier = modifier
            .clip(WaveFlowTheme.shapes.tile)
            .clickable(role = Role.Button, onClickLabel = "Ouvrir", onClick = onClick),
    ) {
        Box {
            Artwork(
                artworkUri = artworkUri,
                seed = coverSeed,
                shape = WaveFlowTheme.shapes.tile,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
            if (surLeServeur) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        // Un fond à elle : la pochette dessous peut avoir n'importe quelle teinte.
                        .background(WaveFlowTheme.colors.floating, CircleShape)
                        .padding(5.dp)
                        // Lue après le titre et l'artiste, dont elle ne dit que la source.
                        .semantics { traversalIndex = 1f },
                ) {
                    MarqueDuServeur()
                }
            }
        }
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
