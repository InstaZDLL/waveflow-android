package app.waveflow.data.remote

import app.waveflow.model.RemoteSong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.minutes

/**
 * La synchronisation des données personnelles avec le serveur WaveFlow
 * (`docs/donnees-personnelles.md`) : la lecture du journal, et les écritures.
 *
 * Interface pour que la relève et la file d'écritures s'éprouvent face au vrai
 * client HTTP comme face à un faux.
 */
interface SynchroApi {

    /** `GET /api/v2/sync/snapshot` : tout l'état du compte, et son curseur (D2). */
    suspend fun instantane(serverUrl: String, accessToken: String): InstantaneDuServeur

    /**
     * `GET /api/v2/sync/changes` : une page de changements après [apres] (D3).
     *
     * @throws ServerException.Rejected un `409` dont le [ServerException.Rejected.code]
     *   est `cursor_expired` quand le curseur précède le journal gardé (D5).
     */
    suspend fun changements(serverUrl: String, accessToken: String, apres: Long, limite: Int): PageDeChangements

    /** `PUT /api/v2/sync/ack` (D13). */
    suspend fun accuser(serverUrl: String, accessToken: String, appareil: String, curseur: Long)

    /**
     * Une écriture, avec son identifiant d'opération dans
     * `X-WaveFlow-Operation-Id` (D15). Sans `X-WaveFlow-Device-Id` (D22).
     *
     * @throws ServerException comme tout appel du serveur ; une redirection
     *   arrive en [ServerException.Redirected] : elle n'est pas suivie.
     */
    suspend fun ecrire(serverUrl: String, accessToken: String, operationId: String, requete: RequeteDEcriture)

    /**
     * `GET /api/v2/playlists/{id}` : une playlist du compte, relue après son
     * changement dans le journal (`docs/playlists-du-serveur.md`, PL5).
     *
     * @return `null` sur un `404` : elle n'est plus au compte.
     */
    suspend fun playlist(serverUrl: String, accessToken: String, id: String): PlaylistDuServeur?

    /**
     * `GET /api/v2/queue`, pour la seule révision de la file de lecture
     * (`docs/playlists-du-serveur.md`, PL29 et PL34).
     *
     * @return `0` si le serveur ne garde pas de file pour le compte, `null`
     *   s'il en garde une sans révision : un serveur d'avant la révision.
     */
    suspend fun revisionDeLaFile(serverUrl: String, accessToken: String): Long?
}

/**
 * L'instantané, tel que le serveur le rend ; les partages et la file sont
 * ignorés (`docs/playlists-du-serveur.md`, PL7).
 */
data class InstantaneDuServeur(
    val curseur: Long,
    val favoris: List<FavoriDuServeur>,
    val notes: List<NoteDuServeur>,
    val historique: List<EcouteDuServeur>,
    val signets: List<SignetDuServeur>,
    val playlists: List<PlaylistDuServeur> = emptyList(),
)

/**
 * Une playlist du serveur, avec ses pistes visibles dans l'ordre que le
 * serveur affiche : ce sont leurs positions que comprennent ses déplacements
 * et ses retraits (PL5).
 */
data class PlaylistDuServeur(
    val id: String,
    val nom: String,
    val commentaire: String?,
    val publique: Boolean,
    val majLeMs: Long,
    val pistes: List<RemoteSong>,
)

data class FavoriDuServeur(val sorte: String, val entiteId: String, val poseLeMs: Long)

data class NoteDuServeur(val sorte: String, val entiteId: String, val note: Int)

/** Une ligne de l'historique : une écoute terminée, ou un signal « en cours » (D7). */
data class EcouteDuServeur(val trackId: String, val terminee: Boolean, val joueLeMs: Long)

/** Un signet, et sa piste entière : sa fiche vient avec lui (D27). */
data class SignetDuServeur(
    val positionMs: Long,
    val commentaire: String?,
    val majLeMs: Long,
    val piste: RemoteSong,
)

