package app.waveflow.ui.server.catalog

import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.ServerSession
import app.waveflow.testing.CatalogueParCompte
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.changerDeCompte
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les détails et les radios du serveur, à travers la session.
 *
 * Robolectric parce que le ViewModel journalise les échecs inattendus par
 * `android.util.Log`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatalogViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val connected = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        // Le serveur simulé numérote ses jetons à partir de `wfa_1` : celui
        // de la session restaurée ne se confond avec aucun de ceux qu'il émet.
        accessToken = "wfa_0",
        refreshToken = "wfr_0",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    /** La session de [connected], relue comme au démarrage. */
    private suspend fun sessions(): ServerSessionRepository =
        ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(stored = connected),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }

    /**
     * Branché comme par `CatalogViewModel.Factory` : le dépôt et le ViewModel
     * suivent la même session, celle de [depot] (par défaut, [sessions]).
     */
    private suspend fun viewModel(
        catalog: CatalogueParCompte,
        depot: ServerSessionRepository? = null,
    ): CatalogViewModel {
        val sessions = depot ?: sessions()
        return CatalogViewModel(CatalogRepository(catalog, sessions), sessions.session)
    }

    /**
     * [count] albums ; avec [compte], leur titre dit de quel compte ils
     * viennent, sous les mêmes identifiants d'un compte à l'autre.
     */
    private fun albums(count: Int, compte: String? = null): List<RemoteAlbum> =
        (1..count).map {
            val titre = if (compte == null) "Album $it" else "Album $it · $compte"
            RemoteAlbum("id-$it", titre, "Aurore", "artiste-1", null, null)
        }

    /** Chaque compte a ses albums et ses radios, à son nom. */
    private fun catalogueParCompte() = CatalogueParCompte(
        albumsOf = { serverUrl, accessToken -> albums(3, "$serverUrl $accessToken") },
        radiosOf = radiosParCompte(),
    )

    @Test
    fun `un autre utilisateur du meme serveur relit les radios et le detail ouvert`() =
        changerDeCompte(serverUrl = connected.serverUrl, username = "invite") { viewModel, detailsDemandes, nouveau ->
            assertEquals("l'album et l'artiste ouverts se relisent", 2, detailsDemandes)
            assertEquals(
                "le détail ouvert se relit sous le nouveau compte",
                "Album 1 · $nouveau",
                viewModel.albumDetail.value.value?.album?.title,
            )
            assertNull(viewModel.albumDetail.value.errorMessage)
            assertEquals("artiste-1", viewModel.artistDetail.value.value?.artist?.id)
        }

    @Test
    fun `le meme utilisateur sur un autre serveur relit les radios et ferme le detail ouvert`() =
        changerDeCompte(serverUrl = "https://autre.test", username = connected.username) {
                viewModel,
                detailsDemandes,
                _,
            ->
            // Un identifiant ne vaut que pour le serveur qui l'a donné : le
            // relire sur le nouveau lui demanderait une ressource de l'ancien.
            assertEquals("aucun détail n'est demandé au nouveau serveur", 0, detailsDemandes)
            assertEquals(AlbumDetailState(id = "id-1", errorMessage = OTHER_SERVER), viewModel.albumDetail.value)
            assertEquals(ArtistDetailState(id = "artiste-1", errorMessage = OTHER_SERVER), viewModel.artistDetail.value)
        }

    @Test
    fun `un detail ferme par un changement de serveur le reste au changement d'utilisateur qui suit`() =
        runTest(mainDispatcherRule.dispatcher) {
            // A puis B pour le même utilisateur, puis un autre utilisateur de B :
            // les identifiants tenus viennent toujours de A.
            val sessions = sessions()
            val catalog = catalogueParCompte()
            val viewModel = viewModel(catalog, sessions)
            advanceUntilIdle()
            viewModel.openAlbum("id-1")
            viewModel.openArtist("artiste-1")
            advanceUntilIdle()
            remplacer(sessions, "https://autre.test", connected.username, password = "secret")
            advanceUntilIdle()
            val detailsAvant = catalog.detailCalls

            remplacer(sessions, "https://autre.test", "invite", password = "secret")
            advanceUntilIdle()

            assertEquals("invite", (sessions.session.value as ServerSession.Connected).username)
            assertEquals("aucun détail de l'ancien serveur n'est demandé au nouveau", detailsAvant, catalog.detailCalls)
            assertEquals(AlbumDetailState(id = "id-1", errorMessage = OTHER_SERVER), viewModel.albumDetail.value)
            assertEquals(ArtistDetailState(id = "artiste-1", errorMessage = OTHER_SERVER), viewModel.artistDetail.value)
        }

    @Test
    fun `un detail d'un autre serveur ne se relit pas apres une deconnexion`() =
        runTest(mainDispatcherRule.dispatcher) {
            // A, puis B, puis une déconnexion et B de nouveau, enfin un autre
            // utilisateur de B : la déconnexion change le message de la page,
            // pas la provenance de son identifiant, qui vient toujours de A.
            val sessions = sessions()
            val catalog = catalogueParCompte()
            val viewModel = viewModel(catalog, sessions)
            advanceUntilIdle()
            viewModel.openAlbum("id-1")
            viewModel.openArtist("artiste-1")
            advanceUntilIdle()
            remplacer(sessions, "https://autre.test", connected.username, password = "secret")
            advanceUntilIdle()
            sessions.disconnect()
            advanceUntilIdle()
            remplacer(sessions, "https://autre.test", connected.username, password = "secret")
            advanceUntilIdle()
            val detailsAvant = catalog.detailCalls

            remplacer(sessions, "https://autre.test", "invite", password = "secret")
            advanceUntilIdle()

            assertEquals("aucun détail de l'ancien serveur n'est demandé au nouveau", detailsAvant, catalog.detailCalls)
            assertEquals(AlbumDetailState(id = "id-1", errorMessage = OTHER_SERVER), viewModel.albumDetail.value)
            assertEquals(ArtistDetailState(id = "artiste-1", errorMessage = OTHER_SERVER), viewModel.artistDetail.value)
        }

    /**
     * Ferme la session et en ouvre une autre d'un trait. Un `StateFlow` ne
     * garde que sa dernière valeur : lancé ainsi, le ViewModel ne reprend la
     * main qu'à la fin, et passe d'un compte à l'autre sans voir l'entre-deux.
     */
    private suspend fun TestScope.remplacer(
        sessions: ServerSessionRepository,
        serverUrl: String,
        username: String,
        password: String,
    ) = launch { sessions.changerDeCompte(serverUrl, username, password) }.join()

    /**
     * Une session qui en remplace une autre sans que le ViewModel voie la
     * déconnexion entre les deux (#136, voir [remplacer]) : rien de l'ancien
     * compte ne doit rester, et ce qui se relit se demande au nouveau. Le
     * serveur et l'utilisateur se changent chacun seul : l'un ou l'autre suffit
     * à faire un autre compte.
     *
     * @param detail ce que devient l'album et l'artiste ouverts, d'après le
     *   nombre de détails demandés depuis le changement et le nom du nouveau
     *   compte dans le catalogue simulé.
     */
    private fun changerDeCompte(
        serverUrl: String,
        username: String,
        detail: (CatalogViewModel, detailsDemandes: Int, nouveau: String) -> Unit,
    ) = runTest(mainDispatcherRule.dispatcher) {
        val sessions = sessions()
        val catalog = catalogueParCompte()
        val viewModel = viewModel(catalog, sessions)
        advanceUntilIdle()
        viewModel.openAlbum("id-1")
        viewModel.openArtist("artiste-1")
        viewModel.loadRadios()
        advanceUntilIdle()
        val ancien = "${connected.serverUrl} ${connected.accessToken}"
        assertEquals(radiosDe(ancien), viewModel.radios.value.stations.map { it.name })
        assertEquals("Album 1 · $ancien", viewModel.albumDetail.value.value?.album?.title)
        assertEquals("artiste-1", viewModel.artistDetail.value.value?.artist?.id)
        val avant = catalog.requests.size
        val detailsAvant = catalog.detailCalls

        remplacer(sessions, serverUrl, username, password = "secret")
        advanceUntilIdle()

        val session = sessions.session.value as ServerSession.Connected
        assertEquals(serverUrl to username, session.serverUrl to session.username)
        val apres = catalog.requests.drop(avant)
        assertTrue("le nouveau compte est interrogé", apres.isNotEmpty())
        assertEquals(
            "chaque requête d'après porte le nouveau serveur et le nouveau jeton",
            setOf(serverUrl to session.accessToken),
            apres.toSet(),
        )
        val nouveau = "$serverUrl ${session.accessToken}"
        assertEquals(
            "les radios ne sont que celles du nouveau compte",
            radiosDe(nouveau),
            viewModel.radios.value.stations.map { it.name },
        )
        detail(viewModel, catalog.detailCalls - detailsAvant, nouveau)
    }

    @Test
    fun `un jeton renouvele garde les radios et le detail sans rien relire`() =
        runTest(mainDispatcherRule.dispatcher) {
            val sessions = sessions()
            val catalog = catalogueParCompte()
            val viewModel = viewModel(catalog, sessions)
            advanceUntilIdle()
            viewModel.openAlbum("id-1")
            viewModel.loadRadios()
            advanceUntilIdle()
            val avant = catalog.requests.size

            // Le serveur refuse le jeton : le dépôt le périme, puis le renouvelle.
            sessions.expireAccessToken(connected.accessToken)
            val renouvele = sessions.authorize()
            advanceUntilIdle()

            assertEquals("wfa_1", renouvele?.accessToken)
            assertEquals("wfa_1", (sessions.session.value as ServerSession.Connected).accessToken)
            assertEquals("rien ne se relit", avant, catalog.requests.size)
            val compte = "${connected.serverUrl} ${connected.accessToken}"
            assertEquals(radiosDe(compte), viewModel.radios.value.stations.map { it.name })
            assertEquals("Album 1 · $compte", viewModel.albumDetail.value.value?.album?.title)
        }

    @Test
    fun `ouvrir un album expose son detail`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel(CatalogueParCompte(albums = albums(1)))
            advanceUntilIdle()

            viewModel.openAlbum("id-1")
            advanceUntilIdle()

            assertEquals("id-1", viewModel.albumDetail.value.value?.album?.id)
            assertNull(viewModel.albumDetail.value.errorMessage)
        }

    @Test
    fun `ouvrir un album n'annule pas le chargement de l'artiste`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Parcours réel : depuis la page d'un artiste, on ouvre un de ses
            // albums avant que l'artiste ait fini de charger. Avec un job
            // commun, l'écran de l'artiste — toujours dans la pile — resterait
            // bloqué sur son indicateur au retour.
            val portail = CompletableDeferred<Unit>()
            val viewModel = viewModel(
                CatalogueParCompte(albums = albums(1), detailGate = portail),
            )
            advanceUntilIdle()

            viewModel.openArtist("id-1")
            viewModel.openAlbum("id-1")
            portail.complete(Unit)
            advanceUntilIdle()

            assertFalse(viewModel.artistDetail.value.isLoading)
            assertEquals("id-1", viewModel.artistDetail.value.value?.artist?.id)
            assertEquals("id-1", viewModel.albumDetail.value.value?.album?.id)
        }

    @Test
    fun `un detail dit pour quelle page il vaut, du chargement au resultat`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Un seul détail d'album pour toute la pile : sans l'identifiant,
            // la page de l'album A ne saurait pas que l'état est celui de B.
            val portail = CompletableDeferred<Unit>()
            val viewModel = viewModel(CatalogueParCompte(albums = albums(2), detailGate = portail))
            advanceUntilIdle()

            viewModel.openAlbum("id-2")
            runCurrent()
            assertEquals("id-2", viewModel.albumDetail.value.id)
            assertTrue(viewModel.albumDetail.value.isLoading)

            portail.complete(Unit)
            advanceUntilIdle()
            assertEquals("id-2", viewModel.albumDetail.value.id)

            viewModel.openArtist("id-1")
            advanceUntilIdle()
            assertEquals("id-1", viewModel.artistDetail.value.id)
        }

    @Test
    fun `un detail qui echoue devient un message`() =
        runTest(mainDispatcherRule.dispatcher) {
            val catalog = CatalogueParCompte(
                albums = albums(1),
                detailFailure = ServerException.Unauthorized("périmé"),
            )
            val viewModel = viewModel(catalog)
            advanceUntilIdle()

            viewModel.openAlbum("id-1")
            advanceUntilIdle()

            assertEquals("Session expirée. Reconnectez-vous.", viewModel.albumDetail.value.errorMessage)
            assertNull(viewModel.albumDetail.value.value)
            // Sans son identifiant, l'échec resterait « Chargement… » sur sa page.
            assertEquals("id-1", viewModel.albumDetail.value.id)

            viewModel.openArtist("id-1")
            advanceUntilIdle()
            assertEquals("id-1", viewModel.artistDetail.value.id)
            assertEquals("Session expirée. Reconnectez-vous.", viewModel.artistDetail.value.errorMessage)
        }

    @Test
    fun `revenir sur un detail deja lu ne le relit pas, un echec si`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Revenir d'un album ouvert depuis la page d'un artiste relançait
            // l'artiste : la page passait par « Chargement… » et sa liste
            // revenait en haut.
            val catalog = CatalogueParCompte(albums = albums(1))
            val viewModel = viewModel(catalog)
            advanceUntilIdle()

            viewModel.openArtist("id-1")
            advanceUntilIdle()
            viewModel.openArtist("id-1")
            advanceUntilIdle()

            assertEquals("un artiste déjà lu ne se relit pas", 1, catalog.detailCalls)
            assertEquals("id-1", viewModel.artistDetail.value.value?.artist?.id)
        }

    @Test
    fun `la session fermee sous une page de detail le dit a cette page`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Le jeton refusé pendant qu'on écoute depuis la page d'un album :
            // vidé sans son identifiant, le détail laissait la page sur
            // « Chargement… », sans rien pour réessayer.
            val sessions = sessions()
            val viewModel = viewModel(CatalogueParCompte(albums = albums(1)), sessions)
            advanceUntilIdle()
            viewModel.openAlbum("id-1")
            advanceUntilIdle()

            sessions.disconnect()
            advanceUntilIdle()

            val detail = viewModel.albumDetail.value
            assertEquals("id-1", detail.id)
            assertNull("le détail d'un compte fermé ne reste pas", detail.value)
            assertEquals("Session fermée. Reconnectez-vous depuis la vue Serveur.", detail.errorMessage)
        }

    // --- Les radios (docs/radios.md, D2) ---

    /** Les noms des deux radios de [compte], son adresse et son jeton. */
    private fun radiosDe(compte: String) = listOf("Radio 1 · $compte", "Radio 2 · $compte")

    /** Les radios du compte qui appelle : leur nom dit de quel compte elles viennent. */
    private fun radiosParCompte(nombre: Int = 2) = { serverUrl: String, accessToken: String ->
        (1..nombre).map {
            RadioStation("radio-$it", "Radio $it · $serverUrl $accessToken", "http://flux.test/$it", null)
        }
    }

    @Test
    fun `les radios ne se lisent qu'a l'ouverture de leur vue, et a chaque ouverture`() =
        runTest(mainDispatcherRule.dispatcher) {
            val catalog = CatalogueParCompte(radiosOf = radiosParCompte())
            val viewModel = viewModel(catalog)
            advanceUntilIdle()
            // Ni radios, ni listes d'albums ou d'artistes : le catalogue vient de la copie.
            assertEquals("rien avant la vue", emptyList<Any>(), catalog.requests)
            assertFalse("jamais lue", viewModel.radios.value.lues)

            viewModel.loadRadios()
            advanceUntilIdle()
            assertEquals(2, viewModel.radios.value.stations.size)
            assertTrue("lue", viewModel.radios.value.lues)

            viewModel.loadRadios()
            advanceUntilIdle()
            assertEquals("relue à la seconde ouverture", 2, catalog.radioCalls)
        }

    @Test
    fun `une relecture des radios qui echoue garde la liste et le dit, et se reessaie`() =
        runTest(mainDispatcherRule.dispatcher) {
            val catalog = CatalogueParCompte(radiosOf = radiosParCompte())
            val viewModel = viewModel(catalog)
            viewModel.loadRadios()
            advanceUntilIdle()

            catalog.radioFailure = ServerException.Unreachable("coupure")
            viewModel.loadRadios()
            advanceUntilIdle()

            val radios = viewModel.radios.value
            assertEquals(2, radios.stations.size)
            assertEquals("Serveur injoignable.", radios.errorMessage)

            // « Réessayer » : la même lecture, qui lève l'échec.
            catalog.radioFailure = null
            viewModel.loadRadios()
            advanceUntilIdle()
            assertNull(viewModel.radios.value.errorMessage)
            assertEquals(2, viewModel.radios.value.stations.size)
        }

    @Test
    fun `une lecture des radios en vol n'est pas doublee`() =
        runTest(mainDispatcherRule.dispatcher) {
            val porte = CompletableDeferred<Unit>()
            val catalog = CatalogueParCompte(radiosOf = radiosParCompte(), radioGate = porte)
            val viewModel = viewModel(catalog)
            viewModel.loadRadios()
            runCurrent()

            viewModel.loadRadios()
            runCurrent()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, catalog.radioCalls)
            assertEquals(2, viewModel.radios.value.stations.size)
        }

    @Test
    fun `la deconnexion vide les radios, et un autre compte relit les siennes`() =
        runTest(mainDispatcherRule.dispatcher) {
            val sessions = sessions()
            val viewModel = viewModel(CatalogueParCompte(radiosOf = radiosParCompte()), sessions)
            viewModel.loadRadios()
            advanceUntilIdle()

            sessions.disconnect()
            advanceUntilIdle()
            assertEquals(0, viewModel.radios.value.stations.size)
            assertFalse("de nouveau jamais lue", viewModel.radios.value.lues)

            remplacer(sessions, "https://autre.test", "invite", password = "secret")
            advanceUntilIdle()
            val session = sessions.session.value as ServerSession.Connected
            assertEquals(
                "les radios du nouveau compte, sans rouvrir la vue",
                radiosDe("https://autre.test ${session.accessToken}"),
                viewModel.radios.value.stations.map { it.name },
            )
        }
}
