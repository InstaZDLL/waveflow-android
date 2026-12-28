package app.waveflow.data.remote

import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.FiltreDeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Le branchement de l'application : l'effacement d'un compte atteint les réglages (E4). */
@RunWith(RobolectricTestRunner::class)
class EffacementDuFiltreTest {

    @Test
    fun `dans l'application, effacer un compte retire son filtre des reglages`() = runBlocking {
        val conteneur = ApplicationProvider.getApplicationContext<WaveFlowApp>().container
        val compte = "https://musique.test|efface"
        conteneur.preferencesStore.setFiltreDeSource(compte, FiltreDeSource.Serveur)
        assertEquals(FiltreDeSource.Serveur, conteneur.preferencesStore.filtreDeSource(compte).first())

        conteneur.releveDesDonnees.effacerLeCompte(compte)

        assertEquals(FiltreDeSource.Tout, conteneur.preferencesStore.filtreDeSource(compte).first())
    }
}
