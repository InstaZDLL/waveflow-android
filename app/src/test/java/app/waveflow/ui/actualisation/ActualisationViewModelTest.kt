package app.waveflow.ui.actualisation

import app.waveflow.data.remote.Actualisation.Bilan
import app.waveflow.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** L'état commun de « tirer pour actualiser », et ce qu'il dit de sa fin. */
class ActualisationViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var appels = 0
    private var reponse = CompletableDeferred<Bilan>()

    private fun ecran() = ActualisationViewModel(flowOf(true)) {
        appels++
        reponse.await()
    }

    @Test
    fun `l'indicateur tourne des le geste, jusqu'a la fin du travail`() = runTest(mainDispatcherRule.dispatcher) {
        val ecran = ecran()
        assertEquals(EtatDActualisation.REPOS, ecran.etat.value)

        ecran.actualiser()
        assertEquals(EtatDActualisation.EN_COURS, ecran.etat.value)

        reponse.complete(Bilan.FAIT)
        assertEquals(EtatDActualisation.FAITE, ecran.etat.value)
    }

    @Test
    fun `les gestes faits pendant une actualisation s'y fondent, celui d'apres en lance une autre`() =
        runTest(mainDispatcherRule.dispatcher) {
            val ecran = ecran()
            repeat(10) { ecran.actualiser() }
            assertEquals(1, appels)

            reponse.complete(Bilan.FAIT)
            reponse = CompletableDeferred()
            ecran.actualiser()

            assertEquals(2, appels)
            assertEquals(EtatDActualisation.EN_COURS, ecran.etat.value)
        }

    @Test
    fun `chaque echec arrete l'indicateur et se dit`() = runTest(mainDispatcherRule.dispatcher) {
        val attendus = mapOf(
            Bilan.SANS_RESEAU to "Pas de réseau.",
            Bilan.INJOIGNABLE to "Serveur injoignable.",
            Bilan.ECHEC to "L'actualisation n'a pas abouti.",
            Bilan.LA_SUITE_ATTEND to "Catalogue du serveur en cours de lecture…",
        )
        val ecran = ecran()
        for ((bilan, texte) in attendus) {
            reponse = CompletableDeferred(bilan)
            ecran.actualiser()
            assertEquals(EtatDActualisation.REPOS, ecran.etat.value)
            assertEquals(texte, ecran.avis.first())
        }
    }

    @Test
    fun `un compte ferme en route arrete l'indicateur sans rien dire`() = runTest(mainDispatcherRule.dispatcher) {
        val ecran = ecran()
        var avis: String? = null
        backgroundScope.launch(mainDispatcherRule.dispatcher) { ecran.avis.collect { avis = it } }

        reponse.complete(Bilan.AUTRE_SESSION)
        ecran.actualiser()

        assertEquals(EtatDActualisation.REPOS, ecran.etat.value)
        assertNull(avis)
    }
}
