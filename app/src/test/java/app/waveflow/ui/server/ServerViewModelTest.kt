package app.waveflow.ui.server

import app.waveflow.data.remote.ChoixDeConnexion
import app.waveflow.data.remote.ConnexionParNavigateur
import app.waveflow.data.remote.EchecDuNavigateur
import app.waveflow.data.remote.MethodesDuServeur
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.connexionDeTest
import kotlinx.coroutines.CompletableDeferred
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

    /** La connexion par le navigateur du dernier [viewModel] construit. */
    private lateinit var connexion: ConnexionParNavigateur

    private fun viewModel(
        api: FakeServerApi = FakeServerApi(),
        store: FakeSessionStore = FakeSessionStore(),
    ) = viewModel(ServerSessionRepository(api, store, "Pixel de test", now = { 0L }), api, store)

    private fun viewModel(
        session: ServerSessionRepository,
        api: FakeServerApi = FakeServerApi(),
        store: FakeSessionStore = FakeSessionStore(),
    ): ServerViewModel {
        connexion = connexionDeTest(session, mainDispatcherRule.dispatcher, api, store)
        return ServerViewModel(session, connexion)
    }

    private val authentik = ChoixDeConnexion(motDePasse = true, navigateur = true, fournisseur = "Authentik")

    private fun apiAvecAuthentik() = FakeServerApi().apply {
        methodes = Result.success(MethodesDuServeur(motDePasse = true, fournisseur = "Authentik"))
    }

    private val ServerViewModel.etape get() = state.value.etape

    @Test
    fun `continuer demande au serveur ses voies, pour l'adresse rognee`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel(apiAvecAuthentik())

            viewModel.chercher("  ")
            assertEquals("Saisissez l'adresse du serveur.", viewModel.state.value.errorMessage)

            viewModel.chercher(" https://musique.test ")
            advanceUntilIdle()

            assertEquals(EtapeDeConnexion.Choix("https://musique.test", authentik), viewModel.etape)
            assertNull(viewModel.state.value.errorMessage)
        }

    @Test
    fun `un serveur injoignable ou redirige laisse a l'etape de l'adresse`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi()
            val viewModel = viewModel(api)

            api.methodes = Result.failure(ServerException.Unreachable("coupure"))
            viewModel.chercher("musique.test")
            advanceUntilIdle()
            assertEquals(EtapeDeConnexion.Adresse, viewModel.etape)
            assertEquals("Serveur injoignable. Vérifiez l'adresse et le réseau.", viewModel.state.value.errorMessage)

            api.methodes = Result.failure(
                ServerException.Redirected("Erreur 301", httpCode = 301, adresseHttps = "https://musique.test"),
            )
            viewModel.chercher("http://musique.test")
            advanceUntilIdle()
            assertEquals(EtapeDeConnexion.Adresse, viewModel.etape)
            assertEquals(
                "Le serveur renvoie vers https://musique.test : saisissez cette adresse.",
                viewModel.state.value.errorMessage,
            )
        }

    @Test
    fun `une reponse arrivee pour l'ancienne adresse est ignoree`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = apiAvecAuthentik()
            val reponse = CompletableDeferred<Unit>()
            api.methodesGate = reponse
            val viewModel = viewModel(api)
            viewModel.chercher("ancien.test")
            assertTrue(viewModel.state.value.rechercheEnCours)

            viewModel.changerDAdresse()
            reponse.complete(Unit)
            advanceUntilIdle()

            assertEquals(EtapeDeConnexion.Adresse, viewModel.etape)
            assertFalse(viewModel.state.value.rechercheEnCours)
        }

    @Test
    fun `deux appuis n'ouvrent qu'une page, et l'attente suit`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Le second appui arrive pendant que le disque écrit la demande.
            val ecriture = CompletableDeferred<Unit>()
            val store = FakeSessionStore().apply { demandeGate = ecriture }
            val viewModel = viewModel(apiAvecAuthentik(), store)
            connexion.relire()
            val pages = mutableListOf<String?>()
            backgroundScope.launch { viewModel.pageAOuvrir.collect { pages += it } }
            viewModel.chercher("https://musique.test")

            viewModel.ouvrirLeNavigateur()
            viewModel.ouvrirLeNavigateur()
            ecriture.complete(Unit)
            advanceUntilIdle()

            // Une seconde page remplacerait la première avant d'être vue :
            // c'est l'écriture qui se compte.
            assertEquals(1, store.demandesEcrites)
            assertEquals(1, pages.filterNotNull().size)
            assertTrue(requireNotNull(pages.last()).startsWith("https://musique.test/authorize?"))
            assertEquals(EtapeDeConnexion.Attente("https://musique.test"), viewModel.etape)
        }

    /** Un ViewModel dont la demande vers « ancien.test » attend [ecriture] pour s'écrire. */
    private suspend fun pendantLEcriture(api: FakeServerApi, ecriture: CompletableDeferred<Unit>): ServerViewModel {
        val viewModel = viewModel(api, FakeSessionStore().apply { demandeGate = ecriture })
        connexion.relire()
        viewModel.chercher("https://ancien.test")
        viewModel.ouvrirLeNavigateur()
        assertTrue(viewModel.state.value.ouvertureEnCours)
        return viewModel
    }

    @Test
    fun `pendant l'ecriture de la demande, aucun autre geste ne passe`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gestes = mapOf<String, (ServerViewModel) -> Unit>(
                "changer d'adresse" to { it.changerDAdresse() },
                "chercher" to { it.chercher("https://nouveau.test") },
                "mot de passe" to { it.connect("https://nouveau.test", "admin", "secret") },
            )
            gestes.forEach { (nom, geste) ->
                val api = apiAvecAuthentik()
                val ecriture = CompletableDeferred<Unit>()
                val viewModel = pendantLEcriture(api, ecriture)
                val avant = viewModel.state.value

                geste(viewModel)

                assertEquals(nom, avant, viewModel.state.value)
                assertEquals(nom, EtapeDeConnexion.Choix("https://ancien.test", authentik), viewModel.etape)
                ecriture.complete(Unit)
                advanceUntilIdle()
                assertNull(nom, api.lastDeviceName)
                assertEquals(nom, EtapeDeConnexion.Attente("https://ancien.test"), viewModel.etape)
                assertFalse(nom, viewModel.state.value.ouvertureEnCours)
            }
        }

    @Test
    fun `une ecriture refusee rend la main, sans page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = FakeSessionStore(writeFailure = IOException("disque plein"))
            val viewModel = viewModel(apiAvecAuthentik(), store)
            viewModel.chercher("https://musique.test")
            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()

            assertNull(viewModel.pageAOuvrir.value)
            assertFalse(viewModel.state.value.ouvertureEnCours)
            viewModel.changerDAdresse()
            advanceUntilIdle()
            assertEquals(EtapeDeConnexion.Adresse, viewModel.etape)
        }

    @Test
    fun `une page ne s'ouvre qu'une fois, et seulement si sa demande attend encore`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel(apiAvecAuthentik())
            val ouvertes = mutableListOf<String>()
            fun ouvrirLaPage() = viewModel.ouvrirLaPage { ouvertes.add(it) }
            viewModel.chercher("https://musique.test")

            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()
            repeat(2) { ouvrirLaPage() }
            assertEquals(1, ouvertes.size)

            // La même page se rouvre ; celle que personne n'a prise est remplacée.
            repeat(2) {
                viewModel.rouvrir()
                advanceUntilIdle()
            }
            repeat(2) { ouvrirLaPage() }
            assertEquals(2, ouvertes.size)

            // La demande finit avant que l'écran ait pris la page.
            viewModel.rouvrir()
            advanceUntilIdle()
            connexion.annuler()
            ouvrirLaPage()
            assertEquals(2, ouvertes.size)
        }

    @Test
    fun `une page expiree ne s'ouvre pas, et l'ecran le dit au lieu d'attendre`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = FakeSessionStore()
            val api = apiAvecAuthentik()
            val session = ServerSessionRepository(api, store, "Pixel de test", now = { 0L })
            var maintenant = 0L
            connexion = connexionDeTest(session, mainDispatcherRule.dispatcher, api, store) { maintenant }
            connexion.relire()
            val viewModel = ServerViewModel(session, connexion)
            viewModel.chercher("https://musique.test")
            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()

            maintenant = 31 * 60_000L
            val ouvertes = mutableListOf<String>()
            viewModel.ouvrirLaPage { ouvertes.add(it) }
            advanceUntilIdle()

            assertEquals(emptyList<String>(), ouvertes)
            assertNull(store.demande)
            assertEquals(EtapeDeConnexion.Choix("https://musique.test", authentik), viewModel.etape)
            assertTrue(requireNotNull(viewModel.state.value.errorMessage).contains("expiré"))
        }

    @Test
    fun `annuler pendant qu'une nouvelle demande s'ecrit n'ouvre pas sa page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = FakeSessionStore()
            val api = apiAvecAuthentik()
            val session = ServerSessionRepository(api, store, "Pixel de test", now = { 0L })
            var maintenant = 0L
            connexion = connexionDeTest(session, mainDispatcherRule.dispatcher, api, store) { maintenant }
            val viewModel = ServerViewModel(session, connexion)
            val pages = mutableListOf<String?>()
            viewModel.chercher("https://musique.test")
            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()
            viewModel.ouvrirLaPage { true }
            backgroundScope.launch { viewModel.pageAOuvrir.collect { pages += it } }

            // Trop vieille pour se rouvrir telle quelle : une autre s'écrit (C7).
            maintenant = 15 * 60_000L
            val ecriture = CompletableDeferred<Unit>()
            store.demandeGate = ecriture
            // Le second appui est ignoré : « Annuler » vise la seule en cours.
            repeat(2) { viewModel.rouvrir() }
            viewModel.annuler()
            ecriture.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf<String?>(null), pages)
            assertNull(store.demande)
            assertEquals(EtapeDeConnexion.Choix("https://musique.test", authentik), viewModel.etape)
            assertFalse(viewModel.state.value.ouvertureEnCours)
        }

    @Test
    fun `annuler ramene aux choix du meme serveur, et un echec aussi, avec son message`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel(apiAvecAuthentik())
            val choix = EtapeDeConnexion.Choix("https://musique.test", authentik)
            viewModel.chercher("https://musique.test")

            viewModel.ouvrirLeNavigateur()
            viewModel.annuler()
            advanceUntilIdle()
            assertEquals(choix to null, viewModel.etape to viewModel.state.value.errorMessage)

            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()
            viewModel.ouvrirLaPage { false }
            advanceUntilIdle()
            assertEquals(
                choix to "Aucun navigateur n'a pu s'ouvrir sur cet appareil.",
                viewModel.etape to viewModel.state.value.errorMessage,
            )

            // Le geste suivant est au mot de passe : l'échec précédent se tait.
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            assertTrue(viewModel.state.value.isConnected)
        }

    @Test
    fun `une session fermee ramene a l'adresse, pas aux choix d'avant`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = FakeSessionStore()
            val viewModel = viewModel(apiAvecAuthentik(), store)
            viewModel.chercher("https://musique.test")
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            viewModel.disconnect()
            advanceUntilIdle()
            assertEquals(EtapeDeConnexion.Adresse, viewModel.etape)
        }

    @Test
    fun `une session que le serveur ferme ramene a l'adresse, sans message, quelle que soit la voie`() =
        runTest(mainDispatcherRule.dispatcher) {
            listOf(true, false).forEach { parMotDePasse ->
                val api = FakeServerApi(refreshFailure = ServerException.Unauthorized("périmé"))
                api.methodes = Result.success(MethodesDuServeur(motDePasse = true, fournisseur = "Authentik"))
                val store = FakeSessionStore()
                var maintenant = 0L
                val session = ServerSessionRepository(api, store, "Pixel de test", now = { maintenant })
                val viewModel = viewModel(session, api, store)
                session.restore()
                connexion.relire()
                viewModel.chercher("https://musique.test")
                if (parMotDePasse) {
                    viewModel.connect("https://musique.test", "admin", "secret")
                } else {
                    viewModel.ouvrirLeNavigateur()
                    val state = requireNotNull(store.demande).state
                    assertTrue(connexion.recevoir("app.waveflow:/connexion?code=c&state=$state"))
                }
                advanceUntilIdle()
                assertTrue(viewModel.state.value.isConnected)

                maintenant = Long.MAX_VALUE / 2
                assertNull(session.authorize())
                advanceUntilIdle()

                // L'état d'avant toute connexion, sans rien qui tourne.
                assertEquals(ServerUiState(sessionRestored = true), viewModel.state.value)
            }
        }

    @Test
    fun `un refus au mot de passe pense au fournisseur offert`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = apiAvecAuthentik()
            val viewModel = viewModel(api)
            viewModel.chercher("https://musique.test")

            api.loginFailure = ServerException.Unauthorized("non", httpCode = 401)
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            assertEquals(
                "Identifiant ou mot de passe refusé. " +
                    "Si votre compte vient de Authentik, connectez-vous avec le bouton correspondant.",
                viewModel.state.value.errorMessage,
            )

            // Le mode du serveur a changé depuis sa réponse (A6).
            api.loginFailure =
                ServerException.Unauthorized("non", httpCode = 403, code = "password_sign_in_disabled")
            viewModel.connect("https://musique.test", "admin", "secret")
            advanceUntilIdle()
            assertEquals(
                "Ce serveur n'accepte pas de mot de passe. Connectez-vous avec Authentik.",
                viewModel.state.value.errorMessage,
            )
            assertEquals(
                EtapeDeConnexion.Choix("https://musique.test", authentik.copy(motDePasse = false)),
                viewModel.etape,
            )
        }

    @Test
    fun `un emetteur non confirme nomme l'hote attendu, et ne propose https qu'a une adresse en http`() {
        val https = "Si ce serveur est en https, saisissez son adresse avec https://."
        val verifiez = "Vérifiez l'adresse du serveur, puis recommencez."
        listOf(
            Triple("http://192.168.1.10:4533", "192.168.1.10:4533", https),
            Triple(" HTTP://musique.test/prefixe", "musique.test", https),
            Triple("https://musique.test", "musique.test", verifiez),
            Triple("musique.test:8443", "musique.test:8443", verifiez),
        ).forEach { (adresse, hote, suite) ->
            assertEquals(
                "Rien ne confirme que la réponse vient de $hote. Connexion arrêtée. $suite",
                EchecDuNavigateur.EmetteurNonConfirme(adresse).message(),
            )
        }
    }

    @Test
    fun `un echange refuse ne parle jamais de mot de passe`() {
        val recommencez = "Le serveur n'a pas accepté cette connexion. Recommencez."
        mapOf(
            ServerException.Unauthorized("x", httpCode = 401) to recommencez,
            ServerException.Unauthorized("x", httpCode = 403) to recommencez,
            ServerException.Rejected("x", httpCode = 422) to recommencez,
            ServerException.Unexpected("x", httpCode = 503) to recommencez,
            ServerException.Unexpected("x") to "Le serveur a répondu de façon inattendue.",
            ServerException.Unreachable("x") to "Serveur injoignable. Vérifiez l'adresse et le réseau.",
            ServerException.Redirected("x", httpCode = 302) to
                "Le serveur renvoie vers une autre adresse. Vérifiez l'adresse saisie (https ?).",
        ).forEach { (erreur, message) -> assertEquals(message, EchecDuNavigateur.Serveur(erreur).message()) }
    }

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
            val viewModel = viewModel(sessionRelue(api, store))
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
            val viewModel = viewModel(sessionRelue(FakeServerApi(), store))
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
            val viewModel = viewModel(sessionRelue(FakeServerApi(), store))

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
