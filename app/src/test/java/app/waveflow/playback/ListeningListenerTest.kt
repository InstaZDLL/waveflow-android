package app.waveflow.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Le compteur d'écoute branché sur un lecteur : ce que [listeningListener]
 * prend des événements de Media3 (#102).
 *
 * Sous Robolectric, la position d'un vrai lecteur ne vaut rien : un WAV en
 * silence s'y annonce à 65 secondes avant même de jouer. Le lecteur est donc un
 * faux, mais un `SimpleBasePlayer` : les sauts, les changements de piste et
 * leur ordre sont ceux que Media3 tire lui-même de deux états successifs. Sa
 * position avance avec l'horloge du test pendant la lecture, et, comme
 * l'enveloppe le fait de l'ExoPlayer, se fige au saut sur la valeur que le fil
 * de lecture lui a donnée.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ListeningListenerTest {

    private val comptees = mutableListOf<String>()

    private fun TestScope.brancher(vararg dureesS: Int): LecteurChronometre {
        val lecteur = LecteurChronometre(dureesS.map { it * 1_000L }) { testScheduler.currentTime }
        lecteur.addListener(
            listeningListener(player = lecteur, scope = this, thresholdMs = SEUIL, onListened = { comptees += it }),
        )
        lecteur.charger()
        return lecteur
    }

    @Test
    fun `un enchainement annonce en retard date la fin de la piste et le debut de la suivante`() = runTest {
        // Une piste de quinze secondes s'achève ; la suivante joue depuis six
        // secondes quand la boucle principale l'annonce enfin.
        val lecteur = brancher(15, 600)
        lecteur.jouer()
        advanceTimeBy(15_000)
        lecteur.enchainer()
        advanceTimeBy(6_000)
        lecteur.annoncer()
        runCurrent()
        // La piste quittée a été parcourue quinze secondes, pas vingt et une.
        assertEquals(emptyList<String>(), comptees)

        // La suivante a commencé six secondes avant l'annonce : il ne lui en
        // manque que quatorze, pas une de plus.
        advanceTimeBy(13_999)
        assertEquals(emptyList<String>(), comptees)
        advanceTimeBy(2)
        assertEquals(listOf("local:2"), comptees)
    }

    @Test
    fun `avancer dans le morceau n'est pas l'avoir ecoute`() = runTest {
        // Le saut se lit dans l'ancienne position qu'il porte : celle d'après
        // ne dit plus d'où l'on venait.
        val lecteur = brancher(600)
        lecteur.jouer()
        advanceTimeBy(5_000)
        lecteur.seekTo(65_000L)
        advanceTimeBy(10_000)
        lecteur.jouer(false)
        runCurrent()

        assertEquals(emptyList<String>(), comptees)
    }

    @Test
    fun `passer en double vitesse rapproche le compte sans attendre une pause`() = runTest {
        // Une seconde à vitesse normale, puis ×2 : les dix-neuf secondes du
        // morceau qui manquent passent en neuf et demie. Le réveil armé à
        // l'ancienne vitesse sonnerait dix secondes plus tard.
        val lecteur = brancher(600)
        lecteur.jouer()
        advanceTimeBy(1_000)
        lecteur.accelerer(2f)

        advanceTimeBy(9_499)
        assertEquals(emptyList<String>(), comptees)
        advanceTimeBy(2)
        assertEquals(listOf("local:1"), comptees)
    }

    private companion object {
        const val SEUIL = 20_000L
    }
}

/**
 * Un lecteur dont on pilote l'état, et dont Media3 tire les événements.
 *
 * Les changements d'état restent en suspens jusqu'à [annoncer] : c'est ce qui
 * fabrique une annonce en retard, quand le lecteur a déjà avancé.
 */
private class LecteurChronometre(
    private val dureesMs: List<Long>,
    private val maintenant: () -> Long,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    private val pistes = dureesMs.indices.map { MediaItem.Builder().setMediaId("local:${it + 1}").build() }
    private var charge = false
    private var index = 0
    private var joue = false
    private var base = 0L
    private var depuis = 0L
    private var vitesse = 1f

    /** La position annoncée par l'état en vigueur, figée au saut suivant. */
    private var position = vivante()

    /** Le saut en attente d'annonce : sa raison, et où il mène. */
    private var saut: Pair<Int, Long>? = null

    private fun positionMs(): Long = if (joue) base + ((maintenant() - depuis) * vitesse).toLong() else base

    private fun vivante() = LivePositionSupplier { positionMs() }

    /** Le lecteur joue ou s'arrête, et l'annonce aussitôt. */
    fun jouer(oui: Boolean = true) {
        base = positionMs()
        depuis = maintenant()
        joue = oui
        annoncer()
    }

    /** Le lecteur change de vitesse, comme le ferait un contrôleur. */
    fun accelerer(nouvelle: Float) {
        setPlaybackSpeed(nouvelle)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * La piste courante s'achève et la suivante commence, depuis son début ;
     * rien n'est encore annoncé. Comme l'enveloppe, la position de l'état en
     * vigueur se fige sur la fin de la piste.
     */
    fun enchainer() {
        position.disconnect(dureesMs[index])
        index += 1
        base = 0L
        depuis = maintenant()
        saut = Player.DISCONTINUITY_REASON_AUTO_TRANSITION to 0L
    }

    /** La file posée sur un lecteur vide, comme une première lecture. */
    fun charger() {
        // L'état vide d'abord : la file qui suit en est un changement.
        check(currentTimeline.isEmpty)
        charge = true
        annoncer()
    }

    fun annoncer() {
        invalidateState()
        shadowOf(Looper.getMainLooper()).idle()
    }

    override fun getState(): State {
        val enAttente = saut
        if (enAttente != null) position = vivante()
        val etat = State.Builder().setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
        if (!charge) return etat.build()
        return etat
            .setPlaylist(
                pistes.mapIndexed { i, item ->
                    MediaItemData.Builder(i).setMediaItem(item).setDurationUs(Util.msToUs(dureesMs[i])).build()
                },
            )
            .setCurrentMediaItemIndex(index)
            .setContentPositionMs(position)
            .setPlaybackState(STATE_READY)
            .setPlayWhenReady(joue, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackParameters(PlaybackParameters(vitesse))
            .apply {
                if (enAttente != null) {
                    saut = null
                    setPositionDiscontinuity(enAttente.first, enAttente.second)
                }
            }
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        base = positionMs()
        depuis = maintenant()
        joue = playWhenReady
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        base = positionMs()
        depuis = maintenant()
        vitesse = playbackParameters.speed
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        position.disconnect(positionMs())
        position = vivante()
        index = mediaItemIndex
        base = positionMs
        depuis = maintenant()
        return Futures.immediateVoidFuture()
    }
}
