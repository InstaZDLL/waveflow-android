package app.waveflow.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.waveflow.playback.AbLoopState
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
 * Les pastilles d'état de Now Playing (vitesse, veille, boucle) répondent
 * chacune sur 48 dp, sous la zone du sillage et sans la chevaucher (#135).
 *
 * Chaque appui se fait au point exact, sur l'écran entier : c'est le vrai
 * aiguillage des touchers qui dit qui répond — la pastille (sa feuille
 * s'ouvre), le sillage (un déplacement part) ou le bouton de lecture.
 * L'écran est recomposé à neuf avant chaque appui, toutes feuilles fermées.
 *
 * En `GraphicsMode.NATIVE` : sans lui, Robolectric ne mesure pas le texte, et
 * la largeur des pastilles à police doublée ne vaudrait rien.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowPlayingStatusPillsTest {

    @get:Rule
    val compose = createComposeRule()

    private var sauts = 0
    private var lectures = 0
    private var ecran by mutableIntStateOf(0)

    private fun afficher(positionMs: Long, durationMs: Long) {
        val etat = ETAT_PASTILLES.copy(positionMs = positionMs, durationMs = durationMs)
        compose.setContent {
            WaveFlowTheme {
                key(ecran) {
                    NowPlayingScreen(
                        state = etat,
                        lyrics = LyricsUiState(),
                        actions = NowPlayingScreenTest.ACTIONS.copy(
                            onSeek = { sauts++ },
                            onTogglePlayPause = { lectures++ },
                        ),
                    )
                }
            }
        }
    }

    /** Ce qui répond à un appui en ([x], [y]) : une feuille et son titre, le sillage, la lecture, ou rien. */
    private fun appuyer(x: Dp, y: Dp): String {
        ecran++
        compose.waitForIdle()
        sauts = 0
        lectures = 0
        val densite = compose.density
        compose.onRoot().performTouchInput { click(with(densite) { Offset(x.toPx(), y.toPx()) }) }
        compose.waitForIdle()
        val feuille = FEUILLES.firstOrNull { (_, titre) ->
            compose.onAllNodes(hasText(titre) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
        }
        return when {
            feuille != null -> feuille.first
            sauts > 0 -> SILLAGE
            lectures > 0 -> LECTURE
            else -> RIEN
        }
    }

    private fun bornes(description: String, substring: Boolean = true): DpRect =
        compose.onNodeWithContentDescription(description, substring = substring).getUnclippedBoundsInRoot()

    private fun verifierLesCibles(
        positionMs: Long = NowPlayingScreenTest.ETAT.positionMs,
        durationMs: Long = NowPlayingScreenTest.ETAT.durationMs,
    ) {
        afficher(positionMs, durationMs)
        val pastilles = listOf(
            VITESSE to "Vitesse de lecture :",
            VEILLE to "Minuterie de veille",
            BOUCLE to "Boucle A-B :",
        )
            .map { (nom, description) -> nom to bornes(description) }
        val lecture = bornes("Lecture", substring = false)

        for ((nom, p) in pastilles) {
            val cx = (p.left + p.right) / 2
            val cy = (p.top + p.bottom) / 2
            assertTrue("$nom : $p", p.bottom - p.top >= 48.dp && p.right - p.left >= 48.dp)
            // Toute la cible répond, jusqu'à ses bords.
            assertEquals("$nom, bord haut", nom, appuyer(cx, p.top + BORD))
            assertEquals("$nom, bord bas", nom, appuyer(cx, p.bottom - BORD))
            assertEquals("$nom, bord gauche", nom, appuyer(p.left + BORD, cy))
            assertEquals("$nom, bord droit", nom, appuyer(p.right - BORD, cy))
            // Au-dessus, le sillage garde ses 48 dp entiers.
            assertEquals("$nom, juste au-dessus", SILLAGE, appuyer(cx, p.top - BORD))
            assertEquals("$nom, 48 dp au-dessus", SILLAGE, appuyer(cx, p.top - 48.dp + BORD))
        }
        // Et les pastilles ne prennent rien au bouton de lecture.
        assertEquals(LECTURE, appuyer((lecture.left + lecture.right) / 2, lecture.top + BORD))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `sur un Pixel 8 chaque pastille repond sur 48 dp, sous les 48 du sillage`() = verifierLesCibles()

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `sur un petit telephone a police doublee chaque pastille garde ses 48 dp`() = verifierLesCibles()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `dans une fenetre etroite a police doublee chaque pastille garde ses 48 dp`() = verifierLesCibles()

    /**
     * Les durées les plus larges d'un morceau de moins d'une heure, sur un
     * petit téléphone à police doublée. Au-delà, ou dans une fenêtre plus
     * étroite, la place peut manquer : voir #144.
     */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `meme a cote des durees d'un morceau de presque une heure`() =
        verifierLesCibles(positionMs = 1_800_000L, durationMs = 3_599_000L)

    /**
     * Les trois tiennent côte à côte, mais « Veille » est plus large que le
     * tiers de la rangée : un partage égal d'emblée la coupait. C'est ce que
     * montrait un Pixel 8 à police doublée, qu'Android 14 grossit moins que
     * le double ; Robolectric, lui, double vraiment, d'où la police ×1,5.
     */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f)
    fun `quand les trois tiennent, aucune etiquette ne se coupe`() {
        afficher(NowPlayingScreenTest.ETAT.positionMs, NowPlayingScreenTest.ETAT.durationMs)

        assertEquals(emptyList<String>(), etiquettesCoupees())
    }

    /**
     * Dans une fenêtre étroite à police doublée, les trois ne tiennent plus :
     * une étiquette se coupe, mais aucune pastille ne tombe sous ses 48 dp.
     * Servies dans l'ordre, comme avant, les premières prenaient leur largeur
     * et la dernière tombait à 18 dp.
     */
    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `dans une fenetre etroite une etiquette se coupe, jamais une cible`() {
        afficher(NowPlayingScreenTest.ETAT.positionMs, NowPlayingScreenTest.ETAT.durationMs)

        assertTrue(etiquettesCoupees().isNotEmpty())
        for (description in listOf("Vitesse de lecture :", "Minuterie de veille", "Boucle A-B :")) {
            val p = bornes(description)
            assertTrue("$description : $p", p.right - p.left >= 48.dp && p.bottom - p.top >= 48.dp)
        }
    }

    /** Les étiquettes des pastilles affichées que « … » termine. */
    private fun etiquettesCoupees(): List<String> = listOf("×1,5", "Veille", "A–").filter { etiquette ->
        val noeuds = compose.onAllNodes(hasText(etiquette), useUnmergedTree = true)
        val places = noeuds.fetchSemanticsNodes().withIndex().filter { it.value.layoutInfo.isPlaced }
        assertTrue(etiquette, places.isNotEmpty())
        places.any { (i, _) ->
            val mises = mutableListOf<TextLayoutResult>()
            noeuds[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(mises) }
            mises.single().isLineEllipsized(0)
        }
    }

    @Test
    fun `la place se partage sans rien prendre a ce qui tient`() {
        assertEquals("tout tient", listOf(30, 50, 40), partagerLaPlace(listOf(30, 50, 40), 200))
        assertEquals("la plus étroite garde sa largeur", listOf(30, 60, 60), partagerLaPlace(listOf(30, 90, 70), 150))
        assertEquals("rien ne tient", listOf(40, 40, 40), partagerLaPlace(listOf(60, 90, 70), 120))
        assertEquals(emptyList<Int>(), partagerLaPlace(emptyList(), 100))
    }

    /**
     * La rangée d'état, plus haute que celle des durées seules, ne les déplace
     * pas : leur milieu reste 30 dp sous la ligne, comme avant elle. La ligne
     * est au milieu des 48 dp du bas du sillage.
     */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `les durees restent a 30 dp sous la ligne`() {
        afficher(NowPlayingScreenTest.ETAT.positionMs, NowPlayingScreenTest.ETAT.durationMs)
        val ligne = bornes("Position dans le morceau").bottom - 24.dp

        for (duree in listOf("0:30", "−2:50")) {
            val texte = compose.onNodeWithText(duree).getUnclippedBoundsInRoot()
            assertEquals(duree, 30f, ((texte.top + texte.bottom) / 2 - ligne).value, 0.5f)
        }
    }

    private companion object {
        const val VITESSE = "vitesse"
        const val VEILLE = "veille"
        const val BOUCLE = "boucle"
        const val SILLAGE = "sillage"
        const val LECTURE = "lecture"
        const val RIEN = "rien"

        /** Les trois pastilles à l'écran : vitesse changée, minuterie et boucle en cours. */
        val ETAT_PASTILLES = NowPlayingScreenTest.ETAT.copy(
            playbackSpeed = 1.5f,
            sleepTimerActive = true,
            abLoop = AbLoopState.Started(NowPlayingScreenTest.PISTE.mediaId, 12_000L),
        )

        /**
         * Chaque pastille ouvre sa feuille, reconnue à son titre. La boucle
         * ouvre la feuille « Lecture », qui nomme aussi la vitesse et la
         * minuterie : elle se reconnaît la première.
         */
        val FEUILLES = listOf(BOUCLE to "Lecture", VITESSE to "Vitesse de lecture", VEILLE to "Minuterie de veille")

        /** Un appui juste à l'intérieur (ou à l'extérieur) d'un bord. */
        val BORD = 1.dp
    }
}
