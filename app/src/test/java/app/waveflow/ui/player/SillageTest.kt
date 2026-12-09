package app.waveflow.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import app.waveflow.playback.AbLoopState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Le sillage, la progression du lecteur plein écran et du panneau de
 * lecture. Il remplace la barre qui remplaçait le `Slider` de Material : ce
 * que celui-ci faisait sans qu'on le demande — aller où l'on touche, suivre
 * le doigt et ne déplacer la lecture qu'au lâcher, se laisser lire et régler
 * par un lecteur d'écran ou au clavier — doit se faire encore, et un geste
 * commencé sur un morceau ne finit pas dans le suivant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SillageTest {

    @get:Rule
    val compose = createComposeRule()

    private val sauts = mutableListOf<Long>()

    /** Le morceau à l'écran : un test peut le changer sous la barre. */
    private var piste by mutableStateOf(PISTE)

    /** La durée annoncée par le lecteur : elle aussi peut changer sous la barre. */
    private var duree by mutableStateOf(DUREE)

    private fun afficher(durationMs: Long = DUREE) {
        duree = durationMs
        compose.setContent {
            WaveFlowTheme {
                Sillage(
                    positionMs = 30_000L,
                    durationMs = duree,
                    trackKey = piste,
                    playing = false,
                    onSeek = { sauts += it },
                )
            }
        }
    }

    private fun barre() = compose.onNodeWithContentDescription("Position dans le morceau")

    @Test
    fun `l'avancement est la position sur la duree, borne, nul sans duree`() {
        assertEquals(0.5f, playbackProgress(50_000L, 100_000L), 0f)
        assertEquals(1f, playbackProgress(120_000L, 100_000L), 0f)
        assertEquals(0f, playbackProgress(5_000L, 0L), 0f)
    }

    @Test
    fun `le temps restant se lit en negatif, sauf dans la derniere seconde`() {
        afficher()

        compose.onNodeWithText("−2:50").assertExists()
        assertEquals("0:00", remainingTimeLabel(DUREE, DUREE - 400L))
        assertEquals("−0:01", remainingTimeLabel(DUREE, DUREE - 1_000L))
    }

    @Test
    fun `un lecteur d'ecran lit la position et la regle`() {
        afficher()

        barre()
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0:30 sur 3:20"))
        barre().performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.5f) }

        assertEquals(listOf(DUREE / 2), sauts)
    }

    @Test
    fun `un appui va a l'endroit touche`() {
        afficher()

        barre().performTouchInput { click(center) }

        val saut = sauts.single()
        assertTrue("saut à $saut", saut in (DUREE / 2 - TOLERANCE)..(DUREE / 2 + TOLERANCE))
    }

    @Test
    fun `un glissement ne deplace la lecture qu'au lacher`() {
        afficher()

        barre().performTouchInput {
            down(centerLeft + Offset(width * 0.1f, 0f))
            moveTo(centerLeft + Offset(width * 0.5f, 0f))
            moveTo(centerLeft + Offset(width * 0.75f, 0f))
        }
        // Rien tant que le doigt est posé : la lecture ne saute pas à chaque
        // pas du glissement.
        assertTrue(sauts.isEmpty())

        barre().performTouchInput { up() }

        val saut = sauts.single()
        assertTrue("saut à $saut", saut in (DUREE * 3 / 4 - TOLERANCE)..(DUREE * 3 / 4 + TOLERANCE))
    }

    @Test
    fun `pendant un glissement le lecteur d'ecran lit la position du doigt`() {
        afficher()

        barre().performTouchInput {
            down(centerLeft + Offset(width * 0.1f, 0f))
            moveTo(centerLeft + Offset(width * 0.75f, 0f))
        }

        // La description et la progression disent la même position : celle du
        // doigt, pas celle du lecteur restée à 0:30.
        val config = barre().fetchSemanticsNode().config
        val progression = config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("progression $progression", progression in 0.7f..0.8f)
        val etat = config[SemanticsProperties.StateDescription]
        assertTrue(etat, etat.endsWith(" sur 3:20"))
        val (minutes, secondes) = etat.substringBefore(" sur ").split(":").map(String::toInt)
        assertEquals(etat, progression * DUREE / 1_000f, (minutes * 60 + secondes).toFloat(), 1f)
        barre().performTouchInput { up() }
    }

    @Test
    fun `sans duree, la barre ne se regle pas`() {
        afficher(durationMs = 0L)

        barre()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        barre().performTouchInput { click(center) }

        assertTrue(sauts.isEmpty())
    }

    @Test
    fun `au clavier, les fleches avancent de cinq secondes et les pages de trente`() {
        afficher()
        barre().performSemanticsAction(SemanticsActions.RequestFocus)

        barre().performKeyInput { pressKey(Key.DirectionRight) }
        barre().performKeyInput { pressKey(Key.PageDown) }
        barre().performKeyInput { pressKey(Key.MoveEnd) }

        // Depuis 0:30, que la position affichée n'a pas quittée : le faux
        // lecteur ne bouge pas.
        assertEquals(listOf(35_000L, 0L, DUREE), sauts)
    }

    @Test
    fun `une touche etrangere au curseur ne deplace rien`() {
        assertNull(keyboardSeekTarget(Key.Spacebar, 30_000L, DUREE))
        assertEquals(DUREE, keyboardSeekTarget(Key.PageUp, DUREE - 1_000L, DUREE))
    }

    @Test
    fun `les bornes se placent en part de la duree`() {
        assertEquals(
            LoopMarks(0.05f, 0.1f),
            loopMarks(AbLoopState.Armed(PISTE, 10_000L, 20_000L), PISTE, DUREE),
        )
        assertEquals(LoopMarks(0.05f, null), loopMarks(AbLoopState.Started(PISTE, 10_000L), PISTE, DUREE))
    }

    @Test
    fun `une boucle d'un autre morceau ne se dessine pas`() {
        // L'écran peut recevoir la piste suivante un tic avant que le service
        // n'efface la boucle de la précédente.
        assertNull(loopMarks(AbLoopState.Armed("autre", 10_000L, 20_000L), PISTE, DUREE))
        assertNull(loopMarks(AbLoopState.Armed(PISTE, 10_000L, 20_000L), PISTE, 0L))
        assertNull(loopMarks(AbLoopState.Off, PISTE, DUREE))
    }

    @Test
    fun `un glissement commence avant un changement de morceau est oublie`() {
        afficher()
        barre().performTouchInput {
            down(centerLeft + Offset(width * 0.1f, 0f))
            moveTo(centerLeft + Offset(width * 0.5f, 0f))
        }

        // Le morceau enchaîne sous le doigt : lâcher ne doit pas sauter dans
        // le suivant à une position choisie pour le précédent.
        compose.runOnIdle { piste = "local:2" }
        barre().performTouchInput { up() }

        assertTrue("sauts : $sauts", sauts.isEmpty())
        barre().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0:30 sur 3:20"))
    }

    @Test
    fun `un appui commence avant un changement de morceau est oublie`() {
        afficher()
        barre().performTouchInput { down(center) }

        compose.runOnIdle { piste = "local:2" }
        barre().performTouchInput { up() }

        assertTrue("sauts : $sauts", sauts.isEmpty())
    }

    @Test
    fun `un glissement interrompu par la perte de la duree est oublie`() {
        afficher()
        barre().performTouchInput {
            down(centerLeft + Offset(width * 0.1f, 0f))
            moveTo(centerLeft + Offset(width * 0.5f, 0f))
        }

        // Le même morceau perd sa durée sous le doigt, puis la retrouve : la
        // tête ne doit pas rester figée là où le doigt l'avait laissée.
        compose.runOnIdle { duree = 0L }
        barre().performTouchInput { up() }
        compose.runOnIdle { duree = DUREE }

        assertTrue("sauts : $sauts", sauts.isEmpty())
        barre().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0:30 sur 3:20"))
    }

    private companion object {
        const val PISTE = "local:1"
        const val DUREE = 200_000L

        /** Un pixel de part et d'autre, sur 411 dp : moins d'une seconde. */
        const val TOLERANCE = 2_000L
    }
}
