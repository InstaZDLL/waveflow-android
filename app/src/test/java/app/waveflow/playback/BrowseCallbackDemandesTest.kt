package app.waveflow.playback

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.Library
import app.waveflow.model.Playlist
import app.waveflow.model.StreamQuality
import app.waveflow.model.StreamRendering
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.ExecutionException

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

    @Test
    fun `F2 la file d'un noeud qui attend s'efface devant une demande plus recente`() {
        // R15 vaut aussi pour la file que pose un appui dans la voiture.
        val reglage = SettableFuture.create<StreamRendering>()
        val rappel = BrowseCallback(arbreDeDeuxPistes(), { reglage })
        lecteur.shuffleModeEnabled = true
        val appui = rappel.toucher("${BrowseTree.BROWSE_PREFIX}songs/local:2")

        rappel.onSetMediaItems(session, controleur("b"), mutableListOf(song(id = 1L).toMediaItem()), 0, 0L)
        reglage.set(StreamQuality.Economie.rendering)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("l'appui remplacé ne se pose pas", appui.isCancelled)
        assertTrue("et ne coupe pas l'aléatoire", lecteur.shuffleModeEnabled)
    }

    @Test
    fun `F2 un appui pose la file de son noeud, au rang de la piste`() {
        val rappel = BrowseCallback(arbreDeDeuxPistes(), { Futures.immediateFuture(StreamRendering.ORIGINAL) })

        val posee = Futures.getDone(rappel.toucher("${BrowseTree.BROWSE_PREFIX}songs/local:2"))

        assertEquals(listOf("local:1", "local:2"), posee.mediaItems.map { it.mediaId })
        assertEquals(1, posee.startIndex)
        assertEquals("depuis le début de la piste", C.TIME_UNSET, posee.startPositionMs)
    }

    @Test
    fun `F2 un appui coupe l'aleatoire reste actif, que la file attende ou non`() {
        val reglage = SettableFuture.create<StreamRendering>()
        val rappel = BrowseCallback(arbreDeDeuxPistes(), { reglage })

        lecteur.shuffleModeEnabled = true
        val appui = rappel.toucher("${BrowseTree.BROWSE_PREFIX}songs/local:2")
        assertTrue("pas avant que la file se pose", lecteur.shuffleModeEnabled)
        reglage.set(StreamRendering.ORIGINAL)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(appui.isDone)
        assertFalse("file attendue", lecteur.shuffleModeEnabled)

        lecteur.shuffleModeEnabled = true
        assertTrue(rappel.toucher("${BrowseTree.BROWSE_PREFIX}songs/local:1").isDone)
        assertFalse("file immédiate", lecteur.shuffleModeEnabled)
    }

    @Test
    fun `F3 toucher une piste dont la playlist a disparu echoue, meme si la piste existe encore`() {
        val rappel = BrowseCallback(arbreDeDeuxPistes(), { Futures.immediateFuture(StreamRendering.ORIGINAL) })
        lecteur.shuffleModeEnabled = true

        val appui = rappel.toucher("${BrowseTree.BROWSE_PREFIX}playlist/7/local:1")

        val echec = assertThrows(ExecutionException::class.java) { Futures.getDone(appui) }
        assertTrue("$echec", echec.cause is NoSuchElementException)
        assertTrue("l'aléatoire reste tel quel", lecteur.shuffleModeEnabled)
    }

    @Test
    fun `F3 une piste retiree d'une playlist devenue vide se joue seule`() {
        val arbre = arbreDeDeuxPistes(playlists = listOf(Playlist(id = 7L, name = "Vide")))
        val rappel = BrowseCallback(arbre, { Futures.immediateFuture(StreamRendering.ORIGINAL) })

        val posee = Futures.getDone(rappel.toucher("${BrowseTree.BROWSE_PREFIX}playlist/7/local:1"))

        assertEquals(listOf("local:1"), posee.mediaItems.map { it.mediaId })
    }

    @Test
    fun `une file posee par l'application garde l'aleatoire`() {
        val rappel = BrowseCallback(arbreDeDeuxPistes(), { Futures.immediateFuture(StreamRendering.ORIGINAL) })
        lecteur.shuffleModeEnabled = true

        rappel.onSetMediaItems(session, controleur("app"), mutableListOf(song(id = 1L).toMediaItem()), 0, 0L)

        assertTrue(lecteur.shuffleModeEnabled)
    }

    private fun arbreDeDeuxPistes(playlists: List<Playlist> = emptyList()) = BrowseTree {
        BrowseSnapshot(
            library = Library(isLoading = false, songs = listOf(song(id = 1L), song(id = 2L))),
            playlists = playlists,
        )
    }

    /** Ce que Media3 demande quand l'hôte appelle `playFromMediaId`. */
    private fun BrowseCallback.toucher(mediaId: String) = onSetMediaItems(
        session,
        controleur("voiture"),
        mutableListOf(MediaItem.Builder().setMediaId(mediaId).build()),
        C.INDEX_UNSET,
        C.TIME_UNSET,
    )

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
