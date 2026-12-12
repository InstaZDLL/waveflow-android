package app.waveflow.playback

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.StreamQuality
import app.waveflow.model.StreamRendering
import app.waveflow.testing.remoteSong
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Un ajout résolu dont la validation attend encore le fil du lecteur, quand
 * une autre demande arrive entre les deux (D18).
 *
 * Par `onAddMediaItems` sur une vraie session : la fenêtre est celle où la
 * résolution est finie, sur un autre fil, et la validation postée sur le fil
 * du lecteur. Sous Robolectric, ce fil est celui du test : il n'avance pas
 * tant que le test ne l'écoule pas, ce qui tient la fenêtre ouverte.
 */
@RunWith(RobolectricTestRunner::class)
class BrowseCallbackDemandesTest {

    private val contexte = ApplicationProvider.getApplicationContext<Context>()
    private val lecteur = ExoPlayer.Builder(contexte).build()
    private val session = MediaSession.Builder(contexte, lecteur).setId("demandes").build()

    @After
    fun liberer() {
        session.release()
        lecteur.release()
    }

    @Test
    fun `un ajout resolu ne se fait pas si une autre demande arrive avant sa validation`() {
        val reglage = SettableFuture.create<StreamRendering>()
        val rappel = BrowseCallback(BrowseTree { BrowseSnapshot() }, { reglage })
        val ajout = rappel.onAddMediaItems(session, controleur("a"), mutableListOf(remoteSong(id = "a").toMediaItem()))

        // Résolu sur un autre fil : la validation attend le fil du lecteur.
        Thread { reglage.set(StreamQuality.Economie.rendering) }.apply { start() }.join()
        assertFalse("la validation attend le fil du lecteur", ajout.isDone)
        rappel.onSetMediaItems(session, controleur("b"), mutableListOf(remoteSong(id = "b").toMediaItem()), 0, 0L)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("l'ajout remplacé ne se fait pas", ajout.isCancelled)
    }

    @Test
    fun `un ajout resolu se fait si aucune autre demande n'arrive`() {
        val reglage = SettableFuture.create<StreamRendering>()
        val rappel = BrowseCallback(BrowseTree { BrowseSnapshot() }, { reglage })
        val ajout = rappel.onAddMediaItems(session, controleur("a"), mutableListOf(remoteSong(id = "a").toMediaItem()))

        Thread { reglage.set(StreamQuality.Economie.rendering) }.apply { start() }.join()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(ajout.isDone)
        assertFalse(ajout.isCancelled)
        assertTrue(Futures.getDone(ajout).isNotEmpty())
    }

    private fun controleur(paquet: String) = ControllerInfo.createTestOnlyControllerInfo(
        paquet,
        0,
        0,
        0,
        0,
        false,
        Bundle.EMPTY,
        false,
    )
}
