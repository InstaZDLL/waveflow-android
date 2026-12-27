package app.waveflow

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.playback.PlaybackService
import app.waveflow.testing.FauxMediaStore
import app.waveflow.ui.server.EtapeDeConnexion
import app.waveflow.ui.server.ServerViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * la vue Serveur, à froid comme à chaud. À l'aller, la page attend l'écran
 * (`docs/connexion-navigateur.md`, D6, B6).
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

    /** Le disque et le réseau répondent sur de vrais fils : on laisse passer le fil principal. */
    private fun attendre(quoi: String, condition: () -> Boolean) {
        val limite = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("jamais vu : $quoi", System.currentTimeMillis() < limite)
            shadowOf(app.mainLooper).idle()
            Thread.sleep(5)
        }
    }

    /** Les pages parties vers un navigateur depuis le dernier appel. */
    private fun pagesOuvertes(): List<String> {
        compose.waitForIdle()
        shadowOf(app.mainLooper).idle()
        return generateSequence { shadowOf(app).nextStartedActivity }.mapNotNull { it.dataString }.toList()
    }

    @Test
    fun `une page prete en arriere-plan attend l'ecran, et survit a l'activite recreee`() {
        val connexion = (app as WaveFlowApp).container.connexionParNavigateur
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429))
        server.start()
        try {
            val lancee = lancer(Intent(Intent.ACTION_MAIN))
            val viewModel = ViewModelProvider(lancee.get())[ServerViewModel::class.java]
            viewModel.chercher(server.url("/").toString())
            attendre("les choix") { viewModel.state.value.etape is EtapeDeConnexion.Choix }
            assertEquals(emptyList<String>(), pagesOuvertes())

            lancee.pause()
            viewModel.ouvrirLeNavigateur()
            attendre("la page") { viewModel.pageAOuvrir.value != null }
            assertEquals("en pause", emptyList<String>(), pagesOuvertes())

            lancee.stop()
            assertEquals("arrêtée", emptyList<String>(), pagesOuvertes())

            // Le même ViewModel, dans une activité neuve.
            lancee.start().recreate().resume()
            assertEquals(1, pagesOuvertes().size)

            lancee.pause().resume()
            assertEquals("une seule fois", emptyList<String>(), pagesOuvertes())
        } finally {
            runBlocking { connexion.annuler() }
            server.shutdown()
        }
    }

    private companion object {
        const val CONNEXION = "Se connecter à un serveur"
    }
}
