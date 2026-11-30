package app.waveflow.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import app.waveflow.ui.theme.SonicDark
import app.waveflow.ui.theme.SonicLight
import app.waveflow.ui.theme.WaveFlowMaterial
import app.waveflow.ui.theme.contrast
import app.waveflow.ui.theme.oklchOf
import app.waveflow.ui.theme.oklchToColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * L'accent et la lumière que le lecteur tire d'une pochette.
 *
 * L'exigence : 3:1 contre son encre et ses fonds pour l'accent, 4,5:1 pour les
 * trois encres. Depuis le lot 0, la page et les encres sont celles de Sonic
 * Editorial ; la lumière reste celle de la matière. Elle se
 * vérifie ici sur tout le cercle des teintes, à plusieurs vivacités et
 * clartés de pochette, plutôt que sur quelques couleurs choisies : c'est le
 * cas qu'on n'a pas pensé à essayer qui tombe.
 */
class CoverColorsTest {

    @Test
    fun `une pochette grise ne donne pas d'accent, celui du theme reste`() {
        val gris = 0xFF808080.toInt()

        assertNull(coverAccent(gris, WaveFlowMaterial.Fluid))
        assertEquals(SonicDark.accent, playerLightFor(CoverSample(gris, gris), WaveFlowMaterial.Fluid).accent)
        assertEquals(SonicLight.accent, playerLightFor(CoverSample(gris, gris), WaveFlowMaterial.Liquid).accent)
    }

    @Test
    fun `sans pochette, l'accent et la nappe sont ceux de Sonic`() {
        val sombre = playerLightFor(null, WaveFlowMaterial.Fluid)
        assertEquals(Color(0xFF20D39B), sombre.accent)
        assertEquals(Color(0xFF06231A), sombre.onAccent)
        // La nappe par défaut : l'`atmosphere` de Sonic.
        assertEquals(Color(0xFF123A2E), sombre.glow)
        assertEquals(Color(0xFF0F2B22), sombre.glowDeep)

        val clair = playerLightFor(null, WaveFlowMaterial.Liquid)
        assertEquals(Color(0xFF047857), clair.accent)
        assertEquals(Color.White, clair.onAccent)
        assertEquals(Color(0xFFCDE9DB), clair.glow)
    }

    @Test
    fun `l'accent du theme passe la garde sans changer`() {
        // « Si la pochette n'en donne pas, l'accent fixe reprend » : tel quel,
        // pas une version retouchée par la garde.
        assertEquals(SonicDark.accent, garantirContraste(SonicDark.accent, WaveFlowMaterial.Fluid))
        assertEquals(SonicLight.accent, garantirContraste(SonicLight.accent, WaveFlowMaterial.Liquid))
    }

    @Test
    fun `l'accent garde la teinte de la pochette`() {
        val bleu = 0xFF2F6FD6.toInt()
        val source = oklchOf(bleu)

        for (matiere in WaveFlowMaterial.entries) {
            val accent = checkNotNull(coverAccent(bleu, matiere))
            assertEquals("teinte en $matiere", source.h, oklchOf(accent.toArgb()).h, ECART_TEINTE)
        }
    }

    @Test
    fun `l'accent prend la clarte du palier de la matiere`() {
        // Un bleu tenu au palier 400 en sombre, et en clair au palier 700, celui
        // de l'accent de Sonic (le bureau prend 600) : la garde n'a pas eu à le
        // retoucher pour cette teinte.
        val bleu = 0xFF2F6FD6.toInt()
        val clarteSonic = oklchOf(SonicLight.accent.toArgb()).l
        assertEquals(0.765f, oklchOf(checkNotNull(coverAccent(bleu, WaveFlowMaterial.Fluid)).toArgb()).l, 0.01f)
        assertEquals(clarteSonic, oklchOf(checkNotNull(coverAccent(bleu, WaveFlowMaterial.Liquid)).toArgb()).l, 0.01f)
    }

    @Test
    fun `en clair, l'accent d'une pochette emeraude se lit comme celui de Sonic`() {
        // L'émeraude du palier 600, celui de Liquid : tirée d'une pochette, elle
        // revient au palier 700 et son encre blanche y tient le texte (4,5:1),
        // comme sous l'accent du thème — et non les 3,77:1 du palier 600.
        val accent = checkNotNull(coverAccent(0xFF059669.toInt(), WaveFlowMaterial.Liquid))

        val c = contrast(Color.White, accent)
        assertTrue("blanc sur ${hex(accent)} : $c", c >= TEXTE)
    }

    @Test
    fun `l'accent tire se lit en sombre, sur tout le cercle des teintes`() {
        assertAccentsLisibles(WaveFlowMaterial.Fluid)
    }

    @Test
    fun `l'accent tire se lit en clair, sur tout le cercle des teintes`() {
        assertAccentsLisibles(WaveFlowMaterial.Liquid)
    }

