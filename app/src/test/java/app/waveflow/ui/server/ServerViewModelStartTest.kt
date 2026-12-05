package app.waveflow.ui.server

import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que voit la première composition, avant que le ViewModel ait pu collecter
 * quoi que ce soit.
 *
 * Un répartiteur standard, et non le répartiteur immédiat des autres tests :
 * celui-ci ferait tourner la collecte dès la création, et le défaut qu'on
 * cherche — un état qui n'arrive qu'à l'image suivante — passerait inaperçu.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ServerViewModelStartTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val session = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "acces",
        refreshToken = "renouvellement",
        deviceId = "appareil",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    @Test
    fun `une session deja relue se voit des la creation, avant toute collecte`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Après la mort du processus, la page d'album restaurée ne
            // demandait son détail qu'une fois la session livrée par la
            // collecte : ~1,7 s après le premier affichage, mesuré sur
            // l'émulateur.
            val repository = ServerSessionRepository(
                api = FakeServerApi(),
                store = FakeSessionStore(stored = session),
                deviceName = "Pixel de test",
                now = { 0L },
            )
            repository.restore()

            val viewModel = ServerViewModel(repository)

            assertEquals(session, viewModel.state.value.connected)
        }
}
