package app.waveflow.ui.home

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.oklchToColor
import coil.compose.AsyncImage

/*
 * Les pièces du prototype dont l'accueil a besoin et que le lot 0 n'a pas
 * portées. Chacune est copiée de `app/src/debug/.../prototype/` au plus près,
 * jetons de `Pocket` remplacés par ceux de `WaveFlowTheme`, et rien d'autre :
 * elles cèdent la place aux composants partagés quand un second écran les
 * portera dans `ui/components/` (le lot 5 pour `ArtistPortrait` et
 * `TileCarousel`). La nappe et la ligne de progression sont dans
 * `HomeAtmosphere.kt`.
 */

/** Copie de `PrimaryPill` (`PocketParts.kt`), plus son rôle de bouton, en attendant le composant partagé. */
@Composable
internal fun PrimaryPill(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    Surface(
        onClick = onClick,
        shape = WaveFlowTheme.shapes.pill,
        color = colors.accent,
        modifier = modifier.semantics {
            contentDescription = text
            // Le Surface cliquable de Material 3 ne pose pas de rôle : TalkBack doit
            // annoncer un bouton.
            role = Role.Button
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 22.dp),
        ) {
            Icon(icon, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, color = colors.onAccent, maxLines = 1)
        }
    }
}

/** Copie de `TileCarousel` (`PocketParts.kt`), en attendant le composant partagé. */
@Composable
internal fun <T> TileCarousel(
    items: List<T>,
    key: (T) -> Any,
    gutter: Dp,
    tileWidth: Dp,
    tile: @Composable (T, Modifier) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(TILE_SPACING),
    ) {
        items(items, key = key) { item -> tile(item, Modifier.width(tileWidth)) }
    }
}

/** L'écart entre deux tuiles. */
internal val TILE_SPACING = 12.dp

/** Copie de `carouselTileWidth` (`PocketRules.kt`), en attendant le composant partagé. */
internal fun carouselTileWidth(available: Dp, gutter: Dp, min: Dp = 132.dp, max: Dp = 200.dp): Dp {
    val visibles = CAROUSEL_VISIBLE
    val largeur = (available - gutter - TILE_SPACING * 2) / visibles
    return largeur.coerceIn(min, max)
}

/** Deux tuiles pleines et un peu plus du tiers de la troisième. */
private const val CAROUSEL_VISIBLE = 2.35f

/** Copie d'`ArtistPortrait` (`PocketParts.kt`), en attendant le composant partagé. */
@Composable
internal fun ArtistPortrait(name: String, artworkUri: Uri?, size: Dp, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(WaveFlowTheme.shapes.portrait)
            .background(artistTint(name, colors.dark)),
    ) {
        Text(
            text = initialsOf(name),
            style = if (size >=
                LARGE_PORTRAIT
            ) {
                MaterialTheme.typography.displaySmall
            } else {
                MaterialTheme.typography.titleMedium
            },
            color = colors.ink,
        )
        if (artworkUri != null) {
            AsyncImage(
                model = artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val LARGE_PORTRAIT = 96.dp

/** Copie d'`initialsOf` (`PocketRules.kt`), en attendant le composant partagé. */
internal fun initialsOf(name: String): String {
    if (name.isBlank() || name == UNKNOWN_ARTIST) return "?"
    return name.split(' ', '-', '_')
        .filter { mot -> mot.firstOrNull()?.isLetterOrDigit() == true }
        .take(2)
        .joinToString("") { mot -> mot.first().uppercase() }
        .ifEmpty { name.first().uppercase() }
}

/** Ce que l'application affiche pour un artiste sans tag (`orUnknownArtist`). */
private const val UNKNOWN_ARTIST = "Artiste inconnu"

/** Copie d'`artistTint` (`PocketRules.kt`), en attendant le composant partagé. */
internal fun artistTint(name: String, dark: Boolean): Color {
    val teinte = ((name.hashCode() % HUE_TURN) + HUE_TURN) % HUE_TURN
    return oklchToColor(
        if (dark) TINT_DARK_L else TINT_LIGHT_L,
        if (dark) TINT_DARK_C else TINT_LIGHT_C,
        teinte.toFloat(),
    )
}

private const val HUE_TURN = 360
private const val TINT_DARK_L = 0.36f
private const val TINT_DARK_C = 0.06f
private const val TINT_LIGHT_L = 0.88f
private const val TINT_LIGHT_C = 0.05f

/** Copie de `countOf` (`PocketRules.kt`), en attendant le composant partagé. */
internal fun countOf(count: Int, singular: String, plural: String): String =
    "$count ${if (count > 1) plural else singular}"
