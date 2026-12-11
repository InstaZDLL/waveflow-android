package app.waveflow.data.remote

import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur

/**
 * Les podcasts d'un serveur WaveFlow (`docs/podcasts.md`), à part du
 * catalogue : une liste par instance, que tous les comptes lisent et qu'un
 * administrateur gère.
 *
 * Comme [CatalogApi], chaque appel porte son jeton : c'est
 * [PodcastsRepository] qui le tient et le renouvelle.
 */
interface PodcastsApi {

    /** `GET /api/v2/podcasts` : la fonction, les droits de ce compte, les abonnements. */
    suspend fun apercu(serverUrl: String, accessToken: String): PodcastsDuServeur

    /** `GET /api/v2/podcasts/{id}` : l'abonnement et ses épisodes, du plus récent au plus ancien. */
    suspend fun abonnement(serverUrl: String, accessToken: String, channelId: String): PodcastChannelDetail

    /** `GET /api/v2/podcast-episodes/newest` : les [nombre] derniers parus, tous abonnements confondus. */
    suspend fun derniersParus(serverUrl: String, accessToken: String, nombre: Int): List<PodcastEpisode>

    /**
     * `POST /api/v2/podcasts` : s'abonne au flux [adresse]. Le serveur le lit
     * avant de rien garder ; un `409` dit qu'on y est déjà abonné, ou que
     * l'instance est au plafond, un `422` que le flux n'a pas pu être lu.
     */
    suspend fun sAbonner(serverUrl: String, accessToken: String, adresse: String): PodcastChannel

    /** `DELETE /api/v2/podcasts/{id}` : pour toute l'instance, fichiers compris. */
    suspend fun seDesabonner(serverUrl: String, accessToken: String, channelId: String)

    /** `POST /api/v2/podcasts/refresh` : le serveur relit tous les flux, en arrière-plan. */
    suspend fun actualiser(serverUrl: String, accessToken: String)

    /** `POST /api/v2/podcast-episodes/{id}/download` : met le téléchargement en file sur le serveur. */
    suspend fun telecharger(serverUrl: String, accessToken: String, episodeId: String)
}
