package app.waveflow.data.remote

import app.waveflow.model.EtatDEpisode
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Le client des podcasts face à un serveur de test (`docs/podcasts.md`).
 *
 * Les corps suivent ceux de `waveflow-server` (RFC-025) : `published_at` en
 * millisecondes, `duration_ms` absent quand le flux ne l'annonce pas,
 * `position_ms` tiré du signet du compte. Robolectric pour les adresses de
 * pochettes, des `android.net.Uri`.
 */
@RunWith(RobolectricTestRunner::class)
class HttpPodcastsApiTest {

    private lateinit var server: MockWebServer
    private val api = HttpPodcastsApi()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(): String = server.url("/").toString().trimEnd('/')

    private suspend fun echecDe(bloc: suspend () -> Unit): Throwable =
        runCatching { bloc() }.exceptionOrNull() ?: throw AssertionError("aucune exception levée")

    @Test
    fun `l'apercu lit la fonction, la gestion et les abonnements`() = runTest {
        server.enqueue(MockResponse().setBody(APERCU))

        val apercu = api.apercu(url(), "wfa_1")

        val requete = server.takeRequest()
        assertEquals("/api/v2/podcasts", requete.path)
        assertEquals("Bearer wfa_1", requete.getHeader("Authorization"))
        assertTrue(apercu.active)
        assertTrue(apercu.gestion)
        assertEquals(listOf("Les Pieds sur terre", "Flux cassé"), apercu.abonnements.map { it.title })
        assertEquals(12, apercu.abonnements[0].episodeCount)
        assertFalse(apercu.abonnements[0].enErreur)
        assertTrue("un flux en échec se dit (status error)", apercu.abonnements[1].enErreur)
        assertNotNull("la pochette passe par le serveur", apercu.abonnements[0].artworkUri)
        assertNull(apercu.abonnements[1].artworkUri)
    }

    @Test
    fun `les derniers parus se demandent par leur nombre et gardent la position du compte`() = runTest {
        server.enqueue(MockResponse().setBody("[$EPISODE_PRET, $EPISODE_SANS_DUREE]"))

        val episodes = api.derniersParus(url(), "wfa_1", nombre = 20)

        assertEquals("/api/v2/podcast-episodes/newest?count=20", server.takeRequest().path)
        val pret = episodes[0]
        assertEquals(EPISODE_ID, pret.id)
        assertEquals("Les Pieds sur terre", pret.channelTitle)
        assertEquals(1_709_251_200_000L, pret.publishedAtMs)
        assertEquals(2_700_000L, pret.durationMs)
        assertEquals(EtatDEpisode.Pret, pret.etat)
        assertEquals(754_000L, pret.positionMs)
        assertTrue(pret.jouable)
        val sansDuree = episodes[1]
        assertNull("une durée à 0 ne dit rien (P8)", sansDuree.durationMs)
        assertNull(sansDuree.positionMs)
        assertEquals(EtatDEpisode.EnTelechargement, sansDuree.etat)
        assertFalse(sansDuree.jouable)
    }

