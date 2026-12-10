package app.waveflow.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * L'envoi d'une écoute au serveur WaveFlow.
 *
 * Interface pour que les règles de la file (`docs/ecoutes-vers-le-serveur.md`)
 * s'éprouvent aussi bien face au vrai client HTTP qu'à un faux.
 */
interface EcoutesApi {

    /**
     * `POST /api/v2/scrobbles`, une écoute terminée (`submission: true`).
     *
     * @param operationId envoyé dans `X-WaveFlow-Operation-Id` : le serveur
     *   n'écrit pas deux fois une opération qu'il a déjà acceptée (N6).
     * @param playedAtMs en millisecondes depuis l'époque Unix, l'unité de
     *   `played_at` côté serveur.
     * @throws ServerException comme tout appel du serveur ; un `404` arrive en
     *   [ServerException.Rejected] avec son code, une redirection en
     *   [ServerException.Unexpected] avec le sien : elle n'est pas suivie.
     */
    suspend fun envoyer(
        serverUrl: String,
        accessToken: String,
        operationId: String,
        trackId: String,
        playedAtMs: Long,
    )

    /**
     * `POST /api/v2/scrobbles`, la piste en cours d'écoute
     * (`submission: false`, N14).
     *
     * Sans `played_at` : le serveur date lui-même le début de la piste. Sans
     * identifiant d'opération : le signal n'est jamais renvoyé (N16).
     *
     * @throws ServerException comme [envoyer].
     */
    suspend fun signalerEnCours(
        serverUrl: String,
        accessToken: String,
        trackId: String,
    )
}

/**
 * L'envoi des écoutes, et du signal « en cours d'écoute », par-dessus
 * [ServerHttp].
 *
 * Les redirections ne sont pas suivies : suivie, une redirection vers une page
 * qui répond `200` (celle de connexion d'un relais) ferait tenir pour reçue
 * une écoute que le serveur n'a pas vue (N8, N16).
 */
class HttpEcoutesApi(
    http: ServerHttp = ServerHttp(),
) : EcoutesApi {

    private val http = http.sansRedirection()

    override suspend fun envoyer(
        serverUrl: String,
        accessToken: String,
        operationId: String,
        trackId: String,
        playedAtMs: Long,
    ) {
        http.post(
            serverUrl = serverUrl,
            path = SCROBBLES,
            body = http.json.encodeToString(
                ScrobbleRequest(trackId = trackId, submission = true, playedAt = playedAtMs),
            ),
            accessToken = accessToken,
            headers = mapOf(OPERATION_ID to operationId),
        )
    }

    override suspend fun signalerEnCours(
        serverUrl: String,
        accessToken: String,
        trackId: String,
    ) {
        // Pas de second essai, pas même celui qu'OkHttp ferait de lui-même (N16).
        http.postUneFois(
            serverUrl = serverUrl,
            path = SCROBBLES,
            body = http.json.encodeToString(EnCoursRequest(trackId = trackId, submission = false)),
            accessToken = accessToken,
        )
    }

    private companion object {
        const val SCROBBLES = "api/v2/scrobbles"
        const val OPERATION_ID = "X-WaveFlow-Operation-Id"
    }
}

/**
 * Le corps de `POST /api/v2/scrobbles`. Sans valeur par défaut : le `Json` du
 * client n'écrit pas les valeurs par défaut, et `submission` omis vaudrait
 * `false` côté serveur, « en cours d'écoute ».
 */
@Serializable
internal data class ScrobbleRequest(
    @SerialName("track_id") val trackId: String,
    val submission: Boolean,
    @SerialName("played_at") val playedAt: Long,
)

/**
 * Le corps du signal « en cours d'écoute » (N14). `submission` sans valeur par
 * défaut, donc toujours écrit, comme dans [ScrobbleRequest].
 */
@Serializable
internal data class EnCoursRequest(
    @SerialName("track_id") val trackId: String,
    val submission: Boolean,
)
