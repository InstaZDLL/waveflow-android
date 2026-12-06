package app.waveflow.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/*
 * Les gestes que partagent les scénarios : rejoindre un écran, lancer la
 * lecture, faire défiler. L'application est pilotée par ce qu'elle montre à
 * l'accessibilité — libellés et descriptions —, sans identifiant posé pour
 * l'occasion : le lot M ne touche aucun écran. Un libellé qui change casse
 * donc le scénario qui le cherche, et c'est voulu : il échoue en nommant ce
 * qu'il n'a pas trouvé, plutôt que de mesurer un autre écran.
 */

/** La part de la largeur gardée hors du geste, pour ne pas déclencher le retour par glissement. */
private const val MARGE_DU_GESTE = 5

/**
 * Le départ des scénarios d'images : l'application arrêtée (le service de
 * lecture avec elle), relancée à froid, jusqu'à l'accueil.
 *
 * Ces scénarios ne passent pas `StartupMode.COLD` à macrobenchmark : en ce
 * mode, il tue l'application *après* `setupBlock`, pour mesurer son
 * démarrage, et la mesure défilerait alors l'écran d'accueil d'Android. Ils
 * l'arrêtent donc eux-mêmes, au début de `setupBlock`.
 */
internal fun MacrobenchmarkScope.demarrerSurLAccueil() {
    killProcess()
    startActivityAndWait()
    attendreLAccueil()
}

/** Attend l'accueil : la barre du bas et la bibliothèque de l'appareil lue. */
internal fun MacrobenchmarkScope.attendreLAccueil() {
    attendre(By.text("Bibliothèque"), "la barre du bas")
    // Les compteurs de l'accueil ne s'affichent qu'une fois le MediaStore lu.
    attendre(By.textContains("titres"), "les compteurs de l'accueil")
}

/** Ouvre l'onglet Bibliothèque, sur la liste des titres. */
internal fun MacrobenchmarkScope.ouvrirLesTitres() {
    attendre(By.text("Bibliothèque"), "l'onglet Bibliothèque").click()
    attendre(By.text("Titres"), "le sous-onglet Titres")
    listePrincipale()
}

/** Depuis la bibliothèque, ouvre la grille des albums. */
internal fun MacrobenchmarkScope.ouvrirLesAlbums() {
    attendre(By.text("Albums"), "le sous-onglet Albums").click()
    // Rien ne joue ici : le repos arrive, et la grille a remplacé la liste.
    device.waitForIdle(ATTENTE_MS)
    listePrincipale()
}

/**
 * Lance le premier titre de la liste : toute la bibliothèque entre dans la
 * file, dans l'ordre de la liste. Attend que la lecture ait vraiment démarré —
 * le mini-lecteur propose alors « Pause ».
 */
internal fun MacrobenchmarkScope.lancerLePremierTitre() {
    // Depuis le lot 5, l'en-tête de la liste porte un bouton cliquable, le tri,
    // avant les titres : une ligne de titre se reconnaît à son menu
    // (« Options de … »). Les anciennes lignes, sans menu, restent reconnues
    // par le premier élément cliquable, pour mesurer `main` avec le même code.
    val lignes = listePrincipale().children.filter { it.isClickable }
    val premier = lignes.firstOrNull { it.hasObject(By.descStartsWith("Options de ")) }
        ?: lignes.firstOrNull()
        ?: error("Aucun titre cliquable dans la liste : la bibliothèque de l'émulateur est-elle préparée ?")
    premier.click()
    attendre(By.desc("Pause"), "la lecture démarrée")
}

/** Met la lecture en pause depuis le mini-lecteur, et attend qu'elle le soit. */
internal fun MacrobenchmarkScope.mettreEnPause() {
    attendre(By.desc("Pause"), "le bouton Pause du mini-lecteur").click()
    attendre(By.desc("Lecture"), "la lecture en pause")
}