    @Test
    fun `la page d'un abonnement porte ses episodes`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"id": "$CHANNEL_ID", "title": "Les Pieds sur terre", "description": "Des récits.",
                    "status": "completed", "episode_count": 2, "episodes": [$EPISODE_PRET, $EPISODE_SANS_DUREE]}""",
            ),
        )

        val detail = api.abonnement(url(), "wfa_1", CHANNEL_ID)

        assertEquals("/api/v2/podcasts/$CHANNEL_ID", server.takeRequest().path)
        assertEquals("Des récits.", detail.abonnement.description)
        assertEquals(listOf(EPISODE_ID, AUTRE_EPISODE_ID), detail.episodes.map { it.id })
    }

    @Test
    fun `les etats du serveur se lisent tous`() {
        assertEquals(EtatDEpisode.Absent, EtatDEpisode.de("new"))
        assertEquals(EtatDEpisode.Absent, EtatDEpisode.de("deleted"))
        assertEquals(EtatDEpisode.EnTelechargement, EtatDEpisode.de("downloading"))
        assertEquals(EtatDEpisode.Pret, EtatDEpisode.de("completed"))
        assertEquals(EtatDEpisode.EnEchec, EtatDEpisode.de("error"))
    }

    @Test
    fun `s'abonner envoie l'adresse du flux, sans suivre de redirection`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(201).setBody(
                """{"id": "$CHANNEL_ID", "title": "Nouveau", "status": "completed", "episode_count": 0}""",
            ),
        )

        val abonnement = api.sAbonner(url(), "wfa_1", "  https://flux.test/rss  ")

        val requete = server.takeRequest()
        assertEquals("POST", requete.method)
        assertEquals("/api/v2/podcasts", requete.path)
        assertEquals("""{"url":"https://flux.test/rss"}""", requete.body.readUtf8())
        assertEquals("Nouveau", abonnement.title)
    }

    @Test
    fun `un refus d'abonnement garde son code`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(422)
                .setBody("""{"code": "feed_rejected", "message": "Feed rejected", "reason": "not_a_feed"}"""),
        )
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"code": "conflict", "message": "x"}"""))

        val illisible = echecDe { api.sAbonner(url(), "wfa_1", "https://flux.test/rss") }
        val deja = echecDe { api.sAbonner(url(), "wfa_1", "https://flux.test/rss") }

        assertEquals(422, (illisible as ServerException.Rejected).httpCode)
        assertEquals(409, (deja as ServerException.Rejected).httpCode)
    }

    @Test
    fun `une ecriture de gestion ne suit pas une redirection`() = runTest {
        // Suivi, le 302 changerait le POST en GET sans corps vers la page, qui
        // répondrait 200 : l'actualisation passerait pour reçue (P12).
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/connexion"))
        server.enqueue(MockResponse().setBody("<html>connexion</html>"))

        val _ = echecDe { api.actualiser(url(), "wfa_1") }

        assertEquals("POST", server.takeRequest().method)
        assertEquals("rien d'autre n'est parti", 1, server.requestCount)
    }

    @Test
    fun `actualiser, telecharger et se desabonner visent leurs routes`() = runTest {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(if (it == 2) 204 else 202)) }

        api.actualiser(url(), "wfa_1")
        api.telecharger(url(), "wfa_1", EPISODE_ID)
        api.seDesabonner(url(), "wfa_1", CHANNEL_ID)

        val actualiser = server.takeRequest()
        assertEquals("POST /api/v2/podcasts/refresh", "${actualiser.method} ${actualiser.path}")
        val telecharger = server.takeRequest()
        assertEquals(
            "POST /api/v2/podcast-episodes/$EPISODE_ID/download",
            "${telecharger.method} ${telecharger.path}",
        )
        val desabonner = server.takeRequest()
        assertEquals("DELETE /api/v2/podcasts/$CHANNEL_ID", "${desabonner.method} ${desabonner.path}")
    }

    @Test
    fun `un desabonnement ne se rejoue pas de lui-meme`() = runTest {
        // OkHttp reprend de lui-même un 503 qui demande de reprendre sans
        // délai : rejoué, le DELETE trouverait l'abonnement déjà supprimé, et
        // un désabonnement réussi se dirait refusé (P12).
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setResponseCode(204))

        val _ = echecDe { api.seDesabonner(url(), "wfa_1", CHANNEL_ID) }

        assertEquals("DELETE", server.takeRequest().method)
        assertEquals("un seul envoi", 1, server.requestCount)
    }

    @Test
    fun `un identifiant qui n'est pas un UUID ne part pas dans le chemin d'une ecriture`() = runTest {
        val echec = echecDe { api.telecharger(url(), "wfa_1", "../podcasts/refresh") }

        assertTrue(echec is ServerException.Rejected)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `un corps illisible se dit comme tel`() = runTest {
        server.enqueue(MockResponse().setBody("""{"channels": "pas une liste"}"""))

        val echec = echecDe { api.apercu(url(), "wfa_1") }

        assertTrue(echec is ServerException.Unexpected)
    }

    private companion object {
        const val CHANNEL_ID = "0b6f3c2e-5c1a-4f4e-9a57-3e1f2d9c8b10"
        const val EPISODE_ID = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
        const val AUTRE_EPISODE_ID = "8e3d2c0b-4f5a-4b6c-9d7e-2f3a4b5c6d7e"
        const val HASH = "3f7a1c9e5b2d8f4a6c0e1b3d5f7a9c2e"

        val EPISODE_PRET = """{"id": "$EPISODE_ID", "channel_id": "$CHANNEL_ID",
            "channel_title": "Les Pieds sur terre", "artwork_hash": "$HASH", "title": "Un récit",
            "description": "…", "published_at": 1709251200000, "duration_ms": 2700000,
            "status": "completed", "size": 43000000, "suffix": "mp3", "content_type": "audio/mpeg",
            "position_ms": 754000, "created_at": 1709251300000}"""

        val EPISODE_SANS_DUREE = """{"id": "$AUTRE_EPISODE_ID", "channel_id": "$CHANNEL_ID",
            "channel_title": "Les Pieds sur terre", "title": "Un autre récit",
            "published_at": 1709164800000, "duration_ms": 0, "status": "downloading",
            "created_at": 1709164900000}"""

        val APERCU = """{"enabled": true, "can_manage": true, "channels": [
            {"id": "$CHANNEL_ID", "url": "https://flux.test/rss", "title": "Les Pieds sur terre",
             "artwork_hash": "$HASH", "status": "completed", "episode_count": 12,
             "created_at": 1, "refreshed_at": 2},
            {"id": "1c7e4d3b-6a5f-4c7d-8e9f-3a4b5c6d7e8f", "url": null, "title": "Flux cassé",
             "status": "error", "error": "fetch_failed", "episode_count": 0, "created_at": 1}
        ]}"""
    }
}
