package app.waveflow.ui.server

import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * Robolectric parce que le ViewModel journalise ses échecs par
 * `android.util.Log`, qui lève sur une JVM nue.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ServerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun viewModel(
        api: FakeServerApi = FakeServerApi(),
        store: FakeSessionStore = FakeSessionStore(),
    ) = ServerViewModel(
        ServerSessionRepository(
            api = api,
            store = store,
            deviceName = "Pixel de test",
            now = { 0L },
        ),
    )

    @Test
    fun `une connexion reussie expose le compte et efface la progression`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel()

            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.isConnected)
            assertEquals("admin", state.connected?.username)
            assertFalse(state.isConnecting)
            assertNull(state.errorMessage)
        }

    @Test
    fun `l'adresse et l'identifiant sont rognes avant l'appel`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = FakeSessionStore()
            val viewModel = viewModel(store = store)

            viewModel.connect("  https://musique.test  ", "  admin  ", "secret")
            advanceUntilIdle()

            val session = store.written as ServerSession.Connected
            assertEquals("https://musique.test", session.serverUrl)
        }

    @Test
    fun `un champ vide est refuse sans toucher au reseau`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi()
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "  ", "secret")
            advanceUntilIdle()

            assertNull(api.lastDeviceName)
            assertEquals(
                "Adresse, identifiant et mot de passe sont requis.",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `un refus d'identifiants devient un message comprehensible`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi(loginFailure = ServerException.Unauthorized("Authentication failed"))
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "admin", "faux")
            advanceUntilIdle()

            // Le message du serveur est en anglais et technique : il ne sort pas.
            assertEquals("Identifiant ou mot de passe refusé.", viewModel.state.value.errorMessage)
            assertFalse(viewModel.state.value.isConnecting)
        }

    @Test
    fun `un 403 a la connexion n'accuse pas le mot de passe`() =
        runTest(mainDispatcherRule.dispatcher) {
            // F1 de `docs/connexion-navigateur.md` : le serveur réglé pour son
            // seul fournisseur, puis un relais devant lui.
            val api = FakeServerApi(
                loginFailure = ServerException.Unauthorized(
                    "Password sign-in is disabled",
                    httpCode = 403,
                    code = "password_sign_in_disabled",
                ),
            )
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            assertEquals(
                "Ce serveur n'accepte pas de mot de passe. Connectez-vous avec votre fournisseur d'identité.",
                viewModel.state.value.errorMessage,
            )

            api.loginFailure = ServerException.Unauthorized("Forbidden", httpCode = 403)
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            assertEquals(
                "L'accès au serveur est refusé, peut-être par un relais placé devant lui.",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `un serveur injoignable se distingue d'un refus`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi(loginFailure = ServerException.Unreachable("connection reset"))
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()

            assertEquals(
                "Serveur injoignable. Vérifiez l'adresse et le réseau.",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `une redirection vers HTTPS propose l'adresse a saisir`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi(
                loginFailure = ServerException.Redirected(
                    "Erreur 301",
                    httpCode = 301,
                    adresseHttps = "https://musique.test",
                ),
            )
            val viewModel = viewModel(api = api)

            viewModel.connect("http://musique.test", "admin", "secret")
            advanceUntilIdle()

            assertEquals(
                "Le serveur renvoie vers https://musique.test : saisissez cette adresse.",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `une redirection ailleurs fait verifier l'adresse saisie`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Sans adresse à proposer : celle d'un autre hôte viendrait du relais.
            val api = FakeServerApi(loginFailure = ServerException.Redirected("Erreur 302", httpCode = 302))
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()

            assertEquals(
                "Le serveur renvoie vers une autre adresse. Vérifiez l'adresse saisie (https ?).",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `un echec n'empeche pas une nouvelle tentative`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Le même ViewModel : c'est justement la reprise après échec qu'on
            // vérifie, pas deux instances indépendantes.
            val api = FakeServerApi(loginFailure = ServerException.Unauthorized("non"))
            val viewModel = viewModel(api = api)

            viewModel.connect("https://musique.test", "admin", "faux")
            advanceUntilIdle()
            assertFalse("le bouton doit redevenir actif", viewModel.state.value.isConnecting)

            api.loginFailure = null
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()

            assertTrue(viewModel.state.value.isConnected)
            assertNull("l'échec précédent ne doit pas survivre", viewModel.state.value.errorMessage)
        }

    @Test
    fun `le message d'erreur se referme`() = runTest(mainDispatcherRule.dispatcher) {
        val api = FakeServerApi(loginFailure = ServerException.Unauthorized("non"))
        val viewModel = viewModel(api = api)

        viewModel.connect("https://musique.test", "admin", "faux")
        advanceUntilIdle()
        viewModel.dismissError()

        assertNull(viewModel.state.value.errorMessage)
    }

    @Test
    fun `la deconnexion ramene au formulaire`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.connect("https://musique.test", "admin", "secret")
        advanceUntilIdle()

        viewModel.disconnect()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isConnected)
        assertNull(viewModel.state.value.errorMessage)
    }

    @Test
    fun `un stockage en echec pendant la connexion devient un message, pas un crash`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Le serveur a accepté, c'est l'enregistrement qui échoue : rien ne
            // rattraperait l'exception hors de `viewModelScope`.
            val store = FakeSessionStore(writeFailure = IOException("disque plein"))
            val viewModel = viewModel(store = store)

            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()

            assertEquals(
                "La session n'a pas pu être enregistrée sur l'appareil.",
                viewModel.state.value.errorMessage,
            )
            assertFalse("le bouton doit redevenir actif", viewModel.state.value.isConnecting)
        }

    @Test
    fun `un stockage en echec pendant la deconnexion devient un message, pas un crash`() =
        runTest(mainDispatcherRule.dispatcher) {
            // L'exception quitterait `viewModelScope` et ferait tomber l'app.
            val store = FakeSessionStore(writeFailure = IOException("disque plein"))
            val viewModel = viewModel(store = store)

            viewModel.disconnect()
            advanceUntilIdle()

            assertEquals(
                "La déconnexion n'a pas pu être enregistrée.",
                viewModel.state.value.errorMessage,
            )
        }

    /** Le dépôt d'une session déjà ouverte, relue du disque comme au démarrage. */
    private suspend fun sessionRelue(api: FakeServerApi, store: FakeSessionStore) =
        ServerSessionRepository(api = api, store = store, deviceName = "Pixel de test", now = { 0L })
            .also { it.restore() }

    private fun magasinQuiRefuse() = FakeSessionStore(
        stored = ServerSession.Connected(
            serverUrl = "https://musique.example",
            username = "admin",
            accessToken = "wfa_admin",
            refreshToken = "wfr_stocke",
            deviceId = "appareil-1",
            accessExpiresAtMs = Long.MAX_VALUE,
        ),
        writeFailure = IOException("disque plein"),
    )

    @Test
    fun `une deconnexion ratee se dit a l'ecran racine, et se reessaie avec ce qui devait suivre`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi()
            val store = magasinQuiRefuse()
            val viewModel = ServerViewModel(sessionRelue(api, store))
            assertTrue("la session relue est ouverte", viewModel.state.value.isConnected)
            val ratees = mutableListOf<DeconnexionRatee>()
            backgroundScope.launch { viewModel.deconnexionsRatees.collect { ratees += it } }
            val effacees = mutableListOf<SessionDesignee>()

            viewModel.disconnect(ensuite = { effacees += it })
            advanceUntilIdle()
            assertEquals("la révocation part vers le serveur", "wfa_admin", api.revokedAccessToken)
            assertEquals(1, ratees.size)
            assertTrue("la session reste ouverte", viewModel.state.value.isConnected)
            assertEquals("rien n'est effacé sans la session fermée", emptyList<SessionDesignee>(), effacees)

            store.writeFailure = null
            ratees.single().reessayer()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.isConnected)
            assertEquals(listOf(SessionDesignee(COMPTE, 0)), effacees)
            assertEquals(1, ratees.size)
        }

    @Test
    fun `le reessai d'une deconnexion ratee ne ferme pas la session rouverte depuis`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = magasinQuiRefuse()
            val viewModel = ServerViewModel(sessionRelue(FakeServerApi(), store))
            val ratees = mutableListOf<DeconnexionRatee>()
            backgroundScope.launch { viewModel.deconnexionsRatees.collect { ratees += it } }
            val effacees = mutableListOf<SessionDesignee>()
            viewModel.disconnect(ensuite = { effacees += it })
            advanceUntilIdle()

            // L'avis reste affiché : on se déconnecte, puis on se reconnecte
            // au même compte.
            store.writeFailure = null
            viewModel.disconnect()
            advanceUntilIdle()
            viewModel.connect("https://musique.example", "admin", "secret")
            advanceUntilIdle()
            assertTrue(viewModel.state.value.isConnected)

            ratees.single().reessayer()
            advanceUntilIdle()
            assertTrue("la session rouverte reste ouverte", viewModel.state.value.isConnected)
            assertEquals("ses données ne s'effacent pas", emptyList<SessionDesignee>(), effacees)
        }

    @Test
    fun `se deconnecter pour effacer confirme l'effacement dans la fermeture, pas une deconnexion simple`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = magasinQuiRefuse().apply { writeFailure = null }
            val viewModel = ServerViewModel(sessionRelue(FakeServerApi(), store))

            viewModel.disconnect()
            advanceUntilIdle()
            assertEquals("une déconnexion simple ne confirme rien", emptySet<String>(), store.fermees)

            viewModel.connect("https://musique.example", "admin", "secret")
            advanceUntilIdle()
            viewModel.disconnect(pourEffacer = true)
            advanceUntilIdle()
            assertFalse(viewModel.state.value.isConnected)
            // Le processus peut mourir ici : le démarrage suivant efface (D8 ter).
            assertEquals(setOf(COMPTE), store.fermees)
        }

    private companion object {
        const val COMPTE = "https://musique.example#admin"
    }
}
