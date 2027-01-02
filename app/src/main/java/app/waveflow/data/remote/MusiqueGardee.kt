package app.waveflow.data.remote

import java.io.IOException

/**
 * Ce que les relèves disent à la musique gardée sur le téléphone
 * (`docs/hors-ligne.md`), sans connaître son moteur.
 *
 * Chaque fonction qui suspend s'appelle sous le verrou de l'effacement d'un
 * compte ([ReleveDesDonnees.ecrire]) : ce qu'une relève a lu avant un effacement
 * ne s'écrit pas après lui. Aucune ne demande donc rien à la session. Les
 * autres n'attendent rien.
 *
 * Ce qui prouve un retrait ne se redemande pas au serveur : ces notes-là se
 * rangent **avant** que le curseur avance, et leur échec arrête la relève, qui
 * relira la même page (HO4). Tant que rien n'est gardé, rien ne s'écrit.
 */
interface MusiqueGardee {

    /**
     * Efface tout ce que [compte] garde (HO34).
     *
     * @throws IOException si rien n'a pu être effacé : l'effacement reste à reprendre.
     */
    suspend fun effacerLeCompte(compte: String)

    /** Une relève du journal commence, avant sa première lecture. */
    fun journalCommence()

    /**
     * La relève commencée en dernier a lu le journal de [compte] jusqu'au
     * bout : sans cela, une liste plus récente peut encore venir (HO4). Un
     * échec se journalise : la preuve attendra la relève suivante.
     */
    suspend fun noterLeBout(compte: String)

    /**
     * Range chaque `track_ids` que le journal donne d'une playlist gardée, dans
     * l'ordre du journal ; `null` quand il ne se lit pas.
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>)

    /**
     * Un instantané remplace le journal de [compte], et n'a que [playlists] :
     * ce qu'on y avait vu ne prouve plus rien (HO4), et les autres playlists
     * ne sont plus sur le serveur (HO5).
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun noterLInstantane(compte: String, playlists: Set<String>)

    /**
     * Le journal dit les playlists [presentes], et que le serveur n'a plus
     * [disparues] (HO5).
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun noterLesPlaylists(compte: String, presentes: Set<String>, disparues: Set<String>)

    /**
     * Efface les pistes des bibliothèques où [compte] n'a plus accès (HO32).
     * Un échec se journalise : la liste suivante le redira.
     *
     * @param presentes les bibliothèques d'une réponse réussie du serveur.
     * @param noms ceux que le téléphone connaissait avant elle.
     */
    suspend fun garderLesBibliotheques(compte: String, presentes: Set<String>, noms: Map<String, String>)

    /** La relève des données personnelles de [compte] est au bout du journal : le suivi peut passer (HO3). */
    fun journalReleve(compte: String)

    /**
     * La relève du catalogue de [compte] a abouti : le suivi peut passer (HO3).
     *
     * @param tetes la tête du flux de chaque bibliothèque, lue au début.
     */
    fun catalogueReleve(compte: String, tetes: Map<String, Long>)

    /**
     * Attend la fin des passages du suivi que les relèves ont demandés.
     *
     * @return faux si le dernier est tombé en panne : la relève suivante le refera.
     */
    suspend fun suiviFini(): Boolean
}

/** Aucune musique gardée : ce que voient les tests des relèves qui n'en parlent pas. */
object SansMusiqueGardee : MusiqueGardee {
    override suspend fun effacerLeCompte(compte: String) = Unit

    override fun journalCommence() = Unit

    override suspend fun noterLeBout(compte: String) = Unit

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) = Unit

    override suspend fun noterLInstantane(compte: String, playlists: Set<String>) = Unit

    override suspend fun noterLesPlaylists(compte: String, presentes: Set<String>, disparues: Set<String>) = Unit

    override fun journalReleve(compte: String) = Unit

    override fun catalogueReleve(compte: String, tetes: Map<String, Long>) = Unit

    override suspend fun suiviFini() = true

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) = Unit
}
