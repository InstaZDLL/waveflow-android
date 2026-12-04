package app.waveflow.ui.player

import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** La lumière du lecteur au changement de pochette (#123). */
@RunWith(RobolectricTestRunner::class)
class PlayerLightTest {

    @get:Rule
    val compose = createComposeRule()

    private val enCache = Uri.parse("content://test/pochette-en-cache")
    private val horsCache = Uri.parse("content://test/pochette-hors-cache")

    @After
    fun viderLeCache() {
        sampleCache.remove(enCache)
        sampleCache.remove(horsCache)
    }

    @Test
    fun `une pochette hors cache ne garde pas l'echantillon de la precedente`() {
        // Une pochette rouge déjà lue, puis une autre qui ne l'est pas : sa
        // lecture échoue ou traîne, et la lumière ne doit pas rester rouge
        // en attendant.
        sampleCache[enCache] = CoverSample(vivid = 0xFFC62828.toInt(), average = 0xFFB71C1C.toInt())
        var pochette by mutableStateOf(enCache)
        val vues = mutableListOf<Pair<Uri, PlayerLight>>()
        compose.setContent {
            WaveFlowTheme {
                val cible = rememberPlayerLightTarget(pochette)
                val montree = pochette
                SideEffect { vues += montree to cible }
            }
        }
        compose.waitForIdle()
        val deRouge = vues.last().second

        pochette = horsCache
        compose.waitForIdle()

        val deLAutre = vues.filter { it.first == horsCache }.map { it.second }
        assertTrue("la pochette hors cache n'a pas été composée", deLAutre.isNotEmpty())
        assertTrue("la lumière a gardé l'échantillon rouge : $deLAutre", deRouge !in deLAutre)
    }
}
