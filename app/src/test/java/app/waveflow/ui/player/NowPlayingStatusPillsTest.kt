package app.waveflow.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.waveflow.playback.AbLoopState
import app.waveflow.ui.formatDuration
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
 * chacune sur 48 dp, sous la zone du sillage et sans la chevaucher (#135),
 * y compris à côté des durées d'une piste longue, où leur rangée passe sous
 * les durées (#144).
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
    private var etat by mutableStateOf(ETAT_PASTILLES)
    private var affiche = false

    /** L'écran, composé une fois, aux durées de [positionMs] sur [durationMs]. */
    private fun afficher(positionMs: Long, durationMs: Long) {
        etat = ETAT_PASTILLES.copy(positionMs = positionMs, durationMs = durationMs)
        if (affiche) {
            compose.waitForIdle()
            return
        }
        affiche = true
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
        // La ligne du sillage est au milieu des 48 dp du bas de sa zone.
        val ligne = bornes("Position dans le morceau").bottom - 24.dp

        for ((nom, p) in pastilles) {
            val cx = (p.left + p.right) / 2
            val cy = (p.top + p.bottom) / 2
            val ou = "$nom à ${formatDuration(positionMs)} sur ${formatDuration(durationMs)} : $p"
            assertTrue(ou, p.bottom - p.top >= 48.dp && p.right - p.left >= 48.dp)
            // Toute la cible répond, jusqu'à ses bords.
            assertEquals("$ou, bord haut", nom, appuyer(cx, p.top + BORD))
            assertEquals("$ou, bord bas", nom, appuyer(cx, p.bottom - BORD))
            assertEquals("$ou, bord gauche", nom, appuyer(p.left + BORD, cy))
            assertEquals("$ou, bord droit", nom, appuyer(p.right - BORD, cy))
            // Au-dessus, le sillage garde ses 48 dp entiers : jusqu'au haut de
            // la pastille quand elle touche sa zone, jusqu'au bas de la zone
            // (24 dp sous la ligne) quand elle passe plus bas.
            val haut = minOf(p.top, ligne + 24.dp)
            assertEquals("$ou, juste au-dessus", SILLAGE, appuyer(cx, haut - BORD))
            assertEquals("$ou, 48 dp au-dessus", SILLAGE, appuyer(cx, haut - 48.dp + BORD))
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
     * Les durées des pistes longues (#144), là où elles laissaient le moins de
     * place : chaque pastille garde ses 48 dp, et le sillage les siens.
     */
    private fun verifierLesCiblesDesPistesLongues() {
        for ((positionMs, durationMs) in PISTES_LONGUES) verifierLesCibles(positionMs, durationMs)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2f)
    fun `sur un Pixel 8 a police doublee, a cote des durees d'une piste longue`() =
        verifierLesCiblesDesPistesLongues()

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `sur un petit telephone a police doublee, a cote des durees d'une piste longue`() =
        verifierLesCiblesDesPistesLongues()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `dans une fenetre etroite a police doublee, a cote des durees d'une piste longue`() =
        verifierLesCiblesDesPistesLongues()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun `dans une fenetre etroite a police agrandie, a cote des durees d'une piste longue`() =
        verifierLesCiblesDesPistesLongues()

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
            noeuds[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(mises) }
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
     * La rangée d'état ne bouge pas en cours de morceau : quand « 9:59 »
     * devient « 10:00 », le temps écoulé s'élargit d'un chiffre, mais les
     * durées gardent déjà la place de leur forme la plus large. Sans elle,
     * les pastilles glissaient d'un demi-chiffre à chaque dizaine de minutes,
     * et la rangée pouvait changer de ligne au milieu de l'écoute (#144).
     */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `la rangee d'etat ne bouge pas quand le temps ecoule s'allonge`() {
        val descriptions = listOf("Vitesse de lecture :", "Minuterie de veille", "Boucle A-B :")
        afficher(599_000L, 3_599_000L)
        val avant = descriptions.map { bornes(it) }

        afficher(600_000L, 3_599_000L)

        assertEquals(avant, descriptions.map { bornes(it) })
    }

    /**
     * Le seuil au-delà duquel la rangée reste entre les durées laisse ses
     * 48 dp à chacune des trois pastilles, à toute densité : compté d'un bloc,
     * il manquait d'un pixel à 2,625 (420 dpi, un Pixel 8), où la rangée,
     * qui arrondit chaque pièce, consomme 400 px quand 152 dp en valent 399.
     */
    @Test
    fun `le seuil de la rangee laisse 48 dp a chaque pastille, a toute densite`() {
        for (densite in listOf(0.75f, 1f, 1.5f, 2f, 2.625f, 2.75f, 3f, 3.5f, 4f)) {
            with(Density(densite)) {
                val parts = partagerLaPlace(List(3) { 10_000 }, statusRowMinPx() - 2 * PILL_GAP.roundToPx())
                assertTrue("à $densite : $parts", parts.all { it >= 48.dp.roundToPx() })
            }
        }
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

        /**
         * Position et durée des pistes longues de #144 : « 30:00 / −29:59 »
         * (presque une heure), « 1:00:00 / −30:00 » (1 h 30) et
         * « 1:00:00 / −10:00:00 » (11 h).
         */
        val PISTES_LONGUES = listOf(
            1_800_000L to 3_599_000L,
            3_600_000L to 5_400_000L,
            3_600_000L to 39_600_000L,
        )
    }
}
