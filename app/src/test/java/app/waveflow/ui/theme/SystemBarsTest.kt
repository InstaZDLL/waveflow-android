package app.waveflow.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.WindowCompat
import app.waveflow.model.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Les icônes des barres du système suivent le thème choisi dans l'application,
 * et non celui du système (#109).
 *
 * L'activité passe d'abord par `enableEdgeToEdge()` sans argument, comme
 * `MainActivity.onCreate` : c'est ce réglage, calé sur le système, que le
 * thème choisi doit défaire.
 */
@RunWith(RobolectricTestRunner::class)
class SystemBarsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Les icônes sont sombres (apparence claire) sur la barre d'état, puis sur celle de navigation. */
    private fun iconesSombres(): Pair<Boolean, Boolean> {
        compose.waitForIdle()
        val fenetre = compose.activity.window
        val controle = WindowCompat.getInsetsController(fenetre, fenetre.decorView)
        return controle.isAppearanceLightStatusBars to controle.isAppearanceLightNavigationBars
    }

    private fun afficher(choix: () -> ThemeChoice) {
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent {
            WaveFlowTheme(theme = choix()) { SystemBarsFollowTheme() }
        }
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `sur un systeme clair, le sombre choisi eclaircit les icones, et le clair les rassombrit`() {
        var choix by mutableStateOf(ThemeChoice.Dark)
        afficher { choix }

        assertEquals("sombre choisi : icônes claires", false to false, iconesSombres())

        choix = ThemeChoice.Light
        assertEquals("clair choisi : icônes sombres", true to true, iconesSombres())
    }

    @Test
    @Config(qualifiers = "night")
    fun `sur un systeme sombre, le clair choisi assombrit les icones, et le sombre les eclaircit`() {
        var choix by mutableStateOf(ThemeChoice.Light)
        afficher { choix }

        assertEquals("clair choisi : icônes sombres", true to true, iconesSombres())

        choix = ThemeChoice.Dark
        assertEquals("sombre choisi : icônes claires", false to false, iconesSombres())
    }

    @Test
    @Config(qualifiers = "night")
    fun `le theme du systeme suit le systeme`() {
        afficher { ThemeChoice.System }

        assertEquals(false to false, iconesSombres())
    }
}
