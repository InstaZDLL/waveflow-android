package app.waveflow.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scénario 2 : le défilement de la liste des titres, puis de la grille des
 * albums. Deux mesures distinctes, pour que chaque écran ait ses chiffres.
 *
 * Seul le défilement est mesuré : le démarrage et la navigation jusqu'à la
 * liste se font dans `setupBlock`, hors de la trace.
 */
@RunWith(AndroidJUnit4::class)
class DefilementBibliothequeBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    @Before
    fun preparer() {
        repartirDUneInstallationNeuve()
    }

    @Test
    fun defilementDesTitres() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
        },
    ) {
        faireDefiler()
    }

    @Test
    fun defilementDesAlbums() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            ouvrirLesAlbums()
        },
    ) {
        faireDefiler()
    }
}
