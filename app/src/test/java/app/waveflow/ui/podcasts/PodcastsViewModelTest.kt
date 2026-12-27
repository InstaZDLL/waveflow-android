package app.waveflow.ui.podcasts

import app.waveflow.data.remote.PodcastsRepository
import app.waveflow.data.remote.PositionsDesEpisodes
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastsDuServeur
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FauxPodcastsApi
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.changerDeCompte
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** La vue des podcasts et la page d'un abonnement (`docs/podcasts.md`, P1 à P3, P11 et P13). */
@OptIn(ExperimentalCoroutinesApi::class)
class PodcastsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val connected = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "wfa_0",
        refreshToken = "wfr_0",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    private val api = FauxPodcastsApi()

    private lateinit var sessions: ServerSessionRepository

    private suspend fun viewModel(): PodcastsViewModel {
        sessions = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(stored = connected),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }
        return PodcastsViewModel(PodcastsRepository(api, sessions, PositionsDesEpisodes()), sessions.session)
    }

    private fun gestionnaire() {
        api.apercuDe =
            { _, _ -> PodcastsDuServeur(active = true, gestion = true, abonnements = listOf(podcastChannel())) }
    }

    // --- La vue -----------------------------------------------------------------

    @Test
    fun `la vue lit l'apercu et les vingt derniers parus a chaque ouverture`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()

            vm.ouvrirLaVue()
            advanceUntilIdle()
            vm.ouvrirLaVue()
            advanceUntilIdle()

            assertEquals(2, api.appels.count { it == "apercu" })
            assertEquals(2, api.appels.count { it == "parus 20" })
            val vue = vm.vue.value
            assertEquals(listOf("Les Pieds sur terre"), vue.abonnements.map { it.title })
            assertEquals(listOf("episode-1"), vue.derniersParus.map { it.id })
            assertFalse(vue.chargement)
            assertNull(vue.erreur)
        }

    @Test
    fun `une relecture qui echoue garde ce qui est affiche et le dit`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            vm.ouvrirLaVue()
            advanceUntilIdle()

            api.echecs["parus 20"] = ServerException.Unreachable("coupé")
            vm.ouvrirLaVue()
            advanceUntilIdle()

            val vue = vm.vue.value
            assertEquals("Serveur injoignable.", vue.erreur)
            assertEquals(listOf("episode-1"), vue.derniersParus.map { it.id })
            assertEquals(1, vue.abonnements.size)
        }

    @Test
    fun `la gestion ne se montre que si le compte peut gerer et la fonction est allumee`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            api.apercuDe =
                { _, _ -> PodcastsDuServeur(active = false, gestion = true, abonnements = listOf(podcastChannel())) }
            vm.ouvrirLaVue()
            advanceUntilIdle()
            assertFalse("P3 : fonction éteinte, sans action de gestion", vm.vue.value.gestion)

            gestionnaire()
            vm.ouvrirLaVue()
            advanceUntilIdle()
            assertTrue(vm.vue.value.gestion)
        }

    @Test
    fun `la deconnexion vide tout, et un autre compte relit la vue ouverte`() =
        runTest(mainDispatcherRule.dispatcher) {
            api.apercuDe = { url, _ ->
                PodcastsDuServeur(active = true, gestion = false, abonnements = listOf(podcastChannel(title = url)))
            }
            val vm = viewModel()
            vm.ouvrirLaVue()
            advanceUntilIdle()

            sessions.disconnect()
            advanceUntilIdle()
            assertNull(vm.vue.value.apercu)
            assertTrue(vm.vue.value.derniersParus.isEmpty())

            sessions.changerDeCompte("https://autre.test", "invite", password = "secret")
            advanceUntilIdle()
            assertEquals(listOf("https://autre.test"), vm.vue.value.abonnements.map { it.title })
        }

    // --- La page d'un abonnement ------------------------------------------------

    @Test
    fun `la page d'un abonnement se lit, et se relit sous un autre compte du meme serveur`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()
            assertEquals("abonnement-1", vm.page.value.detail?.abonnement?.id)

            sessions.changerDeCompte(connected.serverUrl, "invite", password = "secret")
            advanceUntilIdle()

            assertEquals(2, api.appels.count { it == "abonnement abonnement-1" })
            assertEquals("abonnement-1", vm.page.value.detail?.abonnement?.id)
            assertFalse(vm.page.value.autreServeur)
        }

    @Test
    fun `une page venue d'un autre serveur le dit et ne relit rien`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            sessions.changerDeCompte("https://autre.test", "admin", password = "secret")
            advanceUntilIdle()

            assertTrue(vm.page.value.autreServeur)
            assertNull("rien de l'ancien serveur ne reste", vm.page.value.detail)
            assertEquals(1, api.appels.count { it == "abonnement abonnement-1" })

            // L'écran rouvre la page à la reconnexion et à chaque retour.
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            assertTrue(vm.page.value.autreServeur)
            assertEquals("rien demandé au nouveau serveur", 1, api.appels.count { it == "abonnement abonnement-1" })
        }

    @Test
    fun `une page rouverte seule lit aussi l'apercu, d'ou viennent ses actions de gestion`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()

            // Après la mort du processus, seule la page se recrée.
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            assertTrue(vm.vue.value.gestion)
        }

    @Test
    fun `une page rouverte seule dont l'apercu ne se lit pas le dit, et se reprend`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            api.echecs["apercu"] = ServerException.Unreachable("hors ligne")

            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            assertEquals("Serveur injoignable.", vm.page.value.apercuIllisible)
            assertEquals("abonnement-1", vm.page.value.detail?.abonnement?.id)

            // « Réessayer » rouvre la page.
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            assertNull(vm.page.value.apercuIllisible)
            assertTrue(vm.vue.value.gestion)
        }

    @Test
    fun `une action ne part pas sous un autre compte que celui que l'ecran presente`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val _ = viewModel()
            // Un écran qui présente encore le compte d'avant : la session, elle,
            // a déjà changé.
            val presente = MutableStateFlow<ServerSession>(connected)
            val vm = PodcastsViewModel(PodcastsRepository(api, sessions, PositionsDesEpisodes()), presente)
            advanceUntilIdle()
            sessions.changerDeCompte(connected.serverUrl, "invite", password = "secret")
            advanceUntilIdle()

            vm.actualiser()
            advanceUntilIdle()

            assertFalse("actualiser" in api.appels)
        }

    @Test
    fun `une page rouverte par la navigation garde le serveur d'ou elle vient`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()

            // Ouverte sous un autre serveur, rouverte après la mort du
            // processus, alors que la session est sur celui-ci.
            vm.ouvrirAbonnement("abonnement-1", serveur = "https://autre.test")
            advanceUntilIdle()

            assertTrue(vm.page.value.autreServeur)
            assertEquals("rien demandé à ce serveur", 0, api.appels.count { it == "abonnement abonnement-1" })
        }

    @Test
    fun `le meme identifiant venu du serveur ouvert se relit, apres une page d'un autre serveur`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1", serveur = "https://autre.test")
            advanceUntilIdle()

            // Deux serveurs qui partagent un identifiant (une sauvegarde restaurée).
            vm.ouvrirAbonnement("abonnement-1", serveur = connected.serverUrl)
            advanceUntilIdle()

            assertFalse(vm.page.value.autreServeur)
            assertEquals("abonnement-1", vm.page.value.detail?.abonnement?.id)
        }

    @Test
    fun `une origine qui ne differe que d'une barre finale est le meme serveur`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()

            vm.ouvrirAbonnement("abonnement-1", serveur = connected.serverUrl.trimEnd('/') + "/")
            advanceUntilIdle()

            assertFalse(vm.page.value.autreServeur)
            assertEquals("abonnement-1", vm.page.value.detail?.abonnement?.id)
        }

    @Test
    fun `sans session, la page le dit`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            sessions.disconnect()
            advanceUntilIdle()

            assertTrue(vm.page.value.sansSession)
            assertNull(vm.page.value.detail)
        }

    @Test
    fun `un telechargement en cours fait relire la page toutes les cinq secondes, jusqu'a ce qu'il finisse`() =
        runTest(mainDispatcherRule.dispatcher) {
            var etat = EtatDEpisode.EnTelechargement
            api.abonnementDe = { _, _, id ->
                PodcastChannelDetail(podcastChannel(id), listOf(podcastEpisode(channelId = id, etat = etat)))
            }
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()
            val suivi = launch { vm.suivreLesTelechargements("abonnement-1") }

            advanceTimeBy(PodcastsViewModel.SUIVI_MS * 2)
            runCurrent()
            assertEquals("la lecture d'ouverture et deux relectures", 3, lectures())

            etat = EtatDEpisode.Pret
            advanceTimeBy(PodcastsViewModel.SUIVI_MS)
            runCurrent()
            assertEquals(4, lectures())
            advanceTimeBy(PodcastsViewModel.SUIVI_MS * 10)
            runCurrent()

            assertEquals("plus rien ne se télécharge : le suivi s'arrête", 4, lectures())
            assertFalse(suivi.isActive)
        }

    @Test
    fun `le suivi d'un telechargement s'arrete au bout de dix minutes`() =
        runTest(mainDispatcherRule.dispatcher) {
            api.abonnementDe = { _, _, id ->
                PodcastChannelDetail(
                    podcastChannel(id),
                    listOf(podcastEpisode(channelId = id, etat = EtatDEpisode.EnTelechargement)),
                )
            }
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            val suivi = launch { vm.suivreLesTelechargements("abonnement-1") }
            advanceTimeBy(PodcastsViewModel.SUIVI_MS * (PodcastsViewModel.SUIVI_TOURS + 10))
            runCurrent()

            assertFalse(suivi.isActive)
            assertEquals(1 + PodcastsViewModel.SUIVI_TOURS, lectures())
        }

    @Test
    fun `sans telechargement, le suivi ne relit rien`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            vm.suivreLesTelechargements("abonnement-1")

            assertEquals(1, lectures())
        }

    // --- La gestion -------------------------------------------------------------

    @Test
    fun `un abonnement reussi relit la vue`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            vm.ouvrirLaVue()
            advanceUntilIdle()

            vm.sAbonner("https://flux.test/rss")
            advanceUntilIdle()

            assertEquals(DemandeDAbonnement.Reussie, vm.vue.value.demande)
            assertTrue("sAbonner https://flux.test/rss" in api.appels)
            assertEquals(2, api.appels.count { it == "apercu" })

            vm.oublierLaDemande()
            assertEquals(DemandeDAbonnement.Aucune, vm.vue.value.demande)
        }

    @Test
    fun `un formulaire ferme pendant la demande n'en garde pas l'issue`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            // La demande attend sa réponse pendant que le formulaire se ferme.
            var porte = CompletableDeferred<Unit>()
            api.pendantLAppel = { if (it.startsWith("sAbonner")) porte.await() }

            vm.sAbonner("https://flux.test/rss")
            vm.oublierLaDemande()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals("la prochaine ouverture ne se referme pas", DemandeDAbonnement.Aucune, vm.vue.value.demande)

            porte = CompletableDeferred()
            api.echecs["sAbonner https://flux.test/rss"] = ServerException.Rejected("conflict", httpCode = 409)
            vm.sAbonner("https://flux.test/rss")
            vm.oublierLaDemande()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals(DemandeDAbonnement.Aucune, vm.vue.value.demande)
            assertEquals(
                "le refus se dit dans la vue",
                "Déjà abonné, ou le serveur tient déjà autant d'abonnements qu'il peut.",
                vm.vue.value.avis,
            )
        }

    @Test
    fun `un formulaire rouvert pendant la demande en recoit l'issue`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            val porte = CompletableDeferred<Unit>()
            api.pendantLAppel = { if (it.startsWith("sAbonner")) porte.await() }

            vm.sAbonner("https://flux.test/rss")
            vm.oublierLaDemande()
            vm.ouvrirLeFormulaire()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals("il se referme sur la réussite", DemandeDAbonnement.Reussie, vm.vue.value.demande)
        }

    @Test
    fun `l'issue d'une demande ne se dit pas sous le compte suivant`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirLaVue()
            advanceUntilIdle()
            val porte = CompletableDeferred<Unit>()
            api.pendantLAppel = { if (it.startsWith("sAbonner")) porte.await() }
            vm.sAbonner("https://flux.test/rss")

            sessions.changerDeCompte(connected.serverUrl, "invite", password = "secret")
            advanceUntilIdle()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals(DemandeDAbonnement.Aucune, vm.vue.value.demande)
            assertNull(vm.vue.value.avis)
        }

    @Test
    fun `un refus d'abonnement dit pourquoi`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()

            api.echecs["sAbonner https://flux.test/rss"] = ServerException.Rejected("conflict", httpCode = 409)
            vm.sAbonner("https://flux.test/rss")
            advanceUntilIdle()
            assertEquals(
                DemandeDAbonnement.Refusee("Déjà abonné, ou le serveur tient déjà autant d'abonnements qu'il peut."),
                vm.vue.value.demande,
            )

            api.echecs["sAbonner https://flux.test/rss"] = ServerException.Rejected("feed_rejected", httpCode = 422)
            vm.sAbonner("https://flux.test/rss")
            advanceUntilIdle()
            assertEquals(
                DemandeDAbonnement.Refusee("Ce flux n'a pas pu être lu : vérifiez l'adresse."),
                vm.vue.value.demande,
            )

            api.echecs["sAbonner https://flux.test/rss"] = ServerException.Rejected("not_found", httpCode = 404)
            vm.sAbonner("https://flux.test/rss")
            advanceUntilIdle()
            assertEquals(
                DemandeDAbonnement.Refusee(
                    "Le serveur a refusé : ce compte ne peut pas gérer les podcasts, ou ce qu'il visait n'existe plus.",
                ),
                vm.vue.value.demande,
            )
        }

    @Test
    fun `actualiser relit la vue tout de suite, puis apres dix secondes`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            vm.ouvrirLaVue()
            advanceUntilIdle()

            vm.actualiser()
            runCurrent()
            assertEquals(2, api.appels.count { it == "apercu" })

            advanceTimeBy(PodcastsViewModel.RELECTURE_APRES_ACTUALISATION_MS)
            runCurrent()
            assertEquals(3, api.appels.count { it == "apercu" })
        }

    @Test
    fun `se desabonner ferme la page et relit la vue, un refus se dit dans la page`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            vm.ouvrirLaVue()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            api.echecs["seDesabonner abonnement-1"] = ServerException.Rejected("not_found", httpCode = 404)
            vm.seDesabonner("abonnement-1")
            advanceUntilIdle()
            assertFalse(vm.page.value.desabonne)
            assertEquals(
                "Le serveur a refusé : ce compte ne peut pas gérer les podcasts, ou ce qu'il visait n'existe plus.",
                vm.page.value.avis,
            )
            vm.fermerLAvis()
            assertNull(vm.page.value.avis)

            vm.seDesabonner("abonnement-1")
            advanceUntilIdle()
            assertTrue(vm.page.value.desabonne)
            assertEquals(2, api.appels.count { it == "apercu" })
        }

    @Test
    fun `telecharger un episode relit sa page`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()

            vm.telecharger(podcastEpisode(etat = EtatDEpisode.Absent), depuisLaPage = true)
            advanceUntilIdle()

            assertTrue("telecharger episode-1" in api.appels)
            assertEquals(2, lectures())
        }

    @Test
    fun `l'echec d'un telechargement d'un abonnement ne se dit pas dans la page d'un autre`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()
            val porte = CompletableDeferred<Unit>()
            api.pendantLAppel = { if (it.startsWith("telecharger")) porte.await() }
            api.echecs["telecharger episode-1"] = ServerException.Rejected("not_found", httpCode = 404)
            vm.telecharger(podcastEpisode(etat = EtatDEpisode.Absent), depuisLaPage = true)

            // Un autre abonnement s'ouvre avant la réponse.
            vm.ouvrirAbonnement("abonnement-2")
            advanceUntilIdle()
            porte.complete(Unit)
            advanceUntilIdle()

            assertEquals("abonnement-2", vm.page.value.id)
            assertNull(vm.page.value.avis)
        }

    @Test
    fun `un telechargement touche dans la vue dit son echec dans la vue, meme si sa page reste en memoire`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            // La page de l'abonnement a été ouverte, puis quittée.
            vm.ouvrirAbonnement("abonnement-1")
            advanceUntilIdle()
            api.echecs["telecharger episode-1"] = ServerException.Rejected("not_found", httpCode = 404)

            vm.telecharger(podcastEpisode(etat = EtatDEpisode.Absent))
            advanceUntilIdle()

            assertNull("rien dans la page qu'on ne voit plus", vm.page.value.avis)
            assertEquals(
                "Le serveur a refusé : ce compte ne peut pas gérer les podcasts, ou ce qu'il visait n'existe plus.",
                vm.vue.value.avis,
            )
        }

    @Test
    fun `une relecture qui attend ne repart pas quand la session se ferme`() =
        runTest(mainDispatcherRule.dispatcher) {
            gestionnaire()
            val vm = viewModel()
            advanceUntilIdle()
            // Une lecture de la vue en vol, que la relecture d'après l'écriture attend.
            val porte = CompletableDeferred<Unit>()
            api.pendantLAppel = { if (it == "apercu") porte.await() }
            vm.ouvrirLaVue()
            vm.actualiser()

            sessions.disconnect()
            advanceUntilIdle()

            assertEquals("la vue vidée reste vide", VueDesPodcasts(), vm.vue.value)
            assertEquals("aucune lecture de plus", 1, api.appels.count { it == "apercu" })

            // La réponse suspendue, libérée, ne relance rien non plus.
            porte.complete(Unit)
            advanceUntilIdle()
            assertEquals(VueDesPodcasts(), vm.vue.value)
            assertEquals(1, api.appels.count { it == "apercu" })
        }

    private fun lectures() = api.appels.count { it == "abonnement abonnement-1" }
}
