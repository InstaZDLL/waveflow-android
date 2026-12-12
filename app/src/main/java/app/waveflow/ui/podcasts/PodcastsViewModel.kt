package app.waveflow.ui.podcasts

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.PodcastsRepository
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.adresseDuCompte
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Les podcasts du serveur : la vue de l'écran Serveur et la page d'un
 * abonnement (`docs/podcasts.md`).
 *
 * Tout vit en mémoire (P2) : rien ne reste d'un compte à l'autre. Une session
 * qui se ferme vide tout ; un autre compte relit la vue si elle a été ouverte,
 * et la page tenue si elle vient du même serveur. Un jeton renouvelé ne
 * change pas de compte et ne relit rien.
 */
class PodcastsViewModel(
    private val podcasts: PodcastsRepository,
    session: StateFlow<ServerSession>,
) : ViewModel() {

    private val _vue = MutableStateFlow(VueDesPodcasts())
    val vue: StateFlow<VueDesPodcasts> = _vue.asStateFlow()

    private val _page = MutableStateFlow(PageDAbonnement())
    val page: StateFlow<PageDAbonnement> = _page.asStateFlow()

    /** Une lecture de la vue à la fois : la suivante attend qu'elle finisse. */
    private var vueJob: Job? = null
    private var pageJob: Job? = null

    /** La vue a été ouverte : un autre compte la relit sans attendre qu'on y revienne. */
    private var vueDemandee = false

    /** Le compte ouvert, nul sans session. */
    private var compte: Compte? = null

    private val relecture = Mutex()

    /** Le formulaire s'est fermé pendant la demande d'abonnement en cours. */
    private var demandeLaissee = false

    /** Le serveur d'où vient l'abonnement de la page, fixé à son chargement. */
    private var serveurDeLaPage: String? = null

    /**
     * Le parent des actions de gestion du compte ouvert : un autre compte les
     * annule, et leurs suites ne passent pas dans son état. L'écriture déjà
     * reçue par le serveur n'en est pas défaite.
     */
    private var gestionDuCompte = SupervisorJob(viewModelScope.coroutineContext.job)

    init {
        session
            .map(::compteDe)
            .distinctUntilChanged()
            .onEach(::changerDeCompte)
            .launchIn(viewModelScope)
    }

    /**
     * Relit la vue : à chaque ouverture, et pour réessayer (P2). Ce qui était
     * affiché reste pendant la relecture, et un échec ne l'efface pas.
     */
    fun ouvrirLaVue() {
        vueDemandee = true
        if (compte == null || vueJob?.isActive == true) return
        vueJob = viewModelScope.launch { lireLaVue() }
    }

    private suspend fun lireLaVue() {
        _vue.update { it.copy(chargement = true, erreur = null) }
        _page.update { it.copy(apercuIllisible = null) }
        try {
            // Les deux ensemble, et l'une qui échoue arrête l'autre : la vue
            // ne montre jamais un aperçu d'une lecture et les parus d'une autre.
            val (apercu, parus) = coroutineScope {
                val derniers = async { podcasts.derniersParus() }
                podcasts.apercu() to derniers.await()
            }
            _vue.update { it.copy(apercu = apercu, derniersParus = parus, chargement = false) }
        } catch (annule: CancellationException) {
            throw annule
        } catch (echec: Exception) {
            val message = messageDe(echec)
            _vue.update { it.copy(chargement = false, erreur = message) }
            // Sans aperçu, la page ne sait pas si ce compte peut gérer : elle
            // le dit, avec de quoi réessayer (P2).
            if (_vue.value.apercu == null) _page.update { it.copy(apercuIllisible = message) }
        }
    }

    /**
     * Ouvre la page de [channelId] : elle se relit à chaque ouverture (P2).
     * Ce qu'elle montrait reste pendant la relecture, s'il s'agit du même
     * abonnement. [serveur] est celui d'où vient l'abonnement, que la
     * navigation garde ([serveurOuvert] à l'ouverture) : une page rouverte
     * après la mort du processus ne le prend pas du compte ouvert. Le même
     * identifiant venu d'un autre serveur est un autre abonnement, donc une
     * autre page ; sans [serveur], la page garde l'origine qu'elle avait.
     * L'adresse se compare normalisée, comme la clé d'un compte : une « / »
     * finale ne compte pas, le schéma, le port et le chemin si.
     */
    fun ouvrirAbonnement(channelId: String, serveur: String? = null) {
        val origine = serveur?.let(::adresseDuCompte)
        val autreOrigine = origine != null && serveurDeLaPage != null && origine != serveurDeLaPage
        if (_page.value.id != channelId || autreOrigine) {
            _page.value = PageDAbonnement(id = channelId)
            serveurDeLaPage = origine
        } else if (serveurDeLaPage == null) {
            serveurDeLaPage = origine
        }
        // La page tient ses actions de gestion de l'aperçu, que seule la vue
        // lit : rouverte seule (après la mort du processus), elle le demande.
        // Après la mise en place de la page, qui garde ainsi son échec.
        if (_vue.value.apercu == null) ouvrirLaVue()
        lireLaPage(channelId)
    }

    /**
     * Relit la page de [channelId], sauf si elle vient d'un autre serveur que
     * celui de la session : l'écran la rouvre à chaque retour et à chaque
     * reconnexion, et ne doit pas demander à un serveur l'abonnement d'un autre.
     */
    private fun lireLaPage(channelId: String) {
        val ouvert = compte
        if (ouvert == null) {
            _page.value = PageDAbonnement(id = channelId, sansSession = true)
            return
        }
        if (serveurDeLaPage?.let { it != ouvert.serveur } == true) {
            pageJob?.cancel()
            _page.value = PageDAbonnement(id = channelId, autreServeur = true)
            return
        }
        serveurDeLaPage = ouvert.serveur
        pageJob?.cancel()
        _page.update { it.copy(chargement = true, erreur = null, sansSession = false, autreServeur = false) }
        pageJob = viewModelScope.launch {
            try {
                val detail = podcasts.abonnement(channelId)
                _page.update { if (it.id == channelId) it.copy(detail = detail, chargement = false) else it }
            } catch (annule: CancellationException) {
                throw annule
            } catch (echec: Exception) {
                _page.update { if (it.id == channelId) it.copy(chargement = false, erreur = messageDe(echec)) else it }
            }
        }
    }

    /**
     * Suit les téléchargements de la page [channelId] tant qu'elle est
     * montrée : à lancer depuis elle, qui annule en partant (P13). Toutes les
     * [SUIVI_MS], tant qu'un de ses épisodes se télécharge, la page se relit,
     * [SUIVI_TOURS] fois au plus.
     */
    suspend fun suivreLesTelechargements(channelId: String) {
        repeat(SUIVI_TOURS) {
            delay(SUIVI_MS)
            val page = _page.value
            if (page.id != channelId || !page.detail.seTelecharge() || compte == null) return
            if (pageJob?.isActive != true) lireLaPage(channelId)
        }
    }

    /** Le serveur du compte ouvert, que la page d'un abonnement garde pour origine (P2). */
    val serveurOuvert: String? get() = compte?.serveur

    /** Ferme l'avis de la vue et celui de la page. */
    fun fermerLAvis() {
        _vue.update { it.copy(avis = null) }
        _page.update { it.copy(avis = null) }
    }

    /** S'abonne au flux [adresse] (P11) ; la vue se relit après un abonnement réussi. */
    fun sAbonner(adresse: String) {
        if (adresse.isBlank() || _vue.value.demande == DemandeDAbonnement.EnCours || compte == null) return
        demandeLaissee = false
        direLaDemande(DemandeDAbonnement.EnCours)
        gerer { attendu ->
            val issue = try {
                podcasts.sAbonner(attendu, adresse)
                relireLaVue()
                DemandeDAbonnement.Reussie
            } catch (annule: CancellationException) {
                throw annule
            } catch (echec: Exception) {
                DemandeDAbonnement.Refusee(messageDAbonnement(echec))
            }
            when {
                !demandeLaissee -> direLaDemande(issue)
                // Le formulaire fermé, un refus se dit dans la vue ; une
                // réussite se voit dans la vue relue.
                issue is DemandeDAbonnement.Refusee -> _vue.update {
                    it.copy(demande = DemandeDAbonnement.Aucune, avis = issue.message)
                }
                else -> direLaDemande(DemandeDAbonnement.Aucune)
            }
        }
    }

    private fun direLaDemande(demande: DemandeDAbonnement) = _vue.update { it.copy(demande = demande) }

    /** Le formulaire s'ouvre : l'issue de la demande en cours s'y dira (P11). */
    fun ouvrirLeFormulaire() {
        demandeLaissee = false
    }

    /**
     * Le formulaire se ferme, son issue lue ou non. Fermé pendant la demande,
     * il ne la lira pas : son issue ne doit pas attendre la prochaine
     * ouverture, qu'une réussite refermerait aussitôt.
     */
    fun oublierLaDemande() {
        if (_vue.value.demande == DemandeDAbonnement.EnCours) {
            demandeLaissee = true
        } else {
            direLaDemande(DemandeDAbonnement.Aucune)
        }
    }

    /**
     * Demande au serveur de relire tous les flux (P11), puis relit la vue
     * tout de suite et au bout de [RELECTURE_APRES_ACTUALISATION_MS] : le
     * serveur les relit en arrière-plan.
     */
    fun actualiser() {
        gerer { attendu ->
            if (!aboutit(::direDansLaVue) { podcasts.actualiser(attendu) }) return@gerer
            relireLaVue()
            delay(RELECTURE_APRES_ACTUALISATION_MS)
            relireLaVue()
        }
    }

    /** Se désabonne de [channelId] pour toute l'instance (P11) : la page se ferme, la vue se relit. */
    fun seDesabonner(channelId: String) {
        gerer { attendu ->
            if (!aboutit({ direDansLaPage(channelId, it) }) { podcasts.seDesabonner(attendu, channelId) }) return@gerer
            _page.update { if (it.id == channelId) it.copy(desabonne = true) else it }
            relireLaVue()
        }
    }

    /**
     * Demande au serveur de télécharger [episode] (P11). Touché dans la page
     * ([depuisLaPage]), celle-ci se relit pour montrer son état, et un échec
     * s'y dit ; touché dans la vue, c'est la vue.
     */
    fun telecharger(episode: PodcastEpisode, depuisLaPage: Boolean = false) {
        gerer { attendu ->
            // L'échec se dit là où l'on a touché : la dernière page ouverte
            // reste en mémoire, mais n'est peut-être plus à l'écran.
            val dire: (
                String,
            ) -> Unit = if (depuisLaPage) {
                { direDansLaPage(episode.channelId, it) }
            } else {
                ::direDansLaVue
            }
            if (!aboutit(dire) { podcasts.telecharger(attendu, episode.id) }) return@gerer
            if (depuisLaPage && _page.value.id == episode.channelId) lireLaPage(episode.channelId)
            if (vueDemandee) relireLaVue()
        }
    }

    /**
     * Lance une action de gestion sous le compte ouvert ([gestionDuCompte]),
     * celui que l'écran présente : l'action le reçoit, et ne part que sous lui
     * (P12).
     */
    private fun gerer(action: suspend (attendu: String) -> Unit) {
        val attendu = compte?.cle ?: return
        viewModelScope.launch(gestionDuCompte) { action(attendu) }
    }

    /**
     * [action] de gestion ; son échec se [dire].
     *
     * @return vrai si elle a abouti.
     */
    private suspend fun aboutit(dire: (String) -> Unit, action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (annule: CancellationException) {
        throw annule
    } catch (echec: Exception) {
        dire(messageDeGestion(echec))
        false
    }

    private fun direDansLaVue(message: String) = _vue.update { it.copy(avis = message) }

    /** Dit [message] dans la page de [channelId], si c'est encore elle qui est ouverte. */
    private fun direDansLaPage(channelId: String, message: String) =
        _page.update { if (it.id == channelId) it.copy(avis = message) else it }

    /**
     * Relit la vue après une écriture, quand la lecture en cours est peut-être
     * déjà partie avant elle. Une relecture à la fois : deux écritures proches
     * ne lancent pas deux lectures dont la plus ancienne finirait la dernière.
     */
    private suspend fun relireLaVue() = relecture.withLock {
        if (compte == null) return@withLock
        vueJob?.join()
        // Le compte a pu changer pendant l'attente : fermé, rien à relire ;
        // rouvert, sa lecture est déjà partie, après l'écriture.
        if (compte == null) return@withLock
        if (vueJob?.isActive == true) {
            vueJob?.join()
            return@withLock
        }
        vueJob = viewModelScope.launch { lireLaVue() }
        vueJob?.join()
    }

    private fun changerDeCompte(suivant: Compte?) {
        val precedent = compte
        compte = suivant
        if (precedent == suivant) return
        vueJob?.cancel()
        pageJob?.cancel()
        gestionDuCompte.cancel()
        gestionDuCompte = SupervisorJob(viewModelScope.coroutineContext.job)
        demandeLaissee = false
        _vue.value = VueDesPodcasts()
        val id = _page.value.id
        when {
            id == null -> Unit
            suivant == null -> _page.value = PageDAbonnement(id = id, sansSession = true)
            serveurDeLaPage == null || serveurDeLaPage == suivant.serveur -> {
                _page.value = PageDAbonnement(id = id)
                lireLaPage(id)
            }
            else -> _page.value = PageDAbonnement(id = id, autreServeur = true)
        }
        if (suivant != null && vueDemandee) ouvrirLaVue()
    }

    private fun PodcastChannelDetail?.seTelecharge(): Boolean =
        this?.episodes?.any { it.etat == EtatDEpisode.EnTelechargement } == true

    private fun messageDe(echec: Exception): String = when (echec) {
        is ServerException.Unauthorized -> "Session expirée. Reconnectez-vous."
        is ServerException.Unreachable -> "Serveur injoignable."
        is ServerException -> "Le serveur n'a pas pu répondre."
        else -> {
            Log.w(TAG, "Échec inattendu des podcasts", echec)
            "Une erreur inattendue est survenue."
        }
    }

    private fun messageDeGestion(echec: Exception): String =
        if ((echec as? ServerException.Rejected)?.httpCode == HTTP_NOT_FOUND) {
            "Le serveur a refusé : ce compte ne peut pas gérer les podcasts, ou ce qu'il visait n'existe plus."
        } else {
            messageDe(echec)
        }

    private fun messageDAbonnement(echec: Exception): String = when ((echec as? ServerException.Rejected)?.httpCode) {
        HTTP_CONFLICT -> "Déjà abonné, ou le serveur tient déjà autant d'abonnements qu'il peut."
        HTTP_UNPROCESSABLE -> "Ce flux n'a pas pu être lu : vérifiez l'adresse."
        else -> messageDeGestion(echec)
    }

    /** Un compte : le serveur, son adresse normalisée, et l'utilisateur. Le jeton n'en est pas. */
    private data class Compte(val serveur: String, val utilisateur: String) {
        /** Sa clé, celle de la session ([cleDuCompte]). */
        val cle: String get() = cleDuCompte(serveur, utilisateur)
    }

    companion object {
        private const val TAG = "PodcastsViewModel"

        /** P13 : toutes les 5 s, dix minutes au plus. */
        const val SUIVI_MS = 5_000L
        const val SUIVI_TOURS = 120

        /** P11 : le serveur relit les flux en arrière-plan ; la vue se relit encore après ce délai. */
        const val RELECTURE_APRES_ACTUALISATION_MS = 10_000L

        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_UNPROCESSABLE = 422

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp
                PodcastsViewModel(
                    podcasts = app.container.podcastsRepository,
                    session = app.container.serverSessionRepository.session,
                )
            }
        }

        private fun compteDe(session: ServerSession): Compte? =
            (session as? ServerSession.Connected)?.let { Compte(adresseDuCompte(it.serverUrl), it.username) }
    }
}

/**
 * Les actions des podcasts, branchées sur [podcasts] ; [onJouer] lance un
 * épisode (P5), [onOuvrirAbonnement] mène à la page d'un abonnement.
 */
fun podcastActions(
    podcasts: PodcastsViewModel,
    onJouer: (PodcastEpisode) -> Unit,
    depuisLaPage: Boolean = false,
    onOuvrirAbonnement: (PodcastChannel) -> Unit,
) = PodcastActions(
    onOuvrirLaVue = podcasts::ouvrirLaVue,
    onOuvrirAbonnement = onOuvrirAbonnement,
    onJouer = onJouer,
    onTelecharger = { podcasts.telecharger(it, depuisLaPage) },
    onSAbonner = podcasts::sAbonner,
    onOuvrirLeFormulaire = podcasts::ouvrirLeFormulaire,
    onOublierLaDemande = podcasts::oublierLaDemande,
    onActualiser = podcasts::actualiser,
    onFermerLAvis = podcasts::fermerLAvis,
)
