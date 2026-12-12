package app.waveflow.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import app.waveflow.model.RadioStation
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Une station dont l'adresse est une liste `.pls` ou `.m3u`
 * (`docs/radios.md`, D18), lue par la vraie source des radios face à une
 * station factice.
 */
@RunWith(RobolectricTestRunner::class)
class ListesDesStationsTest {

    private lateinit var station: MockWebServer
    private val requetes: MutableList<RecordedRequest> = CopyOnWriteArrayList()

    /** Ce que la station répond, par chemin ; 404 pour le reste. */
    private val reponses = mutableMapOf<String, MockResponse>()

    @Before
    fun setUp() {
        station = MockWebServer()
        station.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requetes += request
                return reponses[request.requestUrl!!.encodedPath] ?: MockResponse().setResponseCode(HTTP_NOT_FOUND)
            }
        }
        station.start()
    }

    @After
    fun tearDown() {
        station.shutdown()
    }

    private fun adresse(chemin: String) = station.url(chemin).toString()

    private fun element(chemin: String): MediaItem =
        RadioStation(id = "4", name = "Station", streamUrl = adresse(chemin), artworkUri = null).toMediaItem()

    private fun texte(corps: String) = MockResponse().setHeader("Content-Type", "audio/x-scpls").setBody(corps)

    private fun cheminsDemandes() = requetes.map { it.requestUrl!!.encodedPath }

    // --- Ce qui est une liste ---

    @Test
    fun `une liste se reconnait au suffixe de son chemin, sans tenir compte de la casse`() {
        assertTrue(estUneListe("http://radio.example/ecoute.pls".toUri()))
        assertTrue(estUneListe("https://radio.example/ECOUTE.M3U?jeton=1".toUri()))
        assertFalse(estUneListe("http://radio.example/stream".toUri()))
        assertFalse(estUneListe("http://radio.example/direct.m3u8".toUri()))
        assertFalse(
            "le suffixe compte dans le chemin, pas la requête",
            estUneListe("http://radio.example/flux?f=.pls".toUri()),
        )
    }

    @Test
    fun `une station qui n'est pas une liste n'est jamais sondee`() {
        // D14 : une station en /stream n'ouvre son flux qu'une fois.
        val item = element("/stream")

        assertSame(item, item.depuisSaListe(fluxDesRadios()))
        assertEquals(emptyList<String>(), cheminsDemandes())
    }

    // --- Ce qui s'y lit ---

    @Test
    fun `un PLS donne sa premiere entree dans l'ordre des numeros`() {
        val texte = """
            [playlist]
            NumberOfEntries=2
            File2=http://secours.example/flux
            Title1=Principal
            File1=http://principal.example/flux
            Version=2
        """.trimIndent()

        assertEquals("http://principal.example/flux", premiereAdresseDe(texte, BASE)?.toString())
    }

    @Test
    fun `un PLS ecarte une entree sans adresse`() {
        // `File1=` vide se résoudrait en l'adresse de la liste elle-même.
        val pls = "[playlist]\nFile1=\nFile2=http://radio.example/b\n"

        assertEquals("http://radio.example/b", premiereAdresseDe(pls, BASE).toString())
    }

    @Test
    fun `un M3U donne sa premiere ligne qui n'est pas un commentaire`() {
        val texte = "#EXTM3U\n#EXTINF:-1,Station\n\nhttps://radio.example/flux.mp3\nhttp://autre.example/\n"

        assertEquals("https://radio.example/flux.mp3", premiereAdresseDe(texte, BASE)?.toString())
    }

    @Test
    fun `une entree qui n'est pas http ni https est ecartee`() {
        // D4 : une adresse locale ou un marqueur de piste ne mène pas à la
        // source des radios.
        val texte = "rtsp://radio.example/flux\nfile:///sdcard/a.mp3\nwaveflow://piste/1\nhttp://radio.example/flux\n"

        assertEquals("http://radio.example/flux", premiereAdresseDe(texte, BASE)?.toString())
    }

    @Test
    fun `une entree relative se lit par rapport a la liste`() {
        assertEquals("http://radio.example/direct/flux.aac", premiereAdresseDe("flux.aac\n", BASE)?.toString())
    }

    @Test
    fun `une liste sans entree jouable ne donne rien`() {
        assertNull(premiereAdresseDe("[playlist]\nNumberOfEntries=0\n", BASE))
    }

    // --- La lecture par la session ---

    @Test
    fun `la station joue la premiere adresse de sa liste, sous son identite`() {
        reponses["/ecoute.pls"] = texte("[playlist]\nFile1=${adresse("/flux")}\n")
        val item = element("/ecoute.pls")

        val jouable = item.depuisSaListe(fluxDesRadios())

        assertEquals(adresse("/flux"), jouable.localConfiguration?.uri.toString())
        assertEquals(item.mediaId, jouable.mediaId)
        assertEquals(item.mediaMetadata, jouable.mediaMetadata)
        assertEquals("la liste seule, pas le flux", listOf("/ecoute.pls"), cheminsDemandes())
    }

    @Test
    fun `la liste ne recoit ni jeton ni cookie, et une redirection est suivie`() {
        // D5, D7 : la même source que le flux.
        reponses["/ecoute.m3u"] = MockResponse().setResponseCode(HTTP_FOUND).setHeader("Location", "/autre/vraie.m3u")
        reponses["/autre/vraie.m3u"] = texte("flux.ogg\n")

        val jouable = element("/ecoute.m3u").depuisSaListe(fluxDesRadios())

        // L'entrée relative se lit par rapport à l'adresse après la redirection.
        assertEquals(adresse("/autre/flux.ogg"), jouable.localConfiguration?.uri.toString())
        requetes.forEach { requete ->
            assertNull(requete.getHeader("Authorization"))
            assertNull(requete.getHeader("Cookie"))
        }
    }

    @Test
    fun `la liste suit une redirection de http vers https`() {
        // D7 : la source de Media3 la refuse par défaut. Au bout, un port qui
        // relève le premier octet reçu : 0x16 ouvre une poignée de main TLS.
        val portTls = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val premierOctet = CompletableFuture<Int>()
        thread(isDaemon = true) {
            runCatching {
                portTls.accept().use { liaison ->
                    liaison.soTimeout = DELAI_MS.toInt()
                    premierOctet.complete(liaison.getInputStream().read())
                }
            }.onFailure { premierOctet.completeExceptionally(it) }
        }
        reponses["/ecoute.pls"] = MockResponse()
            .setResponseCode(HTTP_FOUND)
            .setHeader("Location", "https://127.0.0.1:${portTls.localPort}/ecoute.pls")
        val item = element("/ecoute.pls")

        portTls.use {
            val jouable = item.depuisSaListe(fluxDesRadios())

            assertEquals(TLS_POIGNEE_DE_MAIN, premierOctet.get(DELAI_MS, TimeUnit.MILLISECONDS))
            assertSame("la poignée de main échoue : la station reste telle quelle", item, jouable)
        }
    }

    @Test
    fun `une liste qui est elle-meme du HLS se joue en HLS, sous sa propre adresse`() {
        // D24 : ses entrées sont des segments, qui ne se jouent pas seuls, et
        // son suffixe ne dit pas à Media3 que c'est du HLS.
        reponses["/direct.m3u"] = texte(
            "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:40\n#EXTINF:2.0,\nseg40.ts\n",
        )
        val item = element("/direct.m3u")

        val jouable = item.depuisSaListe(fluxDesRadios())

        assertEquals(adresse("/direct.m3u"), jouable.localConfiguration?.uri.toString())
        assertEquals(MimeTypes.APPLICATION_M3U8, jouable.localConfiguration?.mimeType)
        assertEquals(item.mediaId, jouable.mediaId)
        assertEquals("la liste seule, pas ses segments", listOf("/direct.m3u"), cheminsDemandes())
    }

    @Test
    fun `une liste qui renvoie a une liste est lue a son tour`() {
        reponses["/a.pls"] = texte("[playlist]\nFile1=${adresse("/b.m3u")}\n")
        reponses["/b.m3u"] = texte("${adresse("/flux")}\n")

        val jouable = element("/a.pls").depuisSaListe(fluxDesRadios())

        assertEquals(adresse("/flux"), jouable.localConfiguration?.uri.toString())
    }

    @Test
    fun `une liste qui renvoie a elle-meme s'arrete a trois lectures`() {
        reponses["/boucle.m3u"] = texte("${adresse("/boucle.m3u")}\n")
        val item = element("/boucle.m3u")

        assertSame(item, item.depuisSaListe(fluxDesRadios()))
        assertEquals(List(3) { "/boucle.m3u" }, cheminsDemandes())
    }

    @Test
    fun `une liste injoignable laisse la station telle quelle`() {
        val item = element("/absente.pls")

        assertSame(item, item.depuisSaListe(fluxDesRadios()))
    }

    @Test
    fun `une source qui leve autre chose qu'une erreur d'entree-sortie laisse la station telle quelle`() {
        val sources = DataSource.Factory {
            object : DataSource {
                override fun addTransferListener(transferListener: TransferListener) = Unit

                override fun open(dataSpec: DataSpec): Long = error("source en panne")

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = null

                override fun close() = Unit
            }
        }
        val item = element("/ecoute.pls")

        assertSame(item, item.depuisSaListe(sources))
    }

    @Test
    fun `seuls les 64 premiers Kio d'une liste sont lus`() {
        // Une adresse en .m3u qui serait un flux sans fin ne fait pas attendre
        // la session : l'adresse placée au-delà n'est pas lue.
        val bourrage = "#" + "x".repeat(TAILLE_LIGNE) + "\n"
        val corps = Buffer().apply {
            repeat(LIGNES_DE_BOURRAGE) { writeUtf8(bourrage) }
            writeUtf8("${adresse("/flux")}\n")
        }
        reponses["/sans-fin.m3u"] = MockResponse().setHeader("Content-Type", "audio/x-mpegurl").setBody(corps)
        val item = element("/sans-fin.m3u")

        assertSame(item, item.depuisSaListe(fluxDesRadios()))
    }

    @Test
    fun `une adresse coupee par la limite de 64 Kio est ecartee`() {
        // Coupée après « /flux », « …/flux.mp3 » serait une autre adresse
        // valide, que la station sert aussi : la ligne inachevée est écartée.
        val entree = "${adresse("/flux.mp3")}\n"
        val coupe = entree.indexOf("/flux") + "/flux".length
        val corps = "#".repeat(TAILLE_MAX - coupe - 1) + "\n" + entree
        reponses["/longue.m3u"] = MockResponse().setHeader("Content-Type", "audio/x-mpegurl").setBody(corps)
        reponses["/flux"] = texte("autre chose")
        val item = element("/longue.m3u")

        assertSame(item, item.depuisSaListe(fluxDesRadios()))
    }

    @Test
    fun `une liste coupee par la limite garde ses lignes finies par un retour chariot`() {
        // Des fins de ligne en \r seul : l'entrée complète, avant la limite,
        // reste ; seule la dernière ligne, coupée, est écartée.
        val entree = adresse("/flux.mp3")
        val corps = entree + "\r" + "#".repeat(TAILLE_MAX) + "\r"
        reponses["/mac.m3u"] = MockResponse().setHeader("Content-Type", "audio/x-mpegurl").setBody(corps)

        val jouable = element("/mac.m3u").depuisSaListe(fluxDesRadios())

        assertEquals(entree, jouable.localConfiguration?.uri.toString())
    }

    @Test
    fun `une liste qui finit pile a la limite de 64 Kio garde sa derniere ligne`() {
        val entree = adresse("/flux.mp3")
        val corps = "#".repeat(TAILLE_MAX - entree.length - 1) + "\n" + entree
        assertEquals(TAILLE_MAX, corps.toByteArray().size)
        reponses["/pile.m3u"] = MockResponse().setHeader("Content-Type", "audio/x-mpegurl").setBody(corps)

        val jouable = element("/pile.m3u").depuisSaListe(fluxDesRadios())

        assertEquals(entree, jouable.localConfiguration?.uri.toString())
    }

    @Test
    fun `une liste qui arrive au goutte-a-goutte est abandonnee apres son delai`() {
        // 4 Kio de commentaires à 256 octets par dixième de seconde : 1,6 s
        // pour arriver à l'adresse, bien au-delà du délai accordé.
        val corps = Buffer().apply {
            repeat(LIGNES_LENTES) { writeUtf8("#" + "x".repeat(TAILLE_LIGNE_LENTE) + "\n") }
            writeUtf8("${adresse("/flux")}\n")
        }
        reponses["/lente.m3u"] = MockResponse()
            .setHeader("Content-Type", "audio/x-mpegurl")
            .setBody(corps)
            .throttleBody(OCTETS_PAR_PERIODE, PERIODE_MS, TimeUnit.MILLISECONDS)
        val item = element("/lente.m3u")

        assertSame(item, item.depuisSaListe(fluxDesRadios(), delaiMs = DELAI_COURT_MS))
    }

    private companion object {
        val BASE = "http://radio.example/direct/ecoute.m3u".toUri()
        const val HTTP_FOUND = 302
        const val HTTP_NOT_FOUND = 404
        const val TLS_POIGNEE_DE_MAIN = 0x16
        const val DELAI_MS = 5_000L

        /** Ce que la session lit d'une liste au plus : 64 Kio. */
        const val TAILLE_MAX = 64 * 1024

        /** 1 Kio par ligne, 65 lignes : au-delà des 64 Kio lus. */
        const val TAILLE_LIGNE = 1_023
        const val LIGNES_DE_BOURRAGE = 65

        /** 16 lignes de 256 octets, livrées 256 octets par période. */
        const val TAILLE_LIGNE_LENTE = 255
        const val LIGNES_LENTES = 16
        const val OCTETS_PAR_PERIODE = 256L
        const val PERIODE_MS = 100L
        const val DELAI_COURT_MS = 300L
    }
}
