package app.waveflow.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Song
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.theme.WaveFlowTheme

/*
 * Les pièces que partagent la bibliothèque, les pages d'album et d'artiste,
 * et la recherche de Sonic (lot 5). Celles qui servent aussi ailleurs — le
 * sélecteur, la ligne d'artiste, la pilule d'accent — sont dans
 * `ui/components/`.
 */

/** La gouttière d'une page de Sonic : 20 dp sur un écran étroit, 24 au-delà. */
internal fun gutterFor(width: Dp): Dp = if (width < NARROW_WIDTH) 20.dp else 24.dp

/** Sous cette largeur, la gouttière se resserre. */
private val NARROW_WIDTH = 400.dp

/**
 * La rangée sous le sélecteur : le compte de la vue, le filtre de source et le
 * tri. Sans compte (la bibliothèque se lit, ou n'a rien à montrer) ou sans
 * ordre à choisir, le tri n'est pas proposé ; le filtre, lui, reste : c'est
 * peut-être lui qui vide la liste (U4 de `docs/bibliotheque-unifiee.md`).
 *
 * @param filtre le filtre en cours ; `null` quand il ne se propose pas (U5, U6).
 */
@Composable
internal fun SortRow(
    count: String?,
    orders: List<SortOrder>,
    selected: SortOrder?,
    onSelect: (SortOrder) -> Unit,
    modifier: Modifier = Modifier,
    filtre: FiltreDeSource? = null,
    onFiltrer: (FiltreDeSource) -> Unit = {},
) {
    // Sur un écran étroit, ou à grande police, les menus passent à la ligne :
    // coupés, ils ne diraient plus ce qui est choisi.
    FlowRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
    ) {
        Text(
            count.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = WaveFlowTheme.colors.ink3,
        )
        FlowRow(horizontalArrangement = Arrangement.End) {
            filtre?.let {
                MenuDeChoix(
                    icone = Icons.Rounded.FilterList,
                    description = "Source",
                    geste = "Changer la source",
                    choix = FiltreDeSource.entries,
                    choisi = it,
                    label = FiltreDeSource::label,
                    onChoisir = onFiltrer,
                )
            }
            if (orders.size > 1 && count != null && selected != null) {
                MenuDeChoix(
                    icone = Icons.AutoMirrored.Rounded.Sort,
                    description = null,
                    geste = "Changer le tri",
                    choix = orders,
                    choisi = selected,
                    label = SortOrder::label,
                    onChoisir = onSelect,
                )
            }
        }
    }
}

/**
 * Un menu à choix unique, replié sur ce qui est choisi.
 *
 * @param description ce que dit le lecteur d'écran avant le choix, quand son
 *   libellé seul ne suffit pas (« Tout »).
 */
@Composable
private fun <T> MenuDeChoix(
    icone: ImageVector,
    description: String?,
    geste: String,
    choix: List<T>,
    choisi: T,
    label: (T) -> String,
    onChoisir: (T) -> Unit,
) {
    val colors = WaveFlowTheme.colors
    var ouvert by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(WaveFlowTheme.shapes.pill)
                .clickable(role = Role.Button, onClickLabel = geste) { ouvert = true }
                .padding(start = 10.dp, end = 4.dp),
        ) {
            Icon(icone, contentDescription = description, tint = colors.ink2, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label(choisi), style = MaterialTheme.typography.labelLarge, color = colors.ink2)
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = colors.ink3)
        }
        DropdownMenu(
            expanded = ouvert,
            onDismissRequest = { ouvert = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.floating,
        ) {
            choix.forEach { propose ->
                DropdownMenuItem(
                    text = {
                        Text(
                            label(propose),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (propose == choisi) colors.accent else colors.ink,
                        )
                    },
                    onClick = {
                        ouvert = false
                        onChoisir(propose)
                    },
                    modifier = Modifier.semantics { selected = propose == choisi },
                )
            }
        }
    }
}

/** « Réessayer », l'action d'un état vide d'échec ; rien sans [onRetry]. */
internal fun retryAction(onRetry: (() -> Unit)?): (@Composable () -> Unit)? =
    onRetry?.let { relancer -> { SonicPill(text = "Réessayer", onClick = relancer) } }

/** Le bouton de [message], s'il en propose un. */
internal fun boutonDe(
    message: MessageDeListe,
    onRetry: () -> Unit,
    onToutMontrer: () -> Unit,
): (@Composable () -> Unit)? = when (message.action) {
    ActionDuMessage.RELIRE_L_APPAREIL -> retryAction(onRetry)
    ActionDuMessage.TOUT_MONTRER -> {
        { SonicPill(text = "Revenir à « Tout »", onClick = onToutMontrer) }
    }
    null -> null
}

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
    /** Les actions du menu de [song], dans leur ordre d'affichage. */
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
