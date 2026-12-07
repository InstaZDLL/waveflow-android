package app.waveflow.data.remote

import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeCatalogApi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Le serveur que la suggestion du jour voit (S8 et S23 de
 * `docs/suggestion-du-jour.md`), tel que la session le dit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SuggestionsDuCatalogueTest {

    private val ouverte = ServerSession.Connected(
        serverUrl = "https://musique.example",
        username = "alice",
        accessToken = "wfa_1",
        refreshToken = "wfr_1",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    @Test
    fun `rien n'est dit du serveur avant que la session soit relue`() = runTest {
        // Au démarrage, la session vaut « déconnectée » le temps d'être relue :
        // la suggestion ne doit pas tirer sur cette foi, et remplacer
        // l'épinglée du serveur par une piste de l'appareil.
        val sessions = ServerSessionRepository(FakeServerApi(), FakeSessionStore(ouverte), "Pixel")
        val source = SuggestionsDuCatalogue(
            CatalogRepository(FakeCatalogApi(), sessions),
            sessions.session,
            sessions.restored,
        )
        val vues = mutableListOf<String?>()
        backgroundScope.launch { source.serveur.collect { vues += it } }
        runCurrent()

        assertTrue(vues.isEmpty())

        sessions.restore()
        runCurrent()

        assertEquals(listOf<String?>("https://musique.example#alice"), vues)
    }

    @Test
    fun `un autre utilisateur du meme serveur est un autre compte pour la suggestion`() = runTest {
        // S23 : après la déconnexion d'Alice, Bob se connecte au même serveur ;
        // l'épinglée d'Alice ne doit pas lui revenir.
        val sessions = ServerSessionRepository(FakeServerApi(), FakeSessionStore(ouverte), "Pixel")
        val session = MutableStateFlow<ServerSession>(ouverte)
        val source = SuggestionsDuCatalogue(CatalogRepository(FakeCatalogApi(), sessions), session, flowOf(true))
        val vues = mutableListOf<String?>()
        backgroundScope.launch { source.serveur.collect { vues += it } }
        runCurrent()

        session.value = ServerSession.Disconnected
        runCurrent()
        session.value = ouverte.copy(username = "bob")
        runCurrent()

        assertEquals(listOf("https://musique.example#alice", null, "https://musique.example#bob"), vues)
    }
}
