package app.waveflow.suggestion

import app.waveflow.data.PlayHistoryEntry
import app.waveflow.model.RemoteSong
import app.waveflow.playback.REMOTE_PREFIX
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/*
 * La suggestion du jour tirée du serveur : S19 à S21 de
 * `docs/suggestion-du-jour.md`. Le serveur fournit les candidats ; le
 * téléphone les filtre avec son historique, que le serveur ne connaît pas, et
 * tire avec la même arithmétique que sur l'appareil (S3, S4).
 */

/**
 * Ce que la suggestion demande au serveur de la session.
 *
 * Chaque appel peut lever, quand le serveur ne répond pas : le tirage le tient
 * alors pour incomplet (S22).
 */
interface SourceDuServeur {

    /**
     * Le compte de la session ouverte, nul sans session (S8) : l'adresse du
     * serveur et l'utilisateur, en une clé. Les épinglées et les pistes
     * retirées sont rangées sous elle : un autre utilisateur du même serveur
     * n'hérite pas de la suggestion du précédent (S23).
     */
    val serveur: Flow<String?>

    /** Le mix `never-played` du jour, dans l'ordre du serveur (S19). */
    suspend fun jamaisEcoutees(limite: Int): List<RemoteSong>

    /** Les voisines de [trackId] (S20) ; vide quand le serveur ne la connaît pas. */
    suspend fun voisines(trackId: String, limite: Int): List<RemoteSong>

    /** La piste [trackId], nulle quand le serveur ne la connaît plus (S21, S23). */
    suspend fun piste(trackId: String): RemoteSong?
}

/** Pas de serveur : l'appareil seul, comme sans session. */
object SansServeur : SourceDuServeur {
    override val serveur: Flow<String?> = flowOf(null)
    override suspend fun jamaisEcoutees(limite: Int): List<RemoteSong> = emptyList()
    override suspend fun voisines(trackId: String, limite: Int): List<RemoteSong> = emptyList()
    override suspend fun piste(trackId: String): RemoteSong? = null
}

/**
 * Le serveur tel qu'un tirage le voit.
 *
 * @property adresse la clé du compte ouvert ([SourceDuServeur.serveur]), écrite
 *   avec l'épinglée (S23).
 * @property retirees les pistes que le serveur a dites inconnues depuis que
 *   l'accueil vit : ni épinglées, ni candidates (S23).
 */
class ServeurDuTirage(
    val adresse: String,
    val source: SourceDuServeur,
    val retirees: Set<String> = emptySet(),
)

/** L'identifiant de la piste du serveur que porte ce `mediaId`, nul s'il vient d'ailleurs. */
internal fun pisteDuServeurDe(mediaId: String): String? =
    mediaId.takeIf { it.startsWith(REMOTE_PREFIX) }?.removePrefix(REMOTE_PREFIX)?.takeIf { it.isNotEmpty() }

