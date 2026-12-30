package app.waveflow.ui.search

import app.waveflow.data.remote.PageDeRecherche
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.model.comparerParPoints
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Ce que le serveur a trouvé, et pour chaque sorte s'il en reste à demander. */
data class TrouveSurLeServeur(
    val resultats: RemoteSearchResults = RemoteSearchResults(),
    val encoreDesTitres: Boolean = false,
    val encoreDesAlbums: Boolean = false,
    val encoreDesArtistes: Boolean = false,
)

/**
 * Une recherche sur le serveur, page par page (U21 de
 * `docs/bibliotheque-unifiee.md`) : une requête par bibliothèque sans copie,
 * fondues dans l'ordre qu'aurait une seule.
 *
 * @param bibliotheques celles où chercher ; `null` pour toutes celles du
 *   compte, en une requête sans filtre.
 * @param limite les lignes d'une page, pour chaque sorte.
 */
internal class LectureParBibliotheque(
    private val requete: String,
    bibliotheques: Set<String>?,
    private val limite: Int,
    private val demander: suspend (PageDeRecherche) -> RemoteSearchResults,
) {

    private class Source(val bibliotheque: String?) {
        val titres = Suite<RemoteSong> { it.id }
        val albums = Suite<RemoteAlbum> { it.id }
        val artistes = Suite<RemoteArtist> { it.id }
        val finie get() = titres.finie && albums.finie && artistes.finie
    }

    private val sources = bibliotheques?.map(::Source) ?: listOf(Source(null))

    /**
     * Demande la page suivante de chaque bibliothèque qui en a une, ensemble.
     * Une seule qui échoue fait échouer la page entière, et rien n'avance : un
     * ordre commun ne se fait pas avec une bibliothèque de moins.
     */
    suspend fun lireLaSuite(): TrouveSurLeServeur {
        val aLire = sources.filterNot { it.finie }
        val pages = coroutineScope {
            aLire.map { source ->
                async {
                    demander(
                        PageDeRecherche(
                            requete = requete,
                            limite = limite,
                            bibliotheque = source.bibliotheque,
                            titres = source.titres.recus,
                            albums = source.albums.recus,
                            artistes = source.artistes.recus,
                        ),
                    )
                }
            }.awaitAll()
        }
        for ((source, page) in aLire.zip(pages)) {
            source.titres.ajouter(page.songs, limite)
            source.albums.ajouter(page.albums, limite)
            source.artistes.ajouter(page.artists, limite)
        }
        return trouve()
    }

    private fun trouve() = TrouveSurLeServeur(
        resultats = RemoteSearchResults(
            songs = fondre(sources.map { it.titres }, { it.title }, { it.id }),
            albums = fondre(sources.map { it.albums }, { it.title }, { it.id }),
            artists = fondre(sources.map { it.artistes }, { it.name }, { it.id }),
        ),
        encoreDesTitres = sources.any { !it.titres.finie },
        encoreDesAlbums = sources.any { !it.albums.finie },
        encoreDesArtistes = sources.any { !it.artistes.finie },
    )
}

/** Les lignes d'une sorte déjà reçues d'une bibliothèque, dans l'ordre du serveur. */
internal class Suite<T>(private val id: (T) -> String) {

    private val vues = LinkedHashMap<String, T>()

    val lignes: List<T> get() = vues.values.toList()

    /** Le décalage de la page suivante : les lignes reçues, répétées comprises. */
    var recus = 0
        private set

    /** Le serveur ne dit pas combien il en reste : une page courte est la seule fin. */
    var finie = false
        private set

    /** Une ligne déjà vue, qu'un catalogue qui bouge a fait glisser d'une page à l'autre, ne se répète pas. */
    fun ajouter(page: List<T>, limite: Int) {
        page.forEach { vues.putIfAbsent(id(it), it) }
        recus += page.size
        if (page.size < limite) finie = true
    }
}

/**
 * Fond [suites], chacune déjà rangée par le serveur, dans l'ordre qu'il aurait
 * donné à une seule requête : [nom] en `COLLATE NOCASE`, puis l'identifiant
 * (`src/services/search.rs`).
 *
 * Une suite pas encore finie arrête la fonte à sa dernière ligne reçue : la
 * suivante pourrait devoir passer devant celles des autres.
 */
internal fun <T> fondre(suites: List<Suite<T>>, nom: (T) -> String, id: (T) -> String): List<T> {
    val ordre = Comparator<T> { a, b -> comparerNocase(nom(a), nom(b)) }.thenComparing(id, ::comparerParPoints)
    val lignes = suites.map { it.lignes }
    val rangs = IntArray(suites.size)
    return buildList {
        while (true) {
            val epuisees = suites.indices.filter { rangs[it] == lignes[it].size }
            if (epuisees.size == suites.size || epuisees.any { !suites[it].finie }) break
            val suivante = (suites.indices - epuisees.toSet())
                .minWith { a, b -> ordre.compare(lignes[a][rangs[a]], lignes[b][rangs[b]]) }
            add(lignes[suivante][rangs[suivante]++])
        }
    }
}

/**
 * `COLLATE NOCASE` de SQLite : les 26 lettres ASCII repliées, puis l'ordre des
 * octets UTF-8, qui est celui des points de code.
 */
internal fun comparerNocase(a: String, b: String): Int = comparerParPoints(a.asciiEnMinuscules(), b.asciiEnMinuscules())

private fun String.asciiEnMinuscules(): String =
    String(CharArray(length) { i -> if (this[i] in 'A'..'Z') this[i] + CASSE else this[i] })

private const val CASSE = 'a' - 'A'
