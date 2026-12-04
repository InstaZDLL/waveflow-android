package app.waveflow.ui.server.catalog

import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSong
import app.waveflow.ui.navigation.LibraryTab

/** Ce que touchent les éléments du catalogue. */
data class CatalogActions(
    val onSelectTab: (LibraryTab) -> Unit,
    val onOpenAccount: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onPlaySong: (RemoteSong) -> Unit,
    val onOpenAlbum: (RemoteAlbum) -> Unit,
    val onOpenArtist: (RemoteArtist) -> Unit,
    val onLoadMoreAlbums: () -> Unit,
    val onLoadMoreArtists: () -> Unit,
    val onRetryAlbums: () -> Unit,
    val onRetryArtists: () -> Unit,
)
