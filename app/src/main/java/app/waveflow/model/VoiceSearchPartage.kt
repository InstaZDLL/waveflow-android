package app.waveflow.model

/*
 * Une phrase qui nomme un artiste **et** ce qu'il joue — « TWICE Magical »,
 * « Nevermind Nirvana » : R17 de `docs/recherche-vocale.md`.
 *
 * Le moteur de l'écran de recherche compare chaque champ à la phrase entière,
 * et n'y trouve rien. Ici, elle se partage en deux noms, comparés mot à mot.
 */

/**
 * Les morceaux à jouer pour une phrase qui nomme un artiste et un album, ou un
 * artiste et un titre ; une liste vide si aucun partage ne l'explique tout
 * entière.
 *
 * Seuls les noms d'artistes se comparent à la phrase, une fois chacun. Les
 * titres ne se lisent que si l'un d'eux y est, et seulement les siens. La
 * phrase n'a pas de longueur maximale, une autre application peut la donner :
 * elle ne se parcourt qu'en proportion de sa longueur ([taillesDArtiste]).
 */
internal fun Library.artisteEtNom(query: String): List<Song> {
    val phrase = query.searchKey()
    val partages = partagesDe(phrase.mots())

    return partages.firstNotNullOfOrNull { trouver(it, phrase) { titre, nom -> titre == nom } }
        ?: partages.firstNotNullOfOrNull { trouver(it, phrase) { titre, nom -> titre.commencePar(nom) } }
        ?: emptyList()
}

/** Compare les mots d'un titre à ceux du nom que la phrase laisse. */
private typealias Accord = (titre: List<String>, nom: List<String>) -> Boolean

/** Ce que joue ce partage : l'album de l'artiste nommé, à défaut son morceau. */
private fun Library.trouver(partage: Partage, phrase: String, accord: Accord): List<Song>? =
    albumNomme(partage, accord) ?: titreNomme(partage, phrase, accord)

/** Un mot de la forme comparable d'un texte, et sa place dans ce texte. */
private class Mot(val texte: String, val place: IntRange)

/**
 * Un partage possible de la phrase.
 *
 * @property graphies les écritures de l'artiste nommé, telles que les tags les
 *   portent : « AC/DC » et « AC-DC » sont les mêmes mots.
 * @property nom les mots qui restent, ceux du titre ou de l'album.
 */
private class Partage(val graphies: Set<String>, val nom: List<Mot>) {

    /** Lus une fois : ils se comparent à chaque titre de l'artiste. */
    val mots: List<String> = nom.map { it.texte }

    fun nomme(song: Song): Boolean =
        song.artist.knownArtist() in graphies || song.albumArtist.knownArtist() in graphies
}

/**
 * Les partages de [phrase] : un artiste de l'appareil au début ou à la fin, et
 * un nom pour le reste.
 *
 * Dans l'ordre où ils s'essaient. Le nom d'artiste le plus long d'abord :
 * « De Palmas » avant « Palmas » ; puis celui qui ouvre la phrase. Un mot de
 * liaison devant l'artiste compte d'abord comme la fin du nom, et n'est ôté
 * qu'ensuite : « Stand By » reste entier s'il existe.
 */
private fun Library.partagesDe(phrase: List<Mot>): List<Partage> {
    val mots = phrase.map { it.texte }
    val artistes = songs
        .flatMapTo(LinkedHashSet()) { listOfNotNull(it.artist.knownArtist(), it.albumArtist.knownArtist()) }
        .groupBy { it.enMots() }

    return taillesDArtiste(mots.size, artistes.keys).flatMap { taille ->
        val auDebut = artistes[mots.take(taille)]
        val aLaFin = artistes[mots.takeLast(taille)]
        val avantLaFin = phrase.subList(0, phrase.size - taille)
        listOfNotNull(
            auDebut?.let { Partage(it.toSet(), phrase.drop(taille)) },
            aLaFin?.let { Partage(it.toSet(), avantLaFin) },
            aLaFin
                ?.takeIf { avantLaFin.size > 1 && avantLaFin.last().texte in LIAISONS }
                ?.let { Partage(it.toSet(), avantLaFin.dropLast(1)) },
        )
    }
}

/**
 * Les longueurs à essayer pour l'artiste d'une phrase de [mots] mots, la plus
 * longue d'abord : jamais plus que le plus long nom de la bibliothèque, et au
 * moins un mot de reste.
 *
 * Aller jusqu'au bout de la phrase ne trouverait rien de plus, et coûterait le
 * carré de sa longueur.
 */
internal fun taillesDArtiste(mots: Int, artistes: Collection<List<String>>): IntProgression =
    minOf(mots - 1, artistes.maxOfOrNull { it.size } ?: 0) downTo 1

/**
 * Les pistes de l'album de l'artiste nommé, dans l'ordre du disque.
 *
 * « Album inconnu », le libellé des pistes sans tag, n'est pas un nom.
 */
private fun Library.albumNomme(partage: Partage, accord: Accord): List<Song>? = albums
    .asSequence()
    .filter { it.artist in partage.graphies && accord(it.title.enMots(), partage.mots) }
    .map { songsOfAlbum(it.id) }
    .firstOrNull { pistes -> pistes.any { it.album.knownAlbum() != null } }

/**
 * Les morceaux de l'artiste nommé qui portent ce titre, puis ce que ce titre
 * dit seul ferait jouer (R7), ceux de l'artiste d'abord.
 */
private fun Library.titreNomme(partage: Partage, phrase: String, accord: Accord): List<Song>? {
    val trouves = songs.filter { partage.nomme(it) && accord(it.title.enMots(), partage.mots) }
    if (trouves.isEmpty()) return null

    val nom = phrase.substring(partage.nom.first().place.first, partage.nom.last().place.last + 1)
    val (siens, autres) = songsBestFirst(nom).partition(partage::nomme)
    return (trouves + siens + autres).distinctBy { it.id }
}

private fun String.enMots(): List<String> = searchKey().mots().map { it.texte }

/**
 * Les mots d'une forme comparable : ses suites de lettres et de chiffres, la
 * ponctuation à part. Les signes que [searchKey] laisse sur une lettre en font
 * partie : le japonais « ガ », décomposé, en porte un. Celui qui suit un emoji,
 * sans lettre devant lui, n'est pas un mot.
 */
private fun String.mots(): List<Mot> = UN_MOT.findAll(this).map { Mot(it.value, it.range) }.toList()

private fun List<String>.commencePar(debut: List<String>): Boolean = take(debut.size) == debut

private val UN_MOT = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*")

/**
 * Ce qui relie un titre à son artiste, dans cet ordre seulement : « Magical de
 * TWICE », « Magical by TWICE ». « d » est celui de « d'Indochine ».
 */
private val LIAISONS = setOf("de", "du", "des", "d", "par", "by")
