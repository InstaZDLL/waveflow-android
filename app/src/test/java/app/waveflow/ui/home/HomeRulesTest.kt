package app.waveflow.ui.home

import app.waveflow.model.Library
import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les albums que l'accueil propose de réécouter : ceux des dernières écoutes,
 * chacun une fois, pourvu qu'ils soient encore sur l'appareil. Robolectric
 * pour l'`Uri` des morceaux.
 */
@RunWith(RobolectricTestRunner::class)
class HomeRulesTest {

    @Test
    fun `les albums recents viennent chacun une fois, dans l'ordre de l'ecoute`() {
        val a1 = song(id = 1L, albumId = 10L)
        val a2 = song(id = 2L, albumId = 10L)
        val b1 = song(id = 3L, albumId = 20L)
        val c1 = song(id = 4L, albumId = 30L)
        val bibliotheque = Library(isLoading = false, songs = listOf(a1, a2, b1, c1))

        val albums = recentAlbums(listOf(b1, a1, a2, b1, c1), bibliotheque)

        assertEquals(listOf(20L, 10L, 30L), albums.map { it.id })
    }

    @Test
    fun `un album qui n'est plus sur l'appareil n'est pas propose`() {
        val bibliotheque = Library(isLoading = false, songs = listOf(song(id = 1L, albumId = 10L)))

        val albums = recentAlbums(listOf(song(id = 9L, albumId = 99L), song(id = 1L, albumId = 10L)), bibliotheque)

        assertEquals(listOf(10L), albums.map { it.id })
    }
}
