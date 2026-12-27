package app.waveflow.ui.server

import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.connexionDeTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que voit la première composition, avant que le ViewModel ait pu collecter
 * quoi que ce soit, et ce qu'elle voit ensuite.
 *
 * Après la mort du processus, la session se relit en fond pendant que la page
 * restaurée se compose et crée ce ViewModel : rien ne dit lequel finit le
 * premier. Les deux issues sont éprouvées ici.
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

    private fun repository(stored: ServerSession) = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(stored = stored),
        deviceName = "Pixel de test",
        now = { 0L },
    )

    @Test
    fun `une session deja relue se voit des la creation, avant toute collecte`() =
        runTest(mainDispatcherRule.dispatcher) {
            // La relecture a gagné : la page d'album restaurée demande son
            // détail dès la première composition, au lieu d'attendre que la
            // collecte livre la session une image plus tard.
            val repository = repository(stored = session)
            repository.restore()

            val viewModel = ServerViewModel(repository, connexionDeTest(repository, mainDispatcherRule.dispatcher))

            assertEquals(session, viewModel.state.value.connected)
            assertEquals(SessionStatus.Connected, viewModel.state.value.sessionStatus)
        }

    @Test
    fun `une session relue apres la creation se fait attendre, puis se voit`() =
        runTest(mainDispatcherRule.dispatcher) {
            // La composition a gagné : le dépôt dit encore « déconnecté », mais
            // la session n'est pas fermée pour autant.
            val repository = repository(stored = session)
            val viewModel = ServerViewModel(repository, connexionDeTest(repository, mainDispatcherRule.dispatcher))
            assertEquals(SessionStatus.Restoring, viewModel.state.value.sessionStatus)
            // La collecte tourne déjà quand la relecture aboutit, comme dans
            // l'app : c'est elle, et non sa première émission, qui doit la voir.
            advanceUntilIdle()
            assertEquals(SessionStatus.Restoring, viewModel.state.value.sessionStatus)

            repository.restore()
            advanceUntilIdle()

            assertEquals(SessionStatus.Connected, viewModel.state.value.sessionStatus)
        }

    @Test
    fun `une relecture qui aboutit sans session la dit fermee`() =
        runTest(mainDispatcherRule.dispatcher) {
            // La session ne change pas (déconnectée avant comme après) : seul le
            // drapeau de relecture dit qu'elle est fermée pour de bon.
            val repository = repository(stored = ServerSession.Disconnected)
            val viewModel = ServerViewModel(repository, connexionDeTest(repository, mainDispatcherRule.dispatcher))
            advanceUntilIdle()
            assertEquals(SessionStatus.Restoring, viewModel.state.value.sessionStatus)

            repository.restore()
            advanceUntilIdle()

            assertEquals(SessionStatus.Closed, viewModel.state.value.sessionStatus)
        }
}
