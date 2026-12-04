package app.waveflow.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Les paroles se montrent dans le lecteur plein écran et dans le panneau de
 * lecture : le lecteur n'en reçoit qu'une visibilité, quel que soit l'ordre
 * dans lequel les deux écrans entrent et sortent (P6 de `docs/paroles.md`).
 */
class LyricsVisibilityTest {

    private val signaux = mutableListOf<Boolean>()
    private val vues = LyricsVisibility { signaux += it }

    @Test
    fun `le lecteur qui se retire tard ne cache pas les paroles du panneau`() {
        vues.set(LyricsVisibility.NOW_PLAYING, true)
        // Le lecteur se referme : le panneau se montre avant que le lecteur,
        // à la fin de son animation, ne se retire.
        vues.set(LyricsVisibility.PANEL, true)
        vues.set(LyricsVisibility.NOW_PLAYING, false)
        assertEquals(listOf(true), signaux)

        vues.set(LyricsVisibility.PANEL, false)
        assertEquals(listOf(true, false), signaux)
    }

    @Test
    fun `le panneau qui se retire apres l'entree du lecteur ne cache pas ses paroles`() {
        // Le lecteur s'ouvre par-dessus le panneau, qui n'est plus composé :
        // sa sortie arrive après l'entrée du lecteur.
        vues.set(LyricsVisibility.PANEL, true)
        vues.set(LyricsVisibility.NOW_PLAYING, true)
        vues.set(LyricsVisibility.PANEL, false)

        assertEquals(listOf(true), signaux)
    }

    @Test
    fun `un ecran qui redit la meme chose ne signale rien de plus`() {
        vues.set(LyricsVisibility.NOW_PLAYING, true)
        vues.set(LyricsVisibility.NOW_PLAYING, true)
        vues.set(LyricsVisibility.PANEL, false)

        assertEquals(listOf(true), signaux)
    }
}
