package app.waveflow.ui.player

import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.waveflow.ui.theme.SonicDark
import app.waveflow.ui.theme.SonicLight
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.contrast
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La nappe de la pochette, partagée par Now Playing, le panneau, l'accueil et
 * les pages d'un album, d'un artiste ou d'une playlist.
 * Robolectric pour `HSVToColor`, qui parcourt le cercle des teintes, et pour
 * la composition.
 */
@RunWith(RobolectricTestRunner::class)
class AtmosphereTest {

    @get:Rule
    val compose = createComposeRule()

    private val rouge = Uri.parse("content://test/pochette-rouge")
    private val bleue = Uri.parse("content://test/pochette-bleue")

    @After
    fun viderLeCache() {
        dominantCache.remove(rouge)
        dominantCache.remove(bleue)
    }

    @Test
    fun `la nappe d'une nouvelle pochette ne part jamais de la dominante de la precedente`() {
        // Les deux pochettes sont déjà lues : aucune lecture d'image en jeu.
        dominantCache[rouge] = 0xFFC62828.toInt()
        dominantCache[bleue] = 0xFF1565C0.toInt()
        var pochette by mutableStateOf(rouge)
        val vues = mutableListOf<Pair<Uri, Color>>()
        compose.setContent {
            WaveFlowTheme {
                val cible = rememberAtmosphereTarget(pochette)
                val montree = pochette
                SideEffect { vues += montree to cible }
            }
        }
        compose.waitForIdle()
        val deRouge = vues.last().second

        pochette = bleue
        compose.waitForIdle()

        val deBleue = vues.filter { it.first == bleue }.map { it.second }
        assertTrue("la pochette bleue n'a pas été composée", deBleue.isNotEmpty())
        assertTrue("la nappe de la pochette bleue a gardé le rouge : $deBleue", deRouge !in deBleue)
        assertEquals(setOf(deBleue.last()), deBleue.toSet())
    }

    /** Le cercle des teintes, plus le blanc, le noir et le gris : les pochettes extrêmes. */
    private val pochettes: List<Int> = (0 until 360 step 15).map { teinte ->
        android.graphics.Color.HSVToColor(floatArrayOf(teinte.toFloat(), 0.9f, 0.95f))
    } + listOf(Color.White.toArgb(), Color.Black.toArgb(), 0xFF808080.toInt())

    @Test
    fun `la seconde encre garde 4,5 contre 1 au coeur de toute nappe`() {
        for (colors in listOf(SonicDark, SonicLight)) {
            // Les pochettes, et la nappe par défaut d'une pochette absente.
            for (argb in pochettes + listOf<Int?>(null)) {
                val nappe = poolColor(argb, colors.dark, colors.atmosphere)
                val fond = nappe.copy(alpha = POOL_ALPHA).compositeOver(colors.canvas)
                assertTrue(
                    "pochette ${argb?.let(Integer::toHexString)} en ${if (colors.dark) "sombre" else "clair"} : " +
                        "${contrast(colors.ink2, fond)}",
                    contrast(colors.ink2, fond) >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `sans couleur de pochette la nappe par defaut reste`() {
        assertEquals(SonicDark.atmosphere, poolColor(null, dark = true, fallback = SonicDark.atmosphere))
    }
}
