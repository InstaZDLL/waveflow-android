package app.waveflow.ui.library

import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.trackCountLabel

/*
 * Les règles de la bibliothèque qui ne dessinent rien : l'ordre du sélecteur,
 * les tris, les comptes. Elles se calculent, et s'éprouvent sur la JVM sans
 * composer d'écran.
 */

/**
 * Les pastilles du sélecteur de catégorie, dans leur ordre : celui de Sonic
 * Editorial (albums, artistes, titres, playlists), les favoris du serveur
 * après les playlists (`docs/donnees-personnelles.md`, D26), puis le serveur,
 * comme le prévoit le plan d'intégration (section 2.3).
 *
 * Ce sont les vues de [LibraryTab], chacune sa route : une pastille ouvre la
 * route de sa vue, et la pile de navigation, que `NavHost` restaure après la
 * mort du processus, dit laquelle est ouverte. Les playlists et le serveur
 * ont leurs propres écrans, qui reprennent ce sélecteur.
 */
val LIBRARY_SELECTOR: List<LibraryTab> = listOf(
    LibraryTab.Albums,
    LibraryTab.Artists,
    LibraryTab.Songs,
    LibraryTab.Playlists,
    LibraryTab.Favorites,
    LibraryTab.Server,
)

/**
 * Un ordre de tri de la bibliothèque. Seuls ceux que les données de
 * l'appareil permettent : le titre, l'artiste, la date d'ajout, et le nombre
 * de titres d'un artiste.
 */
enum class SortOrder(val label: String) {
    Titre("Titre"),
    Artiste("Artiste"),
    Ajout("Ajout récent"),
    Nom("Nom"),
    Pistes("Nombre de titres"),
}

/**
 * Les ordres que propose [tab], le premier étant celui par défaut, qui est
 * l'ordre de la bibliothèque. Aucun pour les playlists, que l'utilisateur
 * range lui-même, ni pour le serveur, dont le catalogue arrive déjà trié.
 */
fun sortOrdersFor(tab: LibraryTab): List<SortOrder> = when (tab) {
    LibraryTab.Albums, LibraryTab.Songs -> listOf(SortOrder.Titre, SortOrder.Artiste, SortOrder.Ajout)
    LibraryTab.Artists -> listOf(SortOrder.Nom, SortOrder.Pistes)
    LibraryTab.Playlists, LibraryTab.Favorites, LibraryTab.Server -> emptyList()
}

/**
 * L'ordre retenu pour [tab] : celui choisi, s'il en est un de la vue, sinon
 * celui par défaut. Un ordre d'une autre vue (un état restauré qui ne lui
 * correspond plus) ne s'applique pas.
 */
fun sortOrderOf(tab: LibraryTab, chosen: SortOrder?): SortOrder? {
    val ordres = sortOrdersFor(tab)
    return chosen?.takeIf { it in ordres } ?: ordres.firstOrNull()
}

/**
 * Les albums de [library] dans l'ordre [order]. À défaut, celui de la
 * bibliothèque, qui est l'ordre des titres. Par ajout, les plus récents
 * d'abord ; ceux d'une même date gardent l'ordre des titres.
 */
private fun albumsOf(library: Library, order: SortOrder?): List<Album> = when (order) {
    SortOrder.Artiste -> library.albumsByArtist
    SortOrder.Ajout -> library.albums.sortedByDescending { it.addedAtMs }
    else -> library.albums
}

/**
 * Les artistes de [library] dans l'ordre [order] ; à défaut, par nom, l'ordre
 * de la bibliothèque, qui départage aussi ceux qui ont autant de titres.
 * L'artiste inconnu reste en dernier, quel que soit son nombre de titres : ce
 * n'est pas un artiste, mais l'absence d'un nom.
 */
private fun artistsOf(library: Library, order: SortOrder?): List<Artist> = when (order) {
    SortOrder.Pistes -> library.artists.sortedWith(
        compareBy<Artist> { it.isUnknown }.thenByDescending { it.trackCount },
    )
    else -> library.artists
}

/** Les titres de [library] dans l'ordre [order], par les mêmes règles que les albums. */
private fun songsOf(library: Library, order: SortOrder?): List<Song> = when (order) {
    SortOrder.Artiste -> library.songsByArtist
    SortOrder.Ajout -> library.songs.sortedByDescending { it.addedAtMs }
    else -> library.songs
}

/**
 * Ce qu'une vue de la bibliothèque montre : sa liste, dans son ordre. Seule
 * la liste de la vue est triée ; les autres ne sont pas calculées.
 */
sealed interface LibraryView {
    data class Albums(val albums: List<Album>) : LibraryView

    data class Artists(val artists: List<Artist>) : LibraryView

    /** Les titres, dans l'ordre affiché : c'est aussi la file qu'un appui lance. */
    data class Songs(val songs: List<Song>) : LibraryView
}

/**
 * La vue de [tab] sur [library], dans l'ordre [order] ; `null` pour une vue
 * que cet écran ne montre pas (les playlists, le serveur).
 */
fun libraryViewOf(library: Library, tab: LibraryTab, order: SortOrder?): LibraryView? = when (tab) {
    LibraryTab.Albums -> LibraryView.Albums(albumsOf(library, order))
    LibraryTab.Artists -> LibraryView.Artists(artistsOf(library, order))
    LibraryTab.Songs -> LibraryView.Songs(songsOf(library, order))
    LibraryTab.Playlists, LibraryTab.Favorites, LibraryTab.Server -> null
}

/**
 * Le compte de la vue ouverte, pour la rangée du tri : rien tant que la
 * bibliothèque se lit, a échoué ou est vide — l'état vide le dit déjà.
 */
fun countLabelOf(library: Library, tab: LibraryTab): String? = when {
    library.isLoading || library.errorMessage != null || library.isEmpty -> null
    tab == LibraryTab.Albums -> albumCountLabel(library.albums.size)
    tab == LibraryTab.Artists -> artistCountLabel(library.artists.size)
    tab == LibraryTab.Songs -> trackCountLabel(library.songs.size)
    else -> null
}

/** « 1 artiste », « 3 artistes » : le pluriel français, à partir de deux. */
fun artistCountLabel(count: Int): String = if (count <= 1) "$count artiste" else "$count artistes"

/**
 * Le total d'un ensemble de pistes, pour la ligne d'un album : « 42 min »,
 * « 1 h 12 min ». Les secondes n'y disent rien ; une durée non nulle compte
 * au moins une minute.
 */
fun formatTotal(durationMs: Long): String {
    val minutes = ((durationMs + MS_PER_MINUTE / 2) / MS_PER_MINUTE).coerceAtLeast(if (durationMs > 0) 1 else 0)
    val heures = minutes / MINUTES_PER_HOUR
    val reste = minutes % MINUTES_PER_HOUR
    return when {
        heures == 0L -> "$minutes min"
        reste == 0L -> "$heures h"
        else -> "$heures h $reste min"
    }
}

private const val MS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
