package app.waveflow.ui.navigation

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.waveflow.ui.components.WaveMark
import app.waveflow.ui.library.showsAppBar
import app.waveflow.ui.theme.WaveFlowTheme

/** Routes de navigation. Les détails portent leur identifiant dans le chemin. */
object Routes {
    const val HOME = "accueil"
    const val SEARCH = "recherche"
    const val SONGS = "songs"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val PLAYLISTS = "playlists"
    const val SERVER = "server"

    /**
     * Les réglages, hors du dock et du rail.
     *
     * Ils s'ouvrent d'où qu'on vienne : ce n'est pas une section de la
     * bibliothèque mais ce qui la gouverne. Leur entrée est au pied du rail,
     * ou, avec le dock, dans le salut de l'accueil et dans la barre du haut
     * des pages qui la gardent.
     */
    const val SETTINGS = "reglages"

    const val ARG_ALBUM_ID = "albumId"
    const val ARG_ARTIST_ID = "artistId"
    const val ARG_PLAYLIST_ID = "playlistId"

    const val ALBUM_DETAIL = "$ALBUMS/{$ARG_ALBUM_ID}"
    const val ARTIST_DETAIL = "$ARTISTS/{$ARG_ARTIST_ID}"
    const val PLAYLIST_DETAIL = "$PLAYLISTS/{$ARG_PLAYLIST_ID}"

    /** Détails distants, sous la section Serveur : leurs clés sont des UUID. */
    private const val SERVER_ALBUMS = "$SERVER/albums"
    private const val SERVER_ARTISTS = "$SERVER/artists"

    const val SERVER_ALBUM_DETAIL = "$SERVER_ALBUMS/{$ARG_ALBUM_ID}"
    const val SERVER_ARTIST_DETAIL = "$SERVER_ARTISTS/{$ARG_ARTIST_ID}"

    /**
     * Le compte, sous les réglages et non sous le serveur.
     *
     * Il s'ouvre depuis les réglages et il y appartient : connexion, jeton,
     * cache. Le laisser sous `server/` le faisait réclamer par l'onglet Serveur
     * de la bibliothèque — l'écran Compte affichait alors les sous-onglets et
     * se disait dans la bibliothèque, où il n'est pas.
     */
    const val SERVER_ACCOUNT = "$SETTINGS/serveur"

    fun albumDetail(albumId: Long): String = "$ALBUMS/$albumId"

    fun artistDetail(artistId: Long): String = "$ARTISTS/$artistId"

    fun playlistDetail(playlistId: Long): String = "$PLAYLISTS/$playlistId"

    /**
     * Les identifiants distants sont encodés, contrairement aux locaux qui sont
     * des entiers : un `/` dans un identifiant scinderait la route, qui ne
     * correspondrait alors à aucune destination. La navigation les décode
     * d'elle-même à la lecture de l'argument.
     */
    fun serverAlbumDetail(albumId: String): String = "$SERVER_ALBUMS/${Uri.encode(albumId)}"

    fun serverArtistDetail(artistId: String): String = "$SERVER_ARTISTS/${Uri.encode(artistId)}"
}

/**
 * Les trois destinations du dock et du rail.
 *
 * Trois et non cinq. Les vues de la bibliothèque — titres, albums, artistes,
 * playlists — ne sont pas des sections différentes mais des manières de
 * regarder la même chose : elles passent dans son sélecteur. Et le serveur
 * cesse d'être une destination pour devenir une source parmi d'autres, à
 * l'intérieur de la bibliothèque.
 *
 * La recherche, elle, en est une : chercher est une intention en soi, pas un
 * mode passager d'un écran. Les réglages n'en sont pas : on n'y va pas, on y
 * passe. Ils s'ouvrent du pied du rail, ou du salut de l'accueil quand le dock
 * est affiché.
 *
 * @property icon l'icône au trait, celle d'un onglet fermé.
 * @property selectedIcon l'icône pleine, celle de l'onglet ouvert.
 */
enum class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
) {
    Home(Routes.HOME, "Accueil", Icons.Outlined.Home, Icons.Rounded.Home),
    Library(Routes.SONGS, "Bibliothèque", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    Search(Routes.SEARCH, "Recherche", Icons.Outlined.Search, Icons.Rounded.Search),
    ;

    companion object {
        /**
         * La destination dont [route] est une racine de pile : l'accueil, la
         * recherche, ou l'une des vues de la bibliothèque. `null` pour toute
         * autre route — un détail, les réglages — qui ne commence aucune pile.
         */
        fun ofRoot(route: String?): TopLevelDestination? = when {
            route == Routes.HOME -> Home
            route == Routes.SEARCH -> Search
            LibraryTab.entries.any { it.route == route } -> Library
            else -> null
        }
    }
}

/**
 * Les vues de la bibliothèque, et la source qui n'en est pas une.
 *
 * `Serveur` figure dans la même rangée faute de mieux : son catalogue se
 * demande au réseau, page par page, quand les quatre autres lisent une
 * bibliothèque déjà en mémoire. Les réunir sous un vrai filtre de source
 * suppose de réconcilier ces deux façons de charger — c'est un travail à part,
 * et le catalogue devait rester atteignable d'ici là.
 */
enum class LibraryTab(val route: String, val label: String) {
    Songs(Routes.SONGS, "Titres"),
    Albums(Routes.ALBUMS, "Albums"),
    Artists(Routes.ARTISTS, "Artistes"),
    Playlists(Routes.PLAYLISTS, "Playlists"),
    Server(Routes.SERVER, "Serveur"),
}

/**
 * Titre de la barre du haut, sur les seules routes où elle se dessine
 * ([showsTopBar]) : l'accueil, quand la porte de la permission en remplace le
 * salut, et une route que la navigation n'a pas encore posée.
 */
fun topBarTitle(currentRoute: String?): String = if (currentRoute == Routes.HOME) "Accueil" else "WaveFlow"

/**
 * La barre du haut de l'application se dessine sur [route].
 *
 * Ni sur les pages de Sonic, qui portent leur en-tête (`showsAppBar`), ni sur
 * l'accueil, dont le salut porte l'entrée des réglages quand le dock est
 * affiché, et que le rail porte sinon : la barre n'y avait plus que son titre,
 * « Accueil », que le salut dit déjà.
 */
fun showsTopBar(route: String?): Boolean = route != Routes.HOME && showsAppBar(route)
