package app.waveflow.data.remote

import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamRendering
import app.waveflow.testing.FakeCatalogApi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.changerDeCompte
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Le catalogue muni d'une session : ce qui se passe quand le jeton lâche. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatalogRepositoryTest {

    private val session = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "wfa_stocke",
        refreshToken = "wfr_stocke",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    private suspend fun connectedSessionRepository(
        api: FakeServerApi = FakeServerApi(),
    ): ServerSessionRepository = ServerSessionRepository(
        api = api,
        store = FakeSessionStore(stored = session),
        deviceName = "Pixel de test",
        now = { 0L },
    ).also { it.restore() }

    @Test
    fun `les appels portent l'adresse et le jeton de la session`() = runTest {
        val catalog = FakeCatalogApi()
        val repository = CatalogRepository(catalog, connectedSessionRepository())

        repository.album("alb-1")

        assertEquals("https://musique.test", catalog.lastServerUrl)
        assertEquals("wfa_stocke", catalog.lastAccessToken)
    }

    @Test
    fun `les fiches d'un album se rangent avec le nombre d'effacements lu avant la requete`() = runTest {
        var effacements = 0
        val ranges = mutableListOf<Pair<String, Int>>()
        // « Se déconnecter et effacer », puis la reconnexion au même compte,
        // pendant que l'album est en vol.
        val catalog = object : CatalogApi by FakeCatalogApi() {
            override suspend fun album(serverUrl: String, accessToken: String, albumId: String): RemoteAlbumDetail {
                effacements++
                return RemoteAlbumDetail(
                    album = RemoteAlbum(
                        albumId,
                        "Aube",
                        artist = null,
                        artistId = null,
                        year = null,
                        artworkUri = null,
                    ),
                    songs = emptyList(),
                )
            }
        }
        val repository = CatalogRepository(
            catalog,
            connectedSessionRepository(),
            effacement = { effacements },
            rangerLesFiches = { compte, effacement, _ -> ranges += compte to effacement },
        )

        repository.album("alb-1")

        // La relève compare ce nombre au sien, et jette les fiches.
        assertEquals(listOf(cleDuCompte("https://musique.test", "admin") to 0), ranges)
    }

    @Test
    fun `un ticket qui se fait attendre est une panne du reseau`() = runTest {
        val catalog = object : CatalogApi by FakeCatalogApi() {
            override suspend fun streamTicket(
                serverUrl: String,
                accessToken: String,
                trackId: String,
                rendering: StreamRendering,
                offsetMs: Long,
            ): String = awaitCancellation()
        }
        val repository = CatalogRepository(catalog, connectedSessionRepository())

        val error = runCatching { repository.streamUrl("t", StreamRendering.ORIGINAL) }.exceptionOrNull()

        assertTrue("$error", error is ServerException.Unreachable)
        assertEquals(7_000L, currentTime)
    }

    @Test
    fun `le renouvellement du jeton n'est pas coupe par l'attente du ticket`() = runTest {
        val api = FakeServerApi()
        val lent = object : ServerApi by api {
            override suspend fun refresh(serverUrl: String, refreshToken: String): AuthTokens {
                delay(20_000L)
                return api.refresh(serverUrl, refreshToken)
            }
        }
        val sessions = ServerSessionRepository(
            api = lent,
            store = FakeSessionStore(stored = session.copy(accessExpiresAtMs = 0L)),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }

        val url = CatalogRepository(FakeCatalogApi(), sessions).streamUrl("t", StreamRendering.ORIGINAL)

        assertTrue(url.isNotEmpty())
        assertEquals(20_000L, currentTime)
    }

    @Test
    fun `sans session l'appel echoue plutot que de partir sans jeton`() = runTest {
        val catalog = FakeCatalogApi()
        val repository = CatalogRepository(
            catalog,
            ServerSessionRepository(
                api = FakeServerApi(),
                store = FakeSessionStore(),
                deviceName = "Pixel de test",
                now = { 0L },
            ),
        )

        val error = runCatching { repository.album("alb-1") }.exceptionOrNull()

        assertTrue(error is ServerException.Unauthorized)
        assertEquals(0, catalog.calls)
    }

    @Test
    fun `un jeton refuse est renouvele et l'appel rejoue`() = runTest {
        // Cas réel : le jeton est révoqué depuis un autre appareil. L'horloge
        // locale le croit encore valide, seul le serveur sait qu'il ne l'est
        // plus — donc pas de renouvellement anticipé possible.
        val catalog = FakeCatalogApi(failuresBeforeSuccess = 1)
        val serverApi = FakeServerApi()
        val repository = CatalogRepository(catalog, connectedSessionRepository(serverApi))

        repository.album("alb-1")

        assertEquals("deux appels : le refusé, puis celui d'après", 2, catalog.calls)
        assertEquals(1, serverApi.refreshCalls)
        assertEquals("wfa_1", catalog.lastAccessToken)
    }

    @Test
    fun `un second refus n'est pas rejoue indefiniment`() = runTest {
        val catalog = FakeCatalogApi(failuresBeforeSuccess = Int.MAX_VALUE)
        val repository = CatalogRepository(catalog, connectedSessionRepository())

        val error = runCatching { repository.album("alb-1") }.exceptionOrNull()

        assertTrue(error is ServerException.Unauthorized)
        assertEquals(2, catalog.calls)
    }

    @Test
    fun `un rejeu ne part pas vers un autre serveur que le premier essai`() = runTest {
        // Le jeton est refusé et, pendant l'appel, l'utilisateur se reconnecte
        // ailleurs. La paire adresse-jeton reste cohérente, donc rien ne fuit —
        // mais les identifiants n'ont de sens que pour le serveur qui les a
        // émis : rejouer sur le nouveau rendrait une erreur, ou pire une
        // ressource étrangère portant le même identifiant.
        val catalog = FakeCatalogApi(failuresBeforeSuccess = 1)
        val sessions = connectedSessionRepository()
        catalog.pendantLAppel = {
            // Une seule fois : c'est la bascule qu'on veut, pas une boucle.
            catalog.pendantLAppel = null
            sessions.changerDeCompte("https://ailleurs.test", "autre", "secret")
        }
        val repository = CatalogRepository(catalog, sessions)

        val error = runCatching { repository.album("alb-1") }.exceptionOrNull()

        assertTrue("le refus initial doit remonter", error is ServerException.Unauthorized)
        assertEquals("rien ne doit être rejoué ailleurs", 1, catalog.calls)
    }

    @Test
    fun `les stations rejouees apres un refus disent le compte qui a repondu`() = runTest {
        // Le jeton est refusé et, pendant l'appel, un autre compte du même
        // serveur s'ouvre : le rejeu part sous lui, et ses stations ne
        // doivent pas passer pour celles du premier (docs/radios.md, D20).
        val catalog = FakeCatalogApi(failuresBeforeSuccess = 1)
        val sessions = connectedSessionRepository()
        catalog.pendantLAppel = {
            catalog.pendantLAppel = null
            sessions.changerDeCompte("https://musique.test", "bruno", "secret")
        }
        val repository = CatalogRepository(catalog, sessions)

        val (compte, _) = repository.radioStationsDuCompte()

        assertEquals("rejoué sous le second compte", 2, catalog.calls)
        assertEquals(cleDuCompte("https://musique.test", "bruno"), compte)
    }

    @Test
    fun `une panne reseau n'est pas prise pour un jeton perime`() = runTest {
        val catalog = FakeCatalogApi(failure = ServerException.Unreachable("coupure"))
        val serverApi = FakeServerApi()
        val repository = CatalogRepository(catalog, connectedSessionRepository(serverApi))

        val error = runCatching { repository.album("alb-1") }.exceptionOrNull()

        assertTrue(error is ServerException.Unreachable)
        assertEquals("rien à renouveler", 0, serverApi.refreshCalls)
        assertEquals(1, catalog.calls)
    }

    @Test
    fun `une recherche ne part pas sous une autre session que la sienne`() = runTest {
        // Rouverte au même compte, la session est une autre : l'écran a changé d'état entre-temps.
        val catalog = FakeCatalogApi()
        val sessions = connectedSessionRepository()
        val repository = CatalogRepository(catalog, sessions)
        val demandee = sessions.designee()!!
        repository.chercher(demandee, PageDeRecherche("nuit", 50))
        assertEquals(1, catalog.calls)

        sessions.changerDeCompte("https://musique.test", "admin", "secret")
        val error = runCatching { repository.chercher(demandee, PageDeRecherche("nuit", 50)) }.exceptionOrNull()

        assertTrue(error is ServerException.Unauthorized)
        assertEquals("rien n'est parti", 1, catalog.calls)
    }

    @Test
    fun `une recherche refusee ne se rejoue pas sous la session suivante`() = runTest {
        val catalog = FakeCatalogApi(failuresBeforeSuccess = 1)
        val sessions = connectedSessionRepository()
        val demandee = sessions.designee()!!
        catalog.pendantLAppel = {
            catalog.pendantLAppel = null
            sessions.changerDeCompte("https://musique.test", "admin", "secret")
        }

        val error = runCatching {
            CatalogRepository(catalog, sessions).chercher(demandee, PageDeRecherche("nuit", 50))
        }.exceptionOrNull()

        assertTrue(error is ServerException.Unauthorized)
        assertEquals(1, catalog.calls)
    }
}
