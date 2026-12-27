package app.waveflow.ui.server

/** Ce que l'écran de connexion demande (`docs/connexion-navigateur.md`). */
data class ActionsDeConnexion(
    /** « Continuer » : demande au serveur par quoi entrer (A1). */
    val onChercher: (serverUrl: String) -> Unit,
    /** L'adresse change : la réponse de l'ancienne s'oublie (A4). */
    val onChangerDAdresse: () -> Unit,
    val onConnect: (serverUrl: String, username: String, password: String) -> Unit,
    val onNavigateur: () -> Unit,
    val onRouvrir: () -> Unit,
    val onAnnuler: () -> Unit,
)
