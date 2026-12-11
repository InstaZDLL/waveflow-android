package app.waveflow.ui.perso

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import app.waveflow.model.ThemeChoice
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La feuille « Noter » (`docs/donnees-personnelles.md`, D24, D25). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeuilleDeNoteTest {

    @get:Rule
    val compose = createComposeRule()

    private fun montree(): Boolean = compose.onAllNodes(hasText("Noter")).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `la feuille ouverte sous un compte se cache sans session, et se ferme sous un autre`() {
        var compte by mutableStateOf<String?>("admin")
        lateinit var notation: NotationDePiste
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                notation = rememberNotationDePiste()
                notation.Feuille({ compte?.let { PersoDeLEntite(false, 0, {}, {}, it) } }, sessionFermee = false)
            }
        }
        compose.runOnIdle { notation.ouvrir("admin", PISTE, "Aube") }
        compose.waitForIdle()
        assertTrue(montree())

        // La session se relit : la feuille se cache, et revient avec elle.
        compte = null
        compose.waitForIdle()
        assertFalse(montree())
        compte = "admin"
        compose.waitForIdle()
        assertTrue(montree())

        // Un autre compte s'ouvre : ses étoiles écriraient sous lui. Elle se
        // ferme, et ne revient pas avec admin.
        compte = "bruno"
        compose.waitForIdle()
        assertFalse(montree())
        compte = "admin"
        compose.waitForIdle()
        assertFalse(montree())
    }

    @Test
    fun `une session fermee ferme la feuille, qui ne revient pas a la reconnexion`() {
        var compte by mutableStateOf<String?>("admin")
        var fermee by mutableStateOf(false)
        lateinit var notation: NotationDePiste
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                notation = rememberNotationDePiste()
                notation.Feuille({ compte?.let { PersoDeLEntite(false, 0, {}, {}, it) } }, sessionFermee = fermee)
            }
        }
        compose.runOnIdle { notation.ouvrir("admin", PISTE, "Aube") }
        compose.waitForIdle()
        assertTrue(montree())

        // On se déconnecte, puis on se reconnecte au même compte.
        compte = null
        fermee = true
        compose.waitForIdle()
        assertFalse(montree())
        compte = "admin"
        fermee = false
        compose.waitForIdle()
        assertFalse(montree())
    }

    @Test
    @Config(qualifiers = "w360dp-h320dp-xhdpi", fontScale = 2f)
    fun `sur une fenetre basse en grande police, la derniere etoile s'atteint en defilant`() {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                FeuilleDeNote(
                    titre = "Un titre de piste qui n'en finit pas ".repeat(6),
                    note = 0,
                    onNoter = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Noter 5 étoiles").performScrollTo().assertIsDisplayed()
    }

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
    }
}
