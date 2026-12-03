package app.waveflow.ui.home

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.maxChroma
import app.waveflow.ui.theme.oklchOf
import app.waveflow.ui.theme.oklchToColor
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

/*
 * Les pièces de lecture du prototype dont l'accueil a besoin : la nappe de la
 * pochette (`Atmosphere.kt`) et la ligne de progression compacte
 * (`Sillage.kt`). Copiées au plus près, jetons de `Pocket` remplacés par ceux
 * de `WaveFlowTheme`, et rien d'autre : elles cèdent la place à celles du
 * lot 3 quand il les portera dans `ui/player/`.
 */

/*
 * La nappe de la pochette, copiée d'`Atmosphere.kt` : **une seule nappe** de
 * lumière, là où la pochette est montrée, et jamais l'accent. Elle prend le ton
 * d'ensemble de la pochette (la nuance dominante de Palette) ramené à une
 * clarté fixe — sombre en sombre, pâle en clair — pour que deux pochettes ne
 * changent pas l'équilibre de l'écran.
 */

/** La clarté OKLCH de la nappe en sombre : un ton profond, jamais une lueur. */
private const val DARK_POOL_L = 0.34f

/** La clarté OKLCH de la nappe en clair : un lavis. */
private const val LIGHT_POOL_L = 0.90f

/** La vivacité au plus : une pochette saturée ne fait pas une nappe criarde. */
private const val DARK_POOL_MAX_C = 0.10f
private const val LIGHT_POOL_MAX_C = 0.05f

/** L'opacité de la nappe en son cœur. */
internal const val POOL_ALPHA = 0.9f

/** Copie de `poolColor` (`Atmosphere.kt`), en attendant la nappe du lot 3. */
internal fun poolColor(dominant: Int?, dark: Boolean, fallback: Color): Color {
    if (dominant == null) return fallback
    val couleur = oklchOf(dominant)
    val l = if (dark) DARK_POOL_L else LIGHT_POOL_L
    val plafond = if (dark) DARK_POOL_MAX_C else LIGHT_POOL_MAX_C
    val c = min(min(couleur.c, plafond), maxChroma(l, couleur.h))
    return oklchToColor(l, c, couleur.h)
}

/**
 * Copie de `rememberAtmosphere` (`Atmosphere.kt`), en attendant la nappe du
 * lot 3 : la cible de [rememberAtmosphereTarget], animée.
 */
@Composable
internal fun rememberAtmosphere(artworkUri: Uri?): Color {
    val cible = rememberAtmosphereTarget(artworkUri)
    val nappe by animateColorAsState(cible, WaveFlowTheme.motion.light(), label = "nappe")
    return nappe
}

/**
 * La couleur vers laquelle la nappe de [artworkUri] tend. La dominante repart
 * de zéro à chaque pochette : celle du cache, sinon aucune (le repli du thème)
 * jusqu'à ce que la pochette soit lue — jamais celle de la pochette d'avant.
 */
@Composable
internal fun rememberAtmosphereTarget(artworkUri: Uri?): Color {
    val context = LocalContext.current
    val colors = WaveFlowTheme.colors
    var dominant by remember(artworkUri) { mutableStateOf(artworkUri?.let { dominantCache[it] }) }

    LaunchedEffect(artworkUri) {
        dominant = if (artworkUri == null) {
            null
        } else {
            dominantCache[artworkUri] ?: sampleDominant(context, artworkUri)?.also { dominantCache[artworkUri] = it }
        }
    }

    return remember(dominant, colors) { poolColor(dominant, colors.dark, colors.atmosphere) }
}

private suspend fun sampleDominant(context: Context, artworkUri: Uri): Int? {
    val request = ImageRequest.Builder(context)
        .data(artworkUri)
        // Palette lit les pixels : un bitmap matériel n'est pas accessible en CPU.
        .allowHardware(false)
        .size(SAMPLE_SIZE)
        .build()
    // `execute` rend une erreur plutôt que de lever ; seule l'annulation lève, et
    // elle doit remonter : la convertir en « pas de couleur » laissait un
    // chargement abandonné écraser la couleur de la pochette suivante.
    val result = context.imageLoader.execute(request)
    val bitmap = (result as? SuccessResult)?.let { (it.drawable as? BitmapDrawable)?.bitmap } ?: return null
    val palette = withContext(Dispatchers.Default) { Palette.from(bitmap).generate() }
    return palette.dominantSwatch?.rgb
}

/**
 * Pochettes déjà lues par l'accueil. Lu en composition et écrit depuis
 * [LaunchedEffect], tous deux sur le fil principal.
 */
@VisibleForTesting
internal val dominantCache = object : LinkedHashMap<Uri, Int>(SAMPLE_CACHE_SIZE, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, Int>): Boolean = size > SAMPLE_CACHE_SIZE
}

private const val SAMPLE_CACHE_SIZE = 32
private const val SAMPLE_SIZE = 128

/**
 * Copie de `CompactSillage` (`Sillage.kt`), en attendant le sillage du lot 3 :
 * une ligne de 2 dp et sa tête, sans onde. Le sillage compact du prototype a une
 * onde d'amplitude nulle, c'est-à-dire un trait droit : il est dessiné tel quel.
 */
@Composable
internal fun CompactSillage(progress: () -> Float, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val accent = colors.accent
    val piste = colors.ink.copy(alpha = TRACK_ALPHA)
    Canvas(modifier = modifier) {
        val y = size.height / 2f
        val trait = COMPACT_STROKE.dp.toPx()
        val x = progress().coerceIn(0f, 1f) * size.width
        drawLine(piste, Offset(0f, y), Offset(size.width, y), strokeWidth = trait, cap = StrokeCap.Round)
        if (x > 0f) drawLine(accent, Offset(0f, y), Offset(x, y), strokeWidth = trait, cap = StrokeCap.Round)
        drawCircle(accent, radius = COMPACT_HEAD.dp.toPx(), center = Offset(x, y))
    }
}

/** Copie de `playbackProgress` (`Sillage.kt`) : la position sur la durée, bornée ; zéro sans durée. */
internal fun playbackProgress(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

private const val TRACK_ALPHA = 0.14f
private const val COMPACT_STROKE = 2f
private const val COMPACT_HEAD = 3f
