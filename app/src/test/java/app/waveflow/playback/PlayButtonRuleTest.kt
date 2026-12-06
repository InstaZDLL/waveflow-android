package app.waveflow.playback

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La règle du bouton de lecture : ce qu'il propose, « Lecture » ou « Pause ». */
class PlayButtonRuleTest {

    private fun propose(
        demandee: Boolean,
        etat: Int = Player.STATE_READY,
        suspension: Int = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
    ) = showsPlayButton(demandee, etat, suspension)

    @Test
    fun `un chargement qui va jouer propose la pause`() {
        assertFalse(propose(demandee = true, etat = Player.STATE_BUFFERING))
    }

    @Test
    fun `en pause, meme en chargement, le bouton propose la lecture`() {
        assertTrue(propose(demandee = false, etat = Player.STATE_BUFFERING))
        assertTrue(propose(demandee = false))
    }

    @Test
    fun `une lecture en cours propose la pause`() {
        assertFalse(propose(demandee = true))
    }

    @Test
    fun `a l'arret ou au bout de la file, le bouton propose la lecture, qui relance`() {
        assertTrue(propose(demandee = true, etat = Player.STATE_IDLE))
        assertTrue(propose(demandee = true, etat = Player.STATE_ENDED))
    }

    @Test
    fun `une lecture suspendue propose la lecture, sauf pendant un balayage`() {
        assertTrue(propose(demandee = true, suspension = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS))
        assertTrue(propose(demandee = true, suspension = Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT))
        assertFalse(propose(demandee = true, suspension = Player.PLAYBACK_SUPPRESSION_REASON_SCRUBBING))
    }
}
