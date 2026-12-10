package app.waveflow.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waveflow.model.orUnknownArtist
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.PlayButton
import app.waveflow.ui.theme.WaveFlowTheme
import kotlin.math.abs

/**
 * Le mini-lecteur de Sonic Editorial : le lecteur rangé, avec les mêmes
 * signes, la pochette, le disque vert, le sillage.
 *
 * **Le haut du dock**, d'un seul tenant avec la barre de navigation : ni
 * carte, ni marges en double. Il n'a pas de fond à lui, le dock le porte (ou,
 * à côté du rail, le pied de la page). Son bord haut est le sillage, une
 * ligne de 2 dp sur toute la largeur, sans onde : il reste à l'écran pendant
 * toute la navigation, et rien n'y tourne sans fin. Puis une rangée de 64 dp :
 * la vignette, le titre, le disque, le suivant, des cibles de 48 dp au moins.
 *
 * Un appui l'ouvre, un balayage vers le haut aussi ; un balayage horizontal
 * change de morceau. Le morceau précédent, que rien ne montre, reste une
 * action d'accessibilité.
 *
 * Ne se compose pas tant qu'aucun morceau n'est chargé.
 */
@Composable
fun MiniPlayer(state: PlayerUiState, actions: MiniPlayerActions, modifier: Modifier = Modifier) {
    val track = state.track ?: return
    val colors = WaveFlowTheme.colors
    // Aux tics de position, sans glisser : le mini-lecteur reste à l'écran
    // pendant toute la navigation, et ne doit pas redessiner à chaque image.
    val avance = playbackProgress(state.positionMs, state.durationMs)
    val ouvrir by rememberUpdatedState(actions.onExpand)
    val suivant by rememberUpdatedState(actions.onSkipNext)
    val precedent by rememberUpdatedState(actions.onSkipPrevious)

    Column(
        modifier = modifier
            .fillMaxWidth()
            // Relancé à chaque morceau, à sa place dans la file : un même titre
            // deux fois de suite compte pour deux, et un geste commencé sur un
            // morceau ne finit pas dans le suivant.
            .pointerInput(state.queueIndex, track.mediaId) {
                var total = Offset.Zero
                val seuil = MINI_SWIPE.toPx()
                detectDragGestures(
                    onDragStart = { total = Offset.Zero },
                    onDragEnd = {
                        when {
                            abs(total.y) > abs(total.x) && total.y <= -seuil -> ouvrir()
                            abs(total.x) > abs(total.y) && total.x <= -seuil -> suivant()
                            abs(total.x) > abs(total.y) && total.x >= seuil -> precedent()
                        }
                    },
                ) { change, glisse ->
                    change.consume()
                    total += glisse
                }
            }
            .clickable(onClickLabel = "Ouvrir le lecteur", onClick = actions.onExpand)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Morceau précédent") { precedent().let { true } },
                )
            },
    ) {
        CompactSillage(
            progress = { avance },
            modifier = Modifier
                .fillMaxWidth()
                .height(PROGRESS_HEIGHT),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Artwork(
                artworkUri = track.artworkUri,
                seed = track.album ?: track.title,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    // Sous le nom d'une radio, le morceau qu'elle annonce (`docs/radios.md`, D13).
                    text = if (state.enDirect) state.ligneDuDirect else track.artist.orUnknownArtist(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PlayButton(
                playing = !state.showsPlay,
                buffering = state.isBuffering,
                onClick = actions.onTogglePlayPause,
                size = 40.dp,
            )
            // Une radio est seule dans sa file : rien ne la suit (D10).
            IconButton(onClick = actions.onSkipNext, enabled = !state.enDirect) {
                Icon(
                    Icons.Rounded.SkipNext,
                    contentDescription = "Morceau suivant",
                    tint = if (state.enDirect) colors.ink3 else colors.ink,
                )
            }
        }
    }
}

/** Le bord haut du dock : la ligne et sa tête, sans marge. */
private val PROGRESS_HEIGHT = 6.dp

/** La rangée sous le sillage. */
private val ROW_HEIGHT = 64.dp

/** La course d'un balayage du mini-lecteur. */
private val MINI_SWIPE = 48.dp
