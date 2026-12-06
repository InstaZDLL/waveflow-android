package app.waveflow.ui.server

import app.waveflow.model.ServerSession

/**
 * Ce que l'onglet Serveur affiche.
 *
 * [session] et [sessionRestored] viennent du dépôt, le reste appartient à
 * l'écran : une connexion en cours et le message du dernier échec n'ont pas à
 * survivre à la fermeture de l'app.
 *
 * @param sessionRestored si [session] dit ce que sait le disque. Faux au
 *   démarrage, le temps que la session persistée soit relue : [session] vaut
 *   alors [ServerSession.Disconnected] sans que la session soit fermée.
 */
data class ServerUiState(
    val session: ServerSession = ServerSession.Disconnected,
    val sessionRestored: Boolean = false,
    val isConnecting: Boolean = false,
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

/** Où en est la session serveur, vue d'un écran qui en dépend. */
enum class SessionStatus {
    /** La session persistée se relit encore : rien n'est encore sûr. */
    Restoring,

    Connected,

    /** Relue ou fermée depuis : il n'y a pas de session. */
    Closed,
}
