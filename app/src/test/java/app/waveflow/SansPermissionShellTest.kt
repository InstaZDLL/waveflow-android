package app.waveflow

import android.app.Application
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.MediaStore
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.waveflow.testing.FauxServeurDuCatalogue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * La bibliothèque sans la permission audio, dans la vraie coquille de
 * [MainActivity] (`docs/playlists-du-serveur.md`, PL1 ;
 * `docs/bibliotheque-unifiee.md`, U6) : sans compte, la porte entière ; un
 * compte ouvert garde ce qui vient du serveur, et l'invite ne prend que la
 * place de l'appareil.
 *
 * La vue s'atteint comme sur un appareil sans la permission : par les
 * réglages, la vue Serveur, puis son sélecteur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SansPermissionShellTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var activite: ActivityController<MainActivity>? = null
    private val catalogue = FauxServeurDuCatalogue()
    private val server get() = catalogue.web

    @Before
    fun setUp() {
        catalogue.remplir(3)
        catalogue.avant = { request ->
            MockResponse().setBody(CONNEXION).takeIf { request.requestUrl!!.encodedPath == "/api/v2/auth/login" }
        }
        catalogue.demarrer()
    }

    @After
    fun tearDown() {
        activite?.pause()?.stop()?.destroy()
        // La session vit dans un DataStore propre au processus : laissée
        // ouverte, la classe suivante la trouverait.
        runBlocking { (app as WaveFlowApp).container.serverSessionRepository.disconnect() }
        server.shutdown()
    }

    private val estUnOnglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** Un réseau non facturé : le premier relevé du catalogue part sans rien demander. */
    private fun surUnReseauLibre() {
        val connectivite = app.getSystemService(ConnectivityManager::class.java)
        val reseau = connectivite.activeNetwork!!
        val libre = ShadowNetworkCapabilities.newInstance()
        shadowOf(libre).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(connectivite).setNetworkCapabilities(reseau, libre)
        shadowOf(connectivite).networkCallbacks.forEach { it.onCapabilitiesChanged(reseau, libre) }
    }

    private fun present(texte: String) = compose.onAllNodesWithText(texte).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `sans permission, un compte ouvert montre sa section du serveur, et l'invite pour l'appareil`() {
        activite = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Réglages").performClick()
        compose.onNodeWithText("Se connecter à un serveur").performScrollTo().performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("Playlists") and estUnOnglet).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("Playlists") and estUnOnglet).performClick()
        compose.waitForIdle()

        // Sans compte : la porte entière.
        assertEquals(true, present("Autoriser l'accès"))
        assertEquals(false, present("Sur le serveur"))

        runBlocking {
            (app as WaveFlowApp).container.serverSessionRepository
                .connect(server.url("/").toString().trimEnd('/'), "alice", "secret")
        }
        compose.waitUntil(TIMEOUT_MS) { present("Sur le serveur") }

        // La section, et l'invite à la place des seules playlists de l'appareil.
        assertEquals(true, present("Aucune playlist sur ce compte."))
        assertEquals(true, present("Autoriser l'accès"))
    }

    @Test
    fun `sans permission, un compte ouvert garde les titres du serveur sous l'invite, sans scan`() {
        activite = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Réglages").performClick()
        compose.onNodeWithText("Se connecter à un serveur").performScrollTo().performClick()
        val titres = hasText("Titres") and estUnOnglet
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(titres).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(titres).performClick()
        compose.waitForIdle()

        // Sans compte : la porte entière, sans le sélecteur.
        assertEquals(true, present("Autoriser l'accès"))
        compose.onNode(titres).assertDoesNotExist()

        surUnReseauLibre()
        val container = (app as WaveFlowApp).container
        runBlocking {
            container.serverSessionRepository.connect(server.url("/").toString().trimEnd('/'), "alice", "secret")
        }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(titres).fetchSemanticsNodes().isNotEmpty() }

        // La copie se relève puis se lit : c'est l'ouverture de la vue qui le demande.
        compose.waitUntil(TIMEOUT_MS) { present("Titre b1-t00000") }
        assertEquals(true, present("Autoriser l'accès"))
        assertEquals("sans filtre", 0, compose.onAllNodes(hasContentDescription("Source")).fetchSemanticsNodes().size)
        // Ni scan, qui commence par observer le MediaStore, ni liaison au lecteur.
        val observateurs = shadowOf(
            app.contentResolver,
        ).getContentObservers(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        assertEquals("le scan ne part pas", 0, observateurs.size)
        assertEquals("le lecteur ne se lie pas", 0, shadowOf(app).boundServiceConnections.size)
    }

    /** Le catalogue se parcourt dans la bibliothèque : c'est elle qu'une page du serveur retrouve (U23). */
    @Test
    fun `une page du serveur ouverte depuis la bibliotheque y revient`() {
        surUnReseauLibre()
        runBlocking {
            (app as WaveFlowApp).container.serverSessionRepository
                .connect(server.url("/").toString().trimEnd('/'), "alice", "secret")
        }
        activite = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        attendre(hasText("Bibliothèque") and hasClickAction())
        compose.onNode(hasText("Bibliothèque") and hasClickAction()).performClick()

        attendre(hasText("Albums") and estUnOnglet)
        compose.onNode(hasText("Albums") and estUnOnglet).performClick()
        attendre(hasText("Album a-b1"))
        compose.onNodeWithText("Album a-b1").performClick()
        attendre(hasText("Titre b1-t00000"))
        compose.onNodeWithContentDescription("Retour").performClick()
        attendre(hasText("Albums") and estUnOnglet and isSelected())
        assertEquals(true, present("Album a-b1"))

        // D'un artiste à son album, puis page par page jusqu'aux artistes.
        compose.onNode(hasText("Artistes") and estUnOnglet).performClick()
        attendre(hasText("Artiste p-b1"))
        compose.onNodeWithText("Artiste p-b1").performClick()
        attendre(hasText("Album a-b1"))
        compose.onNodeWithText("Album a-b1").performClick()
        attendre(hasText("Titre b1-t00000"))
        compose.onNodeWithContentDescription("Retour").performClick()
        attendre(hasText("Album a-b1"))
        compose.onNodeWithContentDescription("Retour").performClick()
        attendre(hasText("Artistes") and estUnOnglet and isSelected())
        assertEquals(true, present("Artiste p-b1"))
    }

    private fun attendre(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private companion object {
        const val TIMEOUT_MS = 10_000L

        /** Voir `PlaybackServiceEcoutesTest.CONNEXION`. */
        val CONNEXION = """
            {
              "access_token": "wfa_alice",
              "refresh_token": "wfr_rafraichir",
              "token_type": "Bearer",
              "expires_in": 900,
              "user": {"id": "10cafbdc-282f-4783-98c1-7a4139c269d6", "username": "alice", "role": "user"},
              "device_id": "da5adeb0-2eb7-4904-94fd-97c1e5534be2"
            }
        """.trimIndent()
    }
}
