package app.waveflow

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.playback.PlaybackService
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.song
import app.waveflow.ui.library.SONIC_PAGE_ROUTES
import app.waveflow.ui.library.showsAppBar
import app.waveflow.ui.navigation.Routes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Les pages du lot 5, celle des réglages (lot 8), celles des playlists
 * (lot 6) et la vue Serveur (lot 7) dans la vraie coquille de
 * [MainActivity] : chacune porte son
 * en-tête, et la barre de l'application ne s'y ajoute pas. Sans cette règle,
 * la recherche avait deux champs, la page d'un album et celle des réglages
 * deux flèches de retour, et la bibliothèque deux sélecteurs.
 *
 * La bibliothèque vient de [FauxMediaStore] ; le service de lecture est lié
 * comme le fait `PlaybackServiceVoiceSearchTest`, pour que l'application s'y
 * connecte comme sur un appareil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SonicPagesShellTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var service: ServiceController<PlaybackService>? = null
    private var activite: ActivityController<MainActivity>? = null

    @Before
    fun setUp() {
        FauxMediaStore.installer(
            listOf(
                song(id = 1L, title = "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 100L),
                song(id = 2L, title = "Brume", artist = "Alba", artistId = 20L, album = "Mer", albumId = 100L),
            ),
        )
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre
        val composant = ComponentName(app, PlaybackService::class.java)
        listOf(MediaLibraryService.SERVICE_INTERFACE, MediaSessionService.SERVICE_INTERFACE).forEach { action ->
            val intent = Intent(action).setComponent(composant)
            shadowOf(
                app,
            ).setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))
        }
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        activite = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
    }

    @After
    fun tearDown() {
        activite?.pause()?.stop()?.destroy()
        service?.destroy()
        FauxMediaStore.vider()
    }

    private val estUnOnglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** Le premier nœud qui porte [texte] : un onglet de la barre du bas, avant d'avoir navigué. */
    private fun toucher(texte: String) {
        compose.onAllNodesWithText(texte)[0].performClick()
        compose.waitForIdle()
    }

    private fun attendre(matcher: SemanticsMatcher) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `la recherche n'a qu'un champ`() {
        toucher("Recherche")
        attendre(hasContentDescription("Rechercher"))

        assertEquals(1, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `la bibliotheque n'a qu'un selecteur, et la page d'un album qu'un retour`() {
        toucher("Bibliothèque")
        attendre(hasText("Albums") and estUnOnglet)
        // Les sous-onglets de la barre portent aussi « Albums » en onglet.
        assertEquals(1, compose.onAllNodes(hasText("Albums") and estUnOnglet).fetchSemanticsNodes().size)

        compose.onNode(hasText("Albums") and estUnOnglet).performClick()
        attendre(hasText("Mer"))
        compose.onAllNodesWithText("Mer")[0].performClick()
        attendre(hasContentDescription("Retour"))
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodes(hasContentDescription("Retour")).fetchSemanticsNodes().size)
    }

    @Test
    fun `les playlists n'ont qu'un selecteur, et la page d'une playlist qu'un retour et qu'un menu`() {
        // Posée par le dépôt : saisir un nom dans une boîte ne rend jamais la
        // main sous Robolectric.
        runBlocking { (app as WaveFlowApp).container.playlistRepository.create("Route") }
        toucher("Bibliothèque")
        attendre(hasText("Playlists") and estUnOnglet)
        compose.onNode(hasText("Playlists") and estUnOnglet).performClick()
        attendre(hasText("Route"))
        compose.waitForIdle()
        // Les sous-onglets de la barre portaient aussi « Titres » en onglet.
        assertEquals(1, compose.onAllNodes(hasText("Titres") and estUnOnglet).fetchSemanticsNodes().size)

        compose.onNode(hasText("Route")).performClick()
        attendre(hasText("Route") and isHeading())
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodes(hasContentDescription("Retour")).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodes(hasContentDescription("Options de la playlist")).fetchSemanticsNodes().size)
        // Le titre de la page, et non celui d'une barre au-dessus d'elle.
        assertEquals(0, compose.onAllNodes(hasText("Playlists") and isHeading()).fetchSemanticsNodes().size)
    }

    @Test
    fun `les reglages n'ont qu'un retour et qu'un titre, les leurs, et le retour ramene d'ou l'on vient`() {
        // À côté du dock, le salut de l'accueil porte l'entrée des réglages.
        attendre(hasContentDescription("Réglages"))
        compose.onNode(hasContentDescription("Réglages")).performClick()
        attendre(hasText("Réglages") and isHeading())
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodes(hasContentDescription("Retour")).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodes(hasText("Réglages")).fetchSemanticsNodes().size)

        compose.onNode(hasContentDescription("Retour")).performClick()
        attendre(hasContentDescription("Réglages"))
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Réglages") and isHeading()).fetchSemanticsNodes().size)

        // Les réglages ont été dépilés, pas recouverts : revenu à l'accueil,
        // le retour du système quitte l'application. Un retour qui aurait
        // empilé l'accueil ramènerait aux réglages.
        val courante = checkNotNull(activite).get()
        courante.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        assertTrue(courante.isFinishing)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `ouverts depuis le rail, les reglages n'ont qu'un retour, qui ramene a la page quittee`() {
        toucher("Bibliothèque")
        attendre(hasText("Albums") and estUnOnglet)
        compose.onNode(hasText("Albums") and estUnOnglet).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Albums") and estUnOnglet).assertIsSelected()
        // Le rail porte l'entrée des réglages, et la garde sur leur page.
        compose.onNode(hasContentDescription("Réglages")).performClick()
        attendre(hasText("Réglages") and isHeading())
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodes(hasContentDescription("Retour")).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodes(hasText("Réglages")).fetchSemanticsNodes().size)

        compose.onNode(hasContentDescription("Retour")).performClick()
        attendre(hasText("Albums") and estUnOnglet)
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Réglages") and isHeading()).fetchSemanticsNodes().size)
        // La page quittée, et non une autre de la bibliothèque.
        compose.onNode(hasText("Albums") and estUnOnglet).assertIsSelected()
    }

    @Test
    fun `la vue Serveur n'a qu'un selecteur, le sien, et ni barre ni reglages`() {
        toucher("Bibliothèque")
        attendre(hasText("Serveur") and estUnOnglet)
        compose.onNode(hasText("Serveur") and estUnOnglet).performClick()
        attendre(hasText("Se connecter à un serveur"))

        // Avec la barre, ses sous-onglets portaient un second « Serveur ».
        assertEquals(1, compose.onAllNodes(hasText("Serveur") and estUnOnglet).fetchSemanticsNodes().size)
        compose.onNode(hasText("Serveur") and estUnOnglet).assertIsSelected()
        assertEquals(0, compose.onAllNodes(hasContentDescription("Réglages")).fetchSemanticsNodes().size)
    }

    @Test
    fun `seules les pages de Sonic se passent de la barre`() {
        SONIC_PAGE_ROUTES.forEach { assertFalse(it, showsAppBar(it)) }
        listOf(Routes.HOME, null)
            .forEach { assertTrue("$it", showsAppBar(it)) }
    }

    @Test
    fun `toute route hors de l'accueil est une page de Sonic, sans seconde barre`() {
        // Les constantes de Routes, sauf les noms d'argument : chaque page oubliée
        // dans SONIC_PAGE_ROUTES dessinerait la barre au-dessus de son en-tête.
        val routes = Routes::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .filterNot { it.name.startsWith("ARG_") || java.lang.reflect.Modifier.isPrivate(it.modifiers) }
            .map { it.get(null) as String }
        assertTrue(routes.contains(Routes.SERVER_PLAYLIST_DETAIL))
        assertEquals(emptyList<String>(), routes.filter { it != Routes.HOME && showsAppBar(it) })
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
