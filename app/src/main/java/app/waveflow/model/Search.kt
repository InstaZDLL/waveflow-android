package app.waveflow.model

import java.text.Normalizer

/*
 * Recherche dans la bibliothèque déjà chargée.
 *
 * Tout se fait en mémoire : aucune requête MediaStore supplémentaire, et les
 * résultats suivent d'eux-mêmes un rechargement de la bibliothèque. La voix
 * cherche dans le [Library] du store partagé ; l'écran de recherche applique la
 * même règle ([trouver]) aux deux sources, sur des clés gardées d'une frappe à
 * l'autre (`IndexDeRecherche`).
 */

/** Résultats groupés par type, dans l'ordre où l'écran les présente. */
data class SearchResults(
    val songs: List<Song> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/**
 * Filtre la bibliothèque sur [query].
 *
 * Une requête vide ne renvoie rien plutôt que tout : l'écran affiche alors son
 * invite, il n'a pas à recopier l'onglet Titres.
 *
 * Un morceau ressort par son titre, son artiste ou son album, pour que
 * chercher « nuit » trouve aussi les pistes de l'album Nuit.
 */
fun Library.search(query: String): SearchResults {
    val key = query.searchKey()
    if (key.isEmpty()) return SearchResults()

    return SearchResults(
        songs = songs.cherchables { listOf(it.title, it.displayArtist, it.displayAlbum) }.trouver(key),
        albums = albums.cherchables { listOf(it.title, it.displayArtist) }.trouver(key),
        artists = artists.cherchables { listOf(it.name) }.trouver(key),
    )
}

private fun <T> List<T>.cherchables(champs: (T) -> List<String>): List<Cherchable<T>> =
    map { element -> Cherchable(element, champs(element).map { it.searchKey() }) }

/** Un élément, et les formes comparables ([searchKey]) des champs par où il se trouve. */
internal class Cherchable<out T>(val element: T, val cles: List<String>)

/**
 * Garde les éléments dont un champ contient [cle], déjà une [searchKey], les
 * préfixes d'abord : la seule règle de correspondance de l'application (U20 de
 * `docs/bibliotheque-unifiee.md`).
 *
 * `sortedBy` est stable : à rang égal, l'ordre de la liste d'origine est
 * conservé.
 */
internal fun <T> List<Cherchable<T>>.trouver(cle: String): List<T> =
    mapNotNull { cherchable ->
        val rang = cherchable.cles.minOfOrNull { it.matchRank(cle) } ?: NO_MATCH
        if (rang == NO_MATCH) null else cherchable.element to rang
    }
        .sortedBy { (_, rang) -> rang }
        .map { (element, _) -> element }

/** Un préfixe est un meilleur résultat qu'une occurrence au milieu du texte. */
private fun String.matchRank(key: String): Int = when {
    startsWith(key) -> 0
    contains(key) -> 1
    else -> NO_MATCH
}

/**
 * Forme comparable d'un texte : sans casse ni accents, pour que « bebe »
 * trouve « Bébé » et l'inverse.
 *
 * La décomposition NFD sépare la lettre de son accent, qui devient alors un
 * caractère combinant retirable.
 */
internal fun String.searchKey(): String =
    Normalizer.normalize(trim(), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase()

private val COMBINING_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")

private const val NO_MATCH = Int.MAX_VALUE
