package app.waveflow.benchmark

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/*
 * Ce qui se règle hors des gestes : l'état de l'application avant un
 * scénario, et les réglages communs du banc.
 */

/** Le paquet mesuré : la variante `benchmark` de `:app` garde l'identifiant de la release. */
internal const val PAQUET = "app.waveflow"

/** Dix itérations par scénario : la médiane et le P90 en sortent, plan du lot M. */
internal const val ITERATIONS = 10

/** Combien de temps attendre qu'un écran se montre avant de déclarer le scénario cassé. */
internal const val ATTENTE_S = 10L
internal const val ATTENTE_MS = ATTENTE_S * 1_000L

/**
 * Combien UiAutomator attend que l'écran soit au repos avant chaque recherche.
 * Dix secondes par défaut ; or pendant la lecture l'écran ne l'est jamais, et
 * ces attentes s'ajouteraient à la mesure du défilement de la file. Chaque
 * attente du banc porte sur une condition précise (`Until`), le repos n'est
 * donc pas nécessaire.
 */
private const val REPOS_MS = 500L

private const val PERMISSION_AUDIO = "android.permission.READ_MEDIA_AUDIO"

/**
 * Remet l'application dans l'état d'une première installation, la permission
 * audio accordée.
 *
 * Appelée une fois par scénario, avant `measureRepeated`, et non à chaque
 * itération : chaque scénario part du même état, sans rien de ce qu'un
 * scénario précédent a joué. D'une itération à l'autre, seul ce que
 * l'application écrit sur le disque survit à l'arrêt du processus :
 * - l'historique d'écoute, d'où l'accueil tire « reprendre » et les écoutes
 *   récentes, note une piste après vingt secondes de lecture
 *   (`PlaybackService.DELAI_ECOUTE_MS`). Le processus n'est tué qu'au début
 *   de l'itération suivante, après la trace : une itération de lecture
 *   dépasse souvent ces vingt secondes (Now Playing, le plus souvent), et
 *   la première piste entre alors dans l'historique. Seul l'accueil la
 *   montre, et il n'est traversé que pendant la préparation, hors mesure ;
 * - la file, la position de lecture et l'onglet ouvert ne sont pas
 *   enregistrés : chaque itération repart d'une file vide ;
 * - la suggestion du jour (`TirageStore`) est tirée au premier accueil et
 *   gardée pour la journée.
 *
 * Gradle désinstalle l'application à la fin de chaque passe, ce qui retire
 * aussi la permission : elle s'accorde donc ici, et non une fois pour toutes
 * par le script de préparation.
 */
internal fun repartirDUneInstallationNeuve() {
    Configurator.getInstance().waitForIdleTimeout = REPOS_MS
    val appareil = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    appareil.executeShellCommand("pm clear $PAQUET")
    appareil.executeShellCommand("pm grant $PAQUET $PERMISSION_AUDIO")
}

/**
 * Lance l'application une fois jusqu'à l'accueil, puis l'arrête : la base et
 * les préférences sont créées, l'état est celui du deuxième lancement.
 */
internal fun lancerUneFoisHorsMesure() {
    val appareil = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    appareil.executeShellCommand("am start -W -n $PAQUET/.MainActivity")
    check(appareil.wait(Until.hasObject(By.textContains("titres")), ATTENTE_MS)) {
        "Le lancement hors mesure n'a pas atteint l'accueil en $ATTENTE_S s"
    }
    appareil.executeShellCommand("am force-stop $PAQUET")
}
