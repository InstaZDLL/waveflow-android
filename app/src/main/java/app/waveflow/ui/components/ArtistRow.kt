package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Artist
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/**
 * Une ligne d'artiste de Sonic Editorial : son disque ([ArtistPortrait]), son
 * nom, ses albums et ses titres. La hauteur d'une ligne de titre
 * ([TRACK_ROW_HEIGHT]) : une liste d'artistes se parcourt au même pas.
 */
@Composable
fun ArtistRow(artist: Artist, onClick: () -> Unit, horizontalPadding: Dp, modifier: Modifier = Modifier) = ArtistRow(
    name = artist.name,
    artworkUri = artist.artworkUri,
    albumCount = artist.albumCount,
    trackCount = artist.trackCount,
    onClick = onClick,
    horizontalPadding = horizontalPadding,
    modifier = modifier,
)

/**
 * La même ligne, pour un artiste de l'une ou l'autre source.
 *
 * @param albumCount ses albums ; `null` quand sa source ne les compte pas, et
 *   de même pour [trackCount].
 * @param surLeServeur fait suivre ses comptes du nuage du serveur ([MarqueDuServeur]).
 */
@Composable
fun ArtistRow(
    name: String,
    artworkUri: Uri?,
    albumCount: Int?,
    trackCount: Int?,
    onClick: () -> Unit,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
    surLeServeur: Boolean = false,
) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_HEIGHT)
            .clickable(onClickLabel = "Ouvrir l'artiste", onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
    ) {
        ArtistPortrait(name = name, artworkUri = artworkUri, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SousTitre(
                listOfNotNull(albumCount?.let(::albumCountLabel), trackCount?.let(::trackCountLabel))
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                surLeServeur = surLeServeur,
            )
        }
    }
}
