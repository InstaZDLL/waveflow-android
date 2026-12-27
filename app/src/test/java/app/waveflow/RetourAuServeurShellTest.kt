package app.waveflow

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.playback.PlaybackService
import app.waveflow.testing.FauxMediaStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * Le retour du navigateur dans la vraie coquille de [MainActivity] : il mène à
 * la vue Serveur, à froid comme à chaud (`docs/connexion-navigateur.md`, D6).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class RetourAuServeurShellTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var service: ServiceController<PlaybackService>? = null
    private var activite: ActivityController<MainActivity>? = null

    @Before
    fun setUp() {
        FauxMediaStore.installer(emptyList())
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre
        val composant = ComponentName(app, PlaybackService::class.java)
        listOf(MediaLibraryService.SERVICE_INTERFACE, MediaSessionService.SERVICE_INTERFACE).forEach { action ->
            val intent = Intent(action).setComponent(composant)
            shadowOf(app)
                .setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))
        }
    }

    @After
    fun tearDown() {
        activite?.pause()?.stop()?.destroy()
        service?.destroy()
        FauxMediaStore.vider()
    }

    private fun lancer(intent: Intent) = Robolectric.buildActivity(MainActivity::class.java, intent).setup().also {
        activite = it
        compose.waitForIdle()
    }

    @Test
    fun `a froid, le retour ouvre la vue Serveur`() {
        lancer(versLeServeur(app))

        compose.onNodeWithText(CONNEXION).assertIsDisplayed()
    }

    @Test
    fun `a chaud, le retour quitte la page ouverte pour la vue Serveur`() {
        val lancee = lancer(Intent(Intent.ACTION_MAIN))
        assertEquals(0, compose.onAllNodesWithText(CONNEXION).fetchSemanticsNodes().size)

        lancee.newIntent(versLeServeur(app))
        compose.waitForIdle()

        compose.onNodeWithText(CONNEXION).assertIsDisplayed()
    }

    private companion object {
        const val CONNEXION = "Se connecter à un serveur"
    }
}
