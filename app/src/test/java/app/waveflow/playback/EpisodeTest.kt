package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaMetadata
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.StreamRendering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Un épisode de podcast traduit pour Media3 (`docs/podcasts.md`, P5).
 * Robolectric pour un vrai `android.net.Uri`.
 */
@RunWith(RobolectricTestRunner::class)
class EpisodeTest {

    private val episode = PodcastEpisode(
        id = EPISODE,
        channelId = "0b6f3c2e-5c1a-4f4e-9a57-3e1f2d9c8b10",
        channelTitle = "Les Pieds sur terre",
        title = "Un récit",
        publishedAtMs = 1_709_251_200_000L,
        durationMs = 2_700_000L,
        etat = EtatDEpisode.Pret,
        positionMs = 754_000L,
        artworkUri = "https://musique.test/api/v2/artwork/abc".toUri(),
    )

    @Test
    fun `un episode a sa propre identite, et le marqueur des pistes du serveur pour flux`() {
        val item = episode.toMediaItem()

        assertEquals("episode:$EPISODE", item.mediaId)
        assertEquals("waveflow://track/$EPISODE", item.localConfiguration?.uri.toString())
        assertEquals(EPISODE, trackIdOfRemoteUri(item.localConfiguration!!.uri))
    }

    @Test
    fun `sa cle de cache porte le compte, comme celle d'une piste`() {
        val rendu = StreamRendering("opus", 96)
        val item = episode.toMediaItem().pourLaFile(rendu, CopiesGardees("0c0a"))

        assertEquals("remote:0c0a:$EPISODE:opus:96", item.localConfiguration?.customCacheKey)
        assertEquals("episode:$EPISODE", item.mediaId)
    }

    @Test
    fun `ses metadonnees disent l'episode et son abonnement`() {
        val metadonnees = episode.toMediaItem().mediaMetadata

        assertEquals("Un récit", metadonnees.title.toString())
        assertEquals("Les Pieds sur terre", metadonnees.artist.toString())
        assertEquals(2_700_000L, metadonnees.durationMs)
        assertEquals(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE, metadonnees.mediaType)
        assertEquals(episode.artworkUri, metadonnees.artworkUri)
    }

    @Test
    fun `le lecteur le dit episode, et non piste du serveur`() {
        val piste = episode.toMediaItem().toPlayingTrack()

        assertEquals(TrackSource.Episode, piste.source)
        assertEquals("Podcast du serveur", piste.source.label)
        assertNull(piste.localSongId)
    }

    @Test
    fun `son identite se reconnait par son prefixe`() {
        assertTrue(estUnEpisode("episode:$EPISODE"))
        assertFalse(estUnEpisode("remote:$EPISODE"))
        assertFalse(estUnEpisode("radio:4"))
        assertFalse(estUnEpisode(null))
        assertEquals(EPISODE, episodeDe("episode:$EPISODE"))
        assertNull(episodeDe("episode:"))
        assertNull(episodeDe("remote:$EPISODE"))
    }

    private companion object {
        const val EPISODE = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
    }
}
