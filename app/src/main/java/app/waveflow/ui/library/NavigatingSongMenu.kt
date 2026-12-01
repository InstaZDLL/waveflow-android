package app.waveflow.ui.library

import androidx.navigation.NavController
import app.waveflow.model.Song
import app.waveflow.ui.navigation.Routes

/**
 * Le menu d'une ligne de titre, branché sur la navigation : « Voir l'album »
 * et « Voir l'artiste » ouvrent leur page dans la pile en cours, comme un
 * album touché dans la grille.
 *
 * @param onAddToPlaylist ouvre la feuille d'ajout à une playlist.
 */
fun navigatingSongMenu(navController: NavController, onAddToPlaylist: (Song) -> Unit): SongMenu = SongMenu(
    onAddToPlaylist = onAddToPlaylist,
    onOpenAlbum = { navController.navigate(Routes.albumDetail(it.albumId)) },
    onOpenArtist = { navController.navigate(Routes.artistDetail(it.artistId)) },
)
