package app.waveflow.data.remote

import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur

/**
 * Les podcasts du serveur, munis d'une session (`docs/podcasts.md`).
 *
 * Comme [CatalogRepository] : le jeton vient de [ServerSessionRepository], et
 * un jeton refusé se renouvelle pour un second essai, sous le même compte
 * seulement (P12) : une écriture de gestion ne part jamais sous un autre.
 *
 * Les épisodes lus portent la position du compte : elle se range dans
 * [positions], sous le compte du jeton qui les a lus (P10).
 *
 * @param enAttente les épisodes d'un compte dont la file tient une position
 *   pas encore remise au serveur, avec cette position ([episodesEnAttente]).
 */
class PodcastsRepository(
    private val api: PodcastsApi,
    private val session: ServerSessionRepository,
    private val positions: PositionsDesEpisodes,
    private val enAttente: suspend (compte: String) -> Map<String, Long?> = { emptyMap() },
) {

    suspend fun apercu(): PodcastsDuServeur = autorise { url, jeton -> api.apercu(url, jeton) }

    suspend fun derniersParus(nombre: Int = DERNIERS_PARUS): List<PodcastEpisode> =
        avecLesPositions({ it }) { url, jeton -> api.derniersParus(url, jeton, nombre) }

    suspend fun abonnement(channelId: String): PodcastChannelDetail =
        avecLesPositions({ it.episodes }) { url, jeton -> api.abonnement(url, jeton, channelId) }

    /*
     * Les écritures de gestion portent le [compte] ([cleDuCompte]) qui a
     * présenté l'action : elles ne partent que sous lui (P12).
     */

    suspend fun sAbonner(compte: String, adresse: String): PodcastChannel =
        gere(compte) { url, jeton -> api.sAbonner(url, jeton, adresse) }

    suspend fun seDesabonner(compte: String, channelId: String) =
        gere(compte) { url, jeton -> api.seDesabonner(url, jeton, channelId) }

    suspend fun actualiser(compte: String) = gere(compte) { url, jeton -> api.actualiser(url, jeton) }

    suspend fun telecharger(compte: String, episodeId: String) =
        gere(compte) { url, jeton -> api.telecharger(url, jeton, episodeId) }

    /**
     * [appel], dont les épisodes ([episodesDe]) rangent leur position en
     * mémoire. Le départ ([PositionsDesEpisodes.marque]) et les écritures pas
     * encore remises sont lus avant la requête, à chaque essai : une position
     * que le serveur n'a pas encore n'est pas remplacée par celle, plus
     * ancienne, de la réponse.
     */
    private suspend fun <T> avecLesPositions(
        episodesDe: (T) -> List<PodcastEpisode>,
        appel: suspend (String, String) -> T,
    ): T {
        var depart: PositionsDesEpisodes.Depart? = null
        var attente = emptyMap<String, Long?>()
        val (resultat, compte) = autoriseAvecLeCompte { lecteur, url, jeton ->
            depart = positions.marque(lecteur)
            attente = enAttente(lecteur)
            appel(url, jeton)
        }
        depart?.let { positions.lues(compte, episodesDe(resultat).associate { it.id to it.positionMs }, it, attente) }
        return resultat
    }

    private suspend fun <T> autorise(appel: suspend (String, String) -> T): T =
        autoriseAvecLeCompte { _, url, jeton -> appel(url, jeton) }.first

    /**
     * Une écriture de gestion (P12) : elle ne part que sous [attendu], le
     * compte qui l'a présentée. La session a pu changer depuis, ou être en
     * train de changer (une connexion en cours la tient) : l'écriture ne part
     * alors pas, plutôt que sous le compte suivant.
     */
    private suspend fun <T> gere(attendu: String, appel: suspend (String, String) -> T): T =
        autoriseAvecLeCompte(attendu) { _, url, jeton -> appel(url, jeton) }.first

    /**
     * [appel] avec un jeton valide, et le compte qui a répondu ; un second
     * essai sur refus, avec un jeton renouvelé du même compte. L'adresse et
     * le jeton viennent du même appel à la session : demandés à part, ils
     * pourraient venir de deux sessions. Avec [attendu], rien ne part sous un
     * autre compte que lui.
     */
    private suspend fun <T> autoriseAvecLeCompte(
        attendu: String? = null,
        appel: suspend (String, String, String) -> T,
    ): Pair<T, String> {
        val premier = session.authorize()?.takeIf { attendu == null || it.compte == attendu }
            ?: throw ServerException.Unauthorized(SESSION_FERMEE)
        return try {
            appel(premier.compte, premier.serverUrl, premier.accessToken) to premier.compte
        } catch (refus: ServerException.Unauthorized) {
            // Périmé d'abord, sans quoi le second essai reprendrait le jeton
            // refusé, que l'échéance locale croit encore bon.
            session.expireAccessToken(premier.accessToken)
            val renouvele = session.authorize()?.takeIf { it.compte == premier.compte } ?: throw refus
            appel(renouvele.compte, renouvele.serverUrl, renouvele.accessToken) to renouvele.compte
        }
    }

    companion object {
        /** Les derniers parus de la vue (P1). */
        const val DERNIERS_PARUS = 20

        private const val SESSION_FERMEE = "Aucune session serveur."
    }
}
