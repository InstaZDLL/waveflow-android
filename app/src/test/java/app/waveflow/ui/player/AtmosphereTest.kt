package app.waveflow.ui.home

import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HomeAtmosphereTest {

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
}
