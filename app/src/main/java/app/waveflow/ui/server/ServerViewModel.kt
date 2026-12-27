package app.waveflow.ui.server

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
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

    private val _retours = Channel<Unit>(Channel.CONFLATED)

    /** Les retours du navigateur : chacun mène à la vue Serveur (D6). */
    val retours: Flow<Unit> = _retours.receiveAsFlow()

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
        combine(sessionRepository.session, sessionRepository.restored, local) { _, _, local ->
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
        return local.copy(session = sessionRepository.session.value, sessionRestored = restored)
    }

    /** Le navigateur vient de rendre la main à l'application. */
    fun revenuDuNavigateur() {
        val _ = _retours.trySend(Unit)
    }

    fun connect(serverUrl: String, username: String, password: String) {
        if (local.value.isConnecting) return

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
                // Le message du serveur est repris tel quel pour les refus
                // d'identifiants ; le reste est reformulé, « connection reset »
                // ne disant rien à personne.
                local.value = local.value.copy(
                    isConnecting = false,
                    errorMessage = error.toMessage(),
                )
            } catch (error: Exception) {
                // Le serveur a pu accepter la connexion et l'enregistrement
                // échouer ensuite. Sans ce filet, l'exception quitterait
                // `viewModelScope` et ferait tomber l'application.
                Log.w(TAG, "Session non enregistrée", error)
                local.value = local.value.copy(
                    isConnecting = false,
                    errorMessage = "La session n'a pas pu être enregistrée sur l'appareil.",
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

    private fun ServerException.toMessage(): String = when (this) {
        is ServerException.Unauthorized -> refus()
        is ServerException.Rejected -> message ?: "Requête refusée par le serveur."
        is ServerException.Unreachable -> "Serveur injoignable. Vérifiez l'adresse et le réseau."
        is ServerException.Redirected -> conseilDAdresse()
        is ServerException.Unexpected -> "Le serveur a répondu de façon inattendue."
    }

    /**
     * Un `403` ne juge pas les identifiants : le serveur n'en rend qu'un à cet
     * appel, quand il n'accepte que son fournisseur d'identité ; tout autre
     * vient d'un relais (`docs/connexion-navigateur.md`, F1).
     */
    private fun ServerException.Unauthorized.refus(): String = when {
        httpCode != HTTP_INTERDIT -> "Identifiant ou mot de passe refusé."
        code == MOT_DE_PASSE_DESACTIVE ->
            "Ce serveur n'accepte pas de mot de passe. Connectez-vous avec votre fournisseur d'identité."
        else -> "L'accès au serveur est refusé, peut-être par un relais placé devant lui."
    }

    /**
     * Une redirection n'est pas suivie : c'est à l'utilisateur de corriger
     * l'adresse. Seule l'adresse saisie passée en HTTPS se propose ; celle d'un
     * autre hôte viendrait du relais.
     */
    private fun ServerException.Redirected.conseilDAdresse(): String =
        adresseHttps?.let { "Le serveur renvoie vers $it : saisissez cette adresse." }
            ?: "Le serveur renvoie vers une autre adresse. Vérifiez l'adresse saisie (https ?)."

    companion object {
        private const val TAG = "ServerViewModel"
        private const val HTTP_INTERDIT = 403

        /** Le `code` du serveur quand il n'accepte que son fournisseur d'identité. */
        private const val MOT_DE_PASSE_DESACTIVE = "password_sign_in_disabled"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as WaveFlowApp
                ServerViewModel(sessionRepository = app.container.serverSessionRepository)
            }
        }
    }
}
