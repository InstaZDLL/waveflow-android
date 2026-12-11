package app.waveflow.data.remote

import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/**
 * Les podcasts du serveur, par-dessus [ServerHttp] (`docs/podcasts.md`).
 *
 * Les lectures passent par le même tuyau que le catalogue. Les écritures de
 * gestion partent une fois, sans suivre de redirection (P12) : suivie, une
 * redirection `301`, `302` ou `303` changerait un `POST` en `GET` sans corps,
 * que la page d'arrivée accepterait sans que le serveur ait rien reçu.
 */
class HttpPodcastsApi(
    private val http: ServerHttp = ServerHttp(),
) : PodcastsApi {

    private val ecritures = http.sansRedirection()

    override suspend fun apercu(serverUrl: String, accessToken: String): PodcastsDuServeur {
        val reponse = http.get(serverUrl = serverUrl, path = PODCASTS, accessToken = accessToken)
            .decode<PodcastOverviewResponse>()
        val pochettes = ArtworkUrls(serverUrl, http)
        return PodcastsDuServeur(
            active = reponse.enabled,
            gestion = reponse.canManage,
            abonnements = reponse.channels.map { it.toModel(pochettes) },
        )
    }

    override suspend fun abonnement(serverUrl: String, accessToken: String, channelId: String): PodcastChannelDetail {
        val reponse = http.get(
            serverUrl = serverUrl,
            path = PODCASTS,
            pathSegment = channelId,
            accessToken = accessToken,
        ).decode<PodcastChannelResponse>()
        val pochettes = ArtworkUrls(serverUrl, http)
        return PodcastChannelDetail(
            abonnement = reponse.toModel(pochettes),
            episodes = reponse.episodes.orEmpty().map { it.toModel(pochettes) },
        )
    }

    override suspend fun derniersParus(serverUrl: String, accessToken: String, nombre: Int): List<PodcastEpisode> {
        val pochettes = ArtworkUrls(serverUrl, http)
        return http.get(
            serverUrl = serverUrl,
            path = NEWEST,
            query = mapOf("count" to nombre.toString()),
            accessToken = accessToken,
        ).decode<List<PodcastEpisodeResponse>>().map { it.toModel(pochettes) }
    }

    override suspend fun sAbonner(serverUrl: String, accessToken: String, adresse: String): PodcastChannel =
        ecritures.postUneFois(
            serverUrl = serverUrl,
            path = PODCASTS,
            body = http.json.encodeToString(SAbonnerRequest.serializer(), SAbonnerRequest(adresse.trim())),
            accessToken = accessToken,
        ).decode<PodcastChannelResponse>().toModel(ArtworkUrls(serverUrl, http))

    override suspend fun seDesabonner(serverUrl: String, accessToken: String, channelId: String) {
        val _ = ecritures.ecrire(
            serverUrl = serverUrl,
            requete = RequeteDEcriture(MethodeDEcriture.DELETE, "$PODCASTS/${uuid(channelId)}"),
            accessToken = accessToken,
        )
    }

    override suspend fun actualiser(serverUrl: String, accessToken: String) {
        val _ = ecritures.postUneFois(serverUrl, "$PODCASTS/refresh", body = "{}", accessToken = accessToken)
    }

    override suspend fun telecharger(serverUrl: String, accessToken: String, episodeId: String) {
        val _ = ecritures.postUneFois(
            serverUrl = serverUrl,
            path = "$EPISODES/${uuid(episodeId)}/download",
            body = "{}",
            accessToken = accessToken,
        )
    }

    /**
     * [id] tel quel s'il est un UUID. Il entre dans le chemin d'une écriture :
     * un `/` qui s'y glisserait désignerait un autre point d'API.
     */
    private fun uuid(id: String): String =
        id.takeIf(Ecriture::estUnUuid) ?: throw ServerException.Rejected("Identifiant de podcast inattendu : $id")

    private inline fun <reified T> String.decode(): T = try {
        http.json.decodeFromString<T>(this)
    } catch (error: SerializationException) {
        throw ServerException.Unexpected("Podcasts illisibles : ${error.message}", error)
    }

    private companion object {
        const val PODCASTS = "api/v2/podcasts"
        const val EPISODES = "api/v2/podcast-episodes"
        const val NEWEST = "$EPISODES/newest"
    }
}

/** `GET /api/v2/podcasts`. */
@Serializable
internal data class PodcastOverviewResponse(
    val enabled: Boolean = false,
    @SerialName("can_manage") val canManage: Boolean = false,
    val channels: List<PodcastChannelResponse> = emptyList(),
)

/**
 * Un abonnement, et ses épisodes quand la réponse les porte. Seuls les champs
 * que l'application lit : l'adresse du flux n'est jamais montrée.
 */
@Serializable
internal data class PodcastChannelResponse(
    val id: String,
    val title: String,
    val description: String? = null,
    @SerialName("artwork_hash") val artworkHash: String? = null,
    val status: String = "completed",
    @SerialName("episode_count") val episodeCount: Int = 0,
    val episodes: List<PodcastEpisodeResponse>? = null,
) {
    fun toModel(pochettes: ArtworkUrls) = PodcastChannel(
        id = id,
        title = title,
        description = description?.takeIf { it.isNotBlank() },
        artworkUri = pochettes.forHash(artworkHash),
        enErreur = status == "error",
        episodeCount = episodeCount,
    )
}

/** Un épisode, avec la position de ce compte (`position_ms`, P10). */
@Serializable
internal data class PodcastEpisodeResponse(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("channel_title") val channelTitle: String = "",
    @SerialName("artwork_hash") val artworkHash: String? = null,
    val title: String,
    @SerialName("published_at") val publishedAt: Long? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val status: String = "new",
    @SerialName("position_ms") val positionMs: Long? = null,
) {
    fun toModel(pochettes: ArtworkUrls) = PodcastEpisode(
        id = id,
        channelId = channelId,
        channelTitle = channelTitle,
        title = title,
        publishedAtMs = publishedAt,
        // Une durée nulle ne dit rien : elle ne doit pas passer pour un
        // épisode court, qui n'aurait jamais de position (P8).
        durationMs = durationMs?.takeIf { it > 0L },
        etat = EtatDEpisode.de(status),
        positionMs = positionMs?.takeIf { it >= 0L },
        artworkUri = pochettes.forHash(artworkHash),
    )
}

@Serializable
internal data class SAbonnerRequest(val url: String)
