package app.waveflow.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.SearchResults
import app.waveflow.model.Song
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistRow
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.PocketPill
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.TileCarousel
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.components.carouselTileWidth
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La recherche de Sonic Editorial, sur le modèle de `PocketSearch` du
 * prototype : le titre d'écran, le champ, puis les titres, les albums en
 * carrousel et les artistes en lignes ; chaque partie seulement si elle a des
 * résultats. Un appui sur un titre lit les titres trouvés, à partir de lui.
 *
 * Elle cherche sur l'appareil. Quand rien n'y répond et qu'un serveur est
 * connecté, elle propose **« Chercher sur le serveur »** ([searchContentOf]),
 * que le prototype n'a pas : un bouton explicite plutôt que des résultats
 * distants qui s'ajouteraient d'eux-mêmes, pour que les deux sources restent
 * séparées et que l'utilisateur sache toujours où il cherche.
 *
 * @param onSearchOnServer mène au catalogue du serveur avec la requête ; nul
 *   sans serveur connecté, le bouton mènerait sinon à un écran de connexion
 *   que l'utilisateur n'a pas demandé.
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 */
@Composable
fun SearchScreen(
    query: String,
    results: SearchResults,
    nowPlayingId: Long?,
    onQueryChange: (String) -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    songMenu: SongMenu,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    onSearchOnServer: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val largeur = minOf(maxWidth, SEARCH_MAX_WIDTH)
        val gouttiere = gutterFor(largeur)
        val tuile = carouselTileWidth(largeur, gouttiere)
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier
                .widthIn(max = SEARCH_MAX_WIDTH)
                .fillMaxSize(),
        ) {
            item(key = "titre") {
                Text(
                    "Recherche",
                    style = MaterialTheme.typography.displaySmall,
                    color = WaveFlowTheme.colors.ink,
                    modifier = Modifier
                        .padding(start = gouttiere, end = gouttiere, top = 20.dp, bottom = 12.dp)
                        .semantics { heading() },
                )
            }
            item(key = "champ") {
                SearchBox(
                    query = query,
                    onQueryChange = onQueryChange,
                    modifier = Modifier.padding(horizontal = gouttiere),
                )
            }
            when (val contenu = searchContentOf(query, results, onSearchOnServer != null)) {
                SearchContent.Invite -> item(key = "invite") {
                    EmptyState(
                        title = "Cherchez un titre, un album ou un artiste.",
                        detail = "Sur cet appareil : la recherche ne passe pas par le réseau.",
                        horizontalPadding = gouttiere,
                    )
                }
                is SearchContent.NoResult -> item(key = "rien") {
                    EmptyState(
                        title = "Aucun résultat pour « ${query.trim()} ».",
                        detail = if (contenu.offerServer) {
                            "Rien de tel sur cet appareil. Le serveur l'a peut-être."
                        } else {
                            "Rien de tel sur cet appareil. Essayez un autre mot, ou une partie du nom."
                        },
                        horizontalPadding = gouttiere,
                        action = onSearchOnServer?.takeIf { contenu.offerServer }?.let { chercher ->
                            { PocketPill(text = "Chercher sur le serveur", onClick = chercher) }
                        },
                    )
                }
                SearchContent.Results -> results(
                    results,
                    nowPlayingId,
                    gouttiere,
                    tuile,
                    ResultActions(onPlay, onOpenAlbum, onOpenArtist, songMenu),
                )
            }
        }
    }
}

/** Ce que montre la recherche sous son champ. */
sealed interface SearchContent {
    /** Rien de tapé : l'invite. */
    data object Invite : SearchContent

    /**
     * Rien trouvé sur l'appareil ; [offerServer] quand un serveur connecté
     * peut prendre la suite.
     */
    data class NoResult(val offerServer: Boolean) : SearchContent

    /** Les résultats de l'appareil. */
    data object Results : SearchContent
}

/**
 * Ce que montre la recherche : l'appareil d'abord, et le serveur seulement
 * quand l'appareil n'a rien. Une requête faite d'espaces ne cherche rien.
 */
fun searchContentOf(query: String, results: SearchResults, serverAvailable: Boolean): SearchContent = when {
    query.isBlank() -> SearchContent.Invite
    results.isEmpty -> SearchContent.NoResult(offerServer = serverAvailable)
    else -> SearchContent.Results
}

/** Ce que font les lignes des résultats. */
private class ResultActions(
    val onPlay: (List<Song>, Song) -> Unit,
    val onOpenAlbum: (Album) -> Unit,
    val onOpenArtist: (Artist) -> Unit,
    val songMenu: SongMenu,
)

private fun LazyListScope.results(
    resultats: SearchResults,
    nowPlayingId: Long?,
    gouttiere: Dp,
    tuile: Dp,
    actions: ResultActions,
) {
    // Les identifiants du MediaStore d'un titre, d'un album et d'un artiste
    // peuvent coïncider : chaque clé porte le nom de sa section, deux clés
    // identiques dans une même liste étant une erreur d'exécution.
    if (resultats.songs.isNotEmpty()) {
        item(key = "titres") { SearchSection("Titres", resultats.songs.size, gouttiere) }
        items(resultats.songs, key = { "titre-${it.id}" }) { song ->
            TrackRow(
                title = song.title,
                subtitle = song.displayArtist,
                durationMs = song.durationMs,
                current = song.id == nowPlayingId,
                artworkUri = song.artworkUri,
                coverSeed = song.album ?: song.title,
                // La file est la liste trouvée : enchaîner sur les résultats
                // suivants est le comportement attendu.
                onClick = { actions.onPlay(resultats.songs, song) },
                menu = actions.songMenu.actionsFor(song),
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
                    onClick = { actions.onOpenAlbum(album) },
                    modifier = m,
                )
            }
        }
    }
    if (resultats.artists.isNotEmpty()) {
        item(key = "artistes") { SearchSection("Artistes", resultats.artists.size, gouttiere) }
        items(resultats.artists, key = { "artiste-${it.id}" }) { artiste ->
            ArtistRow(artiste, onClick = { actions.onOpenArtist(artiste) }, horizontalPadding = gouttiere)
        }
    }
}

@Composable
private fun SearchSection(title: String, count: Int, gouttiere: Dp) {
    SectionTitle(
        text = "$title · $count",
        modifier = Modifier.padding(start = gouttiere, end = gouttiere, top = 16.dp),
    )
}

/**
 * Le champ de recherche de Sonic : une surface arrondie, la loupe, la saisie,
 * et de quoi l'effacer. [SearchField], fait pour une barre du haut, est
 * transparent : sur la page, il ne se voyait pas.
 *
 * Arrivé sur une recherche vide, le champ prend le focus et le clavier monte,
 * comme le faisait celui de la barre du haut : chercher est la seule chose à
 * faire ici. Une recherche déjà tapée ne le reprend pas, pour qu'on lise ses
 * résultats sans clavier.
 */
@Composable
private fun SearchBox(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focusRequester.requestFocus() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(WaveFlowTheme.shapes.pill)
            .background(colors.surface)
            .padding(start = 16.dp, end = 4.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.ink2)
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
                .focusRequester(focusRequester)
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
