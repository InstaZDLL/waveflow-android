package app.waveflow.ui.library

import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.navigation.LibraryTab

/**
 * Les gestes de la bibliothèque. Chaque source a les siens : un élément ouvre
 * la page de la sienne, et une file n'en mêle jamais deux (U17 et U18 de
 * `docs/bibliotheque-unifiee.md`).
 *
 * @property onPlay lance la file [queue][onPlay] des titres de l'appareil, dans
 *   l'ordre affiché, à partir d'un titre ; [onPlayRemote] de même pour le serveur.
 * @property menuDuServeur les actions du menu d'un titre du serveur.
 */
@Suppress("LongParameterList") // Un rappel par geste de la page.
class LibraryActions(
    val onSelectTab: (LibraryTab) -> Unit,
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onOpenAlbum: (Album) -> Unit,
    val onOpenArtist: (Artist) -> Unit,
    val songMenu: SongMenu,
    val onRetry: () -> Unit,
    val onPlayRemote: (queue: List<RemoteSong>, song: RemoteSong) -> Unit = { _, _ -> },
    val onOpenRemoteAlbum: (RemoteAlbum) -> Unit = {},
    val onOpenRemoteArtist: (RemoteArtist) -> Unit = {},
    val menuDuServeur: (RemoteSong) -> List<RowAction> = { emptyList() },
    val onFiltrer: (SessionDesignee, FiltreDeSource) -> Unit = { _, _ -> },
    val onReleverMaintenant: () -> Unit = {},
    val onReessayerLeCatalogue: () -> Unit = {},
    val onAccepter: (DemandeDAccord) -> Unit = {},
    val onRefuser: (DemandeDAccord) -> Unit = {},
)
