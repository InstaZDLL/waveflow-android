package app.waveflow.suggestion

import android.util.Log
import app.waveflow.data.PlayHistoryEntry
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.playback.localSongIdOf
import kotlinx.coroutines.CancellationException

/**
 * Pourquoi l'accueil propose une piste. L'ordre est celui du bureau et compte :
 * il fixe la rotation (S1) et entre dans la graine du tirage (S3).
 */
enum class SorteDeSuggestion {
    /** Écoutée souvent, puis délaissée (S5). */
    Oubliee,

    /** D'un artiste écouté ces jours-ci, pas entendue depuis un moment (S6). */
    DansLEsprit,

    /** Jamais lancée (S7). */
    JamaisEcoutee,
}

/**
 * Ce que la raison d'une suggestion dit, selon sa sorte ; le reste est nul.
 *
 * Gardée avec l'épinglée (S9) : une suggestion revient avec la raison de son
 * tirage, même quand l'historique a changé depuis — une piste oubliée qu'on
 * vient d'écouter ne se dit pas « pas écoutée depuis aujourd'hui ».
 *
 * @property ecoutes *Oubliée* : le nombre d'écoutes de la piste.
 * @property derniereEcouteMs *Oubliée* : la dernière, en millisecondes.
 * @property artisteAncre *Dans l'esprit* : l'artiste récent dont elle vient.
 * @property ecoutesArtiste *Jamais écoutée* : les écoutes de son artiste.
 * @property ajouteeMs *Jamais écoutée* : son ajout au MediaStore, 0 s'il ne la
 *   date pas.
 */
data class Raison(
    val ecoutes: Int? = null,
    val derniereEcouteMs: Long? = null,
    val artisteAncre: String? = null,
    val ecoutesArtiste: Long? = null,
    val ajouteeMs: Long? = null,
)

/** La suggestion du jour : une piste, de l'appareil ou du serveur, et pourquoi elle. */
data class Suggestion(
    val sorte: SorteDeSuggestion,
    val piste: PisteSuggeree,
    val raison: Raison,
) {
    constructor(sorte: SorteDeSuggestion, song: Song, raison: Raison) : this(sorte, PisteDeLAppareil(song), raison)

    /** La piste de l'appareil, nulle pour une piste du serveur. */
    val song: Song?
        get() = (piste as? PisteDeLAppareil)?.song
}

/**
 * Une suggestion telle qu'on la garde pour sa journée : une piste de l'appareil
 * par son identifiant (S9), une piste du serveur entière (S23).
 */
data class SuggestionEpinglee(
    val sorte: SorteDeSuggestion,
    val piste: PisteEpinglee,
    val raison: Raison,
) {
    constructor(sorte: SorteDeSuggestion, songId: Long, raison: Raison) : this(sorte, IdDeLAppareil(songId), raison)

    /** L'identifiant MediaStore de la piste, nul pour une piste du serveur. */
    val songId: Long?
        get() = (piste as? IdDeLAppareil)?.songId
}

fun Suggestion.epinglee(): SuggestionEpinglee = SuggestionEpinglee(
    sorte,
    when (val tiree = piste) {
        is PisteDeLAppareil -> IdDeLAppareil(tiree.song.id)
        is PisteDuServeur -> tiree
    },
    raison,
)

/**
 * Une suggestion tirée, et ce qu'en fait l'accueil.
 *
 * @property suggestion nulle quand aucune sorte n'a rien à offrir (S13).
 * @property complet faux quand une requête au serveur a échoué en chemin, ou
 *   que la bibliothèque est illisible (S26) : le
 *   tirage ne s'épingle pas (S22).
 * @property deLEpinglee vrai quand c'est l'épinglée qui revient, sans tirage.
 */
data class Tiree(
    val suggestion: Suggestion?,
    val complet: Boolean = true,
    val deLEpinglee: Boolean = false,
)

/**
 * La suggestion de l'accueil pour le jour et le nombre d'appuis sur « Autre
 * suggestion » de [tirage].
 *
 * Son épinglée, celle que ce jour et ce nombre d'appuis ont déjà donnée, revient
 * telle quelle tant qu'elle vaut encore (S9 et S23) ; sinon un nouveau tirage
 * est fait. Chaque sorte, dans l'ordre de S1, est essayée sur la source où l'on
 * écoute, puis sur l'autre (S18) ; sans [serveur], sur l'appareil seul.
 *
 * @param tirage le tirage qui vaut pour aujourd'hui (voir [pour]).
 * @param historique les lignes de l'historique, des deux sources ; l'appelant
 *   les borne (S17).
 * @param maintenantMs l'instant du tirage, pour les fenêtres de S5, S6, S18, S20
 *   et S21.
 * @param serveur celui de la session ouverte, nul sans session (S8).
 */
