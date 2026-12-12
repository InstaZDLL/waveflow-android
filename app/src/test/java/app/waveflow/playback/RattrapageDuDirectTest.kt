package app.waveflow.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Le rattrapage d'un direct HLS laissé filer (`docs/radios.md`, D24) : borné
 * quand la station ne joue jamais entre deux. Les erreurs sont celles que
 * Media3 remettrait à l'écouteur ; le lecteur est un vrai ExoPlayer, dont on
 * compte les préparations.
 */
@RunWith(RobolectricTestRunner::class)
class RattrapageDuDirectTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val exoPlayer = ExoPlayer.Builder(context).build()
    private var preparations = 0
    private val lecteur = object : ForwardingPlayer(exoPlayer) {
        override fun prepare() {
            preparations++
            super.prepare()
        }
    }
    private val rattrapage = RattrapageDuDirect(lecteur)

    @After
    fun tearDown() {
        exoPlayer.release()
    }

    @Test
    fun `une station toujours en retard n'est rattrapee que huit fois de suite`() {
        repeat(RattrapageDuDirect.RATTRAPAGES_AU_PLUS + 2) { rattrapage.onPlayerError(enRetard()) }

        assertEquals(RattrapageDuDirect.RATTRAPAGES_AU_PLUS, preparations)
    }

    @Test
    fun `une station relancee apres huit rattrapages est de nouveau rattrapee`() {
        // L'utilisateur la relance, la même : elle est posée de nouveau, et
        // le lecteur l'annonce à l'écouteur.
        exoPlayer.addListener(rattrapage)
        exoPlayer.setMediaItem(station())
        shadowOf(Looper.getMainLooper()).idle()
        repeat(RattrapageDuDirect.RATTRAPAGES_AU_PLUS) { rattrapage.onPlayerError(enRetard()) }

        exoPlayer.setMediaItem(station())
        shadowOf(Looper.getMainLooper()).idle()
        rattrapage.onPlayerError(enRetard())

        assertEquals(RattrapageDuDirect.RATTRAPAGES_AU_PLUS + 1, preparations)
    }

    @Test
    fun `une station qui joue entre deux retards est de nouveau rattrapee`() {
        repeat(RattrapageDuDirect.RATTRAPAGES_AU_PLUS) { rattrapage.onPlayerError(enRetard()) }
        rattrapage.onIsPlayingChanged(true)

        rattrapage.onPlayerError(enRetard())

        assertEquals(RattrapageDuDirect.RATTRAPAGES_AU_PLUS + 1, preparations)
    }

    private fun station() = MediaItem.Builder().setMediaId(
        "radio:7",
    ).setUri("https://radio.example/direct.m3u8").build()

    private fun enRetard() =
        PlaybackException("en retard sur la fenêtre", null, PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW)
}