/**
 * Déplie le lecteur depuis le mini-lecteur.
 *
 * Le mini-lecteur n'a ni libellé ni description propre : on le reconnaît à son
 * icône « Morceau suivant ». Le premier ancêtre cliquable de l'icône est son
 * bouton, qui passerait au morceau suivant ; la plaque qui déplie le lecteur
 * est l'ancêtre cliquable suivant, large comme l'écran.
 */
internal fun MacrobenchmarkScope.deplierLeLecteur() {
    var noeud: UiObject2? = attendre(By.desc("Morceau suivant"), "le mini-lecteur")
    while (noeud != null && !(noeud.isClickable && noeud.visibleBounds.width() > device.displayWidth / 2)) {
        noeud = noeud.parent
    }
    checkNotNull(noeud) { "Aucune plaque cliquable autour de « Morceau suivant » : le mini-lecteur a changé" }
        .click()
    attendre(By.desc("Réduire le lecteur"), "le lecteur déplié")
}

/**
 * La file d'attente : la liste que l'application nomme « file-d-attente »
 * (`QueueScreen.kt`). La plus grande surface qui défile ne convient pas ici :
 * la liste des titres reste dans l'arbre d'accessibilité sous le lecteur
 * déplié, plus haute que la file, et un geste à ses coordonnées tomberait sur
 * les commandes du lecteur. Les lignes de la file ne portent plus de boutons
 * « Retirer … » : ce sont des actions du lecteur d'écran, que UiAutomator ne
 * voit pas.
 */
internal val FILE_D_ATTENTE: BySelector = By.res("file-d-attente")

/** N'importe quelle surface qui défile : la plus grande est retenue. */
private val QUI_DEFILE: BySelector = By.scrollable(true)

/** Dans le lecteur déplié, montre la file d'attente. */
internal fun MacrobenchmarkScope.ouvrirLaFile() {
    attendre(By.descStartsWith("Voir la file"), "le bouton de la file").click()
    // L'en-tête de la file : en capitales dans le lecteur d'avant Sonic
    // Editorial, en titre de la feuille depuis.
    attendre(By.text(Pattern.compile("FILE D'ATTENTE|File d'attente")), "la file d'attente")
    listePrincipale(FILE_D_ATTENTE)
}

/**
 * Le même parcours à chaque itération : deux lancers vers le bas, deux vers le
 * haut, sur la plus grande surface que désigne [cible]. Chacun attend que la
 * liste s'arrête (`fling` attend la fin du défilement), et non que l'écran soit
 * au repos : pendant la lecture, il ne l'est jamais.
 *
 * La liste se cherche à nouveau avant chaque lancer : un nœud trouvé dans
 * `setupBlock` est périmé une fois la trace démarrée (`StaleObjectException`).
 */
internal fun MacrobenchmarkScope.faireDefiler(cible: BySelector = QUI_DEFILE) {
    val gestes = List(2) { Direction.DOWN } + List(2) { Direction.UP }
    for (sens in gestes) {
        val liste = listePrincipale(cible)
        liste.setGestureMargin(device.displayWidth / MARGE_DU_GESTE)
        liste.fling(sens)
    }
}

/**
 * La plus grande surface que désigne [cible] : la liste ou la grille, et non
 * la rangée des sous-onglets, qui défile aussi.
 */
private fun MacrobenchmarkScope.listePrincipale(cible: BySelector = QUI_DEFILE): UiObject2 {
    attendre(cible, "une liste qui défile")
    return device.findObjects(cible)
        .maxByOrNull { it.visibleBounds.height() }
        ?: error("Aucune liste qui défile à l'écran")
}

private fun MacrobenchmarkScope.attendre(selecteur: BySelector, quoi: String): UiObject2 =
    device.wait(Until.findObject(selecteur), ATTENTE_MS)
        ?: error("Introuvable après $ATTENTE_S s : $quoi")
