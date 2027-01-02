package app.waveflow.data.remote

import app.waveflow.data.local.BibliothequeDuCatalogueEntity
import app.waveflow.data.local.ListeDuCatalogue
import kotlinx.coroutines.CompletableDeferred

/**
 * Ce que l'estimation a appris du catalogue, pour tailler les pages et compter
 * ce qui reste.
 *
 * @property titres le nombre de titres par bibliothèque ; vide s'il est inconnu.
 */
internal class MesuresDuCatalogue(val titres: Map<String, Long>, val poids: PoidsDesListes)

/**
 * La demande à montrer pour relever [bibliotheques] : elle ne compte pas les
 * lignes que leur relevé en cours a déjà écrites (Q10).
 */
internal fun demandePour(
    bibliotheques: List<BibliothequeDuCatalogueEntity>,
    mesures: MesuresDuCatalogue,
    dejaRecu: Long,
): DemandeDAccord {
    val lignes = ListeDuCatalogue.entries.associateWith { liste ->
        bibliotheques.map { it.lignesRestantes(liste, mesures.titres[it.id]) }.sommeConnue()
    }
    val volume = VolumeDuReleve.reste(lignes, mesures.poids)
    return DemandeDAccord(
        titres = bibliotheques.map { mesures.titres[it.id] }.sommeConnue(),
        volume = volume,
        plafond = VolumeDuReleve.plafond(volume),
        dejaRecu = dejaRecu,
        bibliotheques = bibliotheques.map { it.id }.toSet(),
        mesures = mesures,
    )
}

/**
 * La bibliothèque telle que son relevé la reprendra : ce qu'il a déjà écrit ne
 * sert que si la tête de [tetes] est toujours la sienne (U15).
 */
internal fun BibliothequeDuCatalogueEntity.reprise(tetes: Map<String, Long>?): BibliothequeDuCatalogueEntity =
    if (tete != null && tete == tetes?.get(id)) this else sansBrouillon()

/** Rien pour une liste finie ; `null` si on ne sait pas combien de titres elle suit. */
private fun BibliothequeDuCatalogueEntity.lignesRestantes(liste: ListeDuCatalogue, titres: Long?): Long? {
    val avancement = avancement(liste)
    return if (avancement.finie) 0 else titres?.let { (it - avancement.lus).coerceAtLeast(0) }
}

/** La somme, ou `null` si un des nombres manque. */
private fun List<Long?>.sommeConnue(): Long? = if (any { it == null }) null else filterNotNull().sum()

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
 * @property attentes ceux qui attendent la fin de cette relève-là
 *   ([ReleveDuCatalogue.actualiser]) : ils ne vont jamais sans [fluxVoulu].
 * @property estimationVoulue « Relever maintenant » attend son estimation, ou
 *   elle est en cours.
 * @property derniereReleve le début de la dernière relève par le flux, au sens
 *   du seuil de U14.
 * @property essais les relevés commencés par bibliothèque, depuis la dernière
 *   occasion (U15).
 * @property enPause les bibliothèques que trois essais n'ont pas suffi à relever.
 * @property tetes la tête de chaque bibliothèque, à leur dernière lecture.
 */
internal data class MemoireDuCatalogue(
    val session: SessionDesignee? = null,
    val fluxVoulu: Boolean = false,
    val attentes: List<CompletableDeferred<IssueDuFlux>> = emptyList(),
    val estimationVoulue: Boolean = false,
    val derniereReleve: Long? = null,
    val activite: ActiviteDuCatalogue = ActiviteDuCatalogue.REPOS,
    val panne: Panne? = null,
    val demande: DemandeDAccord? = null,
    val accord: Accord? = null,
    val essais: Map<String, Int> = emptyMap(),
    val enPause: Set<String> = emptySet(),
    val tetes: Map<String, Long> = emptyMap(),
) {
    /** Le relevé de [bibliotheque] n'est plus à faire, ou plus maintenant : son accord prend fin. */
    fun sansAccordPour(bibliotheque: String): MemoireDuCatalogue {
        val restantes = accord?.bibliotheques.orEmpty() - bibliotheque
        return copy(accord = accord?.copy(bibliotheques = restantes)?.takeIf { restantes.isNotEmpty() })
    }

    /**
     * L'accord et la demande, réduits à ceux de leurs relevés que [dues] attend
     * encore. La demande se recompte aussi sur les lignes écrites depuis ; elle
     * reste le même objet si rien n'a changé, puisqu'on y répond par lui.
     */
    fun limiteeA(dues: List<BibliothequeDuCatalogueEntity>): MemoireDuCatalogue {
        val ids = dues.map { it.id }.toSet()
        val tenu = accord?.let { it.copy(bibliotheques = it.bibliotheques intersect ids) }
        val restantes = dues.filter { it.id in demande?.bibliotheques.orEmpty() }.map { it.reprise(tetes) }
        return copy(
            accord = tenu?.takeIf { it.bibliotheques.isNotEmpty() },
            demande = when {
                demande == null || restantes.isEmpty() -> null
                else -> demandePour(restantes, demande.mesures, demande.dejaRecu).takeUnless {
                    it.bibliotheques == demande.bibliotheques && it.volume == demande.volume
                } ?: demande
            },
        )
    }

    companion object {
        /** Celle d'une session qui s'ouvre : elle demande une relève (U14). */
        fun de(session: SessionDesignee?) = MemoireDuCatalogue(session = session, fluxVoulu = session != null)
    }
}
