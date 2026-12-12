package app.waveflow.ui.podcasts

import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur

/**
 * La vue des podcasts dans l'écran Serveur (`docs/podcasts.md`, P1 à P3).
 *
 * @property apercu la dernière lecture réussie ; nulle tant qu'aucune n'a
 *   abouti, et son vide ne veut pas encore dire « aucun abonnement ».
 * @property erreur l'échec de la dernière lecture : il ne vide pas ce qui
 *   était affiché (P2).
 * @property avis l'échec d'une action de gestion, à dire jusqu'à ce qu'on le
 *   ferme (P11).
 * @property demande où en est le formulaire d'abonnement (P11).
 */
data class VueDesPodcasts(
    val apercu: PodcastsDuServeur? = null,
    val derniersParus: List<PodcastEpisode> = emptyList(),
    val chargement: Boolean = false,
    val erreur: String? = null,
    val avis: String? = null,
    val demande: DemandeDAbonnement = DemandeDAbonnement.Aucune,
) {
    val abonnements: List<PodcastChannel> get() = apercu?.abonnements.orEmpty()

    /** Ce compte peut gérer les podcasts (P11), et la fonction est allumée (P3). */
    val gestion: Boolean get() = apercu?.let { it.active && it.gestion } == true
}

/**
 * La page d'un abonnement (P1, P2).
 *
 * @property id l'abonnement qu'elle montre, gardé même quand la session se
 *   ferme : la page dit pourquoi elle n'a rien.
 * @property detail la dernière lecture réussie.
 * @property autreServeur l'abonnement vient du serveur d'un compte qui n'est
 *   plus ouvert : la page le dit et ne relit rien.
 * @property sansSession aucune session : la page le dit.
 * @property desabonne le désabonnement a réussi : la page se ferme.
 * @property apercuIllisible l'aperçu, d'où viennent les actions de gestion,
 *   n'a pas pu être lu alors qu'il manquait : la page le dit.
 */
data class PageDAbonnement(
    val id: String? = null,
    val detail: PodcastChannelDetail? = null,
    val chargement: Boolean = false,
    val erreur: String? = null,
    val avis: String? = null,
    val autreServeur: Boolean = false,
    val sansSession: Boolean = false,
    val desabonne: Boolean = false,
    val apercuIllisible: String? = null,
)

/** Où en est la demande d'abonnement du formulaire (P11). */
sealed interface DemandeDAbonnement {
    data object Aucune : DemandeDAbonnement
    data object EnCours : DemandeDAbonnement
    data object Reussie : DemandeDAbonnement
    data class Refusee(val message: String) : DemandeDAbonnement
}

/** Ce que touchent la vue des podcasts et la page d'un abonnement. */
data class PodcastActions(
    val onOuvrirLaVue: () -> Unit = {},
    val onOuvrirAbonnement: (PodcastChannel) -> Unit = {},
    val onJouer: (PodcastEpisode) -> Unit = {},
    val onTelecharger: (PodcastEpisode) -> Unit = {},
    val onSAbonner: (String) -> Unit = {},
    val onOuvrirLeFormulaire: () -> Unit = {},
    val onOublierLaDemande: () -> Unit = {},
    val onActualiser: () -> Unit = {},
    val onFermerLAvis: () -> Unit = {},
)
