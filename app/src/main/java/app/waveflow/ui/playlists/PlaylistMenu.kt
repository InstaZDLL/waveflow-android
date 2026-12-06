package app.waveflow.ui.playlists

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.waveflow.model.Playlist
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le menu de la page d'une playlist, dans sa barre : renommer, supprimer.
 *
 * Il porte lui-même ses boîtes de dialogue, pour que la page n'ait qu'à le
 * placer et à recevoir les deux actions. Il est dessiné comme le menu d'une
 * ligne ([app.waveflow.ui.components.TrackRow]) : au niveau flottant, ses
 * libellés à l'encre des titres.
 */
@Composable
fun PlaylistMenu(
    playlist: Playlist,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val colors = WaveFlowTheme.colors
    // Le menu s'ouvre sous le bouton : la boîte les tient ensemble.
    Box {
        IconButton(onClick = { menuExpanded = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Options de la playlist", tint = colors.ink)
        }

        // Au niveau flottant, à la forme d'une surface : DropdownMenu prendrait
        // sinon le fond des barres et la forme du champ.
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.floating,
        ) {
            DropdownMenuItem(
                text = { Text("Renommer", style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                onClick = {
                    menuExpanded = false
                    showRenameDialog = true
                },
            )
            DropdownMenuItem(
                text = { Text("Supprimer", style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                onClick = {
                    menuExpanded = false
                    showDeleteDialog = true
                },
            )
        }
    }

    if (showRenameDialog) {
        PlaylistNameDialog(
            title = "Renommer la playlist",
            confirmLabel = "Renommer",
            initialName = playlist.name,
            onConfirm = onRename,
            onDismiss = { showRenameDialog = false },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Supprimer la playlist") },
            text = { Text("Supprimer « ${playlist.name} » ? Les morceaux restent sur l'appareil.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDelete()
                    },
                ) {
                    Text("Supprimer")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Annuler") }
            },
        )
    }
}
