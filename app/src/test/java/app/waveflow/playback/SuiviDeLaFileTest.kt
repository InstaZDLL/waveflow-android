package app.waveflow.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.remote.Ecriture
import app.waveflow.data.remote.EnvoiDesEcoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L'envoi de la file du lecteur au serveur (`docs/playlists-du-serveur.md`,
 * PL24 à PL26). Le lecteur est un vrai ExoPlayer, chargé sans être préparé :
 * le suivi n'y lit que la file, la piste en cours et la position ; les
 * événements lui sont dits directement.
 */
@RunWith(RobolectricTestRunner::class)
class SuiviDeLaFileTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val player = ExoPlayer.Builder(context).build()
    private var compteOuvert: String? = ADMIN
    private val epoques = mutableMapOf(ADMIN to 3)
    private val envois = mutableListOf<Triple<String, Int, Ecriture>>()

    /** Ce que la file d'écritures répond : faux, comme sans marque d'installation. */
    private var accepte = true
    private val suivi = SuiviDeLaFile(
        player = player,
        compteOuvert = { compteOuvert },
        epoque = { epoques[it] ?: 0 },
        client = "Pixel de test",
        portee = portee,
        envoyer = { compte, epoque, ecriture ->
            envois += Triple(compte, epoque, ecriture)
            accepte
        },
    )

    @After
    fun tearDown() {
        player.release()
        portee.cancel()
    }

    @Test
    fun `la file part a chaque piste et a la pause, sous le compte du debut de la piste`() {
        player.setMediaItems(listOf(distante(PISTE_A), distante(PISTE_B)), 1, 0L)
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        // Bruno se connecte et le compte d'admin est effacé : la piste en
        // cours reste à admin, avec son époque d'avant (N3, D8 bis).
        compteOuvert = BRUNO
        epoques[ADMIN] = 4

        suivi.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        suivi.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        assertEquals(listOf(ADMIN to 3, ADMIN to 3), envois.map { it.first to it.second })
        val ecriture = envois.last().third
        assertEquals("queue", ecriture.cible)
        assertEquals("api/v2/queue", ecriture.requete.chemin)
        val corps = JSONObject(ecriture.requete.corps!!)
        assertEquals("[\"$PISTE_A\",\"$PISTE_B\"]", corps.getJSONArray("track_ids").toString())
        assertEquals(PISTE_B, corps.getString("current"))
        assertEquals(0L, corps.getLong("position_ms"))
        assertEquals("Pixel de test", corps.getString("client"))
    }

    @Test
    fun `une file qui melange un titre de l'appareil ne part pas`() {
        player.setMediaItems(
            listOf(distante(PISTE_A), MediaItem.Builder().setMediaId("local:7").setUri("content://media/7").build()),
        )
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        suivi.arreter()
        // Jamais partie, elle ne part pas vide non plus : la file laissée
        // ailleurs reste au serveur.
        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        assertTrue(envois.isEmpty())
    }

    @Test
    fun `une file videe part vide, sous le compte de sa derniere piste`() {
        player.setMediaItems(listOf(distante(PISTE_A)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        compteOuvert = BRUNO

        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        assertEquals(listOf(ADMIN, ADMIN), envois.map { it.first })
        assertEquals("[]", JSONObject(envois.last().third.requete.corps!!).getJSONArray("track_ids").toString())
    }

    @Test
    fun `sans compte ouvert au debut de la piste, rien ne part`() {
        compteOuvert = EnvoiDesEcoutes.SANS_COMPTE
        player.setMediaItems(listOf(distante(PISTE_A)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        compteOuvert = ADMIN

        suivi.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        assertTrue(envois.isEmpty())
    }

    @Test
    fun `une file du serveur remplacee par des titres de l'appareil, puis videe, n'efface rien`() {
        player.setMediaItems(listOf(distante(PISTE_A)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        player.setMediaItems(listOf(MediaItem.Builder().setMediaId("local:7").setUri("content://media/7").build()))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        // Seule la file du serveur est partie : la file vidée était celle de l'appareil.
        assertEquals(1, envois.size)
    }

    @Test
    fun `une file videe part vide sous le compte qui l'a envoyee, meme deconnecte depuis`() {
        player.setMediaItems(listOf(distante(PISTE_A), distante(PISTE_B)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        // Admin se déconnecte ; la piste suivante commence sans compte.
        compteOuvert = EnvoiDesEcoutes.SANS_COMPTE
        player.seekToNextMediaItem()
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)

        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        assertEquals(listOf(ADMIN to 3, ADMIN to 3), envois.map { it.first to it.second })
        assertEquals("[]", JSONObject(envois.last().third.requete.corps!!).getJSONArray("track_ids").toString())
    }

    @Test
    fun `une file que la file d'ecritures a refusee ne donne pas le droit d'effacer`() {
        accepte = false
        player.setMediaItems(listOf(distante(PISTE_A), distante(PISTE_B)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        compteOuvert = EnvoiDesEcoutes.SANS_COMPTE
        player.seekToNextMediaItem()
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        // La marque revient : la file d'écritures accepterait de nouveau.
        accepte = true

        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)

        // Seule la file refusée a été présentée : aucune file vide ne la suit.
        assertEquals(1, envois.size)
    }

    /** HO35 de `docs/hors-ligne.md` : se déconnecter ne vide pas la file gardée sur le serveur. */
    @Test
    fun `une file que la deconnexion raccourcit ou vide ne part pas`() {
        player.setMediaItems(listOf(distante(PISTE_A), distante(PISTE_B)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        compteOuvert = EnvoiDesEcoutes.SANS_COMPTE

        suivi.oublierLeCompte()
        player.removeMediaItem(1)
        suivi.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        suivi.arreter()

        assertEquals(1, envois.size)
    }

    @Test
    fun `un vidage refuse se reessaie a l'arret du service`() {
        player.setMediaItems(listOf(distante(PISTE_A)))
        suivi.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        // La base refuse le vidage (une SQLiteException, par exemple)…
        accepte = false
        player.clearMediaItems()
        suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        // …puis se remet : l'arrêt du service le réessaie.
        accepte = true
        suivi.arreter()

        assertEquals(listOf(ADMIN to 3, ADMIN to 3, ADMIN to 3), envois.map { it.first to it.second })
        assertEquals("[]", JSONObject(envois.last().third.requete.corps!!).getJSONArray("track_ids").toString())
    }

    // Une adresse, sans quoi ExoPlayer refuse l'item ; rien ne la lit.
    private fun distante(id: String): MediaItem =
        MediaItem.Builder().setMediaId("remote:$id").setUri("https://wf.test/$id").build()

    private companion object {
        const val ADMIN = "https://wf.test#admin"
        const val BRUNO = "https://wf.test#bruno"
        const val PISTE_A = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val PISTE_B = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
    }
}
