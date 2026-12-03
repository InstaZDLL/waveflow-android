package app.waveflow.ui.search

import app.waveflow.model.SearchResults
import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que montre la recherche : l'appareil d'abord, le serveur seulement quand
 * l'appareil n'a rien. Robolectric pour `Uri.parse`.
 */
@RunWith(RobolectricTestRunner::class)
class SearchContentTest {

    private val trouve = SearchResults(songs = listOf(song(id = 1L)))

    @Test
    fun `sans requete, l'invite, meme faite d'espaces`() {
        assertEquals(SearchContent.Invite, searchContentOf("", SearchResults(), serverAvailable = true))
        assertEquals(SearchContent.Invite, searchContentOf("   ", SearchResults(), serverAvailable = true))
    }

    @Test
    fun `rien sur l'appareil, le serveur connecte prend la suite`() {
        assertEquals(
            SearchContent.NoResult(offerServer = true),
            searchContentOf("nuit", SearchResults(), serverAvailable = true),
        )
    }

    @Test
    fun `rien sur l'appareil et pas de serveur, aucune promesse`() {
        assertEquals(
            SearchContent.NoResult(offerServer = false),
            searchContentOf("nuit", SearchResults(), serverAvailable = false),
        )
    }

    @Test
    fun `l'appareil repond, le serveur n'est pas propose`() {
        assertEquals(SearchContent.Results, searchContentOf("nuit", trouve, serverAvailable = true))
    }
}
