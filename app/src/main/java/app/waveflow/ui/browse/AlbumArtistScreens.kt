package app.waveflow.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.ui.library.SongMenu

/**
 * La page d'un album local, lue dans [library] par son identifiant : celui
 * que porte la route, et que `NavHost` restaure après la mort du processus.
 *
 * Son menu de ligne n'a pas « Voir l'album » : c'est cette page.
 */
@Composable
fun AlbumScreen(
    library: Library,
    albumId: Long,
    nowPlayingId: Long?,
    onBack: () -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    songMenu: SongMenu,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    // Le suivi de position recompose la racine toutes les 500 ms : sans
    // mémorisation, on refiltrerait toute la bibliothèque à chaque fois.
    val album = remember(library, albumId) { library.album(albumId) }
    val songs = remember(library, albumId) { library.songsOfAlbum(albumId) }
    CollectionScreen(
        kind = CollectionKind.Album,
        title = collectionTitleOf(album?.title, library, "Album introuvable"),
        subtitle = album?.displayArtist,
        artworkUri = album?.artworkUri,
        songs = songs,
        body = collectionBodyOf(library, songs),
        errorMessage = library.errorMessage,
        nowPlayingId = nowPlayingId,
        onBack = onBack,
        onPlay = onPlay,
        onShuffle = onShuffle,
        songMenu = songMenu.withoutAlbum(),
        onRetry = onRetry,
        modifier = modifier,
        bottomPadding = bottomPadding,
    )
}

/**
 * La page d'un artiste local, dans la grammaire de celle d'un album : son
 * disque, son nom, tous ses titres, chacun avec son album.
 *
 * Son menu de ligne n'a pas « Voir l'artiste » : c'est cette page.
 */
@Composable
fun ArtistScreen(
    library: Library,
    artistId: Long,
    nowPlayingId: Long?,
    onBack: () -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    songMenu: SongMenu,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    val artist = remember(library, artistId) { library.artist(artistId) }
    val songs = remember(library, artistId) { library.songsOfArtist(artistId) }
    CollectionScreen(
        kind = CollectionKind.Artiste,
        title = collectionTitleOf(artist?.name, library, "Artiste introuvable"),
        subtitle = null,
        artworkUri = artist?.artworkUri,
        songs = songs,
        body = collectionBodyOf(library, songs),
        errorMessage = library.errorMessage,
        nowPlayingId = nowPlayingId,
        onBack = onBack,
        onPlay = onPlay,
        onShuffle = onShuffle,
        songMenu = songMenu.withoutArtist(),
        onRetry = onRetry,
        modifier = modifier,
        bottomPadding = bottomPadding,
    )
}