suspend fun suggestionDuJour(
    tirage: TirageDuJour,
    bibliotheque: Library,
    historique: List<PlayHistoryEntry>,
    maintenantMs: Long,
    serveur: ServeurDuTirage? = null,
): Tiree {
    tirage.epinglee?.valable(bibliotheque, serveur)?.let { return Tiree(it, deLEpinglee = true) }
    // S9 : au premier chargement, la bibliothèque est vide sans l'être. Rien
    // n'est tiré, ni demandé au serveur, et rien ne s'épingle.
    if (bibliotheque.isLoading && bibliotheque.songs.isEmpty()) return Tiree(null, complet = false)
    val (jour, essais) = tirage
    val ecoutes = Ecoutes(bibliotheque, historique)
    // S26 : une bibliothèque illisible garde les morceaux de sa dernière lecture
    // réussie, qui ne disent plus ce que l'appareil contient. L'appareil n'est
    // pas une source, et le tirage, qui ne sait pas si l'épinglée de l'appareil
    // vaut encore, se montre sans la remplacer.
    val lisible = bibliotheque.errorMessage == null
    var complet = lisible
    val appareil: suspend (SorteDeSuggestion) -> Suggestion? = { sorte ->
        val candidats = if (lisible) ecoutes.courteListe(sorte, maintenantMs) else emptyList()
        candidats.getOrNull(rangTire(candidats.size, jour, essais, sorte))
    }
    val sources = if (serveur == null) {
        listOf(appareil)
    } else {
        val distant = EcoutesDuServeur(serveur, historique)
        val duServeur: suspend (SorteDeSuggestion) -> Suggestion? = { sorte ->
            try {
                distant.tirer(sorte, jour, essais, maintenantMs)
            } catch (annulation: CancellationException) {
                throw annulation
            } catch (echec: Exception) {
                // S22 : la sorte n'a rien de ce côté, le tirage continue, et ne
                // s'épinglera pas.
                Log.w(TAG, "Serveur injoignable pendant le tirage", echec)
                complet = false
                null
            }
        }
        if (serveurDAbord(historique, maintenantMs)) listOf(duServeur, appareil) else listOf(appareil, duServeur)
    }
    val tiree = ordreDesSortes(jour, essais).firstNotNullOfOrNull { sorte ->
        sources.firstNotNullOfOrNull { source -> source(sorte) }
    }
    return Tiree(tiree, complet)
}

/**
 * L'épinglée telle qu'elle revient, ou nulle quand elle ne vaut plus : une
 * piste de l'appareil sortie de la bibliothèque (S9), ou d'une bibliothèque
 * illisible, qui ne dit plus si elle y est (S26) ; une piste du serveur sans
 * session, d'un autre serveur, ou que le serveur a dite inconnue (S23).
 */
internal fun SuggestionEpinglee.valable(bibliotheque: Library, serveur: ServeurDuTirage?): Suggestion? =
    when (val tenue = piste) {
        is IdDeLAppareil ->
            bibliotheque.songsById[tenue.songId]
                ?.takeIf { bibliotheque.errorMessage == null }
                ?.let { Suggestion(sorte, it, raison) }
        is PisteDuServeur ->
            tenue
                .takeIf { serveur != null && it.serveur == serveur.adresse && it.song.id !in serveur.retirees }
                ?.let { Suggestion(sorte, it, raison) }
    }

/**
 * S18 : le serveur passe d'abord quand l'historique compte plus de pistes du
 * serveur que de l'appareil écoutées ces 30 derniers jours. À égalité,
 * l'appareil.
 */
internal fun serveurDAbord(historique: List<PlayHistoryEntry>, maintenantMs: Long): Boolean {
    val depuis = maintenantMs - JOURS_FRAICHEUR * JOUR_MS
    var appareil = 0
    var serveur = 0
    for (entree in historique) {
        if (entree.lastPlayedAtMs < depuis) continue
        when {
            localSongIdOf(entree.mediaId) != null -> appareil++
            pisteDuServeurDe(entree.mediaId) != null -> serveur++
        }
    }
    return serveur > appareil
}

