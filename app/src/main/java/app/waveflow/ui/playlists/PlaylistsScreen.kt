package app.waveflow.ui.playlists

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Playlist
import app.waveflow.ui.actualisation.actualisable
import app.waveflow.ui.components.CategorySelector
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.LIBRARY_SELECTOR
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/**
 * Les playlists, une vue de la bibliothèque de Sonic Editorial
 * (`docs/design/sonic-editorial.md`, « Bibliothèque »).
 *
 * Le même en-tête que les autres vues — le titre d'écran, le sélecteur de
 * catégorie, la pastille « Playlists » ouverte —, puis la rangée du compte, où
 * « Nouvelle playlist » tient la place du tri : l'utilisateur range lui-même
 * ses playlists, il n'y a rien à trier. Puis une ligne par playlist, sur deux
 * colonnes dès qu'une ligne a la place, la pochette de son premier titre en
 * vignette.
 *
 * Les playlists vivent dans la base de l'application, pas dans le MediaStore :
 * elles se montrent même sans morceau sur l'appareil.
 *
 * @param onSelectTab ouvre une autre vue de la bibliothèque, par sa route.
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 * @param sectionDuServeur les playlists du serveur, sous celles de l'appareil
 *   (`docs/playlists-du-serveur.md`, PL1).
 * @param inviteDeLAppareil sans la permission audio, l'invite à l'accorder :
 *   elle prend la place des playlists de l'appareil, sans compte ni
 *   « Nouvelle playlist », et la section du serveur se montre dessous (PL1).
 */
@Composable
fun PlaylistsScreen(
    state: PlaylistsUiState,
    onSelectTab: (LibraryTab) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    sectionDuServeur: LazyGridScope.(gouttiere: Dp) -> Unit = {},
    inviteDeLAppareil: (@Composable () -> Unit)? = null,
) {
    // Gardée avec l'état sauvé de la route : une rotation ne ferme pas la
    // boîte en pleine saisie. Le nom tapé, lui, repart de zéro.
    var creer by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        val entete: @Composable () -> Unit = {
            PlaylistsHeader(
                count = playlistCountLabel(state).takeIf { inviteDeLAppareil == null },
                // Rien à créer tant que la base n'a pas répondu, ni quand
                // elle a échoué : l'écriture échouerait de même. Ni sans la
                // permission : l'appareil n'a rien à montrer.
                onCreate = { creer = true }.takeUnless {
                    state.isLoading || state.errorMessage != null || inviteDeLAppareil != null
                },
                onSelectTab = onSelectTab,
                gouttiere = gouttiere,
            )
        }

        // Tant que la bibliothèque se lit, pas de grille : comme les autres
        // vues, une page restaurée après la mort du processus ne compose sa
        // liste qu'une fois ses éléments là, pour retrouver sa position.
        if (state.isLoading && inviteDeLAppareil == null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                entete()
                EmptyState(
                    "Lecture de la bibliothèque…",
                    "Un instant : l'appareil compte ses morceaux.",
                    horizontalPadding = gouttiere,
                )
            }
            return@BoxWithConstraints
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(ROW_MIN_WIDTH),
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "entete", span = { GridItemSpan(maxLineSpan) }) { entete() }
            val erreur = state.errorMessage
            when {
                inviteDeLAppareil != null -> item(key = "invite", span = { GridItemSpan(maxLineSpan) }) {
                    inviteDeLAppareil()
                }
                erreur != null -> item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState("Les playlists n'ont pas pu être lues.", erreur, horizontalPadding = gouttiere)
                }
                state.playlists.isEmpty() -> item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        "Aucune playlist.",
                        "Créez-en une, ou ajoutez un titre à une playlist depuis son menu : " +
                            "elle se crée au passage.",
                        horizontalPadding = gouttiere,
                    )
                }
                else -> items(state.playlists, key = { "playlist-${it.id}" }, contentType = { "playlist" }) {
                    PlaylistRow(it, state, gouttiere, onClick = { onPlaylistClick(it) })
                }
            }
            sectionDuServeur(gouttiere)
        }
    }

    if (creer) {
        PlaylistNameDialog(
            title = "Nouvelle playlist",
            confirmLabel = "Créer",
            onConfirm = onCreatePlaylist,
            onDismiss = { creer = false },
        )
    }
}

/**
 * L'en-tête des playlists : celui de toute vue de la bibliothèque (le titre
 * d'écran, le sélecteur), et la rangée du compte avec « Nouvelle playlist ».
 */
@Composable
private fun PlaylistsHeader(
    count: String?,
    onCreate: (() -> Unit)?,
    onSelectTab: (LibraryTab) -> Unit,
    gouttiere: Dp,
) {
    val colors = WaveFlowTheme.colors
    Column {
        Text(
            "Bibliothèque",
            style = MaterialTheme.typography.displaySmall,
            color = colors.ink,
            modifier = Modifier
                .padding(start = gouttiere, top = 20.dp)
                .semantics { heading() }
                .actualisable(),
        )
        CategorySelector(
            entries = LIBRARY_SELECTOR,
            selected = LibraryTab.Playlists,
            label = { it.label },
            onSelect = onSelectTab,
            gutter = gouttiere,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .padding(horizontal = gouttiere),
        ) {
            Text(
                count.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink3,
                modifier = Modifier.weight(1f),
            )
            onCreate?.let { SonicPill(text = "Nouvelle playlist", icon = Icons.Rounded.Add, onClick = it) }
        }
    }
}

/** Une playlist : la pochette de son premier titre, son nom, son compte. */
@Composable
private fun PlaylistRow(playlist: Playlist, state: PlaylistsUiState, gouttiere: Dp, onClick: () -> Unit) {
    val titres = state.songs(playlist.id)
    TrackRow(
        title = playlist.name,
        subtitle = trackCountLabel(titres.size),
        durationMs = 0L,
        current = false,
        onClick = onClick,
        artworkUri = titres.firstOrNull()?.artworkUri,
        // Le nom en graine : une playlist garde sa teinte quand ses titres changent.
        coverSeed = playlist.name,
        showDuration = false,
        horizontalPadding = gouttiere,
    )
}

/** Une ligne a besoin de cette largeur : deux colonnes dès 680 dp, comme les titres. */
private val ROW_MIN_WIDTH = 340.dp
