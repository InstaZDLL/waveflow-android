package app.waveflow.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.actualisation.actualisable
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.player.POOL_ALPHA
import app.waveflow.ui.theme.WaveFlowTheme

/*
 * L'en-tête et la barre d'une page de collection, communs à la page d'un album
 * ou d'un artiste ([CollectionPage]) et à celle d'une playlist : les deux pages
 * se replient de même. Ce que chacune montre sous l'en-tête, et ce qu'elle dit
 * tant qu'elle n'a rien à montrer, reste à elle.
 */

/**
 * L'en-tête : la pochette sur sa nappe, le nom, la ligne, Lire et Aléatoire.
 * En défilant, la pochette recule et pâlit avec le geste ; sous « Supprimer
 * les animations », elle défile seulement.
 *
 * @param nappe la nappe de la pochette, que la page tient elle-même.
 * @param repli la course du repli, en pixels : le côté de la pochette.
 * @param cover la pochette, posée avec le `Modifier` reçu, qui porte son côté
 *   [cote] et son recul.
 */
@Composable
internal fun CollectionHeader(
    content: HeaderContent,
    nappe: Color,
    liste: LazyListState,
    repli: Float,
    cote: Dp,
    large: Boolean,
    gouttiere: Dp,
    cover: @Composable (Modifier) -> Unit,
) {
    val reduit = WaveFlowTheme.motion.reduced
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                // La nappe de la pochette, derrière l'en-tête seul : elle défile
                // avec lui et ne teint pas les titres.
                drawRect(
                    Brush.radialGradient(
                        0f to nappe.copy(alpha = POOL_ALPHA),
                        1f to Color.Transparent,
                        center = Offset(size.width / 2f, size.height * HEADER_POOL_Y),
                        radius = size.width * HEADER_POOL_RADIUS,
                    ),
                )
            }
            .padding(top = COLLECTION_BAR_HEIGHT, start = gouttiere, end = gouttiere),
    ) {
        val pochette = Modifier
            .size(cote)
            .graphicsLayer {
                if (reduit) return@graphicsLayer
                val p = collapseProgress(liste.firstVisibleItemIndex, liste.firstVisibleItemScrollOffset, repli)
                val echelle = 1f - COLLAPSE_SCALE * p
                scaleX = echelle
                scaleY = echelle
                alpha = 1f - COLLAPSE_FADE * p
                // Elle recule vers son bord bas : elle se retire sans jamais
                // mordre sur le titre qui la suit.
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
        if (large) {
            Row(verticalAlignment = Alignment.Bottom) {
                cover(pochette)
                Spacer(Modifier.width(32.dp))
                HeaderText(content, Modifier.weight(1f))
            }
        } else {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { cover(pochette) }
            Spacer(Modifier.height(14.dp))
            HeaderText(content)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun HeaderText(content: HeaderContent, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    Column(modifier) {
        // Sans nom (la source n'a pas pu être lue), pas de titre vide que le
        // lecteur d'écran annoncerait comme un en-tête.
        if (content.title.isNotBlank()) {
            Text(
                content.title,
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .semantics { heading() }
                    .actualisable(),
            )
        }
        content.subtitle?.let {
            Spacer(Modifier.height(2.dp))
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content.meta?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.ink3)
        }
        val lire = content.onPlay
        val melanger = content.onShuffle
        if (lire != null && melanger != null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryPill(text = "Lire", icon = Icons.Rounded.PlayArrow, onClick = lire)
                SonicPill(text = "Aléatoire", icon = Icons.Rounded.Shuffle, onClick = melanger)
            }
        }
    }
}

/**
 * La barre du haut : le retour, toujours ; le nom et un fond, une fois
 * l'en-tête replié ; puis [actions], le menu d'une page qui en a un.
 *
 * Posée par-dessus la liste, elle passerait après toutes les lignes dans
 * l'ordre du lecteur d'écran, qui range les éléments par position : elle vient
 * en premier, comme une barre.
 *
 * @param progress le repli de l'en-tête, lu au dessin seulement : lu en
 *   composition, il recomposerait toute la page à chaque pixel du repli.
 */
@Composable
internal fun CollectionBar(
    title: String,
    progress: () -> Float,
    large: Boolean,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            }
            .fillMaxWidth()
            .drawBehind { drawRect(colors.canvas.copy(alpha = barBackgroundAlpha(progress()))) }
            .heightIn(min = COLLECTION_BAR_HEIGHT)
            .padding(horizontal = 4.dp),
    ) {
        // En colonne, la pochette, plus étroite que l'écran, ne passe pas sous
        // la flèche. Côte à côte, elle part du bord : un disque de la page
        // garde la flèche lisible tant que la barre est transparente.
        CollectionBackButton(
            onBack,
            if (large) {
                Modifier.drawBehind {
                    drawCircle(colors.canvas.copy(alpha = BACK_SCRIM * (1f - barBackgroundAlpha(progress()))))
                }
            } else {
                Modifier
            },
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Le titre de la page le dit déjà : le lecteur d'écran ne le lit
            // pas deux fois.
            modifier = Modifier
                .weight(1f)
                .graphicsLayer { alpha = barTitleAlpha(progress()) }
                .semantics { hideFromAccessibility() },
        )
        actions()
    }
}

/** La flèche de retour d'une page de collection, dans sa barre ou seule. */
@Composable
internal fun CollectionBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onBack, modifier = modifier) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Retour", tint = WaveFlowTheme.colors.ink)
    }
}

/** La hauteur de la barre, que l'en-tête laisse libre au-dessus de lui. */
internal val COLLECTION_BAR_HEIGHT = 48.dp

/** La largeur à partir de laquelle la pochette se pose à côté du texte. */
internal val COLLECTION_SIDE_BY_SIDE = 600.dp

private const val BACK_SCRIM = 0.7f
private const val HEADER_POOL_Y = 0.35f
private const val HEADER_POOL_RADIUS = 0.9f
private const val COLLAPSE_SCALE = 0.12f
private const val COLLAPSE_FADE = 0.5f
