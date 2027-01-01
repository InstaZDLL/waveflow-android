package app.waveflow.data.remote

import app.waveflow.model.Lyrics
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteArtistDetail
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.model.StreamRendering
import kotlinx.serialization.SerializationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Catalogue distant, par-dessus [ServerHttp].
 *
 * Une fonction par point d'API, comme [CatalogApi].
 *
 * @param tickets le tuyau des seuls tickets de diffusion, voir [pourLaLecture].
 */
class HttpCatalogApi private constructor(
    private val http: ServerHttp,
    private val tickets: ServerHttp,
) : CatalogApi {

    constructor(http: ServerHttp = ServerHttp()) : this(http, tickets = http)

    override suspend fun album(
        serverUrl: String,
        accessToken: String,
        albumId: String,
    ): RemoteAlbumDetail = http.get(
        serverUrl = serverUrl,
        path = ALBUMS,
        pathSegment = albumId,
        accessToken = accessToken,
    ).decode<AlbumDetailResponse>().let { response ->
        val artwork = artwork(serverUrl)
        RemoteAlbumDetail(
            album = response.album.toModel(artwork),
            // Le serveur ne garantit pas l'ordre des morceaux d'un album ;
            // le numéro de piste, lui, est ce que l'utilisateur attend.
            songs = response.songs.map { it.toModel(artwork) }.sortedWith(BY_TRACK_THEN_TITLE),
        )
    }

    override suspend fun artist(
        serverUrl: String,
        accessToken: String,
        artistId: String,
    ): RemoteArtistDetail = http.get(
        serverUrl = serverUrl,
        path = ARTISTS,
        pathSegment = artistId,
        accessToken = accessToken,
    ).decode<ArtistDetailResponse>().let { response ->
        val artwork = artwork(serverUrl)
        RemoteArtistDetail(
            artist = response.artist.toModel(artwork),
            albums = response.albums.map { it.toModel(artwork) },
        )
    }

    override suspend fun search(
        serverUrl: String,
        accessToken: String,
        page: PageDeRecherche,
    ): RemoteSearchResults = http.get(
        serverUrl = serverUrl,
        path = SEARCH,
        query = buildMap {
            put("q", page.requete)
            put("limit", "${page.limite}")
            put("song_offset", "${page.titres}")
            put("album_offset", "${page.albums}")
            put("artist_offset", "${page.artistes}")
            page.bibliotheque?.let { put("library_id", it) }
        },
        accessToken = accessToken,
    ).decode<SearchResponse>().let { response ->
        val artwork = artwork(serverUrl)
        RemoteSearchResults(
            songs = response.songs.map { it.toModel(artwork) },
            albums = response.albums.map { it.toModel(artwork) },
            artists = response.artists.map { it.toModel(artwork) },
        )
    }

    override suspend fun streamTicket(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        rendering: StreamRendering,
        offsetMs: Long,
    ): String {
        val ticket = tickets.post(
            serverUrl = serverUrl,
            path = "$TRACKS/$trackId/stream-ticket",
            body = "{}",
            accessToken = accessToken,
        ).decode<StreamTicketResponse>()

        return http.absoluteUrl(serverUrl, ticket.url, query = rendering.toQuery(offsetMs))
    }

    /**
     * Une piste que le serveur ne connaît pas (`404`) n'a pas de paroles : elle a
     * pu disparaître d'une bibliothèque rescannée pendant qu'elle restait dans
     * la file. Ce n'est pas une panne à réessayer. Tout autre refus — un `429`
     * d'abord — remonte : il dit « pas maintenant », pas « pas de paroles ».
     */
    override suspend fun lyrics(serverUrl: String, accessToken: String, trackId: String): Lyrics? {
        // L'identifiant entre dans le chemin, suivi de `/lyrics` : il ne doit
        // pouvoir désigner aucune autre route. Le serveur n'en émet pas d'autres,
        // et une piste qu'on ne sait pas nommer n'a pas de paroles à demander.
        if (!trackId.matches(IDENTIFIANT_DE_PISTE)) return null
        return try {
            http.get(
                serverUrl = serverUrl,
                path = "$TRACKS/$trackId/lyrics",
                accessToken = accessToken,
            ).decode<LyricsListResponse>().toModel()
        } catch (refus: ServerException.Rejected) {
            if (refus.httpCode != HTTP_NOT_FOUND) throw refus
            null
        }
    }

    override suspend fun mix(
        serverUrl: String,
        accessToken: String,
        mixId: String,
        limit: Int,
        utcOffsetMinutes: Int,
    ): List<RemoteSong> = sauf404(emptyList()) {
        http.get(
            serverUrl = serverUrl,
            path = MIXES,
            pathSegment = mixId,
            query = mapOf("limit" to limit.toString(), "utc_offset_minutes" to utcOffsetMinutes.toString()),
            accessToken = accessToken,
        ).decode<MixResponse>().songs.map { it.toModel(artwork(serverUrl)) }
    }

    override suspend fun similarSongs(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        limit: Int,
    ): List<RemoteSong> {
        // Un segment encodé ne peut désigner aucune autre route ; l'identifiant
        // est vérifié comme pour les paroles, faute d'en connaître d'autres.
        if (!trackId.matches(IDENTIFIANT_DE_PISTE)) return emptyList()
        return sauf404(emptyList()) {
            http.get(
                serverUrl = serverUrl,
                path = SIMILAR_SONGS,
                pathSegment = trackId,
                query = mapOf("limit" to limit.toString()),
                accessToken = accessToken,
            ).decode<List<SongResponse>>().map { it.toModel(artwork(serverUrl)) }
        }
    }

    /** Le détail d'une piste aplatit ses champs : ceux d'une piste de liste, et d'autres qu'on ignore. */
    override suspend fun track(serverUrl: String, accessToken: String, trackId: String): RemoteSong? {
        if (!trackId.matches(IDENTIFIANT_DE_PISTE)) return null
        return sauf404(null) {
            http.get(
                serverUrl = serverUrl,
                path = TRACKS,
                pathSegment = trackId,
                accessToken = accessToken,
            ).decode<SongResponse>().toModel(artwork(serverUrl))
        }
    }

    override suspend fun radioStations(serverUrl: String, accessToken: String): List<RadioStation> = http.get(
        serverUrl = serverUrl,
        path = RADIO_STATIONS,
        accessToken = accessToken,
    ).decode<List<RadioStationResponse>>().mapNotNull { it.toModel(artwork(serverUrl)) }

    /**
     * [appel], ou [absent] quand le serveur répond 404 : il ne connaît pas ce
     * qu'on lui demande, ce qui n'est pas une panne. Tout autre refus remonte.
     */
    private suspend fun <T> sauf404(absent: T, appel: suspend () -> T): T = try {
        appel()
    } catch (refus: ServerException.Rejected) {
        if (refus.httpCode != HTTP_NOT_FOUND) throw refus
        absent
    }

    /**
     * L'original ne dit rien : le serveur le sert par défaut, et refuse qu'on
     * lui donne un débit ou un décalage.
     */
    private fun StreamRendering.toQuery(offsetMs: Long): Map<String, String> =
        if (isOriginal) {
            emptyMap()
        } else {
            buildMap {
                put("format", format)
                bitrate?.let { put("bitrate", it.toString()) }
                if (offsetMs > 0L) put("offset_ms", offsetMs.toString())
            }
        }

    private fun artwork(serverUrl: String) = ArtworkUrls(serverUrl, http)

    private inline fun <reified T> String.decode(): T = try {
        http.json.decodeFromString<T>(this)
    } catch (error: SerializationException) {
        throw ServerException.Unexpected("Catalogue illisible : ${error.message}", error)
    }

    companion object {
        /**
         * Le catalogue du lecteur : un ticket s'y attend [attente] au plus, corps
         * compris ([ServerHttp.presse]). Un réseau muet ne refuse rien, et la piste resterait en suspens
         * (HO28 de `docs/hors-ligne.md`). C'est une panne du réseau ; un refus
         * dont le corps se tait garde son code.
         *
         * Rien d'autre n'est écourté, et surtout pas le renouvellement du jeton,
         * qui passe par un autre client : coupé en vol, il fermerait la session.
         */
        fun pourLaLecture(http: ServerHttp, attente: Duration = ATTENTE_DU_TICKET) =
            HttpCatalogApi(http, tickets = ServerHttp.presse(http, attente))

        private val ATTENTE_DU_TICKET = 7.seconds

        private const val ALBUMS = "api/v2/albums"
        private const val ARTISTS = "api/v2/artists"
        private const val TRACKS = "api/v2/tracks"
        private const val SEARCH = "api/v2/search"
        private const val MIXES = "api/v2/mixes"
        private const val SIMILAR_SONGS = "api/v2/similar-songs"
        private const val RADIO_STATIONS = "api/v2/radio-stations"
        private const val HTTP_NOT_FOUND = 404

        /** Un UUID, ou tout identifiant fait de lettres, chiffres et tirets. */
        private val IDENTIFIANT_DE_PISTE = Regex("[A-Za-z0-9-]+")

        /** Sans numéro de piste, on retombe sur le titre plutôt que sur rien. */
        private val BY_TRACK_THEN_TITLE = compareBy<app.waveflow.model.RemoteSong>(
            { it.trackNumber ?: Int.MAX_VALUE },
            { it.title },
        )
    }
}
