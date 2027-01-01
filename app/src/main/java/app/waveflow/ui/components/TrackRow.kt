package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.data.local.EtatDePiste
import app.waveflow.ui.formatDuration
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La hauteur d'une ligne de liste de Sonic Editorial : 56 dp, la vignette à 44
 * — assez pour une cible et une pochette lisible, serré pour qu'une grande
 * collection se parcoure.
 */
val TRACK_ROW_HEIGHT = 56.dp
private val TRACK_ROW_THUMB = 44.dp

/**
 * Une ligne de titre compacte de Sonic Editorial : vignette au besoin, titre,
 * seconde ligne, durée, menu.
 *
 * Le morceau courant — qu'il joue ou soit en pause — prend l'accent et l'onde
 * ([WaveMark]) à la place de sa durée, le même signe que l'onglet ouvert ; le
 * lecteur d'écran l'annonce « Morceau courant », pas « En lecture ».
 *
 * @param subtitle la seconde ligne ; nulle quand elle ne dirait que ce que la
 *   page dit déjà — l'artiste de l'album, sur la page de l'album.
 * @param artworkUri la vignette ; voir [showArtwork].
 * @param showArtwork faux sur la page d'un album, où la pochette ne se répète
 *   pas à chaque ligne.
 * @param menu les actions du menu de la ligne ; aucun bouton de menu sans elles.
 * @param coverSeed la graine de la pochette de secours (voir [Artwork]) ; le
 *   titre par défaut.
 * @param surLeServeur fait suivre la seconde ligne du nuage du serveur
 *   ([MarqueDuServeur]).
 * @param horsLigne où en est la copie gardée sur le téléphone ; `null` si rien
 *   ne la garde.
 * @param introuvable le dit sous la ligne : le serveur ne la rend plus.
 */
@Composable
fun TrackRow(
    title: String,
    subtitle: String?,
    durationMs: Long,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkUri: Uri? = null,
    showArtwork: Boolean = true,
    menu: List<RowAction> = emptyList(),
    horizontalPadding: Dp = 20.dp,
    showDuration: Boolean = true,
    coverSeed: String? = null,
    surLeServeur: Boolean = false,
    horsLigne: EtatDePiste? = null,
    introuvable: Boolean = false,
) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_HEIGHT)
            .clickable(onClick = onClick)
            .semantics { if (current) stateDescription = "Morceau courant" }
            .padding(start = horizontalPadding, end = if (menu.isEmpty()) horizontalPadding else 4.dp),
    ) {
        if (showArtwork) {
            Artwork(
                artworkUri = artworkUri,
                seed = coverSeed ?: title,
                shape = WaveFlowTheme.shapes.thumbnail,
                modifier = Modifier.size(TRACK_ROW_THUMB),
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (current) colors.accent else colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                SousTitre(it, style = MaterialTheme.typography.bodyMedium, surLeServeur = surLeServeur)
            }
            if (introuvable) {
                Text(
                    stringResource(R.string.hl_introuvable),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.ink2,
                )
            }
        }
        horsLigne?.let {
            Spacer(Modifier.width(12.dp))
            MarqueHorsLigne(it)
        }
        Spacer(Modifier.width(12.dp))
        if (current) {
            WaveMark(modifier = Modifier.size(24.dp, 6.dp), color = colors.accent)
        } else if (showDuration) {
            Text(formatDuration(durationMs), style = MaterialTheme.typography.labelMedium, color = colors.ink3)
        }
        if (menu.isNotEmpty()) RowMenu(title = title, actions = menu)
    }
}

/**
 * Le menu d'une ligne, au niveau flottant et à la forme d'une surface : le
 * `DropdownMenu` de Material prendrait sinon le fond des barres et la forme du
 * champ. Ses libellés sont à l'encre des titres — jamais `ink3` sur `floating`.
 */
@Composable
private fun RowMenu(title: String, actions: List<RowAction>) {
    var ouvert by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { ouvert = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Options de $title", tint = WaveFlowTheme.colors.ink3)
        }
        DropdownMenu(
            expanded = ouvert,
            onDismissRequest = { ouvert = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = WaveFlowTheme.colors.floating,
        ) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                action.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = WaveFlowTheme.colors.ink,
                            )
                            action.detail?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = WaveFlowTheme.colors.ink2,
                                )
                            }
                        }
                    },
                    onClick = {
                        ouvert = false
                        action.onClick()
                    },
                )
            }
        }
    }
}
