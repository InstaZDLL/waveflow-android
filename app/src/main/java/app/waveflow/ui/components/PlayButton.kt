package app.waveflow.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le disque de lecture de Sonic Editorial : l'accent plein, l'action
 * principale, la seule que l'accent remplit.
 *
 * Il prend l'accent de Sonic ([WaveFlowTheme.colors]) et non le `primary` de
 * Material : dans le lecteur, `PlayerAccent` pose sur `primary` l'accent de la
 * pochette, et **le bouton de lecture reste vert**.
 *
 * L'attente se dessine **en anneau autour** du disque plutôt qu'à sa place :
 * le disque garde son icône et sa taille, la rangée ne bouge pas, et le bouton
 * reste un bouton pendant l'attente. Sous le doigt, il s'enfonce à 96 % — la
 * réponse au contact, avant le relâcher.
 *
 * @param playing le disque propose « Pause » plutôt que « Lecture » — l'icône,
 *   son nom et l'action dite au lecteur d'écran. Pour le morceau chargé, c'est
 *   l'inverse de `PlayerUiState.showsPlay`, et non le son : un chargement avec
 *   lecture demandée propose déjà la pause.
 * @param size le diamètre du disque ; l'anneau en prend 6 dp de plus de chaque
 *   côté.
 */
@Composable
fun PlayButton(
    playing: Boolean,
    buffering: Boolean,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val appuye by interactions.collectIsPressedAsState()
    val echelle by animateFloatAsState(if (appuye) PRESSED_SCALE else 1f, WaveFlowTheme.motion.tone(), label = "appui")

    Box(contentAlignment = Alignment.Center, modifier = modifier.size(size + RING_GAP * 2)) {
        if (buffering) {
            CircularProgressIndicator(
                color = colors.accent,
                trackColor = colors.accent.copy(alpha = RING_TRACK_ALPHA),
                strokeWidth = 2.dp,
                modifier = Modifier
                    .size(size + RING_GAP * 2)
                    .semantics { contentDescription = "Chargement du morceau" },
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = echelle
                    scaleY = echelle
                }
                .clip(WaveFlowTheme.shapes.pill)
                .background(colors.accent)
                .clickable(
                    interactionSource = interactions,
                    indication = ripple(color = colors.onAccent),
                    role = Role.Button,
                    onClickLabel = if (playing) "Mettre en pause" else "Lire",
                    onClick = onClick,
                ),
        ) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Pause" else "Lecture",
                tint = colors.onAccent,
                modifier = Modifier.size(size * ICON_SHARE),
            )
        }
    }
}

private const val PRESSED_SCALE = 0.96f
private const val ICON_SHARE = 0.46f
private const val RING_TRACK_ALPHA = 0.18f
private val RING_GAP = 6.dp
