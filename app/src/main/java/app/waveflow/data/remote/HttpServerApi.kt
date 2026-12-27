package app.waveflow.data.remote

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

/**
 * Authentification du serveur WaveFlow, par-dessus [ServerHttp].
 *
 * Les redirections ne sont suivies pour aucun appel ; elles arrivent en
 * [ServerException.Redirected] avec leur code. Suivie, une redirection `301`,
 * `302` ou `303` change le `POST` en `GET` sans corps, et la page d'arrivée d'un
 * relais répond à la place du serveur : son `200` ferait tenir pour faite une
 * déconnexion que le serveur n'a pas reçue, son `401` ferait lire un refus
 * d'identifiants, ou fermer une session encore valide. Un `307` ou un `308`
 * garde le `POST` et son corps : suivi vers un autre hôte, il lui livrerait le
 * mot de passe ou le jeton de rafraîchissement, et sa réponse passerait pour
 * des jetons du serveur.
 */
class HttpServerApi(
    http: ServerHttp = ServerHttp(),
) : ServerApi {

    private val http = http.sansRedirection()

    override suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        deviceName: String,
    ): AuthTokens = http.post(
        serverUrl = serverUrl,
        path = AUTH_LOGIN,
        body = http.json.encodeToString(
            LoginRequest(username = username, password = password, deviceName = deviceName),
        ),
    ).toTokens()

    override suspend fun refresh(serverUrl: String, refreshToken: String): AuthTokens = http.post(
        serverUrl = serverUrl,
        path = AUTH_REFRESH,
        body = http.json.encodeToString(RefreshRequest(refreshToken = refreshToken)),
    ).toTokens()

    override suspend fun logout(serverUrl: String, accessToken: String) {
        http.post(serverUrl = serverUrl, path = AUTH_LOGOUT, body = "{}", accessToken = accessToken)
    }

    private fun String.toTokens(): AuthTokens = try {
        http.json.decodeFromString<AuthResponse>(this).let {
            AuthTokens(
                accessToken = it.accessToken,
                refreshToken = it.refreshToken,
                username = it.user.username,
                deviceId = it.deviceId,
                expiresInSeconds = it.expiresIn,
            )
        }
    } catch (_: SerializationException) {
        // Ni son message, ni elle en cause : l'analyseur cite le corps autour
        // de la faute, donc parfois un jeton, et l'échec se journalise
        // (`docs/connexion-navigateur.md`, E2).
        throw ServerException.Unexpected("Réponse illisible du serveur.")
    }

    private companion object {
        const val AUTH_LOGIN = "api/v2/auth/login"
        const val AUTH_REFRESH = "api/v2/auth/refresh"
        const val AUTH_LOGOUT = "api/v2/auth/logout"
    }
}
