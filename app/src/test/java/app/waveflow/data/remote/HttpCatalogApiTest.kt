package app.waveflow.data.remote

import android.net.Uri
import app.waveflow.model.StreamRendering
import app.waveflow.playback.estUnFluxDeRadio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * Le client du catalogue face à un serveur de test.
 *
 * Les corps sont ceux relevés sur `waveflow-server` 2.0.0-beta.0 : notamment le
 * fait que les détails sont **aplatis** — `/albums/{id}` renvoie les champs de
 * l'album au premier niveau, avec `songs` à côté, et non un objet imbriqué.
 *
 * Robolectric depuis que le catalogue porte des adresses de pochettes : ce sont
 * des `android.net.Uri`, que `ArtworkUrls` construit sans jamais lever — une
 * JVM nue les rendrait donc toutes nulles, en silence.
 */
@RunWith(RobolectricTestRunner::class)
class HttpCatalogApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: CatalogApi
    private val deLaLecture = HttpCatalogApi.pourLaLecture(ServerHttp(), attente = 2.seconds)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = HttpCatalogApi()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(): String = server.url("/").toString().trimEnd('/')

    private suspend fun echecDe(bloc: suspend () -> Unit): Throwable =
        runCatching { bloc() }.exceptionOrNull()
            ?: throw AssertionError("aucune exception levée")

    /** Les en-têtes arrivent, et le corps se tait bien plus longtemps que l'attente permise. */
    private fun corpsMuet(code: Int, corps: String = TICKET) =
        MockResponse().setResponseCode(code).setBody(corps).setBodyDelay(6, TimeUnit.SECONDS)

    @Test
    fun `un ticket dont le corps se tait est une panne du reseau, sans attendre davantage`() = runBlocking {
        server.enqueue(corpsMuet(200))
        val depart = System.nanoTime()

        val panne = echecDe { deLaLecture.streamTicket(url(), "wfa_1", "t", StreamRendering.ORIGINAL) }

        val dureeMs = (System.nanoTime() - depart) / 1_000_000
        assertTrue("$panne", panne is ServerException.Unreachable)
        assertTrue("$dureeMs ms", dureeMs in 1_900L..5_000L)
    }

    @Test
    fun `un refus dont le corps se tait reste ce refus`() = runBlocking {
        listOf(404, 429).forEach { code ->
            server.enqueue(corpsMuet(code))

            val refus = echecDe { deLaLecture.streamTicket(url(), "wfa_1", "t", StreamRendering.ORIGINAL) }

            assertEquals("$refus", code, (refus as? ServerException.Rejected)?.httpCode)
        }
    }

    @Test
    fun `l'attente du ticket n'ecourte ni les autres appels, ni les tickets des telechargements`() = runBlocking {
        val lent = { corps: String -> MockResponse().setBody(corps).setBodyDelay(3, TimeUnit.SECONDS) }
        server.enqueue(lent("""{"songs":[],"albums":[],"artists":[]}"""))
        server.enqueue(lent(TICKET))

        val _ = deLaLecture.search(url(), "wfa_1", PageDeRecherche("nuit", 50))
        val ticket = api.streamTicket(url(), "wfa_1", "t", StreamRendering.ORIGINAL)

        assertTrue(ticket, "/api/v2/stream/t1" in ticket)
    }

    @Test
    fun `un nom qui ne se resout pas ne retient aucun ticket, meme ceux qui attendent leur place`() = runBlocking {
        // `getAllByName` ne s'interrompt pas : l'appel annulé garde son fil.
        val muet = ServerHttp(
            ServerHttp.defaultClient().newBuilder().dns { nom ->
                Thread.sleep(6_000L)
                throw UnknownHostException(nom)
            }.build(),
        )
        val lecture = HttpCatalogApi.pourLaLecture(muet, attente = 2.seconds)
        val depart = System.nanoTime()

        // Une de plus que les places d'OkHttp vers un même hôte.
        val pannes = List(6) {
            async(Dispatchers.Default) {
                echecDe { lecture.streamTicket("http://musique.test", "wfa_1", "t", StreamRendering.ORIGINAL) }
            }
        }.awaitAll()

        val dureeMs = (System.nanoTime() - depart) / 1_000_000
        assertTrue("$pannes", pannes.all { it is ServerException.Unreachable })
        assertTrue("$dureeMs ms", dureeMs in 1_900L..5_000L)
    }

    @Test
    fun `un ticket n'attend pas derriere les autres appels qu'un reseau muet retient`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if ("stream-ticket" in request.path!!) {
                    MockResponse().setBody(TICKET)
                } else {
                    MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                }
        }
        val http = ServerHttp()
        // Cinq : ce qu'OkHttp laisse partir à la fois vers un même hôte.
        val retenus = List(5) {
            launch(Dispatchers.Default) { echecDe { HttpCatalogApi(http).album(url(), "wfa_1", "a") } }
        }
        repeat(retenus.size) { val _ = server.takeRequest() }

        val ticket = withTimeoutOrNull(5.seconds) {
            HttpCatalogApi.pourLaLecture(http).streamTicket(url(), "wfa_1", "t", StreamRendering.ORIGINAL)
        }
        retenus.forEach { it.cancelAndJoin() }

        assertTrue("$ticket", ticket != null)
    }

    @Test
    fun `un ticket abandonne par l'appelant est une annulation, et non une panne`() = runBlocking {
        listOf(200, 404).forEach { code ->
            server.enqueue(corpsMuet(code))
            // Le corps se lit : le code est arrivé, et l'appel n'attend plus que lui.
            val corpsAttendu = CompletableDeferred<Unit>()
            val lecture = HttpCatalogApi.pourLaLecture(
                ServerHttp().observePar { chaine ->
                    val reponse = chaine.proceed(chaine.request())
                    val source = object : ForwardingSource(reponse.body.source()) {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            corpsAttendu.complete(Unit)
                            return super.read(sink, byteCount)
                        }
                    }
                    val corps = source.buffer().asResponseBody(reponse.body.contentType(), reponse.body.contentLength())
                    reponse.newBuilder().body(corps).build()
                },
                attente = 2.seconds,
            )
            var issue: Throwable? = null
            val demande = launch(Dispatchers.Default) {
                issue = echecDe { lecture.streamTicket(url(), "wfa_1", "t", StreamRendering.ORIGINAL) }
            }
            val lu = withTimeoutOrNull(5.seconds) { corpsAttendu.await() }
            demande.cancelAndJoin()

            assertTrue("$code : le corps se lit", lu != null)

            assertTrue("$code : $issue", issue is CancellationException)
        }
    }

    @Test
    fun `la recherche porte un decalage par sorte, et sa bibliotheque s'il y en a une`() = runTest {
        repeat(2) { server.enqueue(MockResponse().setBody("""{"songs":[],"albums":[],"artists":[]}""")) }

        api.search(url(), "wfa_1", PageDeRecherche("nuit d'été", 50, "b1", titres = 100, albums = 7, artistes = 3))
        api.search(url(), "wfa_1", PageDeRecherche("nuit", 50))

        val filtree = server.takeRequest().requestUrl!!
        assertEquals("/api/v2/search", filtree.encodedPath)
        val valeurs = filtree.queryParameterNames.associateWith(filtree::queryParameter)
        assertEquals(
            mapOf(
                "q" to "nuit d'été",
                "limit" to "50",
                "song_offset" to "100",
                "album_offset" to "7",
                "artist_offset" to "3",
                "library_id" to "b1",
            ),
            valeurs,
        )
        assertNull(server.takeRequest().requestUrl!!.queryParameter("library_id"))
    }

    @Test
    fun `la recherche rend les trois sortes, authentifiee`() = runTest {
        server.enqueue(MockResponse().setBody(SEARCH_BODY))

        val trouve = api.search(url(), "wfa_1", PageDeRecherche("aurore", 50))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("Bearer wfa_1", request.getHeader("Authorization"))

        assertEquals(listOf("Première Lueur"), trouve.songs.map { it.title })
        assertEquals(2, trouve.albums.size)
        assertEquals("Nuit Blanche", trouve.albums[0].title)
        assertEquals("Aurore", trouve.albums[0].artist)
        assertEquals("f7ba66f7-dfae-4e86-b1e1-f356f4c092b7", trouve.albums[0].artistId)
        // `year` est nul sur ces fichiers : le champ doit rester facultatif.
        assertNull(trouve.albums[0].year)
        assertEquals("Aurore", trouve.artists[0].name)
        assertEquals(2, trouve.artists[0].albumCount)
    }

    @Test
    fun `les radios se lisent d'un seul tenant, adresse du flux telle quelle`() = runTest {
        // docs/radios.md : la liste n'est pas paginée ; l'adresse du flux est
        // celle que l'utilisateur a tapée, en clair s'il l'a voulu (D4) ; seule
        // l'image passe par le serveur (D3).
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {"id": "r-1", "name": "Radio Aurore", "stream_url": "http://flux.example/aurore.mp3",
                   "homepage_url": "https://aurore.example", "image_url": "https://aurore.example/logo.png",
                   "artwork_hash": "hash-radio", "created_at": 1765300000000, "updated_at": 1765300000000},
                  {"id": "r-2", "name": "Radio Nuit", "stream_url": "https://flux.example/nuit",
                   "homepage_url": null, "image_url": null, "artwork_hash": null,
                   "created_at": 1765300000000, "updated_at": 1765300000000}
                ]
                """.trimIndent(),
            ),
        )

        val radios = api.radioStations(url(), "wfa_1")

        val request = server.takeRequest()
        assertEquals("/api/v2/radio-stations", request.path)
        assertEquals("Bearer wfa_1", request.getHeader("Authorization"))
        assertEquals(listOf("Radio Aurore", "Radio Nuit"), radios.map { it.name })
        assertEquals("http://flux.example/aurore.mp3", radios[0].streamUrl)
        assertEquals("${url()}/api/v2/artwork/hash-radio", radios[0].artworkUri.toString())
        assertNull("sans hachage, aucune adresse d'image", radios[1].artworkUri)
    }

    @Test
    fun `une station dont l'adresse n'est pas http ou https absolue est ecartee`() = runTest {
        // D4 : une réponse altérée en route ne fait lire par la chaîne du
        // serveur ni une adresse locale, ni un marqueur de piste.
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {"id": "r-1", "name": "Fichier", "stream_url": "file:///sdcard/Music/a.mp3"},
                  {"id": "r-2", "name": "Contenu", "stream_url": "content://media/external/audio/media/1"},
                  {"id": "r-3", "name": "Piste", "stream_url": "waveflow://track/c07f8d98"},
                  {"id": "r-4", "name": "Relative", "stream_url": "/flux/nuit"},
                  {"id": "r-5", "name": "Radio Nuit", "stream_url": "https://flux.example/nuit"}
                ]
                """.trimIndent(),
            ),
        )

        val radios = api.radioStations(url(), "wfa_1")

        assertEquals(listOf("Radio Nuit"), radios.map { it.name })
        assertEquals("https://flux.example/nuit", radios.single().streamUrl)
    }

    @Test
    fun `une adresse que tolere OkHttp part au lecteur telle qu'il l'a lue`() = runTest {
        // D4 : la chaîne brute, le lecteur ne saurait pas l'ouvrir — blancs
        // gardés dans le schéma par `Uri.parse`, hôte qui ne suit pas `//`.
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {"id": "r-1", "name": "Blancs", "stream_url": " \u00A0https://flux.example/nuit\t"},
                  {"id": "r-2", "name": "Sans barres", "stream_url": "https:flux.example/nuit"},
                  {"id": "r-3", "name": "Trois barres", "stream_url": "https:///flux.example/nuit"},
                  {"id": "r-4", "name": "Capitales", "stream_url": "HTTPS://flux.example/nuit"}
                ]
                """.trimIndent(),
            ),
        )

        val radios = api.radioStations(url(), "wfa_1")

        radios.forEach { radio ->
            assertEquals(radio.name, "https://flux.example/nuit", radio.streamUrl)
            assertTrue(radio.name, estUnFluxDeRadio(Uri.parse(radio.streamUrl)))
            assertEquals(radio.name, "flux.example", Uri.parse(radio.streamUrl).host)
        }
        assertEquals(4, radios.size)
    }

    @Test
    fun `le detail d'un album est aplati et ses morceaux ordonnes`() = runTest {
        server.enqueue(MockResponse().setBody(ALBUM_DETAIL_BODY))

        val detail = api.album(url(), "wfa_1", "1daf991a")

        assertEquals("/api/v2/albums/1daf991a", server.takeRequest().path)
        assertEquals("Nuit Blanche", detail.album.title)
        assertEquals("Aurore", detail.album.artist)
        // Le corps les donne dans le désordre : c'est le numéro de piste qui
        // fait foi, pas l'ordre d'arrivée.
        assertEquals(listOf("Première Lueur", "Ciel Bas", "Aube Grise"), detail.songs.map { it.title })
        assertEquals(3030L, detail.songs[0].durationMs)
    }

    @Test
    fun `un morceau sans numero de piste passe apres les autres`() = runTest {
        server.enqueue(MockResponse().setBody(ALBUM_WITHOUT_TRACK_NUMBERS))

        val detail = api.album(url(), "wfa_1", "album")

        assertEquals(listOf("Avec numéro", "Sans numéro"), detail.songs.map { it.title })
    }

    @Test
    fun `le detail d'un artiste porte ses albums et pas de compte`() = runTest {
        server.enqueue(MockResponse().setBody(ARTIST_DETAIL_BODY))

        val detail = api.artist(url(), "wfa_1", "f7ba66f7")

        assertEquals("/api/v2/artists/f7ba66f7", server.takeRequest().path)
        assertEquals("Aurore", detail.artist.name)
        // Le serveur ne le renvoie pas sur ce chemin : ne rien inventer.
        assertNull(detail.artist.albumCount)
        assertEquals(listOf("Nuit Blanche", "Second Souffle"), detail.albums.map { it.title })
    }

    @Test
    fun `un identifiant est encode et ne peut pas designer un autre point d'API`() = runTest {
        // L'identifiant vient d'une réponse serveur ou d'un argument de
        // navigation : interpolé dans le chemin, un `/` qui s'y glisserait
        // pointerait ailleurs.
        server.enqueue(MockResponse().setBody(ALBUM_DETAIL_BODY))

        api.album(url(), "wfa_1", "../artists/autre")

        assertEquals(
            "/api/v2/albums/..%2Fartists%2Fautre",
            server.takeRequest().path,
        )
    }

    @Test
    fun `le hachage de pochette devient une adresse, sur toutes les entites`() = runTest {
        // Les albums et les artistes d'une recherche, le détail d'un album et
        // ses pistes : chacun porte son propre `artwork_hash`, et chacun doit le
        // voir devenir une adresse.
        server.enqueue(
            MockResponse().setBody("""{"songs":[],"albums":$ALBUMS_WITH_ARTWORK,"artists":$ARTISTS_WITH_ARTWORK}"""),
        )
        server.enqueue(MockResponse().setBody(ALBUM_DETAIL_WITH_ARTWORK))

        val trouve = api.search(url(), "wfa_1", PageDeRecherche("aurore", 50))
        val albums = trouve.albums
        assertEquals("${url()}/api/v2/artwork/hash-album", albums[0].artworkUri.toString())
        // Le second n'en a pas : aucune adresse, pas une adresse vers un 404.
        assertNull(albums[1].artworkUri)

        assertEquals("${url()}/api/v2/artwork/hash-artiste", trouve.artists[0].artworkUri.toString())

        val detail = api.album(url(), "wfa_1", "1daf991a")
        assertEquals("${url()}/api/v2/artwork/hash-album", detail.album.artworkUri.toString())
        assertEquals("${url()}/api/v2/artwork/hash-piste", detail.songs[0].artworkUri.toString())
    }

    @Test
    fun `le detail d'un artiste porte les pochettes de ses albums`() = runTest {
        server.enqueue(MockResponse().setBody(ARTIST_DETAIL_WITH_ARTWORK))

        val detail = api.artist(url(), "wfa_1", "f7ba66f7")
        assertEquals("${url()}/api/v2/artwork/hash-artiste", detail.artist.artworkUri.toString())
        assertEquals("${url()}/api/v2/artwork/hash-album", detail.albums[0].artworkUri.toString())
    }

    @Test
    fun `le ticket de diffusion devient une URL absolue`() = runTest {
        server.enqueue(MockResponse().setBody(TICKET_BODY))

        val streamUrl = api.streamTicket(url(), "wfa_1", "c07f8d98", StreamRendering.ORIGINAL)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v2/tracks/c07f8d98/stream-ticket", request.path)
        assertEquals("Bearer wfa_1", request.getHeader("Authorization"))

        assertEquals("${url()}/api/v2/stream/VkdLrczM", streamUrl)
    }

    @Test
    fun `un ticket redirige vers une page qui repond reste un catalogue illisible`() = runTest {
        // Le ticket suit encore les redirections, à dessein (décision du
        // 09/12, #150) : rien n'y fuit. Le corps envoyé est `{}`, et OkHttp
        // retire `Authorization` d'une redirection vers un autre hôte. Suivie
        // vers la page de connexion d'un relais, la redirection rend une page
        // qui n'est pas un ticket : l'échec se lit en catalogue illisible. Le
        // lecteur, qui ne cherche que `Unreachable` parmi les causes, le range
        // en piste illisible, et non en serveur injoignable.
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/connexion"))
        server.enqueue(MockResponse().setBody("<html>Connexion</html>"))

        val error = echecDe { api.streamTicket(url(), "wfa_1", "c07f8d98", StreamRendering.ORIGINAL) }

        assertTrue(error.toString(), error is ServerException.Unexpected)
        assertTrue(error.toString(), error !is ServerException.Redirected)
        assertTrue(error.message.orEmpty(), error.message.orEmpty().startsWith("Catalogue illisible"))
        assertEquals("POST", server.takeRequest().method)
        assertEquals("la redirection est suivie", "/connexion", server.takeRequest().path)
    }

    @Test
    fun `le prefixe de proxy est conserve dans l'URL de diffusion`() = runTest {
        // Le serveur rend `/api/v2/stream/…` sans savoir qu'un proxy le préfixe.
        // Résoudre ce chemin contre la racine effacerait le préfixe, et l'URL
        // n'atteindrait plus le serveur.
        server.enqueue(MockResponse().setBody(TICKET_BODY))

        val streamUrl = api.streamTicket("${url()}/musique", "wfa_1", "c07f8d98", StreamRendering.ORIGINAL)

        assertEquals("${url()}/musique/api/v2/stream/VkdLrczM", streamUrl)
    }

    @Test
    fun `un ticket en reference reseau est refuse`() = runTest {
        // `//hôte/…` emprunte le schéma courant et change d'hôte sans en avoir
        // l'air : la lecture partirait ailleurs que sur le serveur où
        // l'utilisateur s'est authentifié.
        server.enqueue(
            MockResponse().setBody("""{"url":"//ailleurs.test/api/v2/stream/x","expires_at":0}"""),
        )

        val error = echecDe { api.streamTicket(url(), "wfa_1", "c07f8d98", StreamRendering.ORIGINAL) }

        assertTrue(error.toString(), error is ServerException.Unexpected)
    }

    @Test
    fun `un ticket en URL complete est refuse`() = runTest {
        // Même conclusion par un autre chemin : le contrat est un chemin du
        // serveur, pas une URL qu'il choisirait librement.
        server.enqueue(
            MockResponse().setBody(
                """{"url":"https://ailleurs.test/api/v2/stream/x","expires_at":0}""",
            ),
        )

        val error = echecDe { api.streamTicket(url(), "wfa_1", "c07f8d98", StreamRendering.ORIGINAL) }

        assertTrue(error.toString(), error is ServerException.Unexpected)
    }

    @Test
    fun `un rendu transcode s'ajoute a l'URL de diffusion`() = runTest {
        // Le ticket ne porte pas le rendu : c'est l'URL rendue qui le dit au
        // serveur, au moment où le lecteur l'ouvre.
        server.enqueue(MockResponse().setBody(TICKET_BODY))

        val streamUrl = api.streamTicket(url(), "wfa_1", "c07f8d98", StreamRendering("opus", 96))

        assertEquals("${url()}/api/v2/stream/VkdLrczM?format=opus&bitrate=96", streamUrl)
    }

    @Test
    fun `un decalage s'ajoute a l'URL d'un transcodage`() = runTest {
        // Un transcodage en direct n'a pas de plages : c'est par cet instant
        // qu'on s'y déplace.
        server.enqueue(MockResponse().setBody(TICKET_BODY))

        val streamUrl = api.streamTicket(
            url(),
            "wfa_1",
            "c07f8d98",
            StreamRendering("opus", 96),
            offsetMs = 133_000L,
        )

        assertEquals("${url()}/api/v2/stream/VkdLrczM?format=opus&bitrate=96&offset_ms=133000", streamUrl)
    }

    @Test
    fun `l'original ne recoit jamais de decalage`() = runTest {
        // Le serveur le refuserait en 422 : l'original se déplace par plages.
        server.enqueue(MockResponse().setBody(TICKET_BODY))

        val streamUrl = api.streamTicket(
            url(),
            "wfa_1",
            "c07f8d98",
            StreamRendering.ORIGINAL,
            offsetMs = 133_000L,
        )

        assertEquals("${url()}/api/v2/stream/VkdLrczM", streamUrl)
    }

    @Test
    fun `un jeton refuse remonte comme tel`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"code":"unauthorized","message":"Authentication failed"}"""),
        )

        val error = echecDe { api.album(url(), "wfa_perime", "1daf991a") }

        assertTrue(error.toString(), error is ServerException.Unauthorized)
    }

    @Test
    fun `un catalogue illisible est signale comme inattendu`() = runTest {
        server.enqueue(MockResponse().setBody("""{"pas":"un album"}"""))

        val error = echecDe { api.album(url(), "wfa_1", "1daf991a") }

        assertTrue(error.toString(), error is ServerException.Unexpected)
    }

    @Test
    fun `les champs inconnus du catalogue ne cassent rien`() = runTest {
        server.enqueue(MockResponse().setBody(SEARCH_BODY_WITH_EXTRAS))

        assertEquals(2, api.search(url(), "wfa_1", PageDeRecherche("aurore", 50)).albums.size)
    }

    private companion object {
        const val TICKET = """{"url":"/api/v2/stream/t1","expires_at":0}"""

        val ALBUMS_BODY = """
            [
              {
                "id": "1daf991a-5f98-4b02-a885-fb64a664d308",
                "library_id": "ad75e269-f5b6-4960-b90f-c940008ce014",
                "title": "Nuit Blanche",
                "artist": "Aurore",
                "artist_id": "f7ba66f7-dfae-4e86-b1e1-f356f4c092b7",
                "artwork_hash": null,
                "year": null,
                "created_at": 1786372969163,
                "starred_at": null,
                "user_rating": null,
                "play_count": 0,
                "last_played_at": null
              },
              {
                "id": "ecbc899a-5d7b-41a0-aabf-5c594e77591b",
                "library_id": "ad75e269-f5b6-4960-b90f-c940008ce014",
                "title": "Second Souffle",
                "artist": "Aurore",
                "artist_id": "f7ba66f7-dfae-4e86-b1e1-f356f4c092b7",
                "artwork_hash": null,
                "year": 2024,
                "created_at": 1786372969163,
                "starred_at": null,
                "user_rating": null,
                "play_count": 0,
                "last_played_at": null
              }
            ]
        """.trimIndent()

        val ARTISTS_BODY = """
            [
              {
                "id": "f7ba66f7-dfae-4e86-b1e1-f356f4c092b7",
                "library_id": "ad75e269-f5b6-4960-b90f-c940008ce014",
                "name": "Aurore",
                "artwork_hash": null,
                "starred_at": null,
                "user_rating": null,
                "album_count": 2
              }
            ]
        """.trimIndent()

        val SEARCH_BODY = """
            {
              "songs": [
                {
                  "id": "c1", "library_id": "l", "album_id": "a",
                  "title": "Première Lueur", "album": "Nuit Blanche", "artist": "Aurore",
                  "track": 1, "duration_ms": 3030, "suffix": "mp3", "size": 1,
                  "created_at": 0
                }
              ],
              "albums": $ALBUMS_BODY,
              "artists": $ARTISTS_BODY
            }
        """.trimIndent()

        val SEARCH_BODY_WITH_EXTRAS = SEARCH_BODY.replace(
            "\"play_count\": 0,",
            "\"play_count\": 0, \"nouveaute\": {\"a\": 1},",
        )

        /** Les morceaux sont volontairement donnés dans le désordre. */
        val ALBUM_DETAIL_BODY = """
            {
              "id": "1daf991a-5f98-4b02-a885-fb64a664d308",
              "library_id": "ad75e269-f5b6-4960-b90f-c940008ce014",
              "title": "Nuit Blanche",
              "artist": "Aurore",
              "artist_id": "f7ba66f7-dfae-4e86-b1e1-f356f4c092b7",
              "year": null,
              "songs": [
                {
                  "id": "c3", "library_id": "l", "album_id": "a",
                  "title": "Aube Grise", "album": "Nuit Blanche", "artist": "Aurore",
                  "track": 3, "duration_ms": 3030, "suffix": "mp3", "size": 1,
                  "created_at": 0
                },
                {
                  "id": "c1", "library_id": "l", "album_id": "a",
                  "title": "Première Lueur", "album": "Nuit Blanche", "artist": "Aurore",
                  "track": 1, "duration_ms": 3030, "suffix": "mp3", "size": 1,
                  "created_at": 0
                },
                {
                  "id": "c2", "library_id": "l", "album_id": "a",
                  "title": "Ciel Bas", "album": "Nuit Blanche", "artist": "Aurore",
                  "track": 2, "duration_ms": 3030, "suffix": "mp3", "size": 1,
                  "created_at": 0
                }
              ]
            }
        """.trimIndent()

        val ALBUM_WITHOUT_TRACK_NUMBERS = """
            {
              "id": "a", "library_id": "l", "title": "Sans ordre",
              "songs": [
                {
                  "id": "s2", "library_id": "l", "title": "Sans numéro",
                  "duration_ms": 1000, "suffix": "mp3", "size": 1, "created_at": 0
                },
                {
                  "id": "s1", "library_id": "l", "title": "Avec numéro",
                  "track": 1, "duration_ms": 1000, "suffix": "mp3", "size": 1,
                  "created_at": 0
                }
              ]
            }
        """.trimIndent()

        /** Un album avec pochette, un sans : les deux cas dans une même page. */
        val ALBUMS_WITH_ARTWORK = """
            [
              {
                "id": "1daf991a", "library_id": "l", "title": "Nuit Blanche",
                "artist": "Aurore", "artwork_hash": "hash-album",
                "created_at": 0, "play_count": 0
              },
              {
                "id": "ecbc899a", "library_id": "l", "title": "Second Souffle",
                "artist": "Aurore", "artwork_hash": null,
                "created_at": 0, "play_count": 0
              }
            ]
        """.trimIndent()

        /**
         * Un artiste avec pochette.
         *
         * Le serveur n'en produit aucun aujourd'hui — son scanner ne peuple pas
         * `artist.artwork_hash` — mais la colonne existe, la requête la
         * sélectionne, et la route artwork autorise déjà un hachage porté par un
         * artiste. Figer l'absence ici ferait échouer ce test le jour où le
         * scanner s'y met, pour un comportement pourtant juste.
         */
        val ARTISTS_WITH_ARTWORK = """
            [
              {
                "id": "f7ba66f7", "library_id": "l", "name": "Aurore",
                "artwork_hash": "hash-artiste", "album_count": 2
              }
            ]
        """.trimIndent()

        val ALBUM_DETAIL_WITH_ARTWORK = """
            {
              "id": "1daf991a", "library_id": "l", "title": "Nuit Blanche",
              "artist": "Aurore", "artwork_hash": "hash-album",
              "songs": [
                {
                  "id": "c1", "library_id": "l", "title": "Première Lueur",
                  "track": 1, "duration_ms": 3030, "suffix": "mp3", "size": 1,
                  "artwork_hash": "hash-piste", "created_at": 0
                }
              ]
            }
        """.trimIndent()

        val ARTIST_DETAIL_WITH_ARTWORK = """
            {
              "id": "f7ba66f7", "library_id": "l", "name": "Aurore",
              "artwork_hash": "hash-artiste",
              "albums": [
                {
                  "id": "1daf991a", "library_id": "l", "title": "Nuit Blanche",
                  "artwork_hash": "hash-album", "created_at": 0, "play_count": 0
                }
              ]
            }
        """.trimIndent()

        /** L'URL est relative au serveur, c'est ce que rend `stream-ticket`. */
        val TICKET_BODY = """
            {"url": "/api/v2/stream/VkdLrczM", "expires_at": 1786395364096}
        """.trimIndent()

        val ARTIST_DETAIL_BODY = """
            {
              "id": "f7ba66f7-dfae-4e86-b1e1-f356f4c092b7",
              "library_id": "ad75e269-f5b6-4960-b90f-c940008ce014",
              "name": "Aurore",
              "artwork_hash": null,
              "albums": [
                {
                  "id": "1daf991a", "library_id": "l", "title": "Nuit Blanche",
                  "artist": "Aurore", "created_at": 0, "play_count": 0
                },
                {
                  "id": "ecbc899a", "library_id": "l", "title": "Second Souffle",
                  "artist": "Aurore", "created_at": 0, "play_count": 0
                }
              ]
            }
        """.trimIndent()
    }
}
