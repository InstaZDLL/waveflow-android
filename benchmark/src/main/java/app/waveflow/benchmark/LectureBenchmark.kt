package app.waveflow.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** La durée d'écoute mesurée, sans toucher l'écran. */
private const val ECOUTE_MS = 10_000L

/**
 * Le temps laissé aux animations d'ouverture avant la mesure : pendant la
 * lecture, l'écran n'est jamais au repos, on ne peut donc pas attendre le repos.
 */
private const val APAISEMENT_MS = 1_000L

/**
 * Scénario 4 : le redessin pendant la lecture, l'écran laissé tranquille.
 *
 * Personne ne touche l'écran : chaque image dessinée l'est pour suivre la
 * lecture (progression, symbole qui respire). Le nombre d'images,
 * `frameCount`, compte donc autant que leur durée — un écran qui ne change pas
 * ne devrait presque rien redessiner. Deux mesures : le mini-lecteur, sur la
 * liste des titres où la lecture a été lancée, puis le lecteur déplié.
 */
@RunWith(AndroidJUnit4::class)
class LectureBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    @Before
    fun preparer() {
        repartirDUneInstallationNeuve()
    }

    @Test
    fun lectureSurLeMiniLecteur() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            lancerLePremierTitre()
            Thread.sleep(APAISEMENT_MS)
        },
    ) {
        Thread.sleep(ECOUTE_MS)
    }

    @Test
    fun lectureSurNowPlaying() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            lancerLePremierTitre()
            deplierLeLecteur()
            Thread.sleep(APAISEMENT_MS)
        },
    ) {
        Thread.sleep(ECOUTE_MS)
    }
}