/** Une page du journal (D3). */
data class PageDeChangements(
    val changements: List<ChangementBrut>,
    val curseurSuivant: Long,
    val encore: Boolean,
)

/**
 * Un changement tel que le journal le rend, avant d'être lu : son corps reste
 * brut, et c'est la relève qui décide s'il se comprend (D4).
 */
data class ChangementBrut(
    val sorte: String,
    val entiteId: String,
    val action: String,
    val corps: JsonObject,
    val changeLeMs: Long,
)

/**
 * La synchronisation par-dessus [ServerHttp], sans suivre les redirections :
 * une écriture redirigée par un relais vers sa page de connexion passerait
 * sinon pour remise, comme une écoute (N8).
 *
 * L'instantané a son propre plafond d'appel : il arrive en une seule réponse,
 * playlists comprises.
 */
class HttpSynchroApi(
    http: ServerHttp = ServerHttp(),
) : SynchroApi {

    private val http = http.sansRedirection()
    private val httpDeLInstantane = this.http.avecUnPlafondDe(PLAFOND_INSTANTANE)

    override suspend fun instantane(serverUrl: String, accessToken: String): InstantaneDuServeur {
        val reponse = httpDeLInstantane.get(serverUrl = serverUrl, path = SNAPSHOT, accessToken = accessToken)
        val instantane = http.json.decodeFromString<SnapshotResponse>(reponse)
        val pochettes = ArtworkUrls(serverUrl, http)
        return InstantaneDuServeur(
            curseur = instantane.cursor,
            favoris = instantane.favorites.map { FavoriDuServeur(it.entityType, it.entityId, it.starredAt) },
            notes = instantane.ratings.map { NoteDuServeur(it.entityType, it.entityId, it.rating) },
            historique = instantane.history.map { EcouteDuServeur(it.trackId, it.submission, it.playedAt) },
            signets = instantane.bookmarks.map {
                SignetDuServeur(it.positionMs, it.comment, it.updatedAt, it.song.toModel(pochettes))
            },
            playlists = instantane.playlists.map { it.toModel(pochettes) },
        )
    }

    override suspend fun playlist(serverUrl: String, accessToken: String, id: String): PlaylistDuServeur? {
        val reponse = try {
            http.get(serverUrl = serverUrl, path = PLAYLISTS, pathSegment = id, accessToken = accessToken)
        } catch (rejet: ServerException.Rejected) {
            if (rejet.httpCode == HTTP_NOT_FOUND) return null
            throw rejet
        }
        return http.json.decodeFromString<PlaylistDto>(reponse).toModel(ArtworkUrls(serverUrl, http))
    }

    override suspend fun changements(
        serverUrl: String,
        accessToken: String,
        apres: Long,
        limite: Int,
    ): PageDeChangements {
        val reponse = http.get(
            serverUrl = serverUrl,
            path = CHANGES,
            query = mapOf("after" to apres.toString(), "limit" to limite.toString()),
            accessToken = accessToken,
        )
        val page = http.json.decodeFromString<ChangesResponse>(reponse)
        return PageDeChangements(
            changements = page.changes.map {
                ChangementBrut(
                    it.entityType,
                    it.entityId,
                    it.action,
                    it.payload as? JsonObject ?: JsonObject(emptyMap()),
                    it.changedAt,
                )
            },
            curseurSuivant = page.nextCursor,
            encore = page.hasMore,
        )
    }

    override suspend fun accuser(serverUrl: String, accessToken: String, appareil: String, curseur: Long) {
        http.ecrire(
            serverUrl = serverUrl,
            requete = RequeteDEcriture(
                methode = MethodeDEcriture.PUT,
                chemin = ACK,
                corps = http.json.encodeToString(AckRequest(deviceId = appareil, cursor = curseur)),
            ),
            accessToken = accessToken,
        )
    }

    override suspend fun ecrire(
        serverUrl: String,
        accessToken: String,
        operationId: String,
        requete: RequeteDEcriture,
    ) {
        http.ecrire(
            serverUrl = serverUrl,
            requete = requete,
            accessToken = accessToken,
            headers = mapOf(OPERATION_ID to operationId),
        )
    }

    override suspend fun revisionDeLaFile(serverUrl: String, accessToken: String): Long? {
        val reponse = http.get(serverUrl = serverUrl, path = QUEUE, accessToken = accessToken)
        val file = try {
            http.json.decodeFromString<RevisionDeLaFileDto?>(reponse)
        } catch (illisible: SerializationException) {
            // Une page de connexion d'un mandataire, par exemple : une panne, pas un ancien serveur.
            throw ServerException.Unexpected("Réponse illisible : ${illisible.message}", illisible)
        }
        // `null` : le compte n'a pas de file, la révision 0.
        return if (file == null) 0L else file.revision
    }

    private companion object {
        const val SNAPSHOT = "api/v2/sync/snapshot"
        const val QUEUE = "api/v2/queue"
        const val CHANGES = "api/v2/sync/changes"
        const val ACK = "api/v2/sync/ack"
        const val PLAYLISTS = "api/v2/playlists"
        const val OPERATION_ID = "X-WaveFlow-Operation-Id"
        const val HTTP_NOT_FOUND = 404

        /** Le plafond de l'instantané seul, plus large que celui des autres appels. */
        val PLAFOND_INSTANTANE = 2.minutes
    }
}

