package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.datasource.DataSpec
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.data.remote.compteHache
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamRendering
import app.waveflow.testing.FakeCatalogApi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * L'échange du marqueur contre une URL de diffusion.
 *
 * Media3 appelle ce résolveur de façon bloquante, sur son fil de chargement :
 * les tests l'appellent donc directement, sans coroutine.
 */
@RunWith(RobolectricTestRunner::class)
class RemoteStreamResolverTest {

    private val session = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "wfa_1",
        refreshToken = "wfr_1",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    private suspend fun resolver(catalog: FakeCatalogApi): RemoteStreamResolver {
        val sessions = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(stored = session),
            deviceName = "Pixel de test",
            now = { 0L },
        )
        sessions.restore()
        return RemoteStreamResolver(CatalogRepository(catalog, sessions))
    }

    private fun specOf(uri: String) = DataSpec(uri.toUri())

    @Test
    fun `un marqueur distant devient une URL de diffusion`() = runTest {
        val catalog = FakeCatalogApi()
        val resolved = resolver(catalog).resolveDataSpec(specOf("waveflow://track/c07f8d98"))

        assertEquals(
            "https://musique.test/api/v2/stream/ticket-c07f8d98",
            resolved.uri.toString(),
        )
    }

    @Test
    fun `une piste locale traverse le resolveur sans etre touchee`() = runTest {
        // Les fichiers de l'appareil passent par la même chaîne : leur laisser
        // leur URI est ce qui permet de n'avoir qu'un lecteur.
        val catalog = FakeCatalogApi()
        val spec = specOf("content://media/external/audio/media/42")

        val resolved = resolver(catalog).resolveDataSpec(spec)

        assertEquals(spec.uri, resolved.uri)
        assertEquals("aucun appel au serveur", 0, catalog.calls)
    }

    @Test
    fun `le reste du DataSpec est preserve`() = runTest {
        // La position et la longueur portent la reprise après un déplacement :
        // les perdre relancerait le morceau depuis le début.
        val spec = DataSpec.Builder()
            .setUri("waveflow://track/abc".toUri())
            .setPosition(4_096L)
            .setLength(1_024L)
            .build()

        val resolved = resolver(FakeCatalogApi()).resolveDataSpec(spec)

        assertEquals(4_096L, resolved.position)
        assertEquals(1_024L, resolved.length)
    }

    @Test
    fun `un echec du serveur devient une IOException`() = runTest {
        // Media3 n'attend que ça ici : toute autre exception remonterait brute
        // jusqu'au lecteur et ferait tomber le service.
        val catalog = FakeCatalogApi(failure = ServerException.Unreachable("coupure"))

        val error = runCatching {
            resolver(catalog).resolveDataSpec(specOf("waveflow://track/abc"))
        }.exceptionOrNull()

        assertTrue(error.toString(), error is IOException)
        assertTrue(error?.cause is ServerException.Unreachable)
    }

    @Test
    fun `le rendu demande au serveur est celui du marqueur`() = runTest {
        // Lu sur le marqueur, et non dans les préférences : c'est de ce même
        // marqueur que la clé de cache a été tirée, avant ce résolveur.
        val catalog = FakeCatalogApi()

        resolver(catalog).resolveDataSpec(specOf("waveflow://track/c07f8d98?format=opus&bitrate=96"))

        assertEquals(StreamRendering("opus", 96), catalog.lastRendering)
    }

    @Test
    fun `un marqueur nu demande l'original`() = runTest {
        val catalog = FakeCatalogApi()

        resolver(catalog).resolveDataSpec(specOf("waveflow://track/c07f8d98"))

        assertEquals(StreamRendering.ORIGINAL, catalog.lastRendering)
    }

    @Test
    fun `le decalage demande au serveur est celui du marqueur`() = runTest {
        // Lu au même endroit que le rendu : c'est sur ce marqueur que la chaîne
        // a décidé de ne pas passer par le cache.
        val catalog = FakeCatalogApi()

        resolver(catalog).resolveDataSpec(
            specOf("waveflow://track/c07f8d98?format=opus&bitrate=96&offset_ms=133000"),
        )

        assertEquals(133_000L, catalog.lastOffsetMs)
    }

    @Test
    fun `l'adresse rendue est le marqueur d'une piste du serveur, et la vraie pour le reste`() = runTest {
        // Une liste HLS donnée par un autre contrôleur se lit depuis l'adresse
        // où sa redirection l'a menée.
        val resolveur = ResolveurAuMarqueur(resolver(FakeCatalogApi()))
        val menee = "https://ailleurs.test/cdn/liste.m3u8".toUri()

        resolveur.resolveDataSpec(specOf("waveflow://track/abc"))
        assertEquals("waveflow://track/abc".toUri(), resolveur.resolveReportedUri(menee))
        resolveur.resolveDataSpec(specOf("https://radio.test/liste.m3u8"))
        assertEquals(menee, resolveur.resolveReportedUri(menee))
    }

    @Test
    fun `aucun ticket ne se demande pour la piste d'un autre compte`() = runTest {
        // HO35 de `docs/hors-ligne.md` : le compte est vérifié par l'appel même
        // qui demande le ticket.
        val catalog = FakeCatalogApi()
        val resolveur = resolver(catalog)
        val alice = compteHache(cleDuCompte("https://musique.test", "alice"))
        val admin = compteHache(cleDuCompte("https://musique.test", "admin"))

        val refus = runCatching { resolveur.resolveDataSpec(specOf("waveflow://track/abc?compte=$alice")) }
        assertTrue("${refus.exceptionOrNull()}", refus.exceptionOrNull() is IOException)
        assertEquals(0, catalog.calls)

        resolveur.resolveDataSpec(specOf("waveflow://track/abc?compte=$admin"))
        assertEquals(1, catalog.calls)
    }

    @Test
    fun `un marqueur sans decalage part du debut`() = runTest {
        val catalog = FakeCatalogApi()

        resolver(catalog).resolveDataSpec(specOf("waveflow://track/c07f8d98?format=opus&bitrate=96"))

        assertEquals(0L, catalog.lastOffsetMs)
    }
}
