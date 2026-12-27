package app.waveflow.model

/*
 * Ce qu'une demande vocale — « joue Nevermind » — fait jouer.
 *
 * Les règles sont dans `docs/recherche-vocale.md` ; les renvois R4 à R17
 * ci-dessous y mènent. Tout passe par le moteur de l'écran de recherche
 * ([search]) et sa forme comparable ([searchKey]) : la voiture et le téléphone
 * trouvent ce que l'écran trouverait.
 */

/** Ce que l'utilisateur a dit chercher, quand l'hôte le précise. */
enum class VoiceFocus {
    Album,
    Artist,
    Song,

    /** Une station de radio (R13). */
    Radio,

    /** Pas de précision, ou une que la recherche ne couvre pas (playlist, genre). */
    Unspecified,
}

/**
 * Une demande vocale, détachée de la forme sous laquelle elle arrive.
 *
 * @property query la phrase entière, seule garantie ; vide pour « mets de la
 *   musique ».
 * @property album le nom d'album prononcé, si l'hôte l'a isolé.
 * @property artist le nom d'artiste prononcé, si l'hôte l'a isolé.
 * @property title le titre de morceau prononcé, si l'hôte l'a isolé.
 */
data class VoiceRequest(
    val query: String,
    val focus: VoiceFocus = VoiceFocus.Unspecified,
    val album: String? = null,
    val artist: String? = null,
    val title: String? = null,
)

/**
 * Les morceaux à mettre dans le lecteur pour [request], dans l'ordre de
 * lecture ; une liste vide si rien ne correspond (R9).
 */
fun Library.voiceSearch(request: VoiceRequest): List<Song> {
    // R4 : « mets de la musique ».
    if (request.query.isBlank()) return songs

    // Un focus que rien ne satisfait retombe sur R8, avec la phrase entière.
    return focusedSearch(request)?.takeIf { it.isNotEmpty() } ?: bestMatch(request.query)
}

/** Ce qu'une demande vocale fait jouer : des morceaux, ou une station seule (R13, R14). */
sealed interface VoiceChoice {
    /** Les morceaux, dans l'ordre de lecture ; vide si rien ne correspond (R9). */
    data class Songs(val songs: List<Song>) : VoiceChoice

    /** La station, jouée seule (D10 de `docs/radios.md`). */
    data class Station(val station: RadioStation) : VoiceChoice
}

/**
 * Vrai si [request] demande de lire les stations du compte : sous le focus
 * radio (R13), ou quand la bibliothèque ne répond pas exactement (R14). Une
 * phrase qui nomme un album de l'appareil ne part pas sur le réseau.
 */
fun Library.voiceSearchNeedsStations(request: VoiceRequest): Boolean = request.query.isNotBlank() &&
    (
        request.focus == VoiceFocus.Radio ||
            (focusedSearch(request).isNullOrEmpty() && exactMatch(request.query) == null)
        )

/**
 * [voiceSearch], avec les [stations] du compte : une station passe après les
 * noms exacts de la bibliothèque, et avant tout le reste si son nom **est** la
 * phrase (R13, R14).
 */
fun Library.voiceSearch(request: VoiceRequest, stations: List<RadioStation>): VoiceChoice {
    val query = request.query
    // R4 : « mets de la musique ».
    if (query.isBlank()) return VoiceChoice.Songs(songs)

    // R13 : sans station qui convienne, le focus retombe sur R8 et R14.
    val parLeFocus =
        stations.takeIf { request.focus == VoiceFocus.Radio }?.bestStation(query)?.let(VoiceChoice::Station)
            ?: focusedSearch(request)?.takeIf { it.isNotEmpty() }?.let(VoiceChoice::Songs)

    // R14 : les étapes exactes de R8, la station nommée, le reste de R8, puis
    // les stations qui ressemblent, la phrase partagée (R17), et enfin la
    // station que l'hôte a mal entendue.
    val key = query.searchKey()
    return parLeFocus
        ?: exactMatch(query)?.let(VoiceChoice::Songs)
        ?: stations.firstOrNull { it.name.searchKey() == key }?.let(VoiceChoice::Station)
        ?: looseMatch(query).takeIf { it.isNotEmpty() }?.let(VoiceChoice::Songs)
        ?: stations.bestStation(query)?.let(VoiceChoice::Station)
        ?: artisteEtNom(query).takeIf { it.isNotEmpty() }?.let(VoiceChoice::Songs)
        ?: stations.stationMalEntendue(query)?.let(VoiceChoice::Station)
        ?: VoiceChoice.Songs(emptyList())
}

/**
 * R13 : la station dont le nom **est** la phrase, à défaut la première dont le
 * nom commence par elle, à défaut la première qui la contient, dans l'ordre du
 * serveur.
 */
private fun List<RadioStation>.bestStation(query: String): RadioStation? {
    val key = query.searchKey()
    val names = map { it to it.name.searchKey() }
    return (
        names.firstOrNull { it.second == key }
            ?: names.firstOrNull { it.second.startsWith(key) }
            ?: names.firstOrNull { it.second.contains(key) }
        )?.first
}

/**
 * La dernière étape de R14 : la station dont le nom entier est à une lettre de
 * la phrase, si elle est la seule. Un nom court n'y a pas droit
 * ([LETTRES_POUR_UNE_FAUTE]).
 */
