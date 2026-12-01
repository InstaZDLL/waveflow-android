package app.waveflow.ui.browse

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
 * La nappe de l'en-tête d'une collection, reprise du prototype
 * (`Atmosphere.kt`) : **une seule nappe** de lumière derrière la pochette, et
 * jamais l'accent.
 *
 * La nappe prend le ton d'ensemble de la pochette (la nuance dominante de
 * Palette) ramené à une clarté fixe — sombre en sombre, pâle en clair — pour
 * que deux pochettes ne changent pas l'équilibre de la page. Ces clartés et
 * ces vivacités sont réglées pour que la seconde encre garde 4,5:1 au cœur de
 * la nappe, à pleine opacité, quelle que soit la teinte : la lisibilité tient
 * à la recette (`CollectionAtmosphereTest`).
 *
 * La lumière du vieux lecteur (`rememberPlayerLight`) n'en tient pas lieu :
 * elle est réglée pour des nappes plus légères et ne garantit pas l'encre à
 * cette opacité. Le lot 3, qui porte le lecteur de Sonic, partagera la même
 * recette.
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

/**
 * La nappe tirée de [dominant] (ARGB) pour l'apparence [dark], ou [fallback]
 * quand la pochette n'a pas de couleur à donner.
 */
internal fun poolColor(dominant: Int?, dark: Boolean, fallback: Color): Color {
    if (dominant == null) return fallback
    val couleur = oklchOf(dominant)
    val l = if (dark) DARK_POOL_L else LIGHT_POOL_L
    val plafond = if (dark) DARK_POOL_MAX_C else LIGHT_POOL_MAX_C
    val c = min(min(couleur.c, plafond), maxChroma(l, couleur.h))
    return oklchToColor(l, c, couleur.h)
}

/**
 * La nappe pour la pochette [artworkUri], fondue en 900 ms à chaque
 * changement. Sans pochette, ou sans couleur à en tirer, c'est
 * l'`atmosphere` de Sonic.
 */
@Composable
internal fun rememberAtmosphere(artworkUri: Uri?): Color {
    val context = LocalContext.current
    val colors = WaveFlowTheme.colors
    var dominant by remember { mutableStateOf(artworkUri?.let { dominantCache[it] }) }

    LaunchedEffect(artworkUri) {
        dominant = if (artworkUri == null) {
            null
        } else {
            dominantCache[artworkUri] ?: sampleDominant(context, artworkUri)?.also { dominantCache[artworkUri] = it }
        }
    }

    val cible = remember(dominant, colors) { poolColor(dominant, colors.dark, colors.atmosphere) }
    val nappe by animateColorAsState(cible, WaveFlowTheme.motion.light(), label = "nappe")
    return nappe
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
 * Pochettes déjà lues, d'une page à l'autre. Lu en composition et écrit
 * depuis [LaunchedEffect], tous deux sur le fil principal.
 */
private val dominantCache = object : LinkedHashMap<Uri, Int>(SAMPLE_CACHE_SIZE, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, Int>): Boolean = size > SAMPLE_CACHE_SIZE
}

private const val SAMPLE_CACHE_SIZE = 32
private const val SAMPLE_SIZE = 128
