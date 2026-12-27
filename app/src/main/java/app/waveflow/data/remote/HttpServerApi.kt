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

    override suspend fun methodes(serverUrl: String): MethodesDuServeur {
        val corps = http.get(serverUrl = serverUrl, path = METHODES)
        return try {
            http.json.decodeFromString<MethodesResponse>(corps).let {
                MethodesDuServeur(
                    motDePasse = it.password,
                    fournisseur = it.oidc?.takeIf(OidcResponse::availableHere)?.name,
                    emetteurAnnonce = it.emetteurAnnonce,
                )
            }
        } catch (error: SerializationException) {
            throw ServerException.Unexpected("Réponse illisible du serveur.", error)
        }
    }

    override suspend fun echanger(serverUrl: String, code: String, verificateur: String): AuthTokens = try {
        http.postUneFois(
            serverUrl = serverUrl,
            path = OAUTH_TOKEN,
            body = http.json.encodeToString(
                EchangeRequest(
                    code = code,
                    codeVerifier = verificateur,
                    clientId = CLIENT_ID,
                    redirectUri = REDIRECTION,
                ),
            ),
        ).toTokens()
    } catch (refus: ServerException) {
        throw refus.sansLeCorps("Échange")
    }

    /**
     * Le même refus de [quoi], sans ce que la réponse disait : un relais peut
     * y répéter la requête, donc le code et le vérificateur, ou le jeton de
     * rafraîchissement (E2). La cause ne reste que par son nom : OkHttp cite
     * le corps mal découpé, en clair ou en hexadécimal, dans ses exceptions.
     */
    private fun ServerException.sansLeCorps(quoi: String): ServerException = when (this) {
        is ServerException.Unauthorized ->
            ServerException.Unauthorized("$quoi refusé${nomDeLaCause()}.", httpCode = httpCode, code = code)
        is ServerException.Rejected ->
            ServerException.Rejected("$quoi refusé${nomDeLaCause()}.", httpCode = httpCode, code = code)
        is ServerException.Redirected -> ServerException.Redirected(
            message = "$quoi redirigé${nomDeLaCause()}.",
            httpCode = httpCode ?: 0,
            adresseHttps = adresseHttps,
        )
        is ServerException.Unexpected ->
            ServerException.Unexpected("$quoi impossible${nomDeLaCause()}.", httpCode = httpCode)
        is ServerException.Unreachable -> ServerException.Unreachable("$quoi interrompu${nomDeLaCause()}.")
    }

    /** De quoi distinguer au journal une coupure d'un certificat refusé, sans son message. */
    private fun Throwable.nomDeLaCause(): String = cause?.let { " (${it.javaClass.simpleName})" }.orEmpty()

    override suspend fun refresh(serverUrl: String, refreshToken: String): AuthTokens = try {
        http.post(
            serverUrl = serverUrl,
            path = AUTH_REFRESH,
            body = http.json.encodeToString(RefreshRequest(refreshToken = refreshToken)),
        ).toTokens()
    } catch (refus: ServerException) {
        throw refus.sansLeCorps("Rafraîchissement")
    }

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
        const val METHODES = "api/v2/web/auth/methods"
        const val OAUTH_TOKEN = "api/v2/oauth/token"
        const val AUTH_LOGIN = "api/v2/auth/login"
        const val AUTH_REFRESH = "api/v2/auth/refresh"
        const val AUTH_LOGOUT = "api/v2/auth/logout"
    }
}
