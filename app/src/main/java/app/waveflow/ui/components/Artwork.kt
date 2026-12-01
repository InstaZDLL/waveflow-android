package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.oklchToColor
import coil.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pochette d'album des anciens écrans, avec un placeholder dessous : la note
 * de musique reste visible tant que l'URI ne résout pas (tag absent, fichier
 * sans image). Les composants de Sonic Editorial prennent l'autre [Artwork],
 * qui dessine une pochette de secours.
 *
 * La taille vient du [modifier] de l'appelant — `size(48.dp)` pour une ligne
 * de liste, `fillMaxWidth().aspectRatio(1f)` pour le lecteur plein écran.
 */
@Composable
fun Artwork(
    artworkUri: Uri?,
    modifier: Modifier = Modifier,
    shape: Shape = WaveFlowTheme.shapes.thumbnail,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxSize(PLACEHOLDER_FRACTION),
        )
        AsyncImage(
            model = artworkUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private const val PLACEHOLDER_FRACTION = 0.4f

/**
 * Une pochette de Sonic Editorial : l'image quand elle existe et se charge,
 * sinon une **pochette de secours** dessinée — jamais la grande note de
 * musique générique.
 *
 * La pochette de secours tient en trois choses : une teinte tirée de [seed]
 * (un identifiant stable — l'album, l'artiste, le morceau — : la même à chaque
 * fois, et deux albums sans pochette ne se confondent pas), un léger dégradé
 * de cette teinte, et **l'onde de WaveFlow**, statique, en filigrane. Elle se
 * dessine sur un canevas, préparée une fois par taille : ni réseau, ni image
 * générée, ni shader, ni animation.
 *
 * La taille vient du [modifier] de l'appelant, comme pour l'autre [Artwork].
 */
@Composable
fun Artwork(
    artworkUri: Uri?,
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = WaveFlowTheme.shapes.thumbnail,
) {
    // L'image couvre la pochette de secours une fois chargée ; tant qu'elle ne
    // l'est pas — absente, en route, illisible —, la pochette de secours reste.
    var chargee by remember(artworkUri) { mutableStateOf(false) }
    Box(modifier.clip(shape)) {
        if (!chargee) FallbackCover(seed, Modifier.fillMaxSize())
        if (artworkUri != null) {
            AsyncImage(
                model = artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { chargee = true },
                onError = { chargee = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** La pochette de secours seule : la teinte de [seed] et l'onde. */
@Composable
fun FallbackCover(seed: String, modifier: Modifier = Modifier) {
    val dark = WaveFlowTheme.colors.dark
    val teinte = remember(seed, dark) { fallbackTint(seed, dark) }
    val onde = if (dark) Color.White.copy(alpha = WAVE_ALPHA_DARK) else Color.Black.copy(alpha = WAVE_ALPHA_LIGHT)
    val fond = remember(teinte, dark) {
        Brush.verticalGradient(
            0f to lerp(teinte, if (dark) Color.White else Color.Black, GRADIENT_LIFT),
            1f to teinte,
        )
    }
    Box(
        modifier.drawWithCache {
            val chemin = fallbackWavePath(size.width, size.height)
            val trait = Stroke(width = size.minDimension * WAVE_STROKE, cap = StrokeCap.Round)
            onDrawBehind {
                drawRect(fond)
                drawPath(chemin, onde, style = trait)
            }
        },
    )
}

/**
 * La teinte d'une pochette de secours : une teinte tirée de [seed] — la même à
 * chaque fois, d'un lancement à l'autre —, à une clarté et une vivacité fixes,
 * sombre en sombre, pâle en clair, pour que l'onde s'y voie dans les deux
 * apparences.
 *
 * La graine passe par `String.hashCode`, que Java définit sur les caractères
 * de la chaîne : elle ne dépend ni du processus ni de l'appareil.
 */
fun fallbackTint(seed: String, dark: Boolean): Color {
    val teinte = ((seed.hashCode() % HUE_TURN) + HUE_TURN) % HUE_TURN
    return oklchToColor(
        if (dark) TINT_DARK_L else TINT_LIGHT_L,
        if (dark) TINT_DARK_C else TINT_LIGHT_C,
        teinte.toFloat(),
    )
}

/**
 * L'onde de la pochette de secours : une période et demie, au milieu de la
 * hauteur, qui s'arrête avant les bords — le motif de WaveFlow, pas une bande
 * de décor.
 */
internal fun fallbackWavePath(width: Float, height: Float): Path {
    val gauche = width * WAVE_MARGIN
    val droite = width * (1f - WAVE_MARGIN)
    val milieu = height * WAVE_CENTER
    val amplitude = minOf(width, height) * WAVE_AMPLITUDE
    return Path().apply {
        val pas = (droite - gauche) / WAVE_STEPS
        for (i in 0..WAVE_STEPS) {
            val x = gauche + pas * i
            val y = milieu - amplitude * sin(i.toFloat() / WAVE_STEPS * WAVE_PERIODS * 2f * PI.toFloat())
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
}

private const val HUE_TURN = 360
private const val TINT_DARK_L = 0.36f
private const val TINT_DARK_C = 0.06f
private const val TINT_LIGHT_L = 0.88f
private const val TINT_LIGHT_C = 0.05f
private const val WAVE_MARGIN = 0.22f
private const val WAVE_CENTER = 0.5f
private const val WAVE_AMPLITUDE = 0.07f
private const val WAVE_PERIODS = 1.5f
private const val WAVE_STEPS = 48
private const val WAVE_STROKE = 0.045f
private const val WAVE_ALPHA_DARK = 0.55f
private const val WAVE_ALPHA_LIGHT = 0.28f
private const val GRADIENT_LIFT = 0.08f
