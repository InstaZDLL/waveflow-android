package app.waveflow.prototype

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.graphics.vector.ImageVector
import app.waveflow.model.SearchResults
import app.waveflow.model.Song

/*
 * Les types du prototype : ce que chaque écran sait faire (ses actions), ses
 * destinations et ses catégories. Réunis ici pour que chaque fichier d'écran
 * ne porte que ses composables.
 */

/** Ce que la coquille relaie au lecteur et aux playlists de production. */
data class PocketVerbs(
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onShuffle: (List<Song>) -> Unit,
    val onAnotherSuggestion: () -> Unit,
    val onAddToPlaylist: (playlistId: Long, song: Song) -> Unit,
    val onCreatePlaylistWith: (name: String, song: Song) -> Unit,
    /** Relire la bibliothèque après un échec (`LibraryStore.retry`). */
    val onRetryLibrary: () -> Unit = {},
)

/** Une page empilée au-dessus d'un onglet, codée en chaîne pour l'état sauvegardé. */
sealed interface Page {
    val route: String

    data class Album(val id: Long) : Page {
        override val route get() = "album:$id"
    }

    data class Artiste(val id: Long) : Page {
        override val route get() = "artiste:$id"
    }

    data class Playlist(val id: Long) : Page {
        override val route get() = "playlist:$id"
    }

    /** Les réglages de l'application. */
    data object Reglages : Page {
        override val route get() = "reglages"
    }

    companion object {
        /** La page de [route], ou `null` si la chaîne n'en décrit aucune. */
        fun of(route: String): Page? = if (route == Reglages.route) Reglages else collectionOf(route)

        private fun collectionOf(route: String): Page? {
            val (sorte, valeur) = route.split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            val id = valeur.toLongOrNull() ?: return null
            return when (sorte) {
                "album" -> Album(id)
                "artiste" -> Artiste(id)
                "playlist" -> Playlist(id)
                else -> null
            }
        }
    }
}

/** Tout ce que le lecteur de Pocket sait faire : les commandes du `PlayerViewModel` de production. */
data class NowPlayingActions(
    val onCollapse: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onSkipNext: () -> Unit,
    val onSkipPrevious: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onToggleShuffle: () -> Unit,
    val onCycleRepeat: () -> Unit,
    val onPlayQueueItem: (Int) -> Unit,
    val onMoveQueueItem: (Int, Int) -> Unit,
    val onRemoveQueueItem: (Int) -> Unit,
    val onStartSleepTimer: (Long) -> Unit,
    val onCancelSleepTimer: () -> Unit,
    val onSleepTimerRemainingMs: () -> Long?,
    val onSetPlaybackSpeed: (Float) -> Unit,
    val onMarkAbLoop: () -> Unit,
    val onToggleLyrics: () -> Unit,
    val onRetryLyrics: () -> Unit,
    val onLyricsOnScreen: (Boolean) -> Unit,
)

/** Ce que l'accueil sait faire : tout passe par le lecteur et la bibliothèque réels. */
data class HomeActions(
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onShuffle: (List<Song>) -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onOpenAlbum: (Long) -> Unit,
    val onOpenCategory: (LibraryCategory) -> Unit,
    val onAnotherSuggestion: () -> Unit,
    val onExpandPlayer: () -> Unit = {},
    val onSettings: (() -> Unit)? = null,
    /** Relire la bibliothèque, quand elle n'a pas pu être lue ; nul sans relance possible. */
    val onRetry: (() -> Unit)? = null,
)

/** Les catégories de la bibliothèque, dans l'ordre du sélecteur. */
enum class LibraryCategory(val label: String, val icon: ImageVector) {
    Albums("Albums", Icons.Rounded.Album),
    Artistes("Artistes", Icons.Rounded.Person),
    Titres("Titres", Icons.Rounded.LibraryMusic),
    Playlists("Playlists", Icons.AutoMirrored.Rounded.QueueMusic),
}

/**
 * Un ordre de tri de la bibliothèque — seulement ceux que les données de
 * l'appareil permettent : le titre, l'artiste, la date d'ajout, le nombre de
 * titres d'un artiste.
 */
enum class SortOrder(val label: String) {
    Titre("Titre"),
    Artiste("Artiste"),
    Ajout("Ajout récent"),
    Nom("Nom"),
    Pistes("Nombre de titres"),
}

/** Ce que la bibliothèque sait faire. */
data class LibraryActions(
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onOpenAlbum: (Long) -> Unit,
    val onOpenArtist: (Long) -> Unit,
    val onOpenPlaylist: (Long) -> Unit,
    val rowMenu: (Song) -> List<RowAction>,
    /** Relire la bibliothèque, quand elle n'a pas pu être lue ; nul sans relance possible. */
    val onRetry: (() -> Unit)? = null,
)

/** Ce qu'est la page : elle se dessine un peu autrement pour chacun. */
enum class CollectionKind(val label: String) {
    Album("Album"),
    Artiste("Artiste"),
    Playlist("Playlist"),
}

/** Ce que la page d'une collection sait faire. */
data class CollectionActions(
    val onBack: () -> Unit,
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onShuffle: (List<Song>) -> Unit,
    val rowMenu: (Song) -> List<RowAction>,
    /** Relire la source de la page, quand elle n'a pas pu être lue ; nul sans relance possible. */
    val onRetry: (() -> Unit)? = null,
)

/** Les trois destinations, gardées de l'application actuelle. */
enum class PocketTab(val label: String, val icon: ImageVector, val iconSelected: ImageVector) {
    Accueil("Accueil", Icons.Outlined.Home, Icons.Rounded.Home),
    Bibliotheque("Bibliothèque", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    Recherche("Recherche", Icons.Outlined.Search, Icons.Rounded.Search),
}

/** Une action du menu d'une ligne : seulement ce que l'application sait faire. */
data class RowAction(val label: String, val onClick: () -> Unit)

/**
 * La pile de pages avec [route] au sommet. Déjà ouverte (« Voir l'album »
 * depuis cet album), rien n'est empilé : Retour dépilerait sinon une entrée
 * invisible.
 */
fun List<String>.pushedOnce(route: String): List<String> = if (lastOrNull() == route) this else this + route

/**
 * La clé d'état de la page à la place [index] de la pile. Une par occurrence :
 * une page rouverte au sommet ([pushedOnce]) alors qu'elle est déjà plus bas
 * garde deux états, et dépiler l'une n'efface pas l'autre.
 */
fun pageStateKey(index: Int, route: String): String = "$index|$route"

/** La clé d'état de ce qui est à l'écran : la page du sommet, sinon l'onglet [onglet]. */
fun List<String>.shownStateKey(onglet: PocketTab): String =
    lastOrNull()?.let { pageStateKey(lastIndex, it) } ?: onglet.name

/** Les clés d'état des pages que dépiler la pile jusqu'à [jusqua] pages retire. */
fun List<String>.poppedStateKeys(jusqua: Int): List<String> =
    withIndex().drop(jusqua).map { (place, route) -> pageStateKey(place, route) }

/** La recherche telle que la production la tient (`SearchViewModel`) : la requête et ses résultats. */
data class PocketSearchState(
    val query: String = "",
    val results: SearchResults = SearchResults(),
    val onQueryChange: (String) -> Unit = {},
)
