package app.waveflow.ui.home

import app.waveflow.model.Album
import app.waveflow.model.Library
import app.waveflow.model.Song

/**
 * La reprise telle que la bibliothèque la connaît maintenant : le morceau et
 * son album. `HomeUiState` et `Library` arrivent par deux flux, qui peuvent se
 * décaler après un rechargement ; la carte de reprise ne part que de celle-ci.
 */
internal data class ResolvedResume(val song: Song, val album: Album?)

/**
 * La reprise de [state] relue dans [library], ou nulle si son morceau n'y est
 * plus : sans morceau à relancer, pas de carte de reprise.
 */
internal fun resolveResume(state: HomeUiState, library: Library): ResolvedResume? {
    val actuel = state.resume?.let { library.songsById[it.id] } ?: return null
    return ResolvedResume(actuel, library.album(actuel.albumId))
}

/**
 * Les albums de la rangée « Écoutés récemment ». La reprise, quand sa carte
 * est à l'écran ([resumeShown]), montre déjà son album : il n'y revient pas.
 */
internal fun listenedAlbums(
    state: HomeUiState,
    library: Library,
    resume: ResolvedResume?,
    resumeShown: Boolean,
): List<Album> = recentAlbums(listenedSongs(state), library)
    .filterNot { resumeShown && it.id == resume?.album?.id }
