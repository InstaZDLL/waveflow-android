package app.waveflow.data.remote

import app.waveflow.model.RemoteSong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Ce que les playlists du serveur lisent en direct, sans passer par la
 * synchronisation : les playlists intelligentes, la file laissée ailleurs et
 * les partages (`docs/playlists-du-serveur.md`, PL17 à PL23).
 */
interface PlaylistsApi {

    /** Les playlists intelligentes du compte, sans leurs titres (PL17). */
    suspend fun intelligentes(serverUrl: String, accessToken: String): List<PlaylistIntelligente>

    /** Une playlist intelligente évaluée à l'instant ; `null` si elle n'existe plus (`404`). */
    suspend fun intelligente(serverUrl: String, accessToken: String, id: String): PlaylistEvaluee?

    /** La file que le serveur garde pour le compte ; `null` s'il n'en garde pas, ou une file vide (PL22). */
    suspend fun file(serverUrl: String, accessToken: String): FileDuServeur?

    /**
     * Crée un lien de partage de [trackIds] (PL20) et rend son adresse,
     * absolue.
     *
     * @throws PartageSansAdresse si le serveur n'a pas d'adresse publique.
     */
    suspend fun partager(
        serverUrl: String,
        accessToken: String,
        operationId: String,
        trackIds: List<String>,
        description: String?,
    ): String
}

/** Une playlist intelligente dans la liste ; ses titres ne viennent qu'à son ouverture. */
data class PlaylistIntelligente(val id: String, val nom: String, val nombreDeTitres: Int?)

/** Une playlist intelligente évaluée : ses titres, 1 000 au plus. */
data class PlaylistEvaluee(val id: String, val nom: String, val pistes: List<RemoteSong>)

/**
 * La file laissée sur un autre appareil (PL22).
 *
 * @property courante le titre en cours, `null` si le serveur n'en garde pas.
 * @property client l'appareil qui l'a laissée, `null` s'il ne s'est pas nommé.
 */
data class FileDuServeur(
    val pistes: List<RemoteSong>,
    val courante: String?,
    val positionMs: Long,
    val client: String?,
) {
    /** Où la reprise commence : le titre en cours, à sa première place, sinon le premier (PL23). */
    val depart: Int get() = pistes.indexOfFirst { it.id == courante }.coerceAtLeast(0)

    /** La position de la reprise : celle du titre en cours, le début s'il n'est plus dans la file. */
    val positionDeDepart: Long get() = if (pistes.getOrNull(depart)?.id == courante) positionMs else 0L
}

/** Le serveur n'a pas d'adresse publique : il ne sait pas faire de lien (PL21). */
class PartageSansAdresse : Exception("Le serveur n'a pas d'adresse publique")

/** Les lectures directes des playlists par-dessus [ServerHttp]. */
class HttpPlaylistsApi(
    http: ServerHttp = ServerHttp(),
) : PlaylistsApi {

    private val http = http.sansRedirection()

    override suspend fun intelligentes(serverUrl: String, accessToken: String): List<PlaylistIntelligente> {
        val reponse = http.get(serverUrl = serverUrl, path = SMART, accessToken = accessToken)
        return reponse.decode<List<SmartPlaylistDto>>().map {
            PlaylistIntelligente(it.id, it.name, it.songCount?.toInt())
        }
    }

    override suspend fun intelligente(serverUrl: String, accessToken: String, id: String): PlaylistEvaluee? {
        val reponse = try {
            http.get(serverUrl = serverUrl, path = SMART, pathSegment = id, accessToken = accessToken)
        } catch (rejet: ServerException.Rejected) {
            if (rejet.httpCode == HTTP_NOT_FOUND) return null
            throw rejet
        }
        val dto = reponse.decode<SmartPlaylistDto>()
        val pochettes = ArtworkUrls(serverUrl, http)
        return PlaylistEvaluee(dto.id, dto.name, dto.songs.orEmpty().map { it.toModel(pochettes) })
    }

    override suspend fun file(serverUrl: String, accessToken: String): FileDuServeur? {
        val reponse = http.get(serverUrl = serverUrl, path = QUEUE, accessToken = accessToken)
        val dto = reponse.decode<QueueDto?>() ?: return null
        if (dto.songs.isEmpty()) return null
        val pochettes = ArtworkUrls(serverUrl, http)
        return FileDuServeur(
            pistes = dto.songs.map { it.toModel(pochettes) },
            courante = dto.current,
            positionMs = dto.positionMs.coerceAtLeast(0),
            client = dto.changedBy?.takeIf { it.isNotBlank() },
        )
    }

    override suspend fun partager(
        serverUrl: String,
        accessToken: String,
        operationId: String,
        trackIds: List<String>,
        description: String?,
    ): String {
        val corps = buildJsonObject {
            putJsonArray("track_ids") { trackIds.forEach { add(JsonPrimitive(it)) } }
            if (!description.isNullOrBlank()) put("description", description)
        }
        val reponse = try {
            http.post(
                serverUrl = serverUrl,
                path = SHARES,
                body = corps.toString(),
                accessToken = accessToken,
                headers = mapOf(OPERATION_ID_HEADER to operationId),
            )
        } catch (rejet: ServerException.Rejected) {
            if (rejet.httpCode == HTTP_CONFLICT && rejet.code == SHARE_ADDRESS_MISSING) throw PartageSansAdresse()
            throw rejet
        }
        val url = reponse.decode<ShareDto>().url ?: throw PartageSansAdresse()
        return adresseDuPartage(serverUrl, url)
    }

    /**
     * Une réponse `200` illisible (une page de connexion d'un mandataire)
     * devient une panne du serveur, que les écrans savent dire, comme dans
     * [HttpCatalogApi].
     */
    private inline fun <reified T> String.decode(): T = try {
        http.json.decodeFromString<T>(this)
    } catch (illisible: SerializationException) {
        throw ServerException.Unexpected("Réponse illisible : ${illisible.message}", illisible)
    }

    /**
     * L'adresse absolue d'un partage : telle quelle si le serveur la donne
     * absolue, rapportée à son adresse si elle est relative (PL21).
     */
    private fun adresseDuPartage(serverUrl: String, url: String): String = when {
        url.startsWith("https://") || url.startsWith("http://") -> url
        url.startsWith("/") && !url.startsWith("//") -> http.absoluteUrl(serverUrl, url)
        else -> throw PartageSansAdresse()
    }

    private companion object {
        const val SMART = "api/v2/smart-playlists"
        const val QUEUE = "api/v2/queue"
        const val SHARES = "api/v2/shares"
        const val OPERATION_ID_HEADER = "X-WaveFlow-Operation-Id"
        const val SHARE_ADDRESS_MISSING = "share_address_missing"
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409
    }
}

@Serializable
internal data class SmartPlaylistDto(
    val id: String,
    val name: String,
    @SerialName("song_count") val songCount: Long? = null,
    val songs: List<SongResponse>? = null,
)

@Serializable
internal data class QueueDto(
    val current: String? = null,
    @SerialName("position_ms") val positionMs: Long = 0L,
    @SerialName("changed_by") val changedBy: String? = null,
    val songs: List<SongResponse> = emptyList(),
)

@Serializable
internal data class ShareDto(val url: String? = null)
