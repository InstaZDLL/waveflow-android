package app.waveflow.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Le saut de la reprise s'éprouve à travers l'enveloppe, comme dans le service.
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

    @Test
    fun `la reprise saute au signet meme avant que la source soit prete`() {
        // Le lecteur du service : l'enveloppe, autour d'un ExoPlayer dont la
        // source n'est pas encore préparée. Sa fenêtre provisoire ne se
        // déplace pas : le saut dans la piste courante n'est pas offert, et
        // l'enveloppe ignorerait en silence un seekTo(position).
        val enveloppe = TranscodeSeekingPlayer(player)
        val suiviDuService = SuiviDesSignets(
            enveloppe,
            SignetsDuLecteur(MagasinAvecSignet, portee, filDuLecteur = EmptyCoroutineContext),
        ) { ADMIN }
        val longue = MediaItem.Builder()
            .setMediaId(MEDIA_ID)
            .setUri("https://musique.example/flux")
            .setMediaMetadata(MediaMetadata.Builder().setDurationMs(LONGUE_MS).build())
            .build()
        enveloppe.setMediaItem(longue)
        assertFalse(enveloppe.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))

        suiviDuService.onMediaItemTransition(longue, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        // Le saut vers le rang est gardé par l'ExoPlayer jusqu'à la préparation.
        assertEquals(SIGNET_MS, enveloppe.currentPosition)
    }

    private fun piste(): MediaItem = MediaItem.Builder().setMediaId(MEDIA_ID).build()

    /** Rien à lire ni à écrire : seule la lecture publiée compte ici. */
    private object MagasinVide : MagasinDeSignets {
        override fun epoque(compte: String): Int = 0
        override suspend fun signet(compte: String, trackId: String): Long? = null
        override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long) = true
        override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String) = true
    }

    /** Un signet à [SIGNET_MS] pour toute piste, et des écritures acceptées. */
    private object MagasinAvecSignet : MagasinDeSignets {
        override fun epoque(compte: String): Int = 0
        override suspend fun signet(compte: String, trackId: String): Long = SIGNET_MS
        override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long) = true
        override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String) = true
    }

    private companion object {
        const val LONGUE_MS = 40 * 60_000L
        const val SIGNET_MS = 754_000L
        const val MEDIA_ID = "remote:0b6f3c8e-1d2a-4c5b-9e7f-0a1b2c3d4e5f"
        const val ADMIN = "https://musique.example#admin"
        const val BRUNO = "https://musique.example#bruno"
    }
}