/** L'historique des pistes du serveur, et les sortes qu'on en tire. */
internal class EcoutesDuServeur(
    private val serveur: ServeurDuTirage,
    historique: List<PlayHistoryEntry>,
) {
    /** Chaque piste du serveur qu'on a écoutée, par son identifiant. */
    private val parPiste: Map<String, PlayHistoryEntry> = HashMap<String, PlayHistoryEntry>().apply {
        for (entree in historique) {
            pisteDuServeurDe(entree.mediaId)?.let { id -> put(id, entree) }
        }
    }

    suspend fun tirer(sorte: SorteDeSuggestion, jour: Long, essais: Int, maintenantMs: Long): Suggestion? =
        when (sorte) {
            SorteDeSuggestion.Oubliee -> oubliee(jour, essais, maintenantMs)
            SorteDeSuggestion.DansLEsprit -> dansLEsprit(jour, essais, maintenantMs)
            SorteDeSuggestion.JamaisEcoutee -> jamaisEcoutee(jour, essais)
        }

    /** S19 : le mix `never-played`, moins ce que l'historique a entendu, une par artiste. */
    private suspend fun jamaisEcoutee(jour: Long, essais: Int): Suggestion? {
        val candidats = serveur.source.jamaisEcoutees(COURTE_LISTE)
            .filter { it.id !in parPiste && it.id !in serveur.retirees }
        val piste = courteListe(candidats, { it.artistId }, 1, COURTE_LISTE)
            .tiree(jour, essais, SorteDeSuggestion.JamaisEcoutee) ?: return null
        return Suggestion(
            SorteDeSuggestion.JamaisEcoutee,
            PisteDuServeur(serveur.adresse, piste),
            Raison(ajouteeMs = piste.addedAtMs),
        )
    }

    /**
     * S20 : les voisines de la piste du serveur écoutée le plus récemment, si
     * elle l'a été ces deux dernières semaines ; pas entendues depuis trente
     * jours.
     */
    private suspend fun dansLEsprit(jour: Long, essais: Int, maintenantMs: Long): Suggestion? {
        val depuis = maintenantMs - JOURS_RECENTS * JOUR_MS
        val ancre = parPiste.entries
            .filter { it.value.lastPlayedAtMs >= depuis }
            .maxWithOrNull(compareBy<Map.Entry<String, PlayHistoryEntry>> { it.value.lastPlayedAtMs }.thenBy { it.key })
            ?.key ?: return null
        val fraiche = maintenantMs - JOURS_FRAICHEUR * JOUR_MS
        val candidats = serveur.source.voisines(ancre, COURTE_LISTE).filter { piste ->
            piste.id != ancre && piste.id !in serveur.retirees &&
                (parPiste[piste.id]?.let { it.lastPlayedAtMs < fraiche } ?: true)
        }
        val piste = courteListe(candidats, { it.artistId }, PAR_ARTISTE, COURTE_LISTE)
            .tiree(jour, essais, SorteDeSuggestion.DansLEsprit) ?: return null
        return Suggestion(SorteDeSuggestion.DansLEsprit, PisteDuServeur(serveur.adresse, piste), Raison())
    }

    /**
     * S21 : écoutée au moins trois fois, et pas depuis soixante jours, classée
     * comme S5. La piste tirée est demandée au serveur ; inconnue, elle sort de
     * la liste et l'on tire de nouveau, [REQUETES_OUBLIEE] fois au plus.
     */
    private suspend fun oubliee(jour: Long, essais: Int, maintenantMs: Long): Suggestion? {
        val avant = maintenantMs - JOURS_OUBLI * JOUR_MS
        val liste = parPiste.entries
            .filter { (id, entree) ->
                entree.playCount >= ECOUTES_MIN_OUBLIEE && entree.lastPlayedAtMs < avant && id !in serveur.retirees
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, PlayHistoryEntry>> { it.value.playCount }
                    .thenBy { it.value.lastPlayedAtMs }
                    .thenBy { it.key },
            )
            .take(COURTE_LISTE)
            .toMutableList()
        repeat(REQUETES_OUBLIEE) {
            if (liste.isEmpty()) return null
            val rang = rangTire(liste.size, jour, essais, SorteDeSuggestion.Oubliee)
            val (id, entree) = liste[rang]
            val piste = serveur.source.piste(id)
            if (piste != null) {
                return Suggestion(
                    SorteDeSuggestion.Oubliee,
                    PisteDuServeur(serveur.adresse, piste),
                    Raison(ecoutes = entree.playCount, derniereEcouteMs = entree.lastPlayedAtMs),
                )
            }
            liste.removeAt(rang)
        }
        return null
    }

    private fun <T> List<T>.tiree(jour: Long, essais: Int, sorte: SorteDeSuggestion): T? =
        getOrNull(rangTire(size, jour, essais, sorte))
}

/** S21 : les pistes demandées au serveur pour un seul tirage d'*Oubliée*, au plus. */
internal const val REQUETES_OUBLIEE = 5
