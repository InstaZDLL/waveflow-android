package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.datasource.DataSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * La source du flux d'une radio suit une redirection de `http` vers `https`
 * (`docs/radios.md`, D7), que la source HTTP de Media3 refuse par défaut.
 *
 * La station répond en clair par une redirection vers une adresse `https`. Au
 * bout, aucun certificat : un simple port qui relève le premier octet reçu. Un
 * `0x16` est l'en-tête d'un enregistrement TLS de poignée de main : la source a
 * suivi la redirection et commencé à parler TLS. Refusée, la redirection
 * n'aurait ouvert aucune liaison.
 */
@RunWith(RobolectricTestRunner::class)
class FluxDesRadiosTest {

    private lateinit var station: MockWebServer
    private lateinit var portTls: ServerSocket
    private val premierOctet = CompletableFuture<Int>()

    @Before
    fun setUp() {
        portTls = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            runCatching {
                portTls.accept().use { liaison ->
                    liaison.soTimeout = DELAI_MS.toInt()
                    premierOctet.complete(liaison.getInputStream().read())
                }
            }.onFailure { premierOctet.completeExceptionally(it) }
        }
        station = MockWebServer()
        station.enqueue(
            MockResponse()
                .setResponseCode(HTTP_FOUND)
                .setHeader("Location", "https://127.0.0.1:${portTls.localPort}/flux"),
        )
        station.start()
    }

    @After
    fun tearDown() {
        portTls.close()
        station.shutdown()
    }

    @Test
    fun `une redirection de http vers https est suivie`() {
        val source = fluxDesRadios().createDataSource()

        // La poignée de main échoue faute de serveur TLS : c'est attendu.
        val _ = runCatching { source.open(DataSpec(station.url("/radio").toString().toUri())) }
        val _ = runCatching { source.close() }

        assertEquals(1, station.requestCount)
        assertEquals("une poignée de main TLS", TLS_HANDSHAKE, premierOctet.get(DELAI_MS, TimeUnit.MILLISECONDS))
    }

    private companion object {
        const val HTTP_FOUND = 302
        const val TLS_HANDSHAKE = 0x16
        const val DELAI_MS = 5_000L
    }
}
