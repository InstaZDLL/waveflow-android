package app.waveflow.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Le prédicat [texteEntier] lui-même, sur un `Text` d'une ligne comme ceux de
 * `PrimaryPill` et de `CategorySelector` : un libellé trop long pour sa boîte
 * n'y passe pas, qu'il soit coupé ou terminé par « … ». `NATIVE` pour que le
 * texte se mesure.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class TexteEntierTest {

    @get:Rule
    val compose = createComposeRule()

    private fun poser(texte: String, largeur: Int, overflow: TextOverflow) {
        compose.setContent {
            Box(Modifier.width(largeur.dp)) {
                Text(texte, maxLines = 1, overflow = overflow)
            }
        }
    }

    @Test
    fun `un libelle court qui tient est entier`() {
        poser("Lire", largeur = 200, overflow = TextOverflow.Clip)

        assertTrue(compose.onNodeWithText("Lire", useUnmergedTree = true).texteEntier())
    }

    @Test
    fun `un libelle trop long, coupe a la ligne, n'est pas entier`() {
        poser(LONG, largeur = 60, overflow = TextOverflow.Clip)

        assertFalse(compose.onNodeWithText(LONG, useUnmergedTree = true).texteEntier())
    }

    @Test
    fun `un libelle trop long, termine par des points de suspension, n'est pas entier`() {
        poser(LONG, largeur = 60, overflow = TextOverflow.Ellipsis)

        assertFalse(compose.onNodeWithText(LONG, useUnmergedTree = true).texteEntier())
    }

    private companion object {
        const val LONG = "Aléatoire dans toute la bibliothèque"
    }
}
