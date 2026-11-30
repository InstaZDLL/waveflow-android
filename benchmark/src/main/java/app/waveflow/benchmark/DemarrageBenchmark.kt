package app.waveflow.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scénario 1 : le démarrage à froid jusqu'à l'accueil.
 *
 * `timeToInitialDisplayMs` seulement : l'application ne pose pas
 * `reportFullyDrawn`, il n'y a donc pas de `timeToFullDisplayMs` à lire.
 */
@RunWith(AndroidJUnit4::class)
class DemarrageBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    /**
     * Un premier lancement hors mesure : il crée la base et les préférences,
     * ce que les dix itérations mesurées n'ont plus à faire. Sans lui, la
     * première itération porterait seule ce coût d'installation.
     */
    @Before
    fun preparer() {
        repartirDUneInstallationNeuve()
        lancerUneFoisHorsMesure()
    }

    @Test
    fun demarrageAFroid() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
    ) {
        startActivityAndWait()
        attendreLAccueil()
    }
}
