package app.waveflow.data.remote

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * « Tirer pour actualiser » : les deux relèves que l'application fait déjà
 * d'elle-même, demandées par un geste (D10 de `docs/donnees-personnelles.md`,
 * U14 de `docs/bibliotheque-unifiee.md`).
 *
 * Le journal passe **avant** le catalogue : un titre retiré d'une playlist
 * gardée ne se juge qu'après un flux d'événements lu depuis (HO4 de
 * `docs/hors-ligne.md`). Dans l'autre ordre, il faudrait deux gestes.
 *
 * Le geste ne prouve rien et n'efface rien lui-même : il avance des relèves, et
 * leurs règles restent les mêmes.
 */
class Actualisation(
    private val donnees: ReleveDesDonnees,
    private val catalogue: ReleveDuCatalogue,
    private val musique: MusiqueGardee,
    private val session: ServerSessionRepository,
) {

    /** Comment finit une actualisation. */
    enum class Bilan {
        /** Tout ce que le geste demandait est fait. */
        FAIT,

        /** Le journal est lu ; un relevé complet en cours passe avant le flux d'événements, qui le suivra. */
        LA_SUITE_ATTEND,

        SANS_RESEAU,
        INJOIGNABLE,
        ECHEC,

        /** Pas de session, ou plus celle du geste : rien ne se dit d'un compte qu'on ne voit plus. */
        AUTRE_SESSION,
    }

    /** Vrai tant qu'une session est ouverte : sans elle, il n'y a rien à actualiser. */
    val possible: Flow<Boolean> = session.session.map { session.designee() != null }.distinctUntilChanged()

    /**
     * Relève la session ouverte, et rend la main quand c'est fini, réussi ou
     * non. Une session qui se ferme ou change entre-temps n'attend pas la
     * réponse du serveur.
     *
     * @param ensuite ce que l'écran relit de plus sous ce compte, une fois le
     *   serveur lu sans échec.
     */
    suspend fun actualiser(ensuite: suspend (compte: String) -> Unit = {}): Bilan {
        val depart = session.designee() ?: return Bilan.AUTRE_SESSION
        val bilan = merge(
            flow {
                val bilan = relever(depart)
                if (bilan == Bilan.FAIT || bilan == Bilan.LA_SUITE_ATTEND) ensuite(depart.compte)
                emit(bilan)
            },
            session.session.filter { session.designee() != depart }.map { Bilan.AUTRE_SESSION },
        ).first()
        return if (session.designee() == depart) bilan else Bilan.AUTRE_SESSION
    }

    private suspend fun relever(depart: SessionDesignee): Bilan {
        val reseau = catalogue.liaison.value
        var journal = donnees.relever()
        // Coupé par un changement de réseau, et non par le serveur : il se relit sur le nouveau.
        if (journal == ReleveDesDonnees.Issue.Injoignable && catalogue.liaison.value != reseau) {
            journal = donnees.relever()
        }
        // Le catalogue attendrait le même serveur muet une seconde fois.
        if (journal == ReleveDesDonnees.Issue.Injoignable) return sansReponse()
        val flux = catalogue.actualiser(depart)
        val suivi = musique.suiviFini()
        return when (flux) {
            IssueDuFlux.AUTRE_SESSION -> Bilan.AUTRE_SESSION
            IssueDuFlux.SANS_RESEAU -> Bilan.SANS_RESEAU
            IssueDuFlux.INJOIGNABLE -> sansReponse()
            IssueDuFlux.ECHEC -> Bilan.ECHEC
            IssueDuFlux.APRES_LE_RELEVE, IssueDuFlux.FAITE -> when {
                journal != ReleveDesDonnees.Issue.AJour || !suivi -> Bilan.ECHEC
                flux == IssueDuFlux.FAITE -> Bilan.FAIT
                else -> Bilan.LA_SUITE_ATTEND
            }
        }
    }

    private fun sansReponse() =
        if (catalogue.liaison.value.liaison == Liaison.ABSENTE) Bilan.SANS_RESEAU else Bilan.INJOIGNABLE
}
