package app.waveflow.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistRow
import app.waveflow.ui.components.CAROUSEL_SPACING
import app.waveflow.ui.components.CategorySelector
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La bibliothèque de Sonic Editorial : un vrai navigateur de musique
 * (`docs/design/sonic-editorial.md`, « Bibliothèque »).
 *
 * Le titre d'écran, puis le sélecteur de catégorie — des pastilles qui
 * défilent, celle qui est ouverte pleine d'encre —, la rangée du compte et du
 * tri, puis la vue : les albums en grille (deux colonnes sur un téléphone,
 * plus sur une tablette), les artistes et les titres en lignes, sur deux
 * colonnes dès qu'une ligne a la place. Une seule surface qui défile, des clés
 * stables : elle tient des milliers de titres.
 *
 * Chaque vue est une route (`LibraryTab`) : la pastille touchée ouvre la
 * sienne par [onSelectTab], et `NavHost` garde la pile, qu'il restaure après
 * la mort du processus. Le tri choisi est gardé par vue, avec l'état sauvé de
 * sa route. Les playlists et le serveur ont encore leurs anciens écrans : leur
 * pastille y mène.
 *
 * @param tab la vue montrée : les albums, les artistes ou les titres.
 * @param onPlay lance la file [queue] à partir de [song] : sur les titres, la
 *   liste dans l'ordre affiché.
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 */
@Composable
fun LibraryScreen(
    library: Library,
    tab: LibraryTab,
    nowPlayingId: Long?,
    onSelectTab: (LibraryTab) -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    songMenu: SongMenu,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    var choisi by rememberSaveable(tab) { mutableStateOf<SortOrder?>(null) }
    val ordre = sortOrderOf(tab, choisi)
    // Trié une fois par bibliothèque et par ordre, pas à chaque recomposition
    // de la racine (le suivi de position la recompose toutes les 500 ms).
    val vue = remember(library, tab, ordre) { libraryViewOf(library, tab, ordre) }
    val compte = remember(library, tab) { countLabelOf(library, tab) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        val tuiles = tab == LibraryTab.Albums
        // Les tuiles tiennent leur gouttière par la grille ; les lignes la
        // portent elles-mêmes, pour que leur fond touché aille jusqu'au bord.
        val marge = if (tuiles) gouttiere else 0.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (tuiles) ALBUM_MIN_WIDTH else ROW_MIN_WIDTH),
            contentPadding = PaddingValues(start = marge, end = marge, bottom = bottomPadding + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(if (tuiles) CAROUSEL_SPACING else 0.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "titre", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Bibliothèque",
                    style = MaterialTheme.typography.displaySmall,
                    color = WaveFlowTheme.colors.ink,
                    modifier = Modifier
                        .padding(start = gouttiere - marge, top = 20.dp)
                        .semantics { heading() },
                )
            }
            item(key = "categories", span = { GridItemSpan(maxLineSpan) }) {
                CategorySelector(
                    entries = LIBRARY_SELECTOR,
                    selected = tab,
                    label = { it.label },
                    onSelect = onSelectTab,
                    gutter = gouttiere,
                    // En grille, la gouttière est déjà celle de la grille : les
                    // pastilles débordent jusqu'au bord pour défiler sous le
                    // doigt, comme dans les autres vues.
                    modifier = Modifier
                        .bleed(marge)
                        .padding(vertical = 4.dp),
                )
            }
            item(key = "tri", span = { GridItemSpan(maxLineSpan) }) {
                SortRow(
                    count = compte,
                    orders = sortOrdersFor(tab),
                    selected = ordre,
                    onSelect = { choisi = it },
                    modifier = Modifier.padding(horizontal = gouttiere - marge),
                )
            }
            val erreur = library.errorMessage
            when {
                library.isLoading -> message(
                    "Lecture de la bibliothèque…",
                    "Un instant : l'appareil compte ses morceaux.",
                )
                erreur != null -> message("La bibliothèque n'a pas pu être lue.", erreur, retryAction(onRetry))
                library.isEmpty -> message(
                    "Aucun morceau sur l'appareil.",
                    "Copiez de la musique dans le dossier Musique du téléphone : WaveFlow la trouvera.",
                )
                else -> when (vue) {
                    is LibraryView.Albums -> albums(vue.albums, onOpenAlbum)
                    is LibraryView.Artists -> artists(vue.artists, gouttiere, onOpenArtist)
                    is LibraryView.Songs -> songs(vue.songs, nowPlayingId, gouttiere, onPlay, songMenu)
                    null -> Unit
                }
            }
        }
    }
}

private fun LazyGridScope.message(title: String, detail: String, action: (@Composable () -> Unit)? = null) {
    item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
        EmptyState(title, detail, action = action)
    }
}

private fun LazyGridScope.albums(albums: List<Album>, onOpenAlbum: (Album) -> Unit) {
    items(albums, key = { "album-${it.id}" }, contentType = { "album" }) { album ->
        // L'écart entre deux rangées vit dans la tuile : posé sur la grille,
        // il s'appliquait aussi au titre et au sélecteur.
        AlbumTile(
            title = album.title,
            subtitle = album.displayArtist,
            artworkUri = album.artworkUri,
            onClick = { onOpenAlbum(album) },
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
}

private fun LazyGridScope.artists(artists: List<Artist>, gouttiere: Dp, onOpenArtist: (Artist) -> Unit) {
    items(artists, key = { "artiste-${it.id}" }, contentType = { "artiste" }) { artiste ->
        ArtistRow(artiste, onClick = { onOpenArtist(artiste) }, horizontalPadding = gouttiere)
    }
}

private fun LazyGridScope.songs(
    songs: List<Song>,
    nowPlayingId: Long?,
    gouttiere: Dp,
    onPlay: (List<Song>, Song) -> Unit,
    songMenu: SongMenu,
) {
    items(songs, key = { "titre-${it.id}" }, contentType = { "titre" }) { song ->
        TrackRow(
            title = song.title,
            subtitle = song.displayArtist,
            durationMs = song.durationMs,
            current = song.id == nowPlayingId,
            artworkUri = song.artworkUri,
            // La graine de l'album : sans pochette, la vignette d'un titre a
            // la teinte de la tuile de son album.
            coverSeed = song.album ?: song.title,
            // La file suit l'ordre affiché : on lance la liste qu'on voit.
            onClick = { onPlay(songs, song) },
            menu = songMenu.actionsFor(song),
            horizontalPadding = gouttiere,
        )
    }
}

/** Sous cette largeur de tuile, la grille perd une colonne : deux sur un téléphone. */
private val ALBUM_MIN_WIDTH = 150.dp

/** Une ligne a besoin de cette largeur : deux colonnes de lignes dès 680 dp. */
private val ROW_MIN_WIDTH = 340.dp
