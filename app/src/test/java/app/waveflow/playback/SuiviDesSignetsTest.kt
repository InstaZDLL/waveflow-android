package app.waveflow.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Ce que le service publie de la lecture en cours, pour l'écran
 * (`docs/donnees-personnelles.md`, D24, D29) : la piste, le compte ouvert à
 * son début (N3), et un numéro par lecture.
 *
 * Le lecteur est un vrai ExoPlayer vide : le suivi n'y lit que la position
 * et la piste en cours ; les changements de piste lui sont dits directement.
 */
@RunWith(RobolectricTestRunner::class)
class SuiviDesSignetsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val player = ExoPlayer.Builder(context).build()
    private val signets = SignetsDuLecteur(MagasinVide, portee, filDuLecteur = EmptyCoroutineContext)
    private var compteOuvert: String? = ADMIN
    private val suivi = SuiviDesSignets(player, signets) { compteOuvert }

    @After
    fun tearDown() {
        player.release()
        portee.cancel()
    }

    @Test
    fun `une lecture garde le compte de son debut, meme si la session change ensuite`() {
        suivi.onMediaItemTransition(piste(), Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        val commencee = signets.lecture.value

        // Bruno se connecte sans arrêter la lecture.
        compteOuvert = BRUNO

        assertEquals(LectureEnCours(commencee!!.numero, MEDIA_ID, ADMIN), signets.lecture.value)
    }

    @Test
    fun `le meme titre relance est une autre lecture, sous le compte ouvert`() {
        suivi.onMediaItemTransition(piste(), Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        val premiere = signets.lecture.value!!
        compteOuvert = BRUNO

        suivi.onMediaItemTransition(piste(), Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        val relancee = signets.lecture.value!!

        assertNotEquals(premiere.numero, relancee.numero)
        assertEquals(MEDIA_ID to BRUNO, relancee.mediaId to relancee.compte)
    }

    @Test
    fun `le service arrete, plus rien n'est en cours`() {
        suivi.onMediaItemTransition(piste(), Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        suivi.arreter()

        assertNull(signets.lecture.value)
    }

    private fun piste(): MediaItem = MediaItem.Builder().setMediaId(MEDIA_ID).build()

    /** Rien à lire ni à écrire : seule la lecture publiée compte ici. */
    private object MagasinVide : MagasinDeSignets {
        override fun epoque(compte: String): Int = 0
        override suspend fun signet(compte: String, trackId: String): Long? = null
        override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long) = true
        override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String) = true
    }

    private companion object {
        const val MEDIA_ID = "remote:0b6f3c8e-1d2a-4c5b-9e7f-0a1b2c3d4e5f"
        const val ADMIN = "https://musique.example#admin"
        const val BRUNO = "https://musique.example#bruno"
    }
}
