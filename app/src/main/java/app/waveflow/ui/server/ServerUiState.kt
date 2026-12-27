package app.waveflow.ui.server

import app.waveflow.data.remote.ChoixDeConnexion
import app.waveflow.model.ServerSession

/**
 * Ce que l'onglet Serveur affiche.
 *
 * [session] et [sessionRestored] viennent du dépôt, le reste appartient à
 * l'écran : une connexion en cours et le message du dernier échec n'ont pas à
 * survivre à la fermeture de l'app.
 *
 * @param etape où l'on en est de la connexion, tant qu'il n'y a pas de session.
 * @param rechercheEnCours le serveur est interrogé sur ses connexions.
 * @param isConnecting une connexion par mot de passe est partie.
 * @param ouvertureEnCours une demande s'écrit, avant d'ouvrir le navigateur.
 * @param sessionRestored si [session] dit ce que sait le disque. Faux au
 *   démarrage, le temps que la session persistée soit relue : [session] vaut
 *   alors [ServerSession.Disconnected] sans que la session soit fermée.
 */
data class ServerUiState(
    val session: ServerSession = ServerSession.Disconnected,
    val sessionRestored: Boolean = false,
    val etape: EtapeDeConnexion = EtapeDeConnexion.Adresse,
    val rechercheEnCours: Boolean = false,
    val isConnecting: Boolean = false,
    val ouvertureEnCours: Boolean = false,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = session is ServerSession.Connected

    val connected: ServerSession.Connected? get() = session as? ServerSession.Connected

    /** Où en est la session, pour qui doit distinguer une relecture d'une fermeture. */
    val sessionStatus: SessionStatus
        get() = when {
            // Une session ouverte se croit, relue ou non : elle ne peut venir
            // que du disque ou d'une connexion.
            session is ServerSession.Connected -> SessionStatus.Connected
            !sessionRestored -> SessionStatus.Restoring
            else -> SessionStatus.Closed
        }
}

/** Les étapes de la connexion (`docs/connexion-navigateur.md`). */
sealed interface EtapeDeConnexion {

    /** L'adresse d'abord : elle seule dit par quoi entrer (A1). */
    data object Adresse : EtapeDeConnexion

    /** Ce que ce serveur permet (A2). */
    data class Choix(val serverUrl: String, val choix: ChoixDeConnexion) : EtapeDeConnexion

    /** La page est ouverte dans le navigateur, et son retour attendu (C7). */
    data class Attente(val serverUrl: String) : EtapeDeConnexion

    /** Le navigateur est revenu avec un accord : la session s'ouvre (E4). */
    data object Echange : EtapeDeConnexion
}

/** Où en est la session serveur, vue d'un écran qui en dépend. */
enum class SessionStatus {
    /** La session persistée se relit encore : rien n'est encore sûr. */
    Restoring,

    Connected,

    /** Relue ou fermée depuis : il n'y a pas de session. */
    Closed,
}
