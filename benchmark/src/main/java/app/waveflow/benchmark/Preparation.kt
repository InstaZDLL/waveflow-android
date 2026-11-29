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
 * Chaque scénario part du même état : sans historique d'écoute, l'accueil ne
 * dépend pas de ce qu'un scénario précédent a joué. Gradle désinstalle
 * l'application à la fin de chaque passe, ce qui retire aussi la permission :
 * elle s'accorde donc ici, et non une fois pour toutes par le script de
 * préparation.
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
