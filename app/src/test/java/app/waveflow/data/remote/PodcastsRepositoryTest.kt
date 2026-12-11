package app.waveflow.data.remote

import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FauxPodcastsApi
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les podcasts munis d'une session (`docs/podcasts.md`, P10 et P12). */
class PodcastsRepositoryTest {

    private val connected = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "wfa_0",
        refreshToken = "wfr_0",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    private val api = FauxPodcastsApi()
    private val positions = PositionsDesEpisodes()

    private var enAttente = emptySet<String>()

    private suspend fun depot(): Pair<PodcastsRepository, ServerSessionRepository> {
        val sessions = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(stored = connected),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }
        return PodcastsRepository(api, sessions, positions, enAttente = { enAttente }) to sessions
    }

    private val compte = cleDuCompte("https://musique.test", "admin")

    @Test
    fun `les positions lues se rangent sous le compte qui les a lues`() = runTest {
        api.parusDe = { _, _ -> listOf(podcastEpisode(id = "e1", positionMs = 754_000L), podcastEpisode(id = "e2")) }
        val (depot, _) = depot()

        val _ = depot.derniersParus()

        assertEquals(PositionConnue(754_000L), positions.connue(compte, "e1"))
        assertEquals(
            "le serveur n'a aucune position : la mémoire le sait",
            PositionConnue(null),
            positions.connue(compte, "e2"),
        )
        assertNull(positions.connue(cleDuCompte("https://musique.test", "invite"), "e1"))
    }

    @Test
    fun `la page d'un abonnement range aussi les positions de ses episodes`() = runTest {
        api.abonnementDe = { _, _, id ->
            PodcastChannelDetail(podcastChannel(id), listOf(podcastEpisode(id = "e1", positionMs = 90_000L)))
        }
        val (depot, _) = depot()

        val _ = depot.abonnement("abonnement-1")

        assertEquals(PositionConnue(90_000L), positions.connue(compte, "e1"))
    }

    @Test
    fun `une ecriture du telephone pendant la lecture n'est pas remplacee par sa reponse`() = runTest {
        api.parusDe = { _, _ -> listOf(podcastEpisode(id = "e1", positionMs = 100_000L)) }
        // La position s'écrit pendant que la requête est en vol.
        api.pendantLAppel = { if (it.startsWith("parus")) positions.ecrite(compte, "e1", 754_000L, epoque = 0) }
        val (depot, _) = depot()

        val _ = depot.derniersParus()

        assertEquals(PositionConnue(754_000L), positions.connue(compte, "e1"))
    }

    @Test
    fun `un episode dont la position attend dans la file ne prend pas celle de la reponse`() = runTest {
        positions.ecrite(compte, "e1", 754_000L, epoque = 0)
        enAttente = setOf("e1")
        api.parusDe = { _, _ ->
            listOf(podcastEpisode(id = "e1", positionMs = 100_000L), podcastEpisode(id = "e2", positionMs = 5_000L))
        }
        // La file remet l'écriture pendant que la requête est en vol : c'est
        // l'attente au départ qui compte, la réponse ne la contient pas.
        api.pendantLAppel = { enAttente = emptySet() }
        val (depot, _) = depot()

        val _ = depot.derniersParus()

        assertEquals(PositionConnue(754_000L), positions.connue(compte, "e1"))
        assertEquals(PositionConnue(5_000L), positions.connue(compte, "e2"))
    }

    @Test
    fun `le second essai ne part pas sous un autre compte`() = runTest {
        api.jetonsRefuses += "wfa_0"
        val (depot, sessions) = depot()
        // Pendant le premier essai, un autre compte du même serveur se connecte.
        api.pendantLAppel = { if (api.appels.size == 1) sessions.connect("https://musique.test", "invite", "secret") }

        val echec = runCatching { depot.seDesabonner("abonnement-1") }.exceptionOrNull()

        assertTrue(echec is ServerException.Unauthorized)
        assertEquals(listOf("seDesabonner abonnement-1"), api.appels)
    }

    @Test
    fun `un jeton refuse se renouvelle pour un second essai`() = runTest {
        api.jetonsRefuses += "wfa_0"
        val (depot, _) = depot()

        depot.actualiser()

        assertEquals(listOf("actualiser", "actualiser"), api.appels)
    }

    @Test
    fun `sans session, rien ne part`() = runTest {
        val (depot, sessions) = depot()
        sessions.disconnect()

        val echec = runCatching { depot.apercu() }.exceptionOrNull()

        assertTrue(echec is ServerException.Unauthorized)
        assertTrue(api.appels.isEmpty())
    }
}
