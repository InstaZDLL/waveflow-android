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
 * Scénario 3 : le défilement de la file d'attente, remplie de toute la
 * bibliothèque.
 *
 * La production n'a pas de bouton « Au hasard » sur toute la bibliothèque :
 * l'aléatoire n'y existe que sur un album, un artiste ou une playlist. Le geste
 * qui met toute la bibliothèque dans la file est l'appui sur un titre de la
 * liste, et c'est celui-ci qui est joué, sur le premier titre. L'ordre de la
 * file est ainsi le même à chaque itération.
 *
 * La lecture est mise en pause avant la mesure : chaque lancer attend la fin
 * du défilement plusieurs secondes, et pendant ces secondes, une lecture en
 * cours redessinerait l'écran. La mesure mêlerait alors le défilement au
 * redessin de la lecture, que le scénario 4 mesure à part.
 */
@RunWith(AndroidJUnit4::class)
class DefilementFileBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    @Before
    fun preparer() {
        repartirDUneInstallationNeuve()
    }

    @Test
    fun defilementDeLaFile() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            lancerLePremierTitre()
            mettreEnPause()
            deplierLeLecteur()
            ouvrirLaFile()
        },
    ) {
        faireDefiler(FILE_D_ATTENTE)
    }
}
