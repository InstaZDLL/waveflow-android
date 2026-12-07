package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.testing.song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/**
 * L'historique d'écoute, tenu par le service sur la vraie chaîne Media3 (#99).
 *
 * Il reste ici à montrer que le service branche le compteur sur le lecteur
 * qu'il tient, et que l'écoute arrive jusqu'à l'historique. Le seuil, lui,
 * ne s'observe pas sur cette chaîne : l'écoute se mesure sur la position du
 * lecteur (#102), et sous Robolectric celle d'un WAV ne vaut rien — elle
 * s'annonce à une minute avant même que la lecture commence. Ce qui sépare
 * une écoute d'un survol, retards de la boucle compris, s'éprouve donc sur
 * une position qu'on tient : `ListeningCounterTest` pour le compteur,
 * `ListeningListenerTest` pour ce qu'il prend des événements de Media3.
 *
 * Des WAV de silence : Robolectric ne décode rien, mais le PCM se joue sans
 * décodeur — `isPlaying` passe donc à vrai pour de bon.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceHistoryTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val history get() = (app as WaveFlowApp).container.playHistoryRepository

    private var service: ServiceController<PlaybackService>? = null
    private var controller: Media3PlaybackController? = null

    @After
    fun tearDown() {
        controller?.release()
        service?.destroy()
    }

    @Test
    fun `une piste jouee est notee dans l'historique`() {
        lancerDeuxPistes()

        assertEquals(listOf("local:1"), noteesAttendues())
    }

    /**
     * Lance deux pistes de dix minutes, et attend que la lecture ait commencé.
     *
     * Dix minutes, parce que la position d'un WAV ne vaut rien sous
     * Robolectric : le son « joué » d'avance, elle saute de plusieurs dizaines
     * de secondes à chaque reprise après un chargement.
     */
    private fun lancerDeuxPistes() {
        val controleur = controleurConnecte()
        val morceaux = (1..2).map { n ->
            val wav = File.createTempFile("silence$n", ".wav").apply {
                deleteOnExit()
                writeBytes(wavSilencieux(secondes = DUREE_S))
            }
            song(n.toLong()).copy(uri = Uri.fromFile(wav), durationMs = DUREE_S * 1_000L)
        }

        controleur.play(morceaux, startIndex = 0)
        // L'horloge avance pendant l'attente : la machine à états de
        // l'ExoPlayer progresse par messages différés, que rien d'autre ne fait
        // échoir.
        attendre("la lecture", avancerHorloge = true) { controleur.state.value.isPlaying }
    }

    private fun notees(): List<String> = runBlocking { history.observeRecent(LIMITE).first() }.map { it.mediaId }

    /**
     * L'historique, une fois une note arrivée : l'écriture traverse la base sur
     * ses propres fils, et la lecture continue, horloge poussée, le temps
     * qu'elle arrive. Sans note, le test échoue à l'échéance de [attendre].
     */
    private fun noteesAttendues(): List<String> {
        attendre("une écoute notée", avancerHorloge = true) { notees().isNotEmpty() }
        return notees()
    }

    /** Un WAV PCM 16 bits mono à 8 kHz, tout en silence. */
    private fun wavSilencieux(secondes: Int): ByteArray {
        val donnees = 8_000 * 2 * secondes
        return ByteBuffer.allocate(44 + donnees).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + donnees).put("WAVE".toByteArray())
            put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            putInt(8_000).putInt(8_000 * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(donnees)
        }.array()
    }

    private fun controleurConnecte(): Media3PlaybackController {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent,
            composant,
            demarre.get().onBind(intent),
        )

        return Media3PlaybackController(app).also {
            controller = it
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }
    }

    /**
     * Bornée : un état qui n'arriverait plus doit faire échouer le test, pas le
     * faire attendre indéfiniment.
     *
     * Par un nombre de tours, et non par `System.nanoTime()` : Robolectric le
     * tire de son horloge, que rien n'avance ici.
     */
    private fun attendre(quoi: String, avancerHorloge: Boolean = false, condition: () -> Boolean) {
        repeat(TOURS_MAX) {
            ecouler(avancerHorloge)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    /**
     * Écoule les messages de toutes les boucles encore vivantes : ExoPlayer
     * tient sa machine à états sur un `HandlerThread` à lui.
     *
     * L'horloge, partagée par toutes les boucles, avance d'un seul [TICK_MS]
     * par tour, sur la boucle principale : les marges des tests autour du
     * minuteur se comptent ainsi en tics, quel que soit le nombre de boucles.
     */
    private fun ecouler(avancerHorloge: Boolean) {
        if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle ->
                try {
                    shadowOf(boucle).idle()
                } catch (arretee: IllegalStateException) {
                    // `getAllLoopers` ramasse aussi les boucles des tests
                    // précédents, dont les fils s'arrêtent : « Looper is
                    // quitting ». Toute autre erreur — un rappel du lecteur, une
                    // écriture — doit faire échouer le test.
                    if (arretee.message?.contains("quit", ignoreCase = true) != true) throw arretee
                }
            }
    }

    private companion object {
        const val LIMITE = 10

        /** Dix minutes : voir [lancerDeuxPistes]. */
        const val DUREE_S = 600

        /** Quinze secondes au moins, chaque tour dormant [PAUSE_MS]. */
        const val TOURS_MAX = 3_000
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L
    }
}
