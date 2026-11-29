package app.waveflow.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.waveflow.model.SearchResults
import app.waveflow.model.Song
import app.waveflow.ui.player.PlayerUiState

/**
 * La recherche de Pocket : le modèle de production (`SearchViewModel`,
 * `SearchResults` — titres, albums, artistes classés par pertinence) sous la
 * grammaire de la bibliothèque. Le titre d'écran, le champ, puis les titres,
 * les albums en carrousel, les artistes en lignes ; chaque partie seulement si
 * elle a des résultats. Un appui sur un titre lit les titres trouvés, à partir
 * de lui.
 *
 * Elle ne cherche que sur l'appareil, comme le prototype : la recherche sur le
 * serveur reste celle de l'application.
 */
@Composable
fun PocketSearch(
    search: PocketSearchState,
    player: PlayerUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val largeur = minOf(maxWidth, SEARCH_MAX_WIDTH)
        val gouttiere = if (largeur < NARROW_WIDTH) 20.dp else 24.dp
        val tuile = carouselTileWidth(largeur, gouttiere)
        val resultats = search.results
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier
                .widthIn(max = SEARCH_MAX_WIDTH)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            item(key = "titre") {
                Text(
                    "Recherche",
                    style = MaterialTheme.typography.displaySmall,
                    color = Pocket.colors.ink,
                    modifier = Modifier
                        .padding(start = gouttiere, end = gouttiere, top = 20.dp, bottom = 12.dp)
                        .semantics { heading() },
                )
            }
            item(key = "champ") {
                PocketSearchField(
                    query = search.query,
                    onQueryChange = search.onQueryChange,
                    modifier = Modifier.padding(horizontal = gouttiere),
                )
            }
            when {
                search.query.isBlank() -> item(key = "invite") {
                    EmptyState(
                        title = "Cherchez un titre, un album ou un artiste.",
                        detail = "Sur cet appareil : la recherche ne passe pas par le réseau.",
                        horizontalPadding = gouttiere,
                    )
                }
                resultats.isEmpty -> item(key = "rien") {
                    EmptyState(
                        title = "Aucun résultat pour « ${search.query.trim()} ».",
                        detail = "Rien de tel sur cet appareil. Essayez un autre mot, ou une partie du nom.",
                        horizontalPadding = gouttiere,
                    )
                }
                else -> results(resultats, player, gouttiere, tuile, actions)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.results(
    resultats: SearchResults,
    player: PlayerUiState,
    gouttiere: androidx.compose.ui.unit.Dp,
    tuile: androidx.compose.ui.unit.Dp,
    actions: LibraryActions,
) {
    if (resultats.songs.isNotEmpty()) {
        item(key = "titres") { SearchSection("Titres", resultats.songs.size, gouttiere) }
        items(resultats.songs, key = { "titre-${it.id}" }) { song: Song ->
            TrackRow(
                title = song.title,
                subtitle = song.displayArtist,
                durationMs = song.durationMs,
                current = player.track?.localSongId == song.id,
                artworkUri = song.artworkUri,
                coverSeed = song.album ?: song.title,
                onClick = { actions.onPlay(resultats.songs, song) },
                menu = actions.rowMenu(song),
                horizontalPadding = gouttiere,
            )
        }
    }
    if (resultats.albums.isNotEmpty()) {
        item(key = "albums") {
            SearchSection("Albums", resultats.albums.size, gouttiere)
            TileCarousel(items = resultats.albums, key = { it.id }, gutter = gouttiere, tileWidth = tuile) { album, m ->
                AlbumTile(
                    title = album.title,
                    subtitle = album.displayArtist,
                    artworkUri = album.artworkUri,
                    onClick = { actions.onOpenAlbum(album.id) },
                    modifier = m,
                )
            }
        }
    }
    if (resultats.artists.isNotEmpty()) {
        item(key = "artistes") { SearchSection("Artistes", resultats.artists.size, gouttiere) }
        items(resultats.artists, key = { "artiste-${it.id}" }) { artiste ->
            ArtistRow(artiste, onClick = { actions.onOpenArtist(artiste.id) }, horizontalPadding = gouttiere)
        }
    }
}

@Composable
private fun SearchSection(title: String, count: Int, gouttiere: androidx.compose.ui.unit.Dp) {
    SectionTitle(
        text = "$title · $count",
        modifier = Modifier
            .padding(start = gouttiere, end = gouttiere, top = 16.dp)
            .semantics { heading() },
    )
}

/**
 * Le champ de recherche de Pocket : une surface arrondie, la loupe, la saisie,
 * et de quoi l'effacer. Celui de production, fait pour une barre du haut, est
 * transparent : sur la page de Pocket, il ne se voyait pas.
 */
@Composable
private fun PocketSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Pocket.colors
    val focus = LocalFocusManager.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(PocketShapes.action)
            .background(colors.surface)
            .padding(start = 16.dp, end = 4.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.ink2)
        // Le champ de material3, comme celui de production, mais transparent
        // sur la surface de Pocket et à ses encres.
        TextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Titre, album ou artiste", style = MaterialTheme.typography.bodyLarge) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // La recherche se fait en tapant : la touche du clavier le range.
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
                focusedPlaceholderColor = colors.ink3,
                unfocusedPlaceholderColor = colors.ink3,
                cursorColor = colors.accent,
            ),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "Rechercher" },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(Icons.Rounded.Close, contentDescription = "Effacer la recherche", tint = colors.ink2)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** La colonne de la recherche, au plus : une tablette ne l'étire pas. */
private val SEARCH_MAX_WIDTH = 840.dp
