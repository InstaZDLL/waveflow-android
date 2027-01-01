package app.waveflow.data.remote

import java.io.IOException

/**
 * Ce que les relèves disent à la musique gardée sur le téléphone
 * (`docs/hors-ligne.md`), sans connaître son moteur.
 *
 * Chaque fonction s'appelle sous le verrou de l'effacement d'un compte
 * ([ReleveDesDonnees.ecrire]) : ce qu'une relève a lu avant un effacement ne
 * s'écrit pas après lui. Aucune ne demande donc rien à la session.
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

    /**
     * Range chaque `track_ids` que le journal donne d'une playlist gardée, dans
     * l'ordre du journal ; `null` quand il ne se lit pas.
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>)

    /**
     * Le journal des playlists de [compte] a un trou : ce qu'on y avait vu ne
     * prouve plus rien.
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun rompreLeJournal(compte: String)

    /**
     * Le serveur a annoncé la disparition de [pistes], même revenues depuis.
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun noterLesDisparitions(compte: String, pistes: Set<String>)

    /**
     * La copie de [bibliotheque] vient d'être relevée en entier : le flux n'a
     * rien dit de ce qui a précédé, et n'importe quelle piste a pu disparaître
     * puis revenir.
     *
     * @throws IOException si la base ne s'écrit pas.
     */
    suspend fun rompreLeFlux(compte: String, bibliotheque: String)

    /**
     * Efface les pistes des bibliothèques où [compte] n'a plus accès (HO32).
     * Un échec se journalise : la liste suivante le redira.
     *
     * @param presentes les bibliothèques d'une réponse réussie du serveur.
     * @param noms ceux que le téléphone connaissait avant elle.
     */
    suspend fun garderLesBibliotheques(compte: String, presentes: Set<String>, noms: Map<String, String>)
}

/** Aucune musique gardée : ce que voient les tests des relèves qui n'en parlent pas. */
object SansMusiqueGardee : MusiqueGardee {
    override suspend fun effacerLeCompte(compte: String) = Unit

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) = Unit

    override suspend fun rompreLeJournal(compte: String) = Unit

    override suspend fun noterLesDisparitions(compte: String, pistes: Set<String>) = Unit

    override suspend fun rompreLeFlux(compte: String, bibliotheque: String) = Unit

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) = Unit
}
