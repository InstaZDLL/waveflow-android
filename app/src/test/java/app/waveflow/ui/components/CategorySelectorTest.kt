package app.waveflow.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.waveflow.model.ThemeChoice
import app.waveflow.ui.library.LIBRARY_SELECTOR
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Le sélecteur de la bibliothèque, mesuré pour de bon : la pastille ouverte se
 * voit en entier, même la dernière, même à police doublée.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CategorySelectorTest {

    @get:Rule
    val compose = createComposeRule()

    private var ouverte by mutableStateOf(LibraryTab.Albums)

    private fun poser(depart: LibraryTab) {
        ouverte = depart
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                CategorySelector(
                    entries = LIBRARY_SELECTOR,
                    selected = ouverte,
                    label = { it.label },
                    onSelect = { ouverte = it },
                    gutter = 20.dp,
                )
            }
        }
    }

    /** La pastille tient entre les bords de l'écran, sans rien de coupé. */
    private fun assertEntiere(libelle: String) {
        compose.waitForIdle()
        val largeur = compose.onRoot().fetchSemanticsNode().size.width
        val onglet = compose.onNode(
            hasText(libelle) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).fetchSemanticsNode()
        val gauche = onglet.positionInRoot.x
        val droite = gauche + onglet.size.width
        assertTrue("« $libelle » commence hors de l'écran ($gauche)", gauche >= 0f)
        assertTrue("« $libelle » déborde de l'écran ($droite > $largeur)", droite <= largeur)
    }

    @Test
    fun `la derniere pastille ouverte se voit en entier des l'arrivee`() {
        poser(LibraryTab.Server)

        assertEntiere("Serveur")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee aussi, la pastille ouverte se voit en entier`() {
        poser(LibraryTab.Server)

        assertEntiere("Serveur")
    }

    @Test
    fun `changer de vue amene la pastille ouverte a l'ecran`() {
        poser(LibraryTab.Albums)
        assertEntiere("Albums")

        ouverte = LibraryTab.Server

        assertEntiere("Serveur")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee, revenir a la premiere la ramene aussi`() {
        poser(LibraryTab.Server)
        assertEntiere("Serveur")

        ouverte = LibraryTab.Albums

        assertEntiere("Albums")
    }
}
