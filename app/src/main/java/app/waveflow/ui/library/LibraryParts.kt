package app.waveflow.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Artist
import app.waveflow.model.Song
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.components.ArtistPortrait
import app.waveflow.ui.components.PocketPill
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.TRACK_ROW_HEIGHT
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/*
 * Les pièces de Sonic Editorial que partagent la bibliothèque, les pages
 * d'album et d'artiste, et la recherche (lot 5), reprises du prototype
 * (`PocketParts.kt`, `PocketLibrary.kt`). Elles ne sortent pas de ces écrans :
 * `internal` au module, et non dans `ui/components/`.
 */

/** La gouttière d'une page de Sonic : 20 dp sur un écran étroit, 24 au-delà. */
internal fun gutterFor(width: Dp): Dp = if (width < NARROW_WIDTH) 20.dp else 24.dp

/** Sous cette largeur, la gouttière se resserre. */
private val NARROW_WIDTH = 400.dp

/**
 * Le sélecteur de catégorie : des pastilles qui défilent. Celle qui est
 * ouverte est **pleine d'encre** — encre claire sur le sombre, encre sombre
 * sur le clair : on sait toujours où l'on est, sans soulignement serré.
 *
 * Chaque pastille est un onglet pour le lecteur d'écran, dans un groupe
 * sélectionnable : il annonce l'ouverte « sélectionnée ».
 */
@Composable
internal fun CategorySelector(
    selected: LibraryTab,
    onSelect: (LibraryTab) -> Unit,
    gutter: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    LazyRow(
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.selectableGroup(),
    ) {
        items(LIBRARY_SELECTOR, key = { it.route }) { entree ->
            val ouverte = entree == selected
            // La cible fait 48 dp de haut ; la pastille qu'on voit, 34 — le
            // sélecteur ne pèse pas plus que ce qu'il désigne.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = ouverte, role = Role.Tab, onClick = { onSelect(entree) }),
            ) {
                Text(
                    text = entree.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (ouverte) colors.canvas else colors.ink2,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(WaveFlowTheme.shapes.pill)
                        .background(if (ouverte) colors.ink else colors.surface)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/**
 * La rangée sous le sélecteur : le compte de la vue, et son tri — un menu
 * des ordres que les données permettent. Sans compte (la bibliothèque se lit,
 * ou est vide) ou sans ordre à choisir, le menu n'est pas proposé.
 */
@Composable
internal fun SortRow(
    count: String?,
    orders: List<SortOrder>,
    selected: SortOrder?,
    onSelect: (SortOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    var ouvert by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
    ) {
        Text(
            count.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.ink3,
            modifier = Modifier.weight(1f),
        )
        if (orders.size > 1 && count != null && selected != null) {
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(WaveFlowTheme.shapes.pill)
                        .clickable(role = Role.Button, onClickLabel = "Changer le tri") { ouvert = true }
                        .padding(start = 10.dp, end = 4.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Sort,
                        contentDescription = null,
                        tint = colors.ink2,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(selected.label, style = MaterialTheme.typography.labelLarge, color = colors.ink2)
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = colors.ink3)
                }
                DropdownMenu(
                    expanded = ouvert,
                    onDismissRequest = { ouvert = false },
                    shape = MaterialTheme.shapes.medium,
                    containerColor = colors.floating,
                ) {
                    orders.forEach { ordre ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    ordre.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (ordre == selected) colors.accent else colors.ink,
                                )
                            },
                            onClick = {
                                ouvert = false
                                onSelect(ordre)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Une ligne d'artiste : son disque, son nom, ses albums et ses titres. */
@Composable
internal fun ArtistRow(artist: Artist, onClick: () -> Unit, horizontalPadding: Dp) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_HEIGHT)
            .clickable(onClickLabel = "Ouvrir l'artiste", onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
    ) {
        ArtistPortrait(name = artist.name, artworkUri = artist.artworkUri, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                artist.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${albumCountLabel(artist.albumCount)} · ${trackCountLabel(artist.trackCount)}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink2,
            )
        }
    }
}

/**
 * L'action principale d'une page : une pilule pleine d'accent. Les
 * secondaires sont des [PocketPill] tonales.
 */
@Composable
internal fun PrimaryPill(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    Surface(
        onClick = onClick,
        shape = WaveFlowTheme.shapes.pill,
        color = colors.accent,
        modifier = modifier.semantics { role = Role.Button },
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

/** « Réessayer », l'action d'un état vide d'échec ; rien sans [onRetry]. */
internal fun retryAction(onRetry: (() -> Unit)?): (@Composable () -> Unit)? =
    onRetry?.let { relancer -> { PocketPill(text = "Réessayer", onClick = relancer) } }

/**
 * Étend [amount] de part et d'autre au-delà de la place reçue : une rangée
 * qui défile dans une grille déjà bordée de sa gouttière va jusqu'au bord de
 * l'écran, au lieu d'être coupée net au bord de la gouttière.
 */
internal fun Modifier.bleed(amount: Dp): Modifier = layout { mesurable, contraintes ->
    val extra = amount.roundToPx() * 2
    val largeur = contraintes.maxWidth + extra
    val place = mesurable.measure(contraintes.copy(minWidth = largeur, maxWidth = largeur))
    layout(contraintes.maxWidth, place.height) { place.place(-extra / 2, 0) }
}

/**
 * Ce que peut faire le menu d'une ligne de titre. Une action nulle n'est pas
 * proposée : « Voir l'album » n'a pas lieu d'être sur la page de cet album.
 */
class SongMenu(
    val onAddToPlaylist: (Song) -> Unit,
    val onOpenAlbum: ((Song) -> Unit)?,
    val onOpenArtist: ((Song) -> Unit)?,
) {
    /** Les actions du menu de [song], dans l'ordre du prototype. */
    fun actionsFor(song: Song): List<RowAction> = buildList {
        add(RowAction("Ajouter à une playlist") { onAddToPlaylist(song) })
        onOpenAlbum?.let { ouvrir -> add(RowAction("Voir l'album") { ouvrir(song) }) }
        onOpenArtist?.let { ouvrir -> add(RowAction("Voir l'artiste") { ouvrir(song) }) }
    }

    /** Le même menu, sans « Voir l'album » : celui de la page d'un album. */
    fun withoutAlbum(): SongMenu = SongMenu(onAddToPlaylist, null, onOpenArtist)

    /** Le même menu, sans « Voir l'artiste » : celui de la page d'un artiste. */
    fun withoutArtist(): SongMenu = SongMenu(onAddToPlaylist, onOpenAlbum, null)
}
