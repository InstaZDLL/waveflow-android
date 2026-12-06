package app.waveflow.ui.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Le décompte tel qu'il se dit, à l'écran comme au lecteur d'écran, et la
 * feuille qui le porte.
 */
@RunWith(RobolectricTestRunner::class)
class SleepTimerSheetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w640dp-h240dp-xhdpi", fontScale = 2f)
    fun `dans une fenetre basse a police doublee la derniere duree s'atteint`() {
        var choisie: Long? = null
        compose.setContent {
            SleepTimerSheet(remainingMs = { null }, onPick = { choisie = it }, onCancelTimer = {}, onDismiss = {})
        }

        compose.onNodeWithText("60 minutes").performScrollTo().assertIsDisplayed().performClick()

        assertEquals(3_600_000L, choisie)
    }

    @Test
    fun `le temps restant s'arrondit a la minute superieure`() {
        // Vers le haut : « 29 minutes » alors qu'il en reste 29 et demie
        // ferait croire que la minuterie a déjà mangé une minute.
        assertEquals("30 minutes", formatRemaining(29 * 60_000L + 30_000L))
        assertEquals("30 minutes", formatRemaining(30 * 60_000L))
    }

    @Test
    fun `les dernieres secondes se disent une minute, jamais zero`() {
        // « 0 minute » ferait croire que la minuterie est passée sans rien
        // faire, alors qu'elle est sur le point d'arrêter la lecture.
        assertEquals("1 minute", formatRemaining(1_000L))
        assertEquals("1 minute", formatRemaining(0L))
    }

    @Test
    fun `le singulier est respecte`() {
        assertEquals("1 minute", formatRemaining(60_000L))
        assertEquals("2 minutes", formatRemaining(61_000L))
    }
}
