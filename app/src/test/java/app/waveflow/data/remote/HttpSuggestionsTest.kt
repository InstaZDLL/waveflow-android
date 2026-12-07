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
 * Ce que la suggestion du jour demande au catalogue (S19 à S21 de
 * `docs/suggestion-du-jour.md`), face à un serveur de test.
 *
 * Les corps suivent les réponses de `waveflow-server` relevées à `8ff95071` :
 * un mix et le détail d'une piste aplatissent leurs champs, les pistes sont des
 * `SongItem` qui portent `artist_id` et `created_at` en millisecondes. Une
 * 404 n'est pas une panne : le serveur n'a rien à offrir.
 */
@RunWith(RobolectricTestRunner::class)
class HttpSuggestionsTest {

    private lateinit var server: MockWebServer
    private val api: CatalogApi = HttpCatalogApi()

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

    private fun introuvable() = MockResponse()
        .setResponseCode(404)
        .setBody("""{"code":"not_found","message":"Not found"}""")

    @Test
    fun `le mix du jour dit son jour, et ses pistes leur artiste et leur ajout`() = runTest {
        server.enqueue(MockResponse().setBody(MIX_BODY))

        val pistes = api.mix(url(), "wfa_1", "never-played", limit = 20, utcOffsetMinutes = 60)

        val requete = server.takeRequest()
        assertEquals("/api/v2/mixes/never-played?limit=20&utc_offset_minutes=60", requete.path)
        assertEquals("Bearer wfa_1", requete.getHeader("Authorization"))
        assertEquals(listOf("t-1"), pistes.map { it.id })
        assertEquals("ar-1", pistes.single().artistId)
        assertEquals(1_757_000_000_000L, pistes.single().addedAtMs)
    }

    @Test
    fun `un mix sans piste est vide, et non une panne`() = runTest {
        server.enqueue(introuvable())

        assertEquals(emptyList<Any>(), api.mix(url(), "wfa_1", "never-played", 20, 0))
    }

    @Test
    fun `les voisines d'une piste inconnue sont vides`() = runTest {
        server.enqueue(MockResponse().setBody("[$SONG_BODY]"))
        server.enqueue(introuvable())

        assertEquals(listOf("t-1"), api.similarSongs(url(), "wfa_1", "t-9", 20).map { it.id })
        assertEquals("/api/v2/similar-songs/t-9?limit=20", server.takeRequest().path)
        assertEquals(emptyList<Any>(), api.similarSongs(url(), "wfa_1", "t-perdue", 20))
    }

    @Test
    fun `le detail d'une piste se lit, et une piste inconnue est nulle`() = runTest {
        server.enqueue(MockResponse().setBody(TRACK_DETAIL_BODY))
        server.enqueue(introuvable())

        assertEquals("Ailleurs", api.track(url(), "wfa_1", "t-1")?.title)
        assertEquals("/api/v2/tracks/t-1", server.takeRequest().path)
        assertNull(api.track(url(), "wfa_1", "t-perdue"))
    }

    @Test
    fun `une erreur du serveur n'est pas une piste inconnue`() = runTest {
        // S22 : elle remonte, et le tirage ne s'épinglera pas.
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"code":"unavailable","message":"Down"}"""))

        val erreur = runCatching { api.track(url(), "wfa_1", "t-1") }.exceptionOrNull()

        assertTrue(erreur.toString(), erreur is ServerException)
    }

    @Test
    fun `un identifiant qui sortirait de sa route n'est pas demande`() = runTest {
        assertNull(api.track(url(), "wfa_1", "../users"))
        assertEquals(emptyList<Any>(), api.similarSongs(url(), "wfa_1", "a/b", 20))
        assertEquals(0, server.requestCount)
    }

    private companion object {
        val SONG_BODY = """
            {"id":"t-1","library_id":"lib-1","album_id":"al-1","title":"Ailleurs","album":"Bleu",
             "artist":"Nina Simone","artist_id":"ar-1","duration_ms":245000,"suffix":"flac",
             "size":1,"full_hash":"h","created_at":1757000000000,"play_count":0,"artists":[]}
        """.trimIndent()

        val MIX_BODY = """
            {"id":"never-played","kind":"never_played","genre":null,"decade":null,"track_count":1,
             "artwork_hashes":[],"songs":[$SONG_BODY]}
        """.trimIndent()

        val TRACK_DETAIL_BODY = SONG_BODY.replace("\"artists\":[]", "\"artists\":[],\"relative_path\":\"Bleu/01.flac\"")
    }
}
