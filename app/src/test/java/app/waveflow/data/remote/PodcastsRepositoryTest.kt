package app.waveflow.data.remote

import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FauxPodcastsApi
import app.waveflow.testing.changerDeCompte
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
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

    private var enAttente = emptyMap<String, Long?>()

    private suspend fun depot(
        serveur: FakeServerApi = FakeServerApi(),
    ): Pair<PodcastsRepository, ServerSessionRepository> {
        val sessions = ServerSessionRepository(
            api = serveur,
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
        enAttente = mapOf("e1" to 754_000L)
        api.parusDe = { _, _ ->
            listOf(podcastEpisode(id = "e1", positionMs = 100_000L), podcastEpisode(id = "e2", positionMs = 5_000L))
        }
        // La file remet l'écriture pendant que la requête est en vol : c'est
        // l'attente au départ qui compte, la réponse ne la contient pas.
        api.pendantLAppel = { enAttente = emptyMap() }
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
        api.pendantLAppel =
            { if (api.appels.size == 1) sessions.changerDeCompte("https://musique.test", "invite", "secret") }

        val echec = runCatching { depot.seDesabonner(compte, "abonnement-1") }.exceptionOrNull()

        assertTrue(echec is ServerException.Unauthorized)
        assertEquals(listOf("seDesabonner abonnement-1"), api.appels)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `une ecriture de gestion ne part pas sous le compte qui se connecte pendant qu'elle attend`() = runTest {
        val serveur = FakeServerApi()
        val (depot, sessions) = depot(serveur)
        val porte = CompletableDeferred<Unit>()
        serveur.loginGate = porte
        // Une connexion tient la session pendant que l'écriture est demandée.
        val connexion = launch { sessions.changerDeCompte("https://musique.test", "invite", "secret") }
        runCurrent()
        val ecriture = async { runCatching { depot.actualiser(compte) }.exceptionOrNull() }
        runCurrent()

        porte.complete(Unit)
        connexion.join()

        assertTrue(ecriture.await() is ServerException.Unauthorized)
        assertTrue("rien n'est parti sous l'autre compte", api.appels.isEmpty())
    }

    @Test
    fun `une ecriture de gestion ne part que sous le compte qui l'a presentee`() = runTest {
        val (depot, _) = depot()

        // L'écran présentait encore un autre compte que celui de la session.
        val echec = runCatching { depot.sAbonner(cleDuCompte("https://autre.test", "admin"), "https://flux.test/rss") }
            .exceptionOrNull()

        assertTrue(echec is ServerException.Unauthorized)
        assertTrue(api.appels.isEmpty())
    }

    @Test
    fun `un jeton refuse se renouvelle pour un second essai`() = runTest {
        api.jetonsRefuses += "wfa_0"
        val (depot, _) = depot()

        depot.actualiser(compte)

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
