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

/**
 * Lecture du catalogue d'un serveur WaveFlow.
 *
 * Chaque appel porte son jeton d'accès plutôt que d'aller le chercher : c'est
 * à [CatalogRepository] de décider quand le renouveler, et ce découpage rend
 * l'API testable sans session.
 *
 * Une fonction par point d'API du serveur : en écarter les radios dans une
 * interface à part dédoublerait la session et le renouvellement du jeton pour
 * un seul appel, d'où la règle `TooManyFunctions` tue ici.
 */
@Suppress("TooManyFunctions")
interface CatalogApi {

    /** `GET /api/v2/albums`, trié par le serveur. */
    suspend fun albums(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteAlbum>

    /** `GET /api/v2/artists`. */
    suspend fun artists(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteArtist>

    /** `GET /api/v2/albums/{id}` : l'album et ses morceaux d'un seul coup. */
    suspend fun album(serverUrl: String, accessToken: String, albumId: String): RemoteAlbumDetail

    /** `GET /api/v2/artists/{id}` : l'artiste et ses albums. */
    suspend fun artist(serverUrl: String, accessToken: String, artistId: String): RemoteArtistDetail

    /**
     * `GET /api/v2/search`, sur les trois types à la fois.
     *
     * Les correspondances sont celles de l'index du serveur : rien n'est
     * reclassé ici.
     */
    suspend fun search(serverUrl: String, accessToken: String, page: PageDeRecherche): RemoteSearchResults

    /**
     * `POST /api/v2/tracks/{id}/stream-ticket`.
     *
     * Rend une URL de diffusion **absolue**, qui ne demande aucun en-tête
     * d'autorisation — le serveur la rend relative, elle est résolue ici contre
     * [serverUrl]. C'est ce qui permet de la confier telle quelle à ExoPlayer,
     * y compris pour les requêtes de plage d'un déplacement dans le morceau.
     *
     * Le ticket ne porte pas le rendu : [rendering] s'ajoute à l'URL rendue, et
     * le serveur le lit au moment de servir. L'original n'y ajoute rien — le
     * serveur refuse un débit accompagnant `raw`.
     *
     * @param offsetMs l'instant du morceau où le flux doit commencer. Un
     *   transcodage en direct n'a pas de plages : c'est ainsi qu'on s'y déplace.
     *   Ignoré pour l'original, que le serveur refuse de décaler et qui se
     *   déplace par plages.
     */
    suspend fun streamTicket(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        rendering: StreamRendering,
        offsetMs: Long = 0L,
    ): String

    /**
     * `GET /api/v2/tracks/{id}/lyrics` : la feuille de paroles que le serveur
     * place en tête, ou `null` si la piste n'en a pas (`docs/paroles.md`, P4).
     */
    suspend fun lyrics(serverUrl: String, accessToken: String, trackId: String): Lyrics?

    /**
     * `GET /api/v2/mixes/{id}` : les pistes d'un mix du jour, dans l'ordre du
     * serveur. Le serveur répond 404 à un mix sans piste : il est rendu vide.
     *
     * @param utcOffsetMinutes le décalage de l'appareil : le serveur en tire le
     *   jour du mix, qui reste le même toute la journée.
     */
    suspend fun mix(
        serverUrl: String,
        accessToken: String,
        mixId: String,
        limit: Int,
        utcOffsetMinutes: Int,
    ): List<RemoteSong>

    /**
     * `GET /api/v2/similar-songs/{id}` : les voisines d'une piste, dans l'ordre
     * du serveur ; vide quand il ne connaît pas la piste (404).
     */
    suspend fun similarSongs(serverUrl: String, accessToken: String, trackId: String, limit: Int): List<RemoteSong>

    /** `GET /api/v2/tracks/{id}` : la piste, `null` quand le serveur ne la connaît pas (404). */
    suspend fun track(serverUrl: String, accessToken: String, trackId: String): RemoteSong?

    /**
     * `GET /api/v2/radio-stations` : les radios du compte, triées par nom par
     * le serveur, en un seul tableau (`docs/radios.md`, D2).
     */
    suspend fun radioStations(serverUrl: String, accessToken: String): List<RadioStation>
}

/**
 * Nombre d'éléments demandés par page.
 *
 * Le serveur refuse au-delà de 500 ; on reste bien en deçà, une page devant
 * arriver assez vite pour que le défilement ne marque pas d'arrêt.
 */
const val CATALOG_PAGE_SIZE = 50

/**
 * Une page de recherche. Chaque sorte a son décalage ; au-delà de sa fin, elle
 * revient vide.
 *
 * @property bibliotheque la seule où chercher ; `null` pour toutes celles du compte.
 */
data class PageDeRecherche(
    val requete: String,
    val limite: Int,
    val bibliotheque: String? = null,
    val titres: Int = 0,
    val albums: Int = 0,
    val artistes: Int = 0,
)
