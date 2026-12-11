package app.waveflow.testing

import app.waveflow.data.remote.PodcastsApi
import app.waveflow.data.remote.ServerException
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur

/** Un abonnement de test. */
fun podcastChannel(id: String = "abonnement-1", title: String = "Les Pieds sur terre", episodes: Int = 1) =
    PodcastChannel(
        id = id,
        title = title,
        description = null,
        artworkUri = null,
        enErreur = false,
        episodeCount = episodes,
    )

/** Un épisode de test, sur le serveur par défaut. */
fun podcastEpisode(
    id: String = "episode-1",
    channelId: String = "abonnement-1",
    etat: EtatDEpisode = EtatDEpisode.Pret,
    positionMs: Long? = null,
    title: String = "Un récit",
) = PodcastEpisode(
    id = id,
    channelId = channelId,
    channelTitle = "Les Pieds sur terre",
    title = title,
    publishedAtMs = null,
    durationMs = 2_700_000L,
    etat = etat,
    positionMs = positionMs,
    artworkUri = null,
)

/**
 * Le serveur des podcasts, en mémoire : il répond par compte (l'adresse et le
 * jeton reçus), note les appels, et refuse ce qu'on lui demande de refuser.
 * Comme le vrai, il refuse un jeton qu'on lui dit périmé ([jetonsRefuses]).
 */
class FauxPodcastsApi(
    var apercuDe: (serverUrl: String, accessToken: String) -> PodcastsDuServeur = { _, _ ->
        PodcastsDuServeur(active = true, gestion = false, abonnements = listOf(podcastChannel()))
    },
    var parusDe: (
        serverUrl: String,
        accessToken: String,
    ) -> List<PodcastEpisode> = { _, _ -> listOf(podcastEpisode()) },
    var abonnementDe: (serverUrl: String, accessToken: String, channelId: String) -> PodcastChannelDetail =
        { _, _, id -> PodcastChannelDetail(podcastChannel(id), listOf(podcastEpisode(channelId = id))) },
) : PodcastsApi {

    val appels = mutableListOf<String>()

    /** Un échec à lever au prochain appel du nom donné, une fois. */
    val echecs = mutableMapOf<String, Exception>()

    val jetonsRefuses = mutableSetOf<String>()

    /** Ce que fait l'appel en cours avant de répondre : une porte, un délai. */
    var pendantLAppel: suspend (String) -> Unit = {}

    private suspend fun appel(nom: String, accessToken: String) {
        appels += nom
        pendantLAppel(nom)
        if (accessToken in jetonsRefuses) throw ServerException.Unauthorized("jeton refusé")
        echecs.remove(nom)?.let { throw it }
    }

    override suspend fun apercu(serverUrl: String, accessToken: String): PodcastsDuServeur {
        appel("apercu", accessToken)
        return apercuDe(serverUrl, accessToken)
    }

    override suspend fun abonnement(serverUrl: String, accessToken: String, channelId: String): PodcastChannelDetail {
        appel("abonnement $channelId", accessToken)
        return abonnementDe(serverUrl, accessToken, channelId)
    }

    override suspend fun derniersParus(serverUrl: String, accessToken: String, nombre: Int): List<PodcastEpisode> {
        appel("parus $nombre", accessToken)
        return parusDe(serverUrl, accessToken)
    }

    override suspend fun sAbonner(serverUrl: String, accessToken: String, adresse: String): PodcastChannel {
        appel("sAbonner $adresse", accessToken)
        return podcastChannel(id = "nouveau", title = adresse)
    }

    override suspend fun seDesabonner(serverUrl: String, accessToken: String, channelId: String) {
        appel("seDesabonner $channelId", accessToken)
    }

    override suspend fun actualiser(serverUrl: String, accessToken: String) {
        appel("actualiser", accessToken)
    }

    override suspend fun telecharger(serverUrl: String, accessToken: String, episodeId: String) {
        appel("telecharger $episodeId", accessToken)
    }
}
