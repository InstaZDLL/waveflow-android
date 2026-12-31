package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.FicheEntity
import app.waveflow.model.Lyrics
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteArtistDetail
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.model.StreamRendering
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Le catalogue distant, muni d'une session.
 *
 * Fait le lien entre [CatalogApi], qui ne connaît que des jetons, et
 * [ServerSessionRepository], qui les détient. Une fonction par point d'API,
 * comme [CatalogApi].
 *
 * @param effacement le nombre d'effacements d'un compte, lu avant la requête.
 * @param rangerLesFiches range les fiches des albums, artistes et pistes que
 *   le catalogue vient de rendre, sous le compte qui les a lues : les favoris
 *   et l'historique du serveur les montrent sans les redemander
 *   (`docs/donnees-personnelles.md`, D27). Elles se jettent si le compte a
 *   été effacé depuis la lecture d'[effacement] (D8 bis). Un échec n'atteint
 *   pas l'appelant.
 */
class CatalogRepository(
    private val api: CatalogApi,
    private val sessionRepository: ServerSessionRepository,
    private val effacement: suspend (compte: String) -> Int = { 0 },
    private val rangerLesFiches: suspend (compte: String, effacement: Int, fiches: List<FicheEntity>) -> Unit =
        { _, _, _ -> },
    private val attenteDuTicket: Duration = 7.seconds,
) {

    suspend fun album(albumId: String): RemoteAlbumDetail =
        authorized(fiches = ::fichesDeLAlbum) { url, token -> api.album(url, token, albumId) }

    suspend fun artist(artistId: String): RemoteArtistDetail =
        authorized(fiches = ::fichesDeLArtiste) { url, token -> api.artist(url, token, artistId) }

    /**
     * Une page de recherche, sous [session] et aucune autre : ce que l'écran
     * d'une session a demandé ne part jamais sous la suivante, même rouverte
     * au même compte.
     */
    suspend fun chercher(session: SessionDesignee, page: PageDeRecherche): RemoteSearchResults =
        authorized(fiches = ::fichesDeLaRecherche, attendue = session) { url, token ->
            api.search(url, token, page)
        }

    /**
     * URL de diffusion d'une piste, valable une heure côté serveur.
     *
     * Demandée au moment de lire, et non à la constitution de la file : une
     * longue file dépasserait l'échéance avant d'atteindre ses derniers
     * morceaux.
     *
     * @param offsetMs voir [CatalogApi.streamTicket].
     * @param compte le seul compte sous lequel demander, haché ([compteHache]) ;
     *   `null` pour celui du moment. La piste est celle du compte sous lequel
     *   elle est entrée en file, et la session a pu changer depuis (HO35 de
     *   `docs/hors-ligne.md`).
     * @throws ServerException.Unreachable si le ticket se fait attendre plus de
     *   [attenteDuTicket] : un réseau muet ne refuse rien, et la piste resterait
     *   en suspens. Le renouvellement du jeton n'est pas compris : coupé en vol,
     *   il fermerait la session.
     */
    suspend fun streamUrl(
        trackId: String,
        rendering: StreamRendering,
        offsetMs: Long = 0L,
        compte: String? = null,
    ): String = authorizedDuCompte(accepte = { compte == null || compteHache(it.compte) == compte }) { url, token ->
        withTimeoutOrNull(attenteDuTicket) { api.streamTicket(url, token, trackId, rendering, offsetMs) }
            ?: throw ServerException.Unreachable("Le serveur ne répond pas.")
    }.first

    /** Les paroles d'une piste du serveur, `null` s'il n'en connaît pas. */
    suspend fun lyrics(trackId: String): Lyrics? =
        authorized { url, token -> api.lyrics(url, token, trackId) }

    /** Voir [CatalogApi.mix]. */
    suspend fun mix(mixId: String, limit: Int, utcOffsetMinutes: Int): List<RemoteSong> =
        authorized { url, token -> api.mix(url, token, mixId, limit, utcOffsetMinutes) }

    /** Voir [CatalogApi.similarSongs]. */
    suspend fun similarSongs(trackId: String, limit: Int): List<RemoteSong> =
        authorized { url, token -> api.similarSongs(url, token, trackId, limit) }

    /** Voir [CatalogApi.track]. */
    suspend fun track(trackId: String): RemoteSong? =
        authorized { url, token -> api.track(url, token, trackId) }

    /** Voir [CatalogApi.radioStations]. */
    suspend fun radioStations(): List<RadioStation> =
        authorized { url, token -> api.radioStations(url, token) }

    /**
     * [radioStations], et le compte qui a répondu. La session a pu basculer
     * avant l'appel, ou entre un refus et son rejeu, vers un autre compte du
     * même serveur : qui garde les stations doit savoir à qui elles sont
     * (`docs/radios.md`, D20).
     */
    suspend fun radioStationsDuCompte(): Pair<String, List<RadioStation>> =
        authorizedDuCompte { url, token -> api.radioStations(url, token) }.let { (stations, compte) ->
            compte to
                stations
        }

    /**
     * Exécute [call] avec un jeton valide, en réessayant une fois sur refus.
     *
     * [ServerSessionRepository.authorize] renouvelle déjà avant l'échéance,
     * mais un jeton peut être révoqué depuis un autre appareil : il est alors
     * valide selon l'horloge et refusé par le serveur. Le second essai repart
     * d'un jeton fraîchement obtenu ; s'il échoue à son tour, c'est que la
     * session est bel et bien fermée.
     *
     * L'adresse et le jeton viennent du même appel, donc de la même session :
     * les demander séparément permettrait d'adresser à un serveur le jeton d'un
     * autre, si l'utilisateur se reconnecte ailleurs entre les deux.
     *
     * @param attendue la seule session sous laquelle appeler ; `null` pour
     *   celle du moment. Elle se vérifie avant chaque envoi, second essai
     *   compris.
     */
    private suspend fun <T> authorized(
        fiches: ((T, String) -> List<FicheEntity>)? = null,
        attendue: SessionDesignee? = null,
        call: suspend (String, String) -> T,
    ): T = authorizedDuCompte(fiches, attendue, call = call).first

    /**
     * [authorized], et le compte de la session qui a répondu.
     *
     * @param accepte dit si l'appel peut partir sous ce compte ; demandé avant
     *   chaque envoi, sur l'appel même qui partira.
     */
    private suspend fun <T> authorizedDuCompte(
        fiches: ((T, String) -> List<FicheEntity>)? = null,
        attendue: SessionDesignee? = null,
        accepte: (AuthorizedCall) -> Boolean = { true },
        call: suspend (String, String) -> T,
    ): Pair<T, String> {
        val first = sessionRepository.authorize()
            ?.takeIf { estOuverte(attendue) && accepte(it) }
            ?: throw ServerException.Unauthorized(SESSION_CLOSED)
        // Avant la requête : sa réponse ne range rien sous un compte effacé
        // pendant qu'elle était en vol (D8 bis).
        val effacementAuDepart = if (fiches != null) effacement(first.compte) else 0

        val (resultat, appel) = try {
            call(first.serverUrl, first.accessToken) to first
        } catch (refused: ServerException.Unauthorized) {
            // Périmer d'abord : sans ça, le second essai réutiliserait le jeton
            // que le serveur vient de refuser, l'échéance locale le croyant bon.
            sessionRepository.expireAccessToken(first.accessToken)
            // Un renouvellement n'est utilisable que sur le serveur du premier
            // essai : l'appel s'est déroulé sans verrou, et la session a pu
            // basculer ailleurs entre-temps. Les identifiants n'ont de sens que
            // pour celui qui les a émis — rejouer ailleurs rendrait une erreur,
            // ou pire une ressource étrangère portant le même identifiant.
            val renewed = sessionRepository.authorize()
                ?.takeIf { it.serverUrl == first.serverUrl && estOuverte(attendue) && accepte(it) }
                ?: throw refused
            call(renewed.serverUrl, renewed.accessToken) to renewed
        }
        // Le nombre d'effacements lu est celui du premier compte : un second
        // essai sous un autre ne range rien.
        if (fiches != null && appel.compte == first.compte) {
            garder(appel.compte, effacementAuDepart, fiches(resultat, appel.compte))
        }
        return resultat to appel.compte
    }

    /**
     * Se lit après le jeton : une session encore ouverte l'était quand il a été
     * pris, puisqu'une session fermée ne revient jamais.
     */
    private fun estOuverte(attendue: SessionDesignee?) =
        attendue == null || sessionRepository.designee() == attendue

    /** Range [fiches] ; un disque qui refuse n'empêche pas d'afficher le catalogue. */
    private suspend fun garder(compte: String, effacementAuDepart: Int, fiches: List<FicheEntity>) {
        if (fiches.isEmpty()) return
        try {
            rangerLesFiches(compte, effacementAuDepart, fiches)
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Fiches du catalogue non rangées", panne)
        }
    }

    private fun fichesDeLAlbum(detail: RemoteAlbumDetail, compte: String) =
        fichesDe(compte, pistes = detail.songs, albums = listOf(detail.album))

    private fun fichesDeLArtiste(detail: RemoteArtistDetail, compte: String) =
        fichesDe(compte, albums = detail.albums, artistes = listOf(detail.artist))

    private fun fichesDeLaRecherche(trouve: RemoteSearchResults, compte: String) =
        fichesDe(compte, trouve.songs, trouve.albums, trouve.artists)

    private fun fichesDe(
        compte: String,
        pistes: List<RemoteSong> = emptyList(),
        albums: List<RemoteAlbum> = emptyList(),
        artistes: List<RemoteArtist> = emptyList(),
    ): List<FicheEntity> =
        pistes.map { it.ficheDe(compte) } + albums.map { it.ficheDe(compte) } + artistes.map { it.ficheDe(compte) }

    private companion object {
        const val TAG = "CatalogRepository"
        const val SESSION_CLOSED = "Aucune session serveur."
    }
}
