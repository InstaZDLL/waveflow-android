package app.waveflow.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * « Depuis le début » (`docs/donnees-personnelles.md`, D29) sur le lecteur du
 * service : l'enveloppe, autour d'un vrai ExoPlayer. Sans course : la source
 * n'est jamais préparée, l'état ne bouge qu'aux appels du test.
 */
@RunWith(RobolectricTestRunner::class)
class DepuisLeDebutTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val player = ExoPlayer.Builder(context).build()

    @After
    fun tearDown() {
        player.release()
    }

    @Test
    fun `depuis le debut ramene la piste a zero meme avant que la source soit prete`() {
        // La reprise a posé la piste à son signet, par le rang ; la source
        // n'est pas encore prête. Sa fenêtre provisoire ne se déplace pas : le
        // saut dans la piste courante n'est pas offert, et l'enveloppe
        // ignorerait en silence un seekTo(position).
        val enveloppe = TranscodeSeekingPlayer(player)
        enveloppe.setMediaItem(longue())
        enveloppe.seekTo(0, SIGNET_MS)
        assertFalse(enveloppe.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertEquals(SIGNET_MS, enveloppe.currentPosition)

        enveloppe.revenirAuDebut()

        assertEquals(0L, enveloppe.currentPosition)
    }

    private fun longue(): MediaItem = MediaItem.Builder()
        .setMediaId(MEDIA_ID)
        .setUri("https://musique.example/flux")
        .setMediaMetadata(MediaMetadata.Builder().setDurationMs(LONGUE_MS).build())
        .build()

    private companion object {
        const val LONGUE_MS = 40 * 60_000L
        const val SIGNET_MS = 754_000L
        const val MEDIA_ID = "remote:0b6f3c8e-1d2a-4c5b-9e7f-0a1b2c3d4e5f"
    }
}
