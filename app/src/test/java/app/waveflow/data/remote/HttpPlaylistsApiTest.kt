package app.waveflow.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les lectures directes des playlists face à un serveur de test qui répond
 * comme `waveflow-server` (`docs/playlists-du-serveur.md`, PL17 à PL23).
 */
@RunWith(RobolectricTestRunner::class)
class HttpPlaylistsApiTest {

    private lateinit var server: MockWebServer
    private val api = HttpPlaylistsApi()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(): String = server.url("/sous/chemin").toString().trimEnd('/')

    @Test
    fun `un lien relatif se rapporte a l'adresse du serveur, sous le meme identifiant d'operation`() = runTest {
        server.enqueue(json(201, """{"id":"s","url":"/share/jeton","track_ids":["$A"]}"""))

        val lien = api.partager(url(), "wfa", "op-1", listOf(A), "Route")

        assertEquals("${url()}/share/jeton", lien)
        val requete = server.takeRequest()
        assertEquals("/sous/chemin/api/v2/shares", requete.path)
        assertEquals("op-1", requete.getHeader("X-WaveFlow-Operation-Id"))
        assertEquals("""{"track_ids":["$A"],"description":"Route"}""", requete.body.readUtf8())
    }

    @Test
    fun `un lien absolu se garde tel quel`() = runTest {
        server.enqueue(json(201, """{"id":"s","url":"https://musique.test/share/jeton"}"""))

        assertEquals("https://musique.test/share/jeton", api.partager(url(), "wfa", "op", listOf(A), null))
    }

    @Test
    fun `un serveur sans adresse publique ne donne pas de lien`() = runTest {
        server.enqueue(json(409, """{"code":"share_address_missing","message":"no public url"}"""))
        server.enqueue(json(201, """{"id":"s","track_ids":["$A"]}"""))

        assertTrue(
            runCatching {
                api.partager(url(), "wfa", "op", listOf(A), null)
            }.exceptionOrNull() is PartageSansAdresse,
        )
        assertTrue(
            runCatching {
                api.partager(url(), "wfa", "op", listOf(A), null)
            }.exceptionOrNull() is PartageSansAdresse,
        )
    }

    @Test
    fun `une page illisible devient une panne du serveur, que les ecrans savent dire`() = runTest {
        val page = "<html><body>Connexion au portail</body></html>"
        repeat(4) { server.enqueue(MockResponse().setResponseCode(200).setBody(page)) }

        val pannes = listOf(
            runCatching { api.intelligentes(url(), "wfa") },
            runCatching { api.intelligente(url(), "wfa", A) },
            runCatching { api.file(url(), "wfa") },
            runCatching { api.partager(url(), "wfa", "op", listOf(A), null) },
        ).map { it.exceptionOrNull() }

        assertTrue(pannes.toString(), pannes.all { it is ServerException.Unexpected })
    }

    @Test
    fun `la file laissee reprend au titre en cours, a sa premiere place`() = runTest {
        server.enqueue(json(200, "null"))
        server.enqueue(
            json(
                200,
                """{"current":"$B","position_ms":61000,"changed_by":"Pixel 8","updated_at":5,"songs":[""" +
                    """{"id":"$A","title":"Aube","duration_ms":1},{"id":"$B","title":"Brume","duration_ms":1},""" +
                    """{"id":"$B","title":"Brume","duration_ms":1}]}""",
            ),
        )

        assertNull(api.file(url(), "wfa"))
        val file = api.file(url(), "wfa")!!

        assertEquals("Pixel 8", file.client)
        assertEquals(1 to 61_000L, file.depart to file.positionDeDepart)
    }

    private fun json(statut: Int, corps: String) = MockResponse().setResponseCode(statut)
        .setHeader("Content-Type", "application/json")
        .setBody(corps)

    private companion object {
        const val A = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val B = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
    }
}
