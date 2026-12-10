package app.waveflow.ui.server.catalog

import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSong
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.navigation.LibraryTab

/**
 * Ce que touchent les éléments du catalogue.
 *
 * @property onLoadRadios relit les radios : à l'ouverture de leur vue, et pour
 *   réessayer (`docs/radios.md`, D2).
 */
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
    val onPlayRadio: (RadioStation) -> Unit,
    val onLoadRadios: () -> Unit,
    /**
     * Le menu ⋮ d'une piste trouvée : son favori et « Noter… »
     * (`docs/donnees-personnelles.md`, D24). Vide sans session.
     */
    val menuDePiste: (RemoteSong) -> List<RowAction> = { emptyList() },
)
