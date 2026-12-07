package app.waveflow.model

/*
 * Regroupements dérivés de la bibliothèque.
 *
 * Albums et artistes sont calculés à partir de la liste de morceaux plutôt
 * qu'interrogés séparément dans le MediaStore : la bibliothèque complète est
 * déjà chargée en mémoire (elle sert de file de lecture), une seconde source
 * n'apporterait qu'un observateur de plus à tenir synchronisé.
 *
 * Le tri est insensible à la casse, comme celui de la liste des morceaux.
 */

/**
 * Les albums de la bibliothèque, un par identifiant d'album du MediaStore.
 *
 * Rien n'est fusionné sur le seul titre ni sur la seule pochette : deux albums
 * homonymes peuvent être deux disques distincts. L'artiste de chacun suit
 * [albumArtistOf].
 */
fun List<Song>.toAlbums(): List<Album> =
    groupBy { it.albumId }
        .map { (albumId, songs) ->
            val first = songs.first()
            Album(
                id = albumId,
                title = first.displayAlbum,
                artist = albumArtistOf(songs),
                artworkUri = songs.firstNotNullOfOrNull { it.artworkUri },
                trackCount = songs.size,
                durationMs = songs.sumOf { it.durationMs },
                addedAtMs = songs.maxOf { it.addedAtMs },
            )
        }
        .sortedBy { it.title.lowercase() }

fun List<Song>.toArtists(): List<Artist> =
    groupBy { it.artistId }
        .map { (artistId, songs) ->
            Artist(
                id = artistId,
                name = songs.first().displayArtist,
                albumCount = songs.distinctBy { it.albumId }.size,
                trackCount = songs.size,
                artworkUri = songs.firstNotNullOfOrNull { it.artworkUri },
            )
        }
        .sortedBy { it.name.lowercase() }

/**
 * Ce qu'affiche une compilation, un album avec invités ou une bande originale
 * dont les pistes n'ont pas d'artiste d'album : aucun de ses artistes ne le
 * nomme mieux qu'un autre.
 */
const val VARIOUS_ARTISTS = "Artistes variés"

/**
 * L'artiste d'un album, dans cet ordre :
 *
 * 1. **l'artiste d'album** (`ALBUM_ARTIST`) que portent ses pistes. S'il en
 *    porte plusieurs, distincts sans tenir compte de la casse ni des blancs
 *    autour, l'album est à [VARIOUS_ARTISTS] ;
 * 2. faute de ce tag, **l'artiste commun à toutes ses pistes**. Une piste sans
 *    artiste ne compte pas : un fichier mal tagué ne fait pas d'un album
 *    une compilation. Deux artistes différents font [VARIOUS_ARTISTS] ;
 * 3. `null` (« Artiste inconnu ») quand aucune piste n'a d'artiste.
 *
 * Avant, l'album prenait l'artiste de sa première piste dans l'ordre des
 * titres : un nom au hasard de ses morceaux (#107).
 *
 * Les artistes des pistes se comparent par leur identifiant du MediaStore,
 * qui regroupe déjà les graphies d'un même nom : c'est celui que la page des
 * artistes emploie. L'orthographe gardée est celle de la première piste.
 */
internal fun albumArtistOf(songs: List<Song>): String? {
    val albumArtists = songs.mapNotNull { it.albumArtist.knownArtist() }
    if (albumArtists.isNotEmpty()) {
        val distincts = albumArtists.distinctBy { it.lowercase() }
        return distincts.singleOrNull() ?: VARIOUS_ARTISTS
    }

    val tagged = songs.filter { it.artist.knownArtist() != null }
    if (tagged.isEmpty()) return null
    return if (tagged.distinctBy { it.artistId }.size == 1) tagged.first().artist.knownArtist() else VARIOUS_ARTISTS
}
