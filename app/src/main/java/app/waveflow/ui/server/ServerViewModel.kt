package app.waveflow.ui.server

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.ConnexionParNavigateur
import app.waveflow.data.remote.EtatDuNavigateur
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Une déconnexion qui n'a pas pu s'enregistrer : la session reste ouverte, et
 * ce qui devait suivre (l'effacement des données du compte, D8 bis) n'a pas
 * eu lieu. [reessayer] refait les deux, pour la session de la demande
 * seulement : si elle a changé depuis, il ne fait rien.
 */
class DeconnexionRatee(val reessayer: () -> Unit) {
    val message = "La déconnexion n'a pas pu être enregistrée : la session reste ouverte."
}

/** Connexion au serveur WaveFlow : saisie, état, déconnexion. */
class ServerViewModel(
    private val sessionRepository: ServerSessionRepository,
    private val navigateur: ConnexionParNavigateur,
) : ViewModel() {

    /** Ce que l'écran ajoute à la session : progression et dernier échec. */
    private val local = MutableStateFlow(ServerUiState())

    private val _deconnexionsRatees = Channel<DeconnexionRatee>(Channel.BUFFERED)

    /**
     * Les déconnexions ratées, que l'écran racine dit : la page qui l'a
     * demandée s'est déjà fermée, et le formulaire qui montre [ServerUiState]
     * ne se compose pas tant que la session reste ouverte.
     */
    val deconnexionsRatees: Flow<DeconnexionRatee> = _deconnexionsRatees.receiveAsFlow()

    private val _pageAOuvrir = MutableStateFlow<String?>(null)

    /**
     * La page à ouvrir dans le navigateur, gardée jusqu'à ce que l'écran la
     * prenne par [ouvrirLaPage] : l'activité peut être recréée ou arrêtée
     * entre-temps (B6 de `docs/connexion-navigateur.md`). Elle porte le secret
     * de sa demande et ne se journalise pas (E2).
     */
    val pageAOuvrir: StateFlow<String?> = _pageAOuvrir.asStateFlow()

    private val _retours = Channel<Unit>(Channel.CONFLATED)

    /** Les retours du navigateur : chacun mène à la vue Serveur (D6). */
    val retours: Flow<Unit> = _retours.receiveAsFlow()

    /** La question en cours au serveur ; un changement d'adresse l'annule (A4). */
    private var recherche: Job? = null

    /**
     * L'écriture en cours d'une demande. Commencée, elle va au bout même
     * annulée : c'est [occupe] qui retient les autres gestes. Rouvrir deux fois de suite la
     * même demande peut empiler deux onglets : ils valent autant l'un que
     * l'autre, et le retour ferme les deux.
     */
    private var ouverture: Job? = null

    /**
     * Une connexion par mot de passe est partie, ou une demande s'écrit : un
     * autre geste laisserait finir la première, qui effacerait ce qu'il vient
     * de poser et ouvrirait la page de l'ancienne adresse (B5).
     */
    private val occupe get() = local.value.run { isConnecting || ouvertureEnCours }

    /**
     * Part de ce que le dépôt sait déjà : la première composition le voit, au
     * lieu d'attendre que [combine] le livre une image plus tard.
     *
     * Après la mort du processus, la session se relit en fond pendant que la
     * page restaurée se compose, et rien ne dit laquelle finit la première.
     * Né après la relecture, ce ViewModel voit la session tout de suite, et
     * la page demande son détail dès la première composition ; né avant, il
     * dit la relecture en cours ([SessionStatus.Restoring]), et la page attend.
     */
    private val _state = MutableStateFlow(withSession(local.value))
    val state: StateFlow<ServerUiState> = _state.asStateFlow()

    init {
        // Les valeurs livrées ne servent que de signal : chacune est relue par
        // [withSession], dans l'ordre qui ne ment pas.
        combine(
            sessionRepository.session,
            sessionRepository.restored,
            navigateur.etat,
            local,
        ) { _, _, _, local ->
            withSession(local)
        }.onEach { _state.value = it }.launchIn(viewModelScope)
    }

    /**
     * [local] et ce que sait le dépôt à l'instant.
     *
     * Le drapeau d'abord, la session ensuite : le dépôt pose la session avant
     * le drapeau, et lue après lui, elle est au moins aussi récente. Dans
     * l'autre ordre, ou par deux collectes qui arrivent chacune à son tour,
     * une session relue pouvait paraître fermée le temps d'une image, et la
     * page restaurée composer sa liste trop tôt. Course entre fils, garde non
     * éprouvée sous `runTest`.
     */
    private fun withSession(local: ServerUiState): ServerUiState {
        val restored = sessionRepository.restored.value
        return local.avecLeNavigateur(navigateur.etat.value)
            .copy(session = sessionRepository.session.value, sessionRestored = restored)
    }

    /**
     * L'étape que dicte le navigateur : une attente se retrouve après la mort
     * du processus, et un échec ramène aux choix du même serveur (C2, F2).
     */
    private fun ServerUiState.avecLeNavigateur(etat: EtatDuNavigateur): ServerUiState = when (etat) {
        EtatDuNavigateur.Aucun -> this
        is EtatDuNavigateur.EnAttente -> copy(
            etape = EtapeDeConnexion.Attente(etat.serverUrl),
            errorMessage = DISQUE_EN_PANNE.takeIf { etat.disqueEnPanne },
        )
        is EtatDuNavigateur.Echange -> copy(etape = EtapeDeConnexion.Echange, errorMessage = null)
        is EtatDuNavigateur.Terminee -> copy(
            etape = EtapeDeConnexion.Choix(etat.serverUrl, etat.choix),
            errorMessage = etat.echec?.message(),
        )
    }

    /** Demande au serveur par quoi entrer (A1). Rien ne part avant ce geste. */
    fun chercher(serverUrl: String) {
        if (occupe) return
        changerDAdresse()
        val url = serverUrl.trim()
        if (url.isEmpty()) {
            local.value = ServerUiState(errorMessage = "Saisissez l'adresse du serveur.")
            return
        }
        local.value = ServerUiState(rechercheEnCours = true)
        recherche = viewModelScope.launch {
            local.value = try {
                ServerUiState(etape = EtapeDeConnexion.Choix(url, navigateur.choixPour(url)))
            } catch (erreur: ServerException) {
                ServerUiState(errorMessage = erreur.messageCommun())
            }
        }
    }

    /** L'adresse change : ce que l'ancienne a répondu, ou répondra, ne vaut plus (A4). */
    fun changerDAdresse() {
        if (occupe) return
        recherche?.cancel()
        navigateur.oublierLaFin()
        local.value = ServerUiState()
    }

    /** Ouvre la page du serveur dans le navigateur (B4, B5). */
    fun ouvrirLeNavigateur() {
        if (occupe) return
        val etape = reprendreLaMain() ?: return
        ouvrir { navigateur.commencer(etape.serverUrl, etape.choix) }
    }

    /** Le navigateur vient de rendre la main à l'application. */
    fun revenuDuNavigateur() {
        val _ = _retours.trySend(Unit)
    }

    /** « Rouvrir la page » (C7). */
    fun rouvrir() = ouvrir { navigateur.rouvrir() }

    private fun ouvrir(page: suspend () -> String?) {
        if (occupe) return
        local.value = local.value.copy(ouvertureEnCours = true)
        ouverture = viewModelScope.launch {
            try {
                val prete = page()
                // Annulée pendant l'écriture, sa page ne s'ouvre pas.
                ensureActive()
                _pageAOuvrir.value = prete
            } finally {
                // Le navigateur dicte désormais l'étape, échec compris : gardés
                // ici, les choix reparaîtraient une fois la session refermée.
                local.value = ServerUiState()
            }
        }
    }

    /** « Annuler », pendant l'attente. */
    fun annuler() {
        ouverture?.cancel()
        _pageAOuvrir.value = null
        viewModelScope.launch { navigateur.annuler() }
    }

    /**
     * Prend la page de [pageAOuvrir] et la confie à [lancer], une seule
     * fois, si sa demande attend encore. À n'appeler qu'activité reprise :
     * depuis l'arrière-plan, Android peut refuser l'ouverture sans le dire (B6).
     *
     * @param lancer rend faux si aucun navigateur ne s'est ouvert.
     */
    fun ouvrirLaPage(lancer: (page: String) -> Boolean) {
        val page = _pageAOuvrir.value ?: return
        _pageAOuvrir.value = null
        if (!navigateur.attend(page)) {
            // Expirée sans que l'activité se soit arrêtée, sa demande n'a
            // encore été close par personne (C5).
            navigateur.auPremierPlan()
        } else if (!lancer(page)) {
            viewModelScope.launch { navigateur.navigateurIntrouvable() }
        }
    }

    /**
     * Les choix affichés, repris au navigateur si c'est lui qui les dicte :
     * un nouveau geste commence, et l'échec précédent n'est plus à dire.
     */
    private fun reprendreLaMain(): EtapeDeConnexion.Choix? {
        val etape = withSession(local.value).etape as? EtapeDeConnexion.Choix ?: return null
        local.value = local.value.copy(etape = etape, errorMessage = null)
        navigateur.oublierLaFin()
        return etape
    }

    fun connect(serverUrl: String, username: String, password: String) {
        if (occupe) return
        val choix = reprendreLaMain()?.choix

        val url = serverUrl.trim()
        val user = username.trim()
        if (url.isEmpty() || user.isEmpty() || password.isEmpty()) {
            local.value = local.value.copy(
                errorMessage = "Adresse, identifiant et mot de passe sont requis.",
            )
            return
        }

        local.value = local.value.copy(isConnecting = true, errorMessage = null)
        viewModelScope.launch {
            try {
                sessionRepository.connect(url, user, password)
                local.value = ServerUiState()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: ServerException) {
                local.value = local.value.copy(
                    isConnecting = false,
                    errorMessage = error.messageAuMotDePasse(choix),
                    // Le mode du serveur a changé depuis la réponse (A6).
                    etape = if (choix != null && error.refuseLesMotsDePasse()) {
                        EtapeDeConnexion.Choix(url, choix.sansMotDePasse())
                    } else {
                        local.value.etape
                    },
                )
            } catch (error: Exception) {
                // Le serveur a pu accepter la connexion et l'enregistrement
                // échouer ensuite. Sans ce filet, l'exception quitterait
                // `viewModelScope` et ferait tomber l'application.
                Log.w(TAG, "Session non enregistrée", error)
                local.value = local.value.copy(
                    isConnecting = false,
                    errorMessage = SESSION_NON_ENREGISTREE,
                )
            }
        }
    }

    /**
     * Ferme la session ouverte à l'appel, puis fait [ensuite] avec elle :
     * l'effacement des données de son compte, qui ne doit venir qu'une fois
     * la session fermée (`docs/donnees-personnelles.md`, D8 bis). Rien si la
     * fermeture échoue, sauf le dire ([deconnexionsRatees]).
     *
     * Avec [pourEffacer], la fermeture confirme sur le disque l'effacement
     * du compte, dans la même écriture : si le processus meurt avant
     * [ensuite], le démarrage suivant efface (D8 ter).
     */
    fun disconnect(pourEffacer: Boolean = false, ensuite: suspend (fermee: SessionDesignee) -> Unit = {}) =
        fermer(sessionRepository.designee(), pourEffacer, ensuite)

    /**
     * [demandee] est désignée à la demande et gardée pour le réessai : une
     * reconnexion entre les deux en fait une autre session, que le réessai ne
     * ferme pas, et dont [ensuite] n'efface rien.
     */
    private fun fermer(
        demandee: SessionDesignee?,
        pourEffacer: Boolean,
        ensuite: suspend (fermee: SessionDesignee) -> Unit,
    ) {
        viewModelScope.launch {
            // La session fermée d'abord : sans elle, rien ne s'efface.
            var fermee = false
            try {
                if (!sessionRepository.disconnect(demandee, pourEffacer)) {
                    Log.i(TAG, "Déconnexion abandonnée : la session a changé depuis la demande")
                    return@launch
                }
                fermee = true
                demandee?.let { ensuite(it) }
                local.value = ServerUiState()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                // Le dépôt tolère déjà un serveur injoignable, mais l'effacement
                // sur disque peut échouer. Sans ce filet, l'exception quitterait
                // `viewModelScope` et ferait tomber l'application.
                Log.w(TAG, "Déconnexion incomplète", error)
                if (!fermee) _deconnexionsRatees.trySend(DeconnexionRatee { fermer(demandee, pourEffacer, ensuite) })
                local.value = local.value.copy(
                    errorMessage = if (fermee) {
                        "Déconnecté, mais les données du compte n'ont pas pu être effacées."
                    } else {
                        "La déconnexion n'a pas pu être enregistrée."
                    },
                )
            }
        }
    }

    fun dismissError() {
        local.value = local.value.copy(errorMessage = null)
    }

    companion object {
        private const val TAG = "ServerViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as WaveFlowApp
                ServerViewModel(
                    sessionRepository = app.container.serverSessionRepository,
                    navigateur = app.container.connexionParNavigateur,
                )
            }
        }
    }
}
