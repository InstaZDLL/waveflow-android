package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import app.waveflow.testing.mkv
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Un saut dans un titre qui se répète, quand l'ExoPlayer a déjà préparé la
 * répétition (#61) : deux flux ouverts pour une seule fenêtre, que
 * [FluxDeplacables] démêle.
 *
 * R7 renvoie à `docs/deplacement-dans-un-transcodage.md`.
 */
@RunWith(RobolectricTestRunner::class)
internal class RepetitionPrepareeTest : BancDesRelances() {

    /** Le transcodage que le serveur a fini d'écrire : une longueur, et des plages. */
    private fun fichier(demande: Demande): MockResponse {
        val octets = mkv(COURT_S, fini = true)
        val plage = demande.plage?.removePrefix("bytes=")?.split('-')
        val debut = plage?.get(0)?.toInt() ?: 0
        val fin = plage?.get(1)?.toIntOrNull() ?: octets.lastIndex
        val reponse = MockResponse()
            .setHeader("Accept-Ranges", "bytes")
            .setBody(Buffer().write(octets, debut, fin - debut + 1))
        if (plage != null) {
            reponse.setResponseCode(206).setHeader("Content-Range", "bytes $debut-$fin/${octets.size}")
        }
        return reponse
    }

    /** Le même, sans longueur : Media3 s'y déplace, mais le cache ne le garde pas pour la suite. */
    private fun fichierSansLongueur(): MockResponse =
        MockResponse().setChunkedBody(Buffer().write(mkv(COURT_S, fini = true)), TAILLE_DES_MORCEAUX)

    /**
     * Un titre qui se répète, en pause au début de son [premier] flux, sa
     * répétition déjà préparée d'avance sur le flux [suivant].
     *
     * En pause, pour que le premier flux reste celui qui joue : la position
     * bondit sur ce banc. Assez court pour tenir dans le tampon, sans quoi la
     * répétition ne se préparerait pas.
     */
    private fun precharger(
        repetition: Int,
        premier: MockResponse,
        file: List<MediaItem> = listOf(transcode()),
        suivant: (Demande) -> MockResponse,
    ): ExoPlayer {
        repondre = { demande ->
            when {
                demande.decalageMs > 0L -> flux(COURT_S, coupe = false)
                fluxDemandes(0L) == 1 -> premier
                else -> suivant(demande)
            }
        }
        lecteur.release()
        val exoPlayer = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.dataSourceFactory(resolveur)))
            .build()
        lecteur = TranscodeSeekingPlayer(exoPlayer)
        // Ce que le premier flux ouvert dit de la fenêtre, puis sa répétition.
        val fenetres = mutableListOf<Boolean>()
        exoPlayer.addListener(
            object : Player.Listener {
                override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                    val fenetre = timeline.getWindow(0, Timeline.Window())
                    if (fenetre.isPlaceholder || fenetre.isSeekable == fenetres.lastOrNull()) return
                    fenetres += fenetre.isSeekable
                }
            },
        )
        lecteur.setMediaItems(file)
        lecteur.repeatMode = repetition
        lecteur.prepare()
        attendre("la répétition préparée") { fenetres.size == 2 }
        assertEquals("toujours le premier flux", 0L, lecteur.currentPosition)
        return exoPlayer
    }

    /** La relance à [cibleMs], une seule fois, et la position qui y reste. */
    private fun assertRelanceA(cibleMs: Long) {
        attendre("la relance à $cibleMs") { fluxDemandes(cibleMs) == 1 }
        attendre("le saut fini") { lecteur.playbackState == Player.STATE_READY }
        laisserPartir()

        assertEquals("une seule relance", listOf(cibleMs), demandes.map { it.decalageMs }.filter { it > 0L })
        assertEquals(cibleMs, lecteur.currentPosition)
        assertNull(lecteur.playerError)
    }

    @Test
    fun `un saut dans un direct relance le flux, meme si sa repetition est un fichier`() {
        // R7 : la fenêtre se dit déplaçable d'après la répétition préparée. Un
        // saut natif ramènerait le flux qui joue à son début.
        precharger(Player.REPEAT_MODE_ALL, flux(COURT_S, coupe = false)) { fichier(it) }
        val positions = mutableListOf<Long>()
        lecteur.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    avant: Player.PositionInfo,
                    apres: Player.PositionInfo,
                    raison: Int,
                ) {
                    positions += apres.positionMs
                }
            },
        )

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertRelanceA(DANS_LE_COURT_MS)
        assertEquals("jamais ramené au début", listOf(DANS_LE_COURT_MS), positions.distinct())
    }

    @Test
    fun `un direct suivi d'une autre piste, puis de sa repetition, se relance aussi`() {
        // La file qui se répète : la répétition s'ouvre derrière une autre piste.
        precharger(
            repetition = Player.REPEAT_MODE_ALL,
            premier = flux(COURT_S, coupe = false),
            file = listOf(transcode(), transcode("suivante")),
        ) { fichier(it) }

        lecteur.seekTo(DANS_LE_COURT_MS)

        // Sans compter les relances : une file si courte tient dans le tampon,
        // et le retour du segment s'y prépare derrière la seconde piste.
        attendre("la relance") { fluxDemandes(DANS_LE_COURT_MS) > 0 }
        attendre("le saut fini") { lecteur.playbackState == Player.STATE_READY }
        laisserPartir()
        assertEquals(DANS_LE_COURT_MS, lecteur.currentPosition)
        assertEquals(0, lecteur.currentMediaItemIndex)
    }

    @Test
    fun `la repetition coupee apres coup, un direct se relance toujours`() {
        // La répétition préparée est rendue, mais la fenêtre garde ce qu'elle
        // en a dit : le mode au moment du saut ne renseigne pas sur le flux.
        val exoPlayer = precharger(Player.REPEAT_MODE_ALL, flux(COURT_S, coupe = false)) { fichier(it) }
        lecteur.repeatMode = Player.REPEAT_MODE_OFF
        laisserPartir()
        assertTrue("la fenêtre reste déplaçable", exoPlayer.isCurrentMediaItemSeekable)

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertRelanceA(DANS_LE_COURT_MS)
    }

    @Test
    fun `avancer dans un titre repete relance aussi le flux en direct`() {
        precharger(Player.REPEAT_MODE_ONE, flux(COURT_S, coupe = false)) { fichier(it) }

        lecteur.seekForward()

        assertRelanceA(lecteur.seekForwardIncrement)
        assertEquals(Player.REPEAT_MODE_ONE, lecteur.repeatMode)
    }

    @Test
    fun `revenir au debut d'un direct ne le rend pas deplacable`() {
        // Le flux redemandé garde ce que sa première ouverture a dit de lui, et
        // la fenêtre décrit encore la répétition. Couper le son puis le rendre
        // provoque ce retour sans rien jouer : la position bondirait, et
        // l'ExoPlayer ignore un saut qui mène là où il est déjà.
        val exoPlayer = precharger(Player.REPEAT_MODE_ALL, flux(COURT_S, coupe = false)) { fichier(it) }
        val ouverts = mutableListOf<Long>()
        exoPlayer.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onLoadStarted(
                    eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData,
                    retryCount: Int,
                ) {
                    val numero = eventTime.mediaPeriodId?.windowSequenceNumber ?: return
                    if (eventTime.currentMediaPeriodId?.windowSequenceNumber == numero || ouverts.isNotEmpty()) {
                        ouverts += numero
                    }
                }
            },
        )
        for (coupe in listOf(true, false)) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, coupe)
                .build()
        }
        attendre("le flux redemandé, puis sa répétition") { ouverts.distinct().size > 1 }
        assertEquals("ramené au début", 0L, exoPlayer.currentPosition)

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertRelanceA(DANS_LE_COURT_MS)
    }

    @Test
    fun `la repetition qui joue son fichier s'y deplace nativement`() {
        val exoPlayer = precharger(Player.REPEAT_MODE_ALL, flux(COURT_S, coupe = false)) { fichier(it) }
        var repetitions = 0
        lecteur.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) repetitions++
                }
            },
        )
        assertEquals("l'ExoPlayer enchaîne lui-même", Player.REPEAT_MODE_ALL, exoPlayer.repeatMode)
        lecteur.play()
        attendre("la répétition") { repetitions > 0 }
        lecteur.pause()

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertEnPlaceSansRelance()
    }

    @Test
    fun `un flux deplacable le reste quand sa repetition est un direct`() {
        // Le cas inverse : la fenêtre ne se dit plus déplaçable, le flux qui
        // joue l'est toujours.
        precharger(Player.REPEAT_MODE_ALL, fichierSansLongueur()) { flux(COURT_S, coupe = false) }

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertEnPlaceSansRelance()
    }

    @Test
    fun `arrete puis prepare de nouveau, le titre rouvert en fichier s'y deplace nativement`() {
        precharger(Player.REPEAT_MODE_ALL, flux(COURT_S, coupe = false)) { fichier(it) }
        lecteur.stop()
        ecouler()
        lecteur.prepare()
        attendre("le fichier ouvert") { lecteur.playbackState == Player.STATE_READY }

        lecteur.seekTo(DANS_LE_COURT_MS)

        assertEnPlaceSansRelance()
    }

    @Test
    fun `une file remplacee ne tient pas le nouveau direct pour deplacable`() {
        // Le flux d'avant se déplaçait ; du nouveau, rien n'est encore ouvert.
        precharger(Player.REPEAT_MODE_ALL, fichierSansLongueur()) { flux(COURT_S, coupe = false) }
        lecteur.setMediaItems(listOf(transcode("autre")))

        lecteur.seekTo(0, DANS_LE_COURT_MS)

        attendre("la relance") { fluxDemandes(DANS_LE_COURT_MS, "autre") > 0 }
        attendre("le saut fini") { lecteur.playbackState == Player.STATE_READY }
        assertEquals(DANS_LE_COURT_MS, lecteur.currentPosition)
    }

    private fun assertEnPlaceSansRelance() {
        attendre("le saut fini") { lecteur.playbackState == Player.STATE_READY }
        laisserPartir()
        assertEquals("aucune relance", emptyList<Long>(), demandes.map { it.decalageMs }.filter { it > 0L })
        assertEquals(DANS_LE_COURT_MS, lecteur.currentPosition)
        assertNull(lecteur.playerError)
    }

    private companion object {
        /** Un flux qui tient dans le tampon, et un instant qui tombe dedans. */
        const val COURT_S = 15
        const val DANS_LE_COURT_MS = 5_000L
    }
}
