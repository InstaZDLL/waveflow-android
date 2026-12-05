package app.waveflow.benchmark

import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scénario 5 (lot 6) : le défilement d'une longue playlist, qui tient toute la
 * bibliothèque de l'émulateur.
 *
 * La playlist se remplit avant la mesure, une fois par scénario, par les
 * gestes de l'utilisateur ([remplirLaPlaylist]) : la base de l'application ne
 * s'atteint pas autrement depuis le banc, la variante mesurée n'étant pas
 * déboguable. Les mêmes gestes valent pour `main` et pour le lot 6 — le menu
 * d'une ligne de titre, puis la feuille « Ajouter à une playlist », qui n'ont
 * pas changé —, si bien que les deux mesurent la même playlist.
 *
 * Seul le défilement est mesuré : le démarrage et la navigation jusqu'à la
 * playlist se font dans `setupBlock`, hors de la trace.
 */
@RunWith(AndroidJUnit4::class)
class DefilementPlaylistBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    @Before
    fun preparer() {
        // Sous l'API 34, sur un appareil non rooté, CompilationMode.Partial
        // réinstalle l'application avant la mesure, et sa base avec : la
        // playlist remplie ici n'existerait plus.
        assumeTrue(
            "La playlist du banc ne survit pas à la réinstallation de Partial sous l'API 34",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        )
        repartirDUneInstallationNeuve()
        remplirLaPlaylist()
    }

    @Test
    fun defilementDUnePlaylist() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            ouvrirLaPlaylist()
        },
    ) {
        faireDefiler()
    }
}

/** Le nom de la playlist que remplit le banc. */
private const val PLAYLIST = "Banc longue"

/** Au moins autant de titres : le jeu en pousse 60, l'image de l'AVD en ajoute. */
private const val TITRES_AU_MOINS = 60

/** La part de la hauteur de la liste que parcourt un glissement de remplissage. */
private const val PAS_DE_GLISSEMENT = 0.6f
private const val ETAPES_DU_GLISSEMENT = 20

/** Deux glissements sans menu nouveau : la liste est au bout. */
private const val GLISSEMENTS_A_VIDE = 2

/**
 * Depuis la bibliothèque, ouvre la vue des playlists puis la playlist du
 * banc, et attend sa liste. « Aléatoire » est l'action de l'en-tête que
 * l'ancienne page et celle du lot 6 ont en commun.
 */
internal fun MacrobenchmarkScope.ouvrirLaPlaylist() {
    device.wait(Until.findObject(By.text("Playlists")), ATTENTE_MS)?.click()
        ?: error("Introuvable après $ATTENTE_S s : la pastille Playlists")
    device.wait(Until.findObject(By.text(PLAYLIST)), ATTENTE_MS)?.click()
        ?: error("Introuvable après $ATTENTE_S s : la playlist « $PLAYLIST » — le remplissage a-t-il eu lieu ?")
    device.wait(Until.findObject(By.text("Aléatoire")), ATTENTE_MS)
        ?: error("Introuvable après $ATTENTE_S s : la page de la playlist")
}

/**
 * Crée la playlist du banc et y met chaque titre de la liste des titres, dans
 * leur ordre, par le menu de chaque ligne : « Ajouter à une playlist », puis
 * « Nouvelle playlist » pour le premier et le nom de la playlist pour les
 * suivants. L'application est ensuite arrêtée.
 *
 * Une ligne se reconnaît à son menu (« Options de … ») ; seul un menu entier à
 * l'écran est touché, pour que l'appui ne tombe pas sur la barre voisine.
 */
internal fun remplirLaPlaylist() {
    val appareil = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    appareil.executeShellCommand("am start -W -n $PAQUET/.MainActivity")
    appareil.attendre(By.textContains("titres"), "l'accueil")
    appareil.attendre(By.text("Bibliothèque"), "l'onglet Bibliothèque").click()
    appareil.attendre(By.descStartsWith("Options de "), "la liste des titres")

    val faits = mutableSetOf<String>()
    var aVide = 0
    while (aVide < GLISSEMENTS_A_VIDE) {
        val menu = appareil.findObjects(By.descStartsWith("Options de "))
            .firstOrNull { it.contentDescription !in faits && it.visibleBounds.height() >= it.visibleBounds.width() }
        if (menu == null) {
            appareil.glisserVersLeBas()
            aVide++
            continue
        }
        aVide = 0
        faits += menu.contentDescription
        menu.click()
        appareil.attendre(By.text("Ajouter à une playlist"), "le menu de la ligne").click()
        if (faits.size == 1) {
            appareil.attendre(By.text("Nouvelle playlist"), "la feuille d'ajout").click()
            appareil.attendre(By.clazz("android.widget.EditText"), "le champ du nom").text = PLAYLIST
            appareil.attendre(By.text("Créer"), "le bouton Créer").click()
        } else {
            appareil.attendre(By.text(PLAYLIST), "la playlist dans la feuille").click()
        }
        check(appareil.wait(Until.gone(By.text("Nouvelle playlist")), ATTENTE_MS)) {
            "La feuille d'ajout ne s'est pas fermée"
        }
    }
    check(faits.size >= TITRES_AU_MOINS) {
        "${faits.size} titres seulement dans la playlist : la bibliothèque de l'émulateur est-elle préparée ?"
    }
    appareil.executeShellCommand("am force-stop $PAQUET")
}

/** Fait monter la liste la plus haute de l'écran d'une part de sa hauteur. */
private fun UiDevice.glisserVersLeBas() {
    val liste = findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }
        ?: error("Aucune liste qui défile à l'écran")
    val bornes = liste.visibleBounds
    val x = bornes.centerX()
    val course = (bornes.height() * PAS_DE_GLISSEMENT).toInt()
    swipe(x, bornes.centerY() + course / 2, x, bornes.centerY() - course / 2, ETAPES_DU_GLISSEMENT)
    waitForIdle(ATTENTE_MS)
}

private fun UiDevice.attendre(selecteur: BySelector, quoi: String): UiObject2 =
    wait(Until.findObject(selecteur), ATTENTE_MS) ?: error("Introuvable après $ATTENTE_S s : $quoi")
