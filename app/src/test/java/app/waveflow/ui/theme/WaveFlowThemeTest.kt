package app.waveflow.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.waveflow.model.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ce qui habille l'application, et ce que chaque apparence garantit à la
 * lecture.
 *
 * Depuis le lot 0 (décision du 29/11), **Sonic Editorial** habille les deux
 * apparences, anciens écrans compris ; la matière des anciens écrans — Fluid en
 * sombre, Liquid en clair — ne choisit plus que le dessin de leurs composants.
 * Ces tests la tiennent au point où elle se prend — la traduction du choix de
 * l'utilisateur dans [WaveFlowTheme] — en lisant ce qu'un écran lit :
 * `MaterialTheme` et `WaveFlowTheme`.
 */
@RunWith(RobolectricTestRunner::class)
class WaveFlowThemeTest {

    @get:Rule
    val compose = createComposeRule()

    private class Habit(
        val scheme: ColorScheme,
        val colors: WaveFlowColors,
        val shapes: WaveFlowShapes,
        val materialShapes: Shapes,
        val editorial: TextStyle,
        val greeting: TextStyle,
        val ripple: RippleAlpha?,
        val material: WaveFlowMaterial,
    )

    // `rippleAlpha` est déprécié sans remplaçant ; voir WaveFlowRippleAlpha.
    @Suppress("DEPRECATION")
    private fun habiller(choix: ThemeChoice): Habit {
        var habit: Habit? = null
        compose.setContent {
            WaveFlowTheme(theme = choix) {
                habit = Habit(
                    scheme = MaterialTheme.colorScheme,
                    colors = WaveFlowTheme.colors,
                    shapes = WaveFlowTheme.shapes,
                    materialShapes = MaterialTheme.shapes,
                    editorial = WaveFlowTheme.editorial,
                    greeting = WaveFlowTheme.greeting,
                    ripple = LocalRippleConfiguration.current?.rippleAlpha,
                    material = WaveFlowTheme.material,
                )
            }
        }
        compose.waitForIdle()
        return checkNotNull(habit)
    }

    @Test
    fun `le sombre est Sonic Editorial`() {
        val habit = habiller(ThemeChoice.Dark)

        assertSame(SonicDark, habit.colors)
        assertEquals(SonicDark.canvas, habit.scheme.background)
        assertEquals(SonicDark.ink, habit.scheme.onSurface)
        assertEquals(SonicDark.accent, habit.scheme.primary)
        assertEquals(SonicDark.onAccent, habit.scheme.onPrimary)
        assertSame(SonicShapes, habit.shapes)
        // Les anciens écrans gardent le dessin de Fluid, sa ligne éditoriale
        // comprise.
        assertEquals(WaveFlowMaterial.Fluid, habit.material)
        assertEquals(FontStyle.Italic, habit.editorial.fontStyle)
    }

    @Test
    fun `le clair est Sonic Editorial`() {
        val habit = habiller(ThemeChoice.Light)

        assertSame(SonicLight, habit.colors)
        assertEquals(SonicLight.canvas, habit.scheme.background)
        assertEquals(SonicLight.ink, habit.scheme.onSurface)
        assertEquals(SonicLight.accent, habit.scheme.primary)
        assertEquals(SonicLight.onAccent, habit.scheme.onPrimary)
        assertSame(SonicShapes, habit.shapes)
        assertEquals(WaveFlowMaterial.Liquid, habit.material)
        assertNotEquals(FontStyle.Italic, habit.editorial.fontStyle)
    }

