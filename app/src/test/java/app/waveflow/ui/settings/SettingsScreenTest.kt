package app.waveflow.ui.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import app.waveflow.model.AppPreferences
import app.waveflow.model.ReglagesEgaliseur
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.texteEntier
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La page des réglages de Sonic Editorial, telle que l'utilisateur et le
 * lecteur d'écran la voient. `NATIVE` pour que le texte se mesure (la police
 * doublée) ; l'égaliseur ouvert, pour que la section *Son* soit la plus longue
 * qu'elle puisse être.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var retours = 0

    private val preferences = AppPreferences(equalizer = ReglagesEgaliseur.PAR_DEFAUT.avecActif(true))

    private fun poser(onBack: (() -> Unit)? = { retours++ }) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                SettingsScreen(
                    preferences = preferences,
                    isServerConnected = false,
                    serverSummary = null,
                    appVersion = "1.0.0",
                    onThemeChange = {},
                    onOpenServer = {},
                    onBack = onBack,
                )
            }
        }
    }

    /** Tous les textes de la page, un nœud par `Text` (arbre non fusionné). */
    private fun textes(): List<SemanticsNodeInteraction> {
        val estUnTexte = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val noeuds = compose.onAllNodes(estUnTexte, useUnmergedTree = true)
        return List(noeuds.fetchSemanticsNodes().size) { noeuds[it] }
    }

    @Test
    fun `le titre de la page est un en-tete, et le retour a un nom`() {
        poser()

        compose.onNode(hasText("Réglages") and isHeading()).assertExists()
        compose.onNodeWithContentDescription("Retour").performClick()

        assertEquals(1, retours)
    }

    @Test
    fun `sans retour, l'ecran ne montre que les sections, sous l'en-tete de qui l'accueille`() {
        poser(onBack = null)

        compose.onAllNodesWithContentDescription("Retour").assertCountEquals(0)
        compose.onAllNodes(hasText("Réglages")).assertCountEquals(0)
        compose.onNodeWithText("Apparence").assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee le titre tient sur une ligne et aucun texte n'est coupe`() {
        poser()

        assertTrue("« Réglages » coupé", compose.onNode(hasText("Réglages"), useUnmergedTree = true).texteEntier())
        val textes = textes()
        assertTrue("trop peu de textes trouvés : ${textes.size}", textes.size > 20)
        textes.forEach { noeud ->
            noeud.performScrollTo()
            val texte = noeud.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            assertTrue("coupé : $texte", noeud.pasCoupe())
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee en paysage tout s'atteint au defilement, et le retour reste a portee`() {
        poser()

        textes().forEach { it.performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Version 1.0.0").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retour").assertIsDisplayed()
    }
}

/**
 * Le texte de ce nœud n'est coupé nulle part, sur autant de lignes qu'il en
 * faut : ni en hauteur, ni par « … », ni au bord droit. [texteEntier] exige
 * une seule ligne ; ici, un résumé a le droit de passer à la ligne.
 */
private fun SemanticsNodeInteraction.pasCoupe(): Boolean {
    val mises = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(mises)
    val mise = mises.single()
    return !mise.didOverflowHeight &&
        (0 until mise.lineCount).none { mise.isLineEllipsized(it) || mise.getLineRight(it) > mise.size.width }
}