/** La file de `GET /api/v2/queue`, réduite à sa révision : absente d'un serveur d'avant elle. */
@Serializable
internal data class RevisionDeLaFileDto(val revision: Long? = null)

@Serializable
internal data class SnapshotResponse(
    val cursor: Long,
    val favorites: List<StarredDto> = emptyList(),
    val ratings: List<RatingDto> = emptyList(),
    val history: List<HistoryDto> = emptyList(),
    val bookmarks: List<BookmarkDto> = emptyList(),
    val playlists: List<PlaylistDto> = emptyList(),
)

/** Une playlist de l'instantané ou de `GET /playlists/{id}` : `PlaylistItem` côté serveur. */
@Serializable
internal data class PlaylistDto(
    val id: String,
    val name: String,
    val comment: String? = null,
    val public: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val songs: List<SongResponse> = emptyList(),
) {
    fun toModel(pochettes: ArtworkUrls) = PlaylistDuServeur(
        id = id,
        nom = name,
        commentaire = comment,
        publique = public,
        majLeMs = updatedAt,
        pistes = songs.map { it.toModel(pochettes) },
    )
}

@Serializable
internal data class StarredDto(
    @SerialName("entity_type") val entityType: String,
    @SerialName("entity_id") val entityId: String,
    @SerialName("starred_at") val starredAt: Long,
)

@Serializable
internal data class RatingDto(
    @SerialName("entity_type") val entityType: String,
    @SerialName("entity_id") val entityId: String,
    val rating: Int,
)

@Serializable
internal data class HistoryDto(
    @SerialName("track_id") val trackId: String,
    val submission: Boolean,
    @SerialName("played_at") val playedAt: Long,
)

@Serializable
internal data class BookmarkDto(
    @SerialName("position_ms") val positionMs: Long,
    val comment: String? = null,
    @SerialName("updated_at") val updatedAt: Long,
    val song: SongResponse,
)

@Serializable
internal data class ChangesResponse(
    val changes: List<ChangeDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: Long,
    @SerialName("has_more") val hasMore: Boolean,
)

@Serializable
internal data class ChangeDto(
    @SerialName("entity_type") val entityType: String,
    @SerialName("entity_id") val entityId: String,
    val action: String,
    /**
     * Un objet d'ordinaire ; tout autre chose (`null`, un tableau) se lit
     * comme un corps vide, et c'est la relève qui juge le changement (D4) :
     * un seul corps inattendu ne fait pas rejeter toute la page.
     */
    val payload: JsonElement? = null,
    @SerialName("changed_at") val changedAt: Long,
)

@Serializable
internal data class AckRequest(
    @SerialName("device_id") val deviceId: String,
    val cursor: Long,
)
