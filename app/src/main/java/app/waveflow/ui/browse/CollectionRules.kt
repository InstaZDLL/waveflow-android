package app.waveflow.ui.browse

import app.waveflow.model.Library
import app.waveflow.model.Song

/** Ce qu'est la page : elle se dessine un peu autrement pour chacun. */
enum class CollectionKind(val label: String) {
    Album("Album"),
    Artiste("Artiste"),
    Playlist("Playlist"),
}

/** Ce que montre la page d'une collection sous son en-tête. */
enum class CollectionBody {
    /** La bibliothèque se lit encore : une page restaurée après la mort du processus. */
    Waiting,

    /** La bibliothèque n'a pas pu être lue : la page le dit, et propose de réessayer. */
    Failed,

    /** La collection n'est plus sur l'appareil (fichier supprimé, nouveau scan). */
    Missing,

    /** Ses pistes. */
    Songs,
}

/**
 * Ce que montre la page d'une collection : ses pistes dès qu'elle en a, et
 * sinon pourquoi elle n'en a pas.
 *
 * Une page restaurée après la mort du processus s'ouvre avant que la
 * bibliothèque soit relue : elle **attend** ([CollectionBody.Waiting]) au lieu
 * de se dire introuvable, ce que faisait l'ancien écran pendant la relecture.
 */
fun collectionBodyOf(library: Library, songs: List<Song>): CollectionBody = when {
    songs.isNotEmpty() -> CollectionBody.Songs
    library.errorMessage != null -> CollectionBody.Failed
    library.isLoading -> CollectionBody.Waiting
    else -> CollectionBody.Missing
}

/**
 * Le nom de la page : celui de la collection, sinon [missing] (« Album
 * introuvable ») — mais rien tant que la bibliothèque se lit ou a échoué, où
 * la collection n'est pas introuvable, seulement pas encore lue.
 */
fun collectionTitleOf(name: String?, library: Library, missing: String): String =
    name ?: if (library.isLoading || library.errorMessage != null) "" else missing