    @Test
    @Config(qualifiers = "night")
    fun `le choix systeme suit un systeme sombre`() {
        assertEquals(Color(0xFF0B1214), habiller(ThemeChoice.System).scheme.background)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `le choix systeme suit un systeme clair`() {
        assertEquals(Color(0xFFF5F6F2), habiller(ThemeChoice.System).scheme.background)
    }

    /**
     * Les valeurs elles-mêmes, recopiées du document, et non les constantes
     * qui les portent : un jeton modifié, ou les deux apparences échangées sur
     * un rôle, doivent faire tomber quelque chose.
     */
    @Test
    fun `les valeurs du sombre sont celles de Sonic Editorial`() {
        val habit = habiller(ThemeChoice.Dark)

        assertEquals(Color(0xFF0B1214), habit.colors.canvas)
        assertEquals(Color(0xFF142023), habit.colors.raised)
        assertEquals(Color(0xFFA4B3B4), habit.colors.ink2)
        assertEquals(Color(0xFF8A9C9E), habit.colors.ink3)
        assertEquals(Color(0xFF123A2E), habit.colors.atmosphere)
        assertEquals(Color(0xFF20D39B), habit.scheme.primary)
        // La barre est `raised`, la carte `surface`, menus et dialogues
        // `floating`.
        assertEquals(Color(0xFF142023), habit.scheme.surfaceContainer)
        assertEquals(Color(0xFF1A282B), habit.scheme.surfaceContainerHighest)
        assertEquals(Color(0xFF22333A), habit.scheme.surfaceContainerHigh)
    }

    @Test
    fun `les valeurs du clair sont celles de Sonic Editorial`() {
        val habit = habiller(ThemeChoice.Light)

        assertEquals(Color(0xFFF5F6F2), habit.colors.canvas)
        assertEquals(Color(0xFFFFFFFF), habit.colors.raised)
        assertEquals(Color(0xFF46585B), habit.colors.ink2)
        assertEquals(Color(0xFF586A6D), habit.colors.ink3)
        assertEquals(Color(0xFFCDE9DB), habit.colors.atmosphere)
        assertEquals(Color(0xFF047857), habit.scheme.primary)
        // Ce qui se lève est plus blanc que la page ; la carte est la menthe.
        assertEquals(Color(0xFFFFFFFF), habit.scheme.surfaceContainer)
        assertEquals(Color(0xFFE4EEE9), habit.scheme.surfaceContainerHighest)
        assertEquals(Color(0xFFFFFFFF), habit.scheme.surfaceContainerHigh)
    }

    @Test
    fun `les formes sont celles de Sonic Editorial`() {
        // Le clair a les mêmes : voir « le clair est Sonic Editorial ».
        val habit = habiller(ThemeChoice.Dark)

        assertEquals(RoundedCornerShape(6.dp), habit.shapes.thumbnail)
        assertEquals(RoundedCornerShape(10.dp), habit.shapes.tile)
        assertEquals(RoundedCornerShape(14.dp), habit.shapes.card)
        assertEquals(RoundedCornerShape(16.dp), habit.shapes.cover)
        assertEquals(RoundedCornerShape(14.dp), habit.materialShapes.medium)
        // La feuille du bas, à 24 dp.
        assertEquals(RoundedCornerShape(24.dp), habit.materialShapes.extraLarge)
    }

    @Test
    fun `le salut du sombre est en Playfair italique`() {
        assertSalutPlayfair(habiller(ThemeChoice.Dark).greeting)
    }

    @Test
    fun `le salut du clair est en Playfair italique aussi`() {
        assertSalutPlayfair(habiller(ThemeChoice.Light).greeting)
    }

    private fun assertSalutPlayfair(salut: TextStyle) {
        assertEquals(FontStyle.Italic, salut.fontStyle)
        assertEquals(30.sp, salut.fontSize)
    }

    @Test
    fun `les calques d'etat sont les tons des documents`() {
        val alpha = checkNotNull(habiller(ThemeChoice.Dark).ripple)

        assertEquals(0.04f, alpha.hoveredAlpha)
        assertEquals(0.06f, alpha.pressedAlpha)
        assertEquals(0.06f, alpha.focusedAlpha)
        assertEquals(0.08f, alpha.draggedAlpha)
    }

    @Test
    fun `une piste se voit sur la carte et sur la barre du sombre`() {
        assertPistesVisibles(habiller(ThemeChoice.Dark).scheme)
    }

    @Test
    fun `une piste se voit sur la carte et sur la barre du clair`() {
        assertPistesVisibles(habiller(ThemeChoice.Light).scheme)
    }

    @Test
    fun `un seul accent dans le sombre`() {
        assertUnSeulAccent(habiller(ThemeChoice.Dark).scheme)
    }

    @Test
    fun `un seul accent dans le clair`() {
        assertUnSeulAccent(habiller(ThemeChoice.Light).scheme)
    }

    @Test
    fun `les encres du sombre se lisent sur tous ses fonds`() {
        assertEncresLisibles(habiller(ThemeChoice.Dark))
    }

    @Test
    fun `les encres du clair se lisent sur tous ses fonds`() {
        assertEncresLisibles(habiller(ThemeChoice.Light))
    }

    @Test
    fun `les jetons du sombre tiennent le seuil AA sur la page et la barre`() {
        assertJetonsAA(habiller(ThemeChoice.Dark).colors)
    }

    @Test
    fun `les jetons du clair tiennent le seuil AA sur la page et la barre`() {
        assertJetonsAA(habiller(ThemeChoice.Light).colors)
    }

    @Test
    fun `l'action d'une snackbar se lit sur son fond en sombre`() {
        val s = habiller(ThemeChoice.Dark).scheme
        assertContraste(s.inversePrimary, s.inverseSurface, TEXTE)
    }

    @Test
    fun `l'action d'une snackbar se lit sur son fond en clair`() {
        val s = habiller(ThemeChoice.Light).scheme
        assertContraste(s.inversePrimary, s.inverseSurface, TEXTE)
    }

    /**
     * Les jetons que lisent les composants de Sonic, au seuil du texte courant
     * (WCAG AA, 4,5:1) sur la page (`canvas`) et la barre (`raised`) : les
     * trois encres, et l'accent, qui s'écrit aussi en texte — le titre du
     * morceau courant dans une ligne. L'encre du bouton de lecture tient le
     * même seuil sur l'accent : le palier 700 du clair donne 5,5:1 sous le
     * blanc, là où le palier 600 de Liquid ne donnait que 3,77.
     */
    private fun assertJetonsAA(c: WaveFlowColors) {
        for (fond in listOf(c.canvas, c.raised)) {
            for (encre in listOf(c.ink, c.ink2, c.ink3, c.accent)) {
                assertContraste(encre, fond, TEXTE)
            }
        }
        assertContraste(c.onAccent, c.accent, TEXTE)
    }

    /**
     * Un composant Material qui cherche une deuxième couleur — l'indicateur de
     * la barre de navigation prend `secondaryContainer` — ne doit pas en
     * trouver : la direction n'a qu'un accent, et ses conteneurs sont des
     * neutres.
     */
    private fun assertUnSeulAccent(scheme: ColorScheme) {
        assertEquals(scheme.primary, scheme.secondary)
        assertEquals(scheme.primary, scheme.tertiary)
        listOf(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer).forEach {
            assertTrue("conteneur teinté : $it", estUnNeutre(it))
        }
    }

    /**
     * Material pose un ton (`secondaryContainer`) sur une surface : la piste
     * d'une barre de progression sur la carte (`surfaceContainerHighest`) —
     * celle du cache, dans les réglages —, l'indicateur de l'onglet ouvert sur
     * la barre de navigation (`surfaceContainer`). Le ton doit s'en détacher
     * d'au moins une marche : 1,2:1, le blanc 8 % que Fluid posait sur sa
     * `surface` (1,22:1). Le `tone` de Sonic donne 1,27:1 sur la carte en
     * sombre, 1,22:1 en clair.
     */
    private fun assertPistesVisibles(scheme: ColorScheme) {
        assertContraste(scheme.secondaryContainer, scheme.surfaceContainerHighest, MARCHE)
        assertContraste(scheme.secondaryContainer, scheme.surfaceContainer, MARCHE)
    }

    /**
     * Le seuil du texte courant (WCAG AA, 4,5:1) pour les trois encres, sur
     * chaque fond où un écran pose du texte — la troisième comprise sur
     * `floating` en sombre (4,57:1), même si une feuille y écrit sa troisième
     * ligne en `ink2`. L'encre posée sur l'accent tient le même seuil.
     *
     * Les tons (`secondaryContainer`) ne sont pas des fonds de texte : la
     * troisième encre n'y tient pas (4,17 en sombre, 3,93 en clair), et une
     * étiquette ne se pose pas sur une piste ou un indicateur.
     */
    private fun assertEncresLisibles(habit: Habit) {
        val s = habit.scheme
        val fonds = listOf(
            s.background,
            s.surface,
            s.surfaceVariant,
            s.surfaceContainerLowest,
            s.surfaceContainerLow,
            s.surfaceContainer,
            s.surfaceContainerHigh,
            s.surfaceContainerHighest,
        )
        for (fond in fonds) {
            assertContraste(s.onSurface, fond, TEXTE)
            assertContraste(s.onSurfaceVariant, fond, TEXTE)
            assertContraste(habit.colors.ink3, fond, TEXTE)
        }
        assertContraste(s.onPrimary, s.primary, TEXTE)
    }

    private fun assertContraste(encre: Color, fond: Color, seuil: Float) {
        val clair = maxOf(encre.luminance(), fond.luminance())
        val sombre = minOf(encre.luminance(), fond.luminance())
        val rapport = (clair + 0.05f) / (sombre + 0.05f)
        assertTrue("$encre sur $fond : $rapport < $seuil", rapport >= seuil)
    }

    /** Un neutre de Sonic : le gris vert-bleu de ses fonds, loin de la vivacité de l'accent. */
    private fun estUnNeutre(couleur: Color): Boolean = oklchOf(couleur.toArgb()).c < CHROMA_NEUTRE

    private companion object {
        const val TEXTE = 4.5f

        /** Une marche de ton : blanc 8 % sur la `surface` de Fluid, 1,22:1. */
        const val MARCHE = 1.2f

        /** Les neutres de Sonic sont à peine teintés ; l'accent dépasse 0,1. */
        const val CHROMA_NEUTRE = 0.03f
    }
}
