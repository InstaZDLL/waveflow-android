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
    ;

    fun owns(route: String?): Boolean =
        route == this.route || route?.startsWith("${this.route}/") == true
}

/**
 * Les sous-onglets de la bibliothèque.
 *
 * Défilants plutôt que répartis : à cinq entrées, un partage égal donnerait des
 * libellés tronqués sur un téléphone étroit ou à grande police.
 *
 * `Secondary` parce qu'ils le sont : le dock ou le rail dit où l'on est, ceux-ci
 * seulement comment on regarde ce qu'on y trouve.
 *
 * Des onglets en texte, l'onde sous celui qui est ouvert : c'est le deuxième
 * rôle que le document donne au motif (« the marker of the open tab »).
 *
 * Rien n'est composé hors de la bibliothèque ([libraryTabShown]).
 */
@Composable
fun LibraryTabs(
    openTab: OpenTab?,
    currentRoute: String?,
    onSelect: (LibraryTab) -> Unit,
) {
    val ouverte = libraryTabShown(openTab, currentRoute) ?: return
    val selectionne = LibraryTab.entries.indexOf(ouverte)

    SecondaryScrollableTabRow(
        selectedTabIndex = selectionne,
        edgePadding = 8.dp,
        containerColor = MaterialTheme.colorScheme.surface,
        indicator = { WaveMark(Modifier.tabIndicatorOffset(selectionne, matchContentSize = true)) },
        divider = {},
    ) {
        LibraryTab.entries.forEach { onglet ->
            MarkedTab(
                selected = onglet == ouverte,
                onClick = { onSelect(onglet) },
                label = onglet.label,
            )
        }
    }
}

/**
 * La vue de la bibliothèque à marquer dans ses sous-onglets, ou `null` quand
 * ils n'ont pas lieu d'être.
 *
 * Il faut deux conditions. La pile ouverte est celle de la bibliothèque : un
 * album ouvert depuis l'accueil ou la recherche n'y est pas, et ne les montre
 * pas. Et la route ouverte en est une page : les réglages, ouverts depuis la
 * bibliothèque, vivent dans sa pile sans en être une vue.
 *
 * La vue marquée est celle de la pile, pas celle de la route : un album ouvert
 * depuis les artistes laisse « Artistes » marqué.
 */
fun libraryTabShown(openTab: OpenTab?, currentRoute: String?): LibraryTab? =
    openTab?.libraryTab?.takeIf { LibraryTab.entries.any { it.owns(currentRoute) } }

/**
 * Un onglet en texte : l'ouvert dans la première encre, les autres dans la
 * troisième. L'accent n'y est pas — l'onde dessous le porte.
 */
@Composable
fun MarkedTab(selected: Boolean, onClick: () -> Unit, label: String) {
    Tab(
        selected = selected,
        onClick = onClick,
        text = { Text(label) },
        selectedContentColor = MaterialTheme.colorScheme.onSurface,
        unselectedContentColor = WaveFlowTheme.colors.ink3,
    )
}

/**
 * Les pages qui portent leur propre titre : leur en-tête de page
 * (`DetailHeader`) le dit en affichage, et la barre du haut ne le répète pas.
 */
val PAGE_HEADER_ROUTES = setOf(
    Routes.ALBUM_DETAIL,
    Routes.ARTIST_DETAIL,
    Routes.PLAYLIST_DETAIL,
    Routes.SERVER_ALBUM_DETAIL,
    Routes.SERVER_ARTIST_DETAIL,
)

/**
 * Titre de la barre du haut, ou `null` sur une page qui porte le sien.
 *
 * Une page de détail — album, artiste, playlist, locaux ou du serveur — a son
 * en-tête de page, dont le titre en affichage dit déjà ce qu'on regarde : la
 * barre n'y garde que le retour et les actions. C'est ce que fait le bureau,
 * dont la barre du haut ne porte jamais le titre de la page, pas même une fois
 * l'en-tête sorti de l'écran. Une entité introuvable le dit dans la page.
 */
fun topBarTitle(currentRoute: String?): String? = when (currentRoute) {
    in PAGE_HEADER_ROUTES -> null
    Routes.HOME -> "Accueil"
    Routes.SEARCH -> "Recherche"
    Routes.ALBUMS -> "Albums"
    Routes.ARTISTS -> "Artistes"
    Routes.PLAYLISTS -> "Playlists"
    Routes.SERVER -> "Serveur"
    Routes.SETTINGS -> "Réglages"
    Routes.SERVER_ACCOUNT -> "Compte"
    else -> "WaveFlow"
}

/**
 * La barre du haut de l'application se dessine sur [route].
 *
 * Ni sur les pages de Sonic, qui portent leur en-tête (`showsAppBar`), ni sur
 * l'accueil, dont le salut porte l'entrée des réglages quand le dock est
 * affiché, et que le rail porte sinon : la barre n'y avait plus que son titre,
 * « Accueil », que le salut dit déjà.
 */
fun showsTopBar(route: String?): Boolean = route != Routes.HOME && showsAppBar(route)
