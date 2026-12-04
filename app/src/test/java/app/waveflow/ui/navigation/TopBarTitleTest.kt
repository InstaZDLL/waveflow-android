package app.waveflow.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Le titre de la barre du haut.
 *
 * Une page de détail porte son titre en grand dans son en-tête : le répéter
 * dans la barre le disait deux fois l'un sous l'autre. Le bureau n'en met
 * jamais dans la sienne.
 */
class TopBarTitleTest {

    @Test
    fun `une page de detail ne repete pas son titre dans la barre`() {
        listOf(
            Routes.ALBUM_DETAIL,
            Routes.ARTIST_DETAIL,
            Routes.PLAYLIST_DETAIL,
        ).forEach { route ->
            assertNull("$route ne devrait pas avoir de titre", topBarTitle(route))
        }
    }

    @Test
    fun `une page sans en-tete garde son titre`() {
        // Sans titre, la barre ne dirait plus où l'on est. Les pages du
        // serveur portent le leur depuis le lot 7, et la barre ne s'y dessine
        // plus (`SONIC_PAGE_ROUTES`).
        assertEquals("Réglages", topBarTitle(Routes.SETTINGS))
        assertEquals("Albums", topBarTitle(Routes.ALBUMS))
    }
}
