package app.waveflow.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Quelle route commence la pile de quelle destination. Une page qui n'en
 * commence aucune — un détail, les réglages — vit dans la pile d'où on l'ouvre.
 */
class LibraryTabTest {

    @Test
    fun `chaque racine ne commence que la pile de sa destination`() {
        assertEquals(TopLevelDestination.Home, TopLevelDestination.ofRoot(Routes.HOME))
        assertEquals(TopLevelDestination.Search, TopLevelDestination.ofRoot(Routes.SEARCH))
        LibraryTab.entries.forEach { vue ->
            assertEquals(TopLevelDestination.Library, TopLevelDestination.ofRoot(vue.route))
        }
        // Un détail ou les réglages ne commencent aucune pile : ils vivent dans
        // celle d'où on les ouvre.
        assertNull(TopLevelDestination.ofRoot(Routes.ALBUM_DETAIL))
        assertNull(TopLevelDestination.ofRoot(Routes.SERVER_ALBUM_DETAIL))
        assertNull(TopLevelDestination.ofRoot(Routes.SETTINGS))
        assertNull(TopLevelDestination.ofRoot(Routes.SERVER_ACCOUNT))
        assertNull(openTabOfRoot(Routes.ALBUM_DETAIL))
    }
}
