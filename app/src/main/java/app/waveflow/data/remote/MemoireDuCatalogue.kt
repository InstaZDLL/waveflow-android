package app.waveflow.data.remote

/**
 * Ce que l'estimation a appris du catalogue, pour tailler les pages et compter
 * ce qui reste.
 *
 * @property titres le nombre de titres par bibliothèque ; vide s'il est inconnu.
 */
internal class MesuresDuCatalogue(val titres: Map<String, Long>, val poids: PoidsDesListes)

/**
 * Un accord donné sur un réseau facturé (Q10). Il ne se garde pas : la fin de
 * la session ou du processus le termine.
 *
 * @property bibliotheques celles dont le relevé n'a pas encore abouti.
 * @property transfert ce que ses relevés ont reçu, tous essais compris.
 */
internal data class Accord(
    val bibliotheques: Set<String>,
    val plafond: Long,
    val transfert: Transfert,
    val dejaRecu: Long,
    val mesures: MesuresDuCatalogue,
) {
    val reste: Long get() = plafond - transfert.factures
}

/**
 * Une relève en panne.
 *
 * @property liaison le réseau où elle a échoué : elle se retente d'elle-même
 *   sur un autre, jamais sur celui-là (C7).
 * @property flux vrai si la relève par le flux reste à refaire.
 * @property estimation vrai si c'est l'estimation qui a échoué : seul
 *   « Réessayer » la relance.
 */
internal data class Panne(
    val cause: PanneDuCatalogue,
    val liaison: EtatDeLiaison,
    val flux: Boolean,
    val estimation: Boolean,
)

/**
 * Ce que la relève sait d'une session, en mémoire seulement. Un seul objet, et
 * chaque changement en une fois : une réponse de l'utilisateur et la fin d'un
 * relevé ne se croisent pas.
 *
 * @property fluxVoulu une relève par le flux est demandée.
 * @property estimationVoulue « Relever maintenant » attend son estimation.
 * @property derniereReleve le début de la dernière relève par le flux, au sens
 *   du seuil de U14.
 * @property essais les relevés commencés par bibliothèque, depuis la dernière
 *   occasion (U15).
 * @property enPause les bibliothèques que trois essais n'ont pas suffi à relever.
 */
internal data class MemoireDuCatalogue(
    val session: SessionDesignee? = null,
    val fluxVoulu: Boolean = false,
    val estimationVoulue: Boolean = false,
    val derniereReleve: Long? = null,
    val activite: ActiviteDuCatalogue = ActiviteDuCatalogue.REPOS,
    val panne: Panne? = null,
    val demande: DemandeDAccord? = null,
    val accord: Accord? = null,
    val essais: Map<String, Int> = emptyMap(),
    val enPause: Set<String> = emptySet(),
) {
    /** Le relevé de [bibliotheque] n'est plus à faire, ou plus maintenant : son accord prend fin. */
    fun sansAccordPour(bibliotheque: String): MemoireDuCatalogue {
        val restantes = accord?.bibliotheques.orEmpty() - bibliotheque
        return copy(accord = accord?.copy(bibliotheques = restantes)?.takeIf { restantes.isNotEmpty() })
    }

    companion object {
        /** Celle d'une session qui s'ouvre : elle demande une relève (U14). */
        fun de(session: SessionDesignee?) = MemoireDuCatalogue(session = session, fluxVoulu = session != null)
    }
}
