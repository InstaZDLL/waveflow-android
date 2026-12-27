package app.waveflow.ui.server

import app.waveflow.data.remote.EchecDuNavigateur
import app.waveflow.data.remote.MethodesDuServeur
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.connexionDeTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Ce que l'écran dit et offre après un émetteur non confirmé (`docs/connexion-navigateur.md`, D9). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EmetteurNonConfirmeTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `apres un refus sur annonce, changer d'adresse fait relire l'annonce`() =
        runTest(mainDispatcherRule.dispatcher) {
            val api = FakeServerApi()
            val store = FakeSessionStore()
            val session = ServerSessionRepository(api, store, "Pixel de test", now = { 0L })
            val connexion = connexionDeTest(session, mainDispatcherRule.dispatcher, api, store)
            val viewModel = ServerViewModel(session, connexion)
            session.restore()
            connexion.relire()
            fun annoncer(annonce: Boolean) {
                api.methodes = Result.success(
                    MethodesDuServeur(motDePasse = true, fournisseur = "Authentik", emetteurAnnonce = annonce),
                )
            }
            annoncer(true)
            viewModel.chercher("https://musique.test")
            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()

            // Le serveur, revenu à une version antérieure, ne nomme plus son émetteur.
            annoncer(false)
            val sansEmetteur = { "app.waveflow:/connexion?code=c&state=${store.demande?.state}" }
            assertTrue(connexion.recevoir(sansEmetteur()))
            advanceUntilIdle()
            assertEquals(
                EchecDuNavigateur.EmetteurNonConfirme("https://musique.test").message(),
                viewModel.state.value.errorMessage,
            )

            viewModel.changerDAdresse()
            viewModel.chercher("https://musique.test")
            viewModel.ouvrirLeNavigateur()
            advanceUntilIdle()

            assertEquals(false, store.demande?.choix?.emetteurAnnonce)
            assertTrue(connexion.recevoir(sansEmetteur()))
            advanceUntilIdle()
            assertTrue(viewModel.state.value.isConnected)
        }

    @Test
    fun `un emetteur non confirme nomme l'hote attendu, et ne propose https qu'a une adresse en http`() {
        val https = "Si ce serveur est en https, touchez « Changer d'adresse » et saisissez-la avec https://."
        val verifiez = "Touchez « Changer d'adresse », vérifiez-la, puis recommencez."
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
}
