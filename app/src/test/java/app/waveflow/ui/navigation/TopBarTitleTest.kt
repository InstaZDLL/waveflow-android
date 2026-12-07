package app.waveflow.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La barre du haut de l'application. Les pages de Sonic portent leur
 * en-tête : elle ne se dessine plus qu'au-dessus de la porte de la permission,
 * qui remplace l'accueil, et d'une route que la navigation n'a pas encore
 * posée.
 */
class TopBarTitleTest {

    @Test
    fun `aucune page de Sonic ne prend la barre du haut`() {
        listOf(
            Routes.SONGS,
            Routes.ALBUM_DETAIL,
            Routes.PLAYLIST_DETAIL,
            Routes.SEARCH,
            Routes.SETTINGS,
            Routes.SERVER,
        ).forEach { route -> assertFalse("$route ne devrait pas la prendre", showsTopBar(route)) }
        assertFalse(showsTopBar(Routes.HOME))
        assertTrue(showsTopBar(null))
    }

    @Test
    fun `la barre dit l'accueil sur la porte de la permission, WaveFlow sinon`() {
        assertEquals("Accueil", topBarTitle(Routes.HOME))
        assertEquals("WaveFlow", topBarTitle(null))
    }
}