private fun List<RadioStation>.stationMalEntendue(query: String): RadioStation? {
    val key = query.searchKey()
    return filter { station ->
        val name = station.name.searchKey()
        name.count(Char::isLetter) >= LETTRES_POUR_UNE_FAUTE && name.estAUneLettreDe(key)
    }.singleOrNull()
}

/**
 * Vrai si une seule lettre changée, ajoutée ou retirée sépare les deux textes.
 * Un chiffre n'est pas une lettre : « Radio 1 » et « Radio 2 » sont deux
 * stations, pas une faute.
 */
private fun String.estAUneLettreDe(autre: String): Boolean {
    val debut = commonPrefixWith(autre).length
    val fin = drop(debut).commonSuffixWith(autre.drop(debut)).length
    val ici = substring(debut, length - fin)
    val la = autre.substring(debut, autre.length - fin)
    return maxOf(ici.length, la.length) == 1 && (ici + la).all(Char::isLetter)
}

/**
 * Le nombre de lettres à partir duquel un nom de station souffre une faute
 * (R14) : une sur dix au plus. En dessous, une lettre fait une autre station,
 * « RTL Info » et « RTS Info ».
 */
private const val LETTRES_POUR_UNE_FAUTE = 10

/** R5 à R7 : ce que le focus de [request] désigne, `null` sans focus de la bibliothèque. */
private fun Library.focusedSearch(request: VoiceRequest): List<Song>? =
    when (request.focus) {
        // R5 et R6 : l'album ou l'artiste nommé exactement, à défaut le premier
        // que rend le moteur.
        VoiceFocus.Album -> request.album.orIfBlank(request.query).let { name ->
            search(name).albums
                .exactFirst(name) { it.title }
                .preferring(request.artist) { it.displayArtist }
                .firstOrNull()
                ?.let { songsOfAlbum(it.id) }
        }
        VoiceFocus.Artist -> request.artist.orIfBlank(request.query).let { name ->
            search(name).artists.exactFirst(name) { it.name }.firstOrNull()?.let { songsOfArtist(it.id) }
        }
        // R7 : les morceaux trouvés, le titre exact d'abord.
        VoiceFocus.Song -> songsBestFirst(request.title.orIfBlank(request.query))
            .preferring(request.artist) { it.displayArtist }
            .preferring(request.album) { it.displayAlbum }
        VoiceFocus.Radio, VoiceFocus.Unspecified -> null
    }

/**
 * R8 : le meilleur résultat quand l'hôte ne dit pas ce qu'on cherche — la
 * première des sept étapes qui trouve quelque chose, dans l'ordre de la règle.
 */
private fun Library.bestMatch(query: String): List<Song> =
    exactMatch(query) ?: looseMatch(query).ifEmpty { artisteEtNom(query) }

/** Les trois premières étapes de R8, celles où un nom **est** la phrase ; `null` si aucune ne trouve. */
private fun Library.exactMatch(query: String): List<Song>? {
    val key = query.searchKey()
    val results = search(query)

    return results.albums.firstOrNull { it.title.searchKey() == key }?.let { songsOfAlbum(it.id) }
        ?: results.artists.firstOrNull { it.name.searchKey() == key }?.let { songsOfArtist(it.id) }
        ?: songsBestFirst(query).takeIf { it.firstOrNull()?.title?.searchKey() == key }
}

/** Les étapes 4 à 6 de R8 : un nom qui **commence par** la phrase, puis le moteur. */
private fun Library.looseMatch(query: String): List<Song> {
    val key = query.searchKey()
    val results = search(query)

    return results.albums.firstOrNull { it.title.searchKey().startsWith(key) }?.let { songsOfAlbum(it.id) }
        ?: results.artists.firstOrNull { it.name.searchKey().startsWith(key) }?.let { songsOfArtist(it.id) }
        ?: songsBestFirst(query)
}

/**
 * Les morceaux que trouve le moteur, ceux dont le titre **est** la phrase en
 * tête.
 *
 * Le moteur classe ensemble tout ce qui commence par la phrase, titre, artiste
 * ou album confondus, dans l'ordre de la bibliothèque : « Nevermind » y
 * suivrait « Come As You Are », de l'album du même nom.
 */
internal fun Library.songsBestFirst(query: String): List<Song> = search(query).songs.exactFirst(query) { it.title }

/**
 * Les éléments dont [field] **est** [query] en tête, les autres ensuite, chaque
 * groupe dans son ordre.
 *
 * Le moteur ne distingue pas « est » de « commence par », et compare aussi
 * l'artiste d'un album : « Pinkerton » et « Weezer », tous deux de Weezer, y
 * sortent au même rang, dans l'ordre alphabétique.
 */
private fun <T> List<T>.exactFirst(query: String, field: (T) -> String): List<T> {
    val key = query.searchKey()
    val (exact, others) = partition { field(it).searchKey() == key }
    return exact + others
}

/**
 * R12 : ne garde que les éléments dont [field] contient [hint] — l'artiste ou
 * l'album que l'hôte a isolé —, dans leur ordre. Sans indice, ou si aucun ne
 * correspond, la liste reste entière : l'hôte découpe parfois mal la phrase, et
 * mieux vaut un homonyme que rien.
 */
private fun <T> List<T>.preferring(hint: String?, field: (T) -> String): List<T> {
    val key = hint?.searchKey()?.takeIf { it.isNotEmpty() } ?: return this
    return filter { field(it).searchKey().contains(key) }.ifEmpty { this }
}

private fun String?.orIfBlank(fallback: String): String = this?.takeIf { it.isNotBlank() } ?: fallback