/** La courte liste d'une sorte, la meilleure d'abord (S4 à S7) : ce parmi quoi l'on tire. */
internal fun courteListeDe(
    sorte: SorteDeSuggestion,
    bibliotheque: Library,
    historique: List<PlayHistoryEntry>,
    maintenantMs: Long,
): List<Suggestion> = Ecoutes(bibliotheque, historique).courteListe(sorte, maintenantMs)

/**
 * L'artiste d'une piste, ou nul quand le fichier n'en porte pas : le MediaStore
 * donne un identifiant même à `<unknown>`, que l'on ne compte pas comme un
 * artiste (E6).
 */
internal val Song.artisteConnu: Long?
    get() = artistId.takeIf { !artist.isNullOrBlank() && artist != ARTISTE_INCONNU }

/** L'historique rapproché de la bibliothèque, et les courtes listes de chaque sorte. */
private class Ecoutes(
    private val bibliotheque: Library,
    historique: List<PlayHistoryEntry>,
) {
    /** Chaque piste de l'appareil qu'on a écoutée, par identifiant MediaStore. */
    private val parPiste: Map<Long, PlayHistoryEntry> = HashMap<Long, PlayHistoryEntry>(historique.size).apply {
        for (entree in historique) {
            localSongIdOf(entree.mediaId)?.let { id -> put(id, entree) }
        }
    }

    /** Les pistes écoutées encore dans la bibliothèque, avec leur ligne. */
    private val ecouteesPresentes: List<Pair<Song, PlayHistoryEntry>> = parPiste.mapNotNull { (id, entree) ->
        bibliotheque.songsById[id]?.let { piste -> piste to entree }
    }

    /** Les mêmes, quand leur fichier porte un artiste (E6). */
    private val ecouteesAvecArtiste: List<EcouteDArtiste> = ecouteesPresentes.mapNotNull { (piste, entree) ->
        piste.artisteConnu?.let { EcouteDArtiste(it, piste, entree) }
    }

    fun courteListe(sorte: SorteDeSuggestion, maintenantMs: Long): List<Suggestion> = when (sorte) {
        SorteDeSuggestion.Oubliee -> oubliees(maintenantMs)
        SorteDeSuggestion.DansLEsprit -> dansLEsprit(maintenantMs)
        SorteDeSuggestion.JamaisEcoutee -> jamaisEcoutees()
    }

    /** S5 : écoutée au moins trois fois, et pas depuis soixante jours. */
    private fun oubliees(maintenantMs: Long): List<Suggestion> {
        val avant = maintenantMs - JOURS_OUBLI * JOUR_MS
        val classees = ecouteesPresentes
            .filter { (_, entree) -> entree.playCount >= ECOUTES_MIN_OUBLIEE && entree.lastPlayedAtMs < avant }
            .sortedWith(
                compareByDescending<Pair<Song, PlayHistoryEntry>> { it.second.playCount }
                    .thenBy { it.second.lastPlayedAtMs }
                    .thenBy { it.first.id },
            )
            .take(RESERVE)
        return courteListe(classees, { it.first.artisteConnu }, PAR_ARTISTE, COURTE_LISTE).map { (piste, entree) ->
            Suggestion(
                SorteDeSuggestion.Oubliee,
                piste,
                Raison(ecoutes = entree.playCount, derniereEcouteMs = entree.lastPlayedAtMs),
            )
        }
    }

    /** S6 : d'un des artistes écoutés ces deux semaines, pas entendue depuis trente jours. */
    private fun dansLEsprit(maintenantMs: Long): List<Suggestion> {
        val depuis = maintenantMs - JOURS_RECENTS * JOUR_MS
        val pistesRecentes = HashMap<Long, Int>()
        val noms = HashMap<Long, String>()
        for ((artiste, piste, _) in ecouteesAvecArtiste.filter { it.entree.lastPlayedAtMs >= depuis }) {
            pistesRecentes[artiste] = (pistesRecentes[artiste] ?: 0) + 1
            piste.artist?.let { noms.putIfAbsent(artiste, it) }
        }
        if (pistesRecentes.isEmpty()) return emptyList()
        val recents = pistesRecentes.entries
            .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
            .take(ARTISTES_RECENTS)
            .mapTo(HashSet()) { it.key }

        val fraiche = maintenantMs - JOURS_FRAICHEUR * JOUR_MS
        val classees = bibliotheque.songs
            .filter { piste ->
                piste.artisteConnu?.let { it in recents } == true &&
                    (parPiste[piste.id]?.let { it.lastPlayedAtMs < fraiche } ?: true)
            }
            .sortedBy { it.id }
        return courteListe(classees, { it.artisteConnu }, PAR_ARTISTE, COURTE_LISTE).map { piste ->
            Suggestion(
                SorteDeSuggestion.DansLEsprit,
                piste,
                Raison(artisteAncre = piste.artisteConnu?.let(noms::get)),
            )
        }
    }

    /** S7 : jamais lancée, la dernière ajoutée de chaque artiste. */
    private fun jamaisEcoutees(): List<Suggestion> {
        val ecoutesParArtiste = HashMap<Long, Long>()
        for ((artiste, _, entree) in ecouteesAvecArtiste) {
            ecoutesParArtiste[artiste] = (ecoutesParArtiste[artiste] ?: 0L) + entree.playCount
        }

        fun ecoutesDe(piste: Song): Long = piste.artisteConnu?.let { ecoutesParArtiste[it] } ?: 0L
        val classees = uneParArtiste(bibliotheque.songs.filter { it.id !in parPiste })
            .sortedWith(compareByDescending<Song> { ecoutesDe(it) }.then(PlusRecenteDAbord))
            .take(RESERVE)
        return courteListe(classees, { it.artisteConnu }, 1, COURTE_LISTE).map { piste ->
            Suggestion(
                SorteDeSuggestion.JamaisEcoutee,
                piste,
                Raison(ecoutesArtiste = ecoutesDe(piste), ajouteeMs = piste.addedAtMs),
            )
        }
    }
}

