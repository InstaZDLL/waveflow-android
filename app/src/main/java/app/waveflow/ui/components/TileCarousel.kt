package app.waveflow.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Une rangée de tuiles de Sonic Editorial qui défile, où une troisième
 * dépasse : l'invitation à faire défiler.
 *
 * @param tileWidth la largeur d'une tuile, d'ordinaire [carouselTileWidth] ;
 *   la tuile la reçoit dans le `Modifier` que [tile] doit lui poser.
 */
@Composable
fun <T> TileCarousel(
    items: List<T>,
    key: (T) -> Any,
    gutter: Dp,
    tileWidth: Dp,
    modifier: Modifier = Modifier,
    tile: @Composable (T, Modifier) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(CAROUSEL_SPACING),
        modifier = modifier,
    ) {
        items(items, key = key) { item -> tile(item, Modifier.width(tileWidth)) }
    }
}

/**
 * La largeur d'une tuile de carrousel dans une largeur [available] : deux
 * tuiles et le bord d'une troisième, bornée entre [min] et [max] — une
 * tablette montre plus de tuiles, pas des tuiles géantes.
 */
fun carouselTileWidth(available: Dp, gutter: Dp, min: Dp = 132.dp, max: Dp = 200.dp): Dp {
    val largeur = (available - gutter - CAROUSEL_SPACING * 2) / CAROUSEL_VISIBLE
    return largeur.coerceIn(min, max)
}

/** L'écart entre deux tuiles. */
val CAROUSEL_SPACING = 12.dp

/** Deux tuiles pleines et un peu plus du tiers de la troisième. */
private const val CAROUSEL_VISIBLE = 2.35f
