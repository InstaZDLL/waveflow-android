package app.waveflow.playback

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData

/**
 * Dit si l'on peut se déplacer dans le flux **qui joue**, là où l'ExoPlayer ne
 * le dit que d'une piste (R7).
 *
 * Une piste qui se répète est préparée d'avance : deux flux ouverts, une seule
 * fenêtre, que chacun récrit en s'ouvrant (`ProgressiveMediaSource`). Le premier
 * peut être un transcodage en direct, et sa répétition le fichier que le serveur
 * a fini d'écrire entre-temps. La fenêtre se dit alors déplaçable, mais un saut
 * natif ramènerait à zéro le flux qui joue.
 *
 * L'ExoPlayer n'ouvre un flux qu'après avoir fini de charger le précédent :
 * à cet instant, la fenêtre décrit encore celui-ci. C'est là qu'on le relève.
 * Un flux est désigné par le numéro que l'ExoPlayer donne à chaque passage
 * d'une piste (`windowSequenceNumber`), croissant dans l'ordre de lecture.
 */
internal class FluxDeplacables(private val exoPlayer: ExoPlayer) : AnalyticsListener {

    /** Le flux qui joue ; `null` tant que l'ExoPlayer n'en a ouvert aucun pour la piste courante. */
    private var courant: Long? = null

    /** Le dernier flux ouvert de chaque piste, par identifiant de période : celui que sa fenêtre décrit. */
    private val derniersOuverts = HashMap<Any, Long>()

    /** Ce que la fenêtre disait des autres, avant qu'un flux plus récent ne la récrive. */
    private val releves = HashMap<Long, Boolean>()

    init {
        exoPlayer.addAnalyticsListener(this)
    }

    /** Vrai si le flux qui joue, celui de la [fenetre] courante, sait se déplacer. */
    fun courantDeplacable(fenetre: Timeline.Window): Boolean = releves[courant] ?: fenetre.isSeekable

    override fun onLoadStarted(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        retryCount: Int,
    ) {
        suivreLeCourant(eventTime)
        val ouvert = eventTime.mediaPeriodId ?: return
        val timeline = exoPlayer.currentTimeline
        derniersOuverts.keys.retainAll { timeline.getIndexOfPeriod(it) >= 0 }

        val precedent = derniersOuverts.put(ouvert.periodUid, ouvert.windowSequenceNumber)
        if (precedent == null || precedent == ouvert.windowSequenceNumber) return
        val index = timeline.getIndexOfPeriod(ouvert.periodUid)
        if (index < 0) return
        // Le premier relevé reste : un flux redemandé garde ce que sa première
        // ouverture a dit de lui, et la fenêtre peut en décrire un autre.
        val periode = timeline.getPeriod(index, Timeline.Period())
        releves.putIfAbsent(precedent, timeline.getWindow(periode.windowIndex, Timeline.Window()).isSeekable)
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) = suivreLeCourant(eventTime)

    override fun onTimelineChanged(eventTime: AnalyticsListener.EventTime, reason: Int) = suivreLeCourant(eventTime)

    /**
     * Arrêté, l'ExoPlayer rend tous ses flux ; préparé de nouveau, il en ouvre un
     * autre sous le même numéro, que la fenêtre décrira.
     */
    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        if (state != Player.STATE_IDLE) return
        releves.clear()
        derniersOuverts.clear()
    }

    private fun suivreLeCourant(eventTime: AnalyticsListener.EventTime) {
        val numero = eventTime.currentMediaPeriodId?.windowSequenceNumber
        courant = numero
        if (numero != null) releves.keys.removeAll { it < numero }
    }
}
