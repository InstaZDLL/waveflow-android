package app.waveflow

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.playback.PlaybackService
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.song
import org.junit.After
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
 * L'entrée des réglages dans la vraie coquille de [MainActivity] : une seule,
 * où qu'on soit. À côté du dock, le salut de l'accueil la porte ; à côté du
 * rail, le rail.
 *
 * Sans la permission audio, la porte remplace l'accueil, et le salut avec
 * elle : la barre du haut reprend alors l'entrée. Sans elle, on ne pouvait plus
 * atteindre les réglages, ni le compte du serveur qu'ils portent.
 *
 * Le service de lecture est lié comme le fait `PlaybackServiceVoiceSearchTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SettingsEntryShellTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var service: ServiceController<PlaybackService>? = null
    private var activite: ActivityController<MainActivity>? = null

    @Before
    fun setUp() {
        FauxMediaStore.installer(
            listOf(song(id = 1L, title = "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 100L)),
        )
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

    private fun lancer() {
        activite = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        compose.waitForIdle()
    }

    @Test
    fun `sans la permission audio, l'accueil garde une entree des reglages`() {
        lancer()

        compose.onNodeWithContentDescription("Réglages").performClick()
        compose.waitForIdle()

        // Ouverts : la barre n'y propose plus de les ouvrir.
        compose.onAllNodesWithContentDescription("Réglages").assertCountEquals(0)
    }

    @Test
    fun `a cote du dock, l'accueil a une seule entree des reglages, dans son salut`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        lancer()

        compose.onAllNodes(hasContentDescription("Réglages")).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `a cote du rail, l'accueil a une seule entree des reglages, dans le rail`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        lancer()

        compose.onAllNodes(hasContentDescription("Réglages")).assertCountEquals(1)
    }
}
