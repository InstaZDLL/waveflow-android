package app.waveflow.ui.components

import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import app.waveflow.ui.theme.oklchOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La pochette de secours : une teinte tirée d'une graine stable, et l'onde
 * dans la pochette.
 */
@RunWith(RobolectricTestRunner::class)
class FallbackCoverTest {

    @Test
    fun `la meme graine donne toujours la meme teinte`() {
        // Deux chaînes égales mais distinctes en mémoire : la teinte suit le
        // texte de la graine, pas l'objet qui la porte — elle est donc la même
        // d'un lancement à l'autre, et d'une liste rechargée à l'autre.
        val graine = "Abbey Road"
        val copie = String(graine.toCharArray())

        for (sombre in listOf(true, false)) {
            assertEquals(fallbackTint(graine, sombre), fallbackTint(copie, sombre))
        }
    }

    @Test
    fun `deux albums sans pochette ne se confondent pas`() {
        val albums = listOf(
            "Abbey Road",
            "Kind of Blue",
            "Blue Train",
            "Discovery",
            "Homework",
            "Random Access Memories",
            "OK Computer",
            "Kid A",
            "In Rainbows",
            "Amnesiac",
        )

        val teintes = albums.map { fallbackTint(it, dark = true) }.toSet()

        assertTrue("seulement ${teintes.size} teintes pour ${albums.size} albums", teintes.size >= albums.size - 1)
    }

    @Test
    fun `une graine garde sa teinte d'une apparence a l'autre`() {
        // Seules la clarté et la vivacité changent : le même album est du même
        // ton en sombre et en clair.
        val sombre = oklchOf(fallbackTint("Discovery", dark = true).toArgb())
        val clair = oklchOf(fallbackTint("Discovery", dark = false).toArgb())

        assertEquals(sombre.h, clair.h, ECART_TEINTE)
        assertTrue(sombre.l < clair.l)
    }

    @Test
    fun `l'onde de la pochette de secours reste dans la pochette`() {
        val bornes = RectF()
        fallbackWavePath(200f, 200f).asAndroidPath().computeBounds(bornes, true)

        assertTrue(bornes.left >= 0f && bornes.right <= 200f)
        assertTrue(bornes.top >= 0f && bornes.bottom <= 200f)
        assertFalse(bornes.isEmpty)
    }

    private companion object {
        /** L'arrondi d'un aller-retour sRGB → OKLCH, en degrés. */
        const val ECART_TEINTE = 3f
    }
}