    @Test
    fun `la garde ramene un accent trop pale vers un palier lisible`() {
        val jaunePale = Color(0xFFFFF59D)
        val ramene = garantirContraste(jaunePale, WaveFlowMaterial.Liquid)

        assertTrue(contrast(Color.White, ramene) >= ACCENT_CONTRAST)
        assertTrue(contrast(ramene, SonicLight.canvas) >= ACCENT_CONTRAST)
        // Toujours un jaune, simplement plus profond.
        assertEquals(oklchOf(jaunePale.toArgb()).h, oklchOf(ramene.toArgb()).h, ECART_TEINTE)
    }

    @Test
    fun `les nappes du sombre laissent lire les encres et l'accent`() {
        // `ink-3` n'est pas dans la liste : le lecteur n'écrit rien à la
        // troisième encre sur sa lumière, ce qui laisse celle-ci se voir.
        assertNappesLisibles(WaveFlowMaterial.Fluid, SonicDark.canvas, listOf(SonicDark.ink, SonicDark.ink2))
    }

    @Test
    fun `la limite de la lumiere laisse lire les encres de Sonic`() {
        // L'invariant lui-même, et non quelques pochettes : une nappe peut
        // monter jusqu'à la limite, et les encres doivent s'y lire. La limite
        // est un gris rangé sur un octet par canal, d'où un palier à la fois.
        for (encre in listOf(SonicDark.ink, SonicDark.ink2)) {
            val c = contrast(encre, groundLimit(WaveFlowMaterial.Fluid))
            assertTrue("${hex(encre)} sur la limite du sombre : $c", c >= TEXTE)
        }
        for (encre in listOf(SonicLight.ink, SonicLight.ink2, SonicLight.ink3)) {
            val c = contrast(encre, groundLimit(WaveFlowMaterial.Liquid))
            assertTrue("${hex(encre)} sur la limite du clair : $c", c >= TEXTE)
        }
    }

    @Test
    fun `en sombre, la lumiere d'une pochette coloree fait un halo`() {
        // Le pendant du précédent : la limite qui garde la deuxième encre
        // lisible doit laisser la lumière éclairer franchement la page. Mesurée
        // comme l'œil la voit, par l'écart entre le centre de la nappe
        // principale et la page nue : la recette du bureau plafonnait à
        // 1,35:1, et la limite de `ink-3` à 1,27:1.
        for (pochette in listOf(0xFFE53935, 0xFF2F6FD6, 0xFF7C3AED, 0xFFEC4899, 0xFFFFEB3B, 0xFFFFFFFF)) {
            val echantillon = CoverSample(pochette.toInt(), pochette.toInt())
            val page = SonicDark.canvas
            val nappe = lightPools(playerLightFor(echantillon, WaveFlowMaterial.Fluid), WaveFlowMaterial.Fluid, page)
                .first()
            val ecart = contrast(nappe.color.copy(alpha = nappe.alpha).compositeOver(page), page)
            assertTrue("pochette ${hex(pochette.toInt())} : $ecart", ecart >= HALO)
        }
    }

    @Test
    fun `en clair, la lumiere reste celle du bureau`() {
        // Le renfort ne vaut que pour le sombre : le clair garde `useCoverGlow`.
        val rouge = 0xFFE53935.toInt()
        assertEquals(shade(rouge, 0.62f), playerLightFor(CoverSample(rouge, rouge), WaveFlowMaterial.Liquid).glow)
    }

    @Test
    fun `les nappes du clair laissent lire les encres et l'accent`() {
        assertNappesLisibles(
            WaveFlowMaterial.Liquid,
            SonicLight.canvas,
            listOf(SonicLight.ink, SonicLight.ink2, SonicLight.ink3),
        )
    }

    @Test
    fun `les nappes du clair restent visibles avec la lumiere par defaut`() {
        // Le pendant du précédent : une borne qui éteindrait toute nappe le
        // passerait aussi. Le clair n'est jamais blanc : il garde ses teintes.
        val nappes = lightPools(defaultPlayerLight(WaveFlowMaterial.Liquid), WaveFlowMaterial.Liquid, SonicLight.canvas)
        assertTrue(nappes.all { it.alpha > NAPPE_VISIBLE })
    }

    @Test
    fun `une pochette blanche ne delave pas la page`() {
        // La lumière du bureau tire plus fort vers le noir une pochette claire.
        val blanche = shade(0xFFFFFFFF.toInt(), 0.62f)
        assertTrue(blanche.red < 0.4f)
    }

    private fun assertAccentsLisibles(matiere: WaveFlowMaterial) {
        val encre = defaultPlayerLight(matiere).onAccent
        val fonds = when (matiere) {
            WaveFlowMaterial.Fluid -> listOf(SonicDark.canvas, groundLimit(matiere))
            WaveFlowMaterial.Liquid -> listOf(SonicLight.canvas, groundLimit(matiere))
        }
        var essais = 0
        for (pochette in pochettes()) {
            val accent = coverAccent(pochette, matiere) ?: continue
            essais++
            val avecEncre = contrast(encre, accent)
            assertTrue(
                "encre sur ${hex(accent)} (pochette ${hex(pochette)}) : $avecEncre",
                avecEncre >= ACCENT_CONTRAST,
            )
            for (fond in fonds) {
                val c = contrast(accent, fond)
                assertTrue("${hex(accent)} sur ${hex(fond)} (pochette ${hex(pochette)}) : $c", c >= ACCENT_CONTRAST)
            }
        }
        // Le cercle a bien été parcouru, et non écarté comme gris.
        assertTrue("seulement $essais accents", essais > 100)
    }