/** Une écoute d'une piste dont le fichier porte un artiste. */
private data class EcouteDArtiste(val artiste: Long, val piste: Song, val entree: PlayHistoryEntry)

/**
 * La dernière ajoutée de chaque artiste ; une piste sans artiste fait son propre
 * groupe (S7 et E6), comme la partition `COALESCE(primary_artist, -id)` du bureau.
 */
private fun uneParArtiste(pistes: List<Song>): List<Song> {
    val derniereDeLArtiste = HashMap<Long, Song>()
    val sansArtiste = ArrayList<Song>()
    for (piste in pistes) {
        val artiste = piste.artisteConnu
        val tenue = artiste?.let(derniereDeLArtiste::get)
        when {
            artiste == null -> sansArtiste += piste
            tenue == null || PlusRecenteDAbord.compare(piste, tenue) < 0 -> derniereDeLArtiste[artiste] = piste
        }
    }
    return derniereDeLArtiste.values + sansArtiste
}

/** La plus récemment ajoutée d'abord ; à égalité, le plus petit identifiant. */
private val PlusRecenteDAbord: Comparator<Song> =
    compareByDescending<Song> { it.addedAtMs }.thenBy { it.id }

/** Ce que le MediaStore écrit quand le tag d'artiste manque. */
private const val ARTISTE_INCONNU = "<unknown>"

private const val TAG = "SuggestionDuJour"

internal const val JOUR_MS = 86_400_000L

/** S5 : écoutée au moins autant de fois… */
internal const val ECOUTES_MIN_OUBLIEE = 3

/** … et pas du tout depuis autant de jours. */
internal const val JOURS_OUBLI = 60L

/** S6 : jusqu'où remonte « ce qu'on écoute ces jours-ci ». */
internal const val JOURS_RECENTS = 14L

/** S6 : une piste *Dans l'esprit* n'a pas été entendue depuis autant de jours. */
internal const val JOURS_FRAICHEUR = 30L

/** S6 : les artistes qui résument l'écoute récente. */
internal const val ARTISTES_RECENTS = 5

/** S4 : les pistes parmi lesquelles on tire. */
internal const val COURTE_LISTE = 20

/** S4 : les places d'un même artiste dans la courte liste. */
internal const val PAR_ARTISTE = 2

/** S4 : les candidats retenus avant la courte liste (`POOL_LIMIT` du bureau). */
internal const val RESERVE = 400
