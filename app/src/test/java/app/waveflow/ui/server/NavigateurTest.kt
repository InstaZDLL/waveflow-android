package app.waveflow.ui.server

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** L'ouverture d'une page dans le navigateur (`docs/connexion-navigateur.md`, B2, B5). */
@RunWith(RobolectricTestRunner::class)
class NavigateurTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val activite = Robolectric.buildActivity(Activity::class.java).get()
    private val paquets = shadowOf(app.packageManager)

    /** Installe un navigateur, qui sait ou non ouvrir un onglet par-dessus une application. */
    private fun installerUnNavigateur(onglets: Boolean) {
        val page = ComponentName(NAVIGATEUR, "$NAVIGATEUR.Page")
        val _ = paquets.addActivityIfNotPresent(page)
        paquets.addIntentFilterForActivity(
            page,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("http")
                addDataScheme("https")
            },
        )
        if (onglets) {
            val service = ComponentName(NAVIGATEUR, "$NAVIGATEUR.Onglets")
            val _ = paquets.addServiceIfNotPresent(service)
            paquets.addIntentFilterForService(
                service,
                IntentFilter("android.support.customtabs.action.CustomTabsService"),
            )
        }
    }

    @Test
    fun `le navigateur par defaut est nomme quand il sait ouvrir un onglet`() {
        installerUnNavigateur(onglets = true)

        assertTrue(ouvrirDansLeNavigateur(activite, PAGE))

        val lancee = shadowOf(app).nextStartedActivity
        assertEquals(PAGE, lancee.dataString)
        assertEquals(NAVIGATEUR, lancee.`package`)
    }

    @Test
    fun `sans onglet, la meme intention part sans nom`() {
        installerUnNavigateur(onglets = false)

        assertTrue(ouvrirDansLeNavigateur(activite, PAGE))

        val lancee = shadowOf(app).nextStartedActivity
        assertEquals(PAGE, lancee.dataString)
        assertNull(lancee.`package`)
    }

    @Test
    fun `sans aucun navigateur, rien ne s'ouvre et cela se sait`() {
        shadowOf(app).checkActivities(true)

        assertFalse(ouvrirDansLeNavigateur(activite, PAGE))
    }

    private companion object {
        const val NAVIGATEUR = "org.exemple.navigateur"
        const val PAGE = "https://musique.test/authorize?state=s"
    }
}