    @Test
    fun `les nappes du clair qui se chevauchent laissent encore lire`() {
        // L'aurore se chevauche : chaque nappe dans la limite ne garantit
        // rien de deux nappes ensemble. La page est parcourue sur une grille
        // plus fine que celle du code (61 × 61 contre 21 × 21), les nappes
        // posées dans l'ordre du dessin, chacune à son opacité en ce point.
        val encres = listOf(SonicLight.ink, SonicLight.ink2, SonicLight.ink3)
        val pas = 60
        val points = (0..pas).flatMap { i -> (0..pas).map { j -> i.toFloat() / pas to j.toFloat() / pas } }
        for (echantillon in echantillons()) {
            val lumiere = playerLightFor(echantillon, WaveFlowMaterial.Liquid)
            val nappes = lightPools(lumiere, WaveFlowMaterial.Liquid, SonicLight.canvas)
            for ((x, y) in points) {
                val dessous = nappes.fold(SonicLight.canvas) { fond, n ->
                    n.color.copy(alpha = poolAlphaAt(n, x, y)).compositeOver(fond)
                }
                val pire = (encres + lumiere.accent).minOf { contrast(it, dessous) / seuil(it, lumiere.accent) }
                assertTrue("en ($x, $y) ($echantillon) : ${pire * 100} % du seuil", pire >= 1f)
            }
        }
    }

    /**
     * L'opacité d'une nappe au point (x, y) de l'écran : pleine au centre,
     * éteinte à [POOL_FADE] de son demi-axe, linéaire entre les deux — le
     * dégradé radial que dessine `playerLight`.
     */
    private fun poolAlphaAt(pool: LightPool, x: Float, y: Float): Float {
        val dx = (x - pool.x) / pool.rx
        val dy = (y - pool.y) / pool.ry
        return pool.alpha * (1f - sqrt(dx * dx + dy * dy) / POOL_FADE).coerceIn(0f, 1f)
    }

    /** Le seuil d'une couleur posée sur la page : 3:1 pour l'accent, 4,5:1 pour une encre. */
    private fun seuil(couleur: Color, accent: Color) = if (couleur == accent) ACCENT_CONTRAST else TEXTE

    private fun echantillons(): List<CoverSample?> = listOf(
        0xFF000000,
        0xFFFFFFFF,
        0xFFE53935,
        0xFF1E3A8A,
        0xFFFFEB3B,
        0xFF0F172A,
        0xFF7C3AED,
        0xFF22C55E,
    ).map { CoverSample(it.toInt(), it.toInt()) } + listOf(null)

    private fun assertNappesLisibles(matiere: WaveFlowMaterial, fond: Color, encres: List<Color>) {
        for (echantillon in echantillons()) {
            val lumiere = playerLightFor(echantillon, matiere)
            for (nappe in lightPools(lumiere, matiere, fond)) {
                // Le point le plus marqué de la nappe : son centre, posé plein.
                val dessous = nappe.color.copy(alpha = nappe.alpha).compositeOver(fond)
                encres.forEach { encre ->
                    val c = contrast(encre, dessous)
                    assertTrue("${hex(encre)} sur ${hex(dessous)} ($echantillon) : $c", c >= TEXTE)
                }
                val c = contrast(lumiere.accent, dessous)
                assertTrue("accent ${hex(lumiere.accent)} sur ${hex(dessous)} : $c", c >= ACCENT_CONTRAST)
            }
        }
    }

    /** Des pochettes sur tout le cercle des teintes, à trois vivacités et trois clartés. */
    private fun pochettes(): List<Int> = buildList {
        for (teinte in 0 until 360 step 5) {
            for (vivacite in listOf(0.06f, 0.12f, 0.25f)) {
                for (clarte in listOf(0.35f, 0.6f, 0.85f)) {
                    add(oklchToColor(clarte, vivacite, teinte.toFloat()).toArgb())
                }
            }
        }
    }

    private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)
    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)

    private fun assertEquals(message: String, attendu: Float, obtenu: Float, ecart: Float) {
        // Une teinte est un angle : 359° et 1° sont voisins.
        val d = abs(attendu - obtenu) % 360f
        assertTrue("$message : $attendu contre $obtenu", min(d, 360f - d) <= ecart)
    }

    private fun assertEquals(attendu: Float, obtenu: Float, ecart: Float) = assertEquals(
        "teinte",
        attendu,
        obtenu,
        ecart,
    )

    private companion object {
        const val TEXTE = 4.5f
        const val ECART_TEINTE = 3f
        const val NAPPE_VISIBLE = 0.08f

        /** L'écart minimal d'un halo du sombre avec la page nue. */
        const val HALO = 1.8f
    }
}
