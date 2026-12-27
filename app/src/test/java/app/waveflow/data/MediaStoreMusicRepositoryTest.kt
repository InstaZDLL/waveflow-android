package app.waveflow.data

import androidx.test.core.app.ApplicationProvider
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La lecture du MediaStore, face à [FauxMediaStore] : sous Robolectric,
 * l'autorité `media` ne répond rien d'elle-même.
 */
@RunWith(RobolectricTestRunner::class)
class MediaStoreMusicRepositoryTest {

    @After
    fun tearDown() {
        FauxMediaStore.vider()
    }

    private fun lire() = runBlocking {
        MediaStoreMusicRepository(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            ioDispatcher = Dispatchers.Unconfined,
        ).observeSongs().first()
    }

    @Test
    fun `l artiste d album est lu dans le MediaStore`() {
        FauxMediaStore.installer(
            listOf(
                song(id = 1L, artist = "Invité", albumArtist = "Groupe"),
                song(id = 2L, artist = "Groupe", albumArtist = null),
            ),
        )

        val songs = lire()

        assertEquals(listOf("Groupe", null), songs.map { it.albumArtist })
        assertEquals(listOf("Invité", "Groupe"), songs.map { it.artist })
    }

    @Test
    fun `les morceaux sortent par titre, dans le tri commun`() {
        FauxMediaStore.installer(listOf(song(1L, "Zoé"), song(2L, "Émilie"), song(3L, "alba")))

        assertEquals(listOf("alba", "Émilie", "Zoé"), lire().map { it.title })
    }

    @Test
    fun `le disque et la piste se lisent dans la colonne TRACK`() {
        FauxMediaStore.installer(
            listOf(
                song(id = 1L, discNumber = 2, trackNumber = 13),
                song(id = 2L, discNumber = null, trackNumber = 7),
                song(id = 3L, discNumber = 1, trackNumber = null),
                song(id = 4L, discNumber = null, trackNumber = null),
            ),
        )

        val songs = lire()

        assertEquals(listOf(2, null, 1, null), songs.map { it.discNumber })
        assertEquals(listOf(13, 7, null, null), songs.map { it.trackNumber })
    }
}
