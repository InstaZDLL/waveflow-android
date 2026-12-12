package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Branche un [ListeningCounter] sur [player].
 *
 * Media3 annonce un saut avant le changement de piste qu'il provoque, dans le
 * même lot. Le saut clôt la piste quittée à l'ancienne position qu'il porte,
 * et la nouvelle position qu'il porte est celle où commence la suivante :
 * toutes deux datées par le fil de lecture, quand la position lue à l'annonce,
 * si elle vient en retard, a déjà avancé. Sans saut dans le lot (une première
 * file, posée sur un lecteur vide), la piste commence où le lecteur en est.
 *
 * @param onTrackChanged appelé à chaque piste qui commence, avec son
 *   `mediaId` (`null` sans piste), avant que le compteur ne la prenne.
 */
internal fun listeningListener(
    player: Player,
    scope: CoroutineScope,
    thresholdMs: Long,
    onListened: suspend (mediaId: String) -> Unit,
    onTrackChanged: (mediaId: String?) -> Unit = {},
): Player.Listener {
    val compteur = ListeningCounter(
        scope = scope,
        thresholdMs = thresholdMs,
        positionMs = player::getCurrentPosition,
        speed = { player.playbackParameters.speed },
        onListened = onListened,
    )

    return object : Player.Listener {
        /** Où commence la piste suivante, si un saut du lot l'a dit. */
        private var debutAnnonce: Long? = null

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            compteur.jumped(oldPosition.positionMs, newPosition.positionMs)
            debutAnnonce = newPosition.positionMs
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            onTrackChanged(mediaItem?.mediaId)
            // Une radio ne se compte pas : ni historique, ni écoute envoyée
            // (D8 de `docs/radios.md`). Un épisode de podcast non plus : ce
            // n'est pas une écoute de musique (P7 de `docs/podcasts.md`). Le
            // compteur les tient pour une absence de piste.
            val comptee = mediaItem?.mediaId?.takeUnless { estUneRadio(it) || estUnEpisode(it) }
            compteur.trackChanged(comptee, debutAnnonce ?: player.currentPosition)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            compteur.playingChanged(isPlaying)
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            compteur.speedChanged()
        }

        // Le lot est fini : un saut qu'il annonçait ne dit plus rien des
        // pistes qui viendront. Garde non éprouvée : aucun test ne fait venir
        // un changement de piste sans saut après le saut d'un autre lot.
        override fun onEvents(player: Player, events: Player.Events) {
            debutAnnonce = null
        }
    }
}

/**
 * Décide qu'une piste a été écoutée, et non seulement traversée.
 *
 * L'écoute se mesure sur la **position du lecteur** : vingt secondes du
 * morceau parcourues en lecture, en une fois ou en plusieurs, sauts exclus.
 * La position est datée par le fil de lecture, pas par la boucle qui livre
 * les événements : une lecture annoncée trois secondes en retard a déjà
 * avancé la position de trois secondes, et un enchaînement annoncé en retard
 * dit, dans l'ancienne position qu'il porte, où la piste quittée s'est
 * arrêtée (#102).
 *
 * Ce qui avance compte, ce qui saute non. Entre deux sauts, la position
 * n'avance que pendant la lecture : la pause, le tampon qui se remplit ou une
 * piste seulement préparée ne la font pas bouger, et rien n'est compté. Un saut
 * ([jumped]) clôt le tronçon parcouru à l'ancienne position et repart de la
 * nouvelle : avancer d'une minute dans le morceau n'est pas l'avoir écouté, et
 * revenir en arrière ne retire rien de ce qui l'a été.
 *
 * « Vingt secondes » est du temps du morceau : l'avance continue de la position
 * pendant la lecture. À ×2, elles s'entendent en dix ; à ×0,5, en quarante.
 * C'est le choix du bureau, qui compte de même la part du morceau parcourue.
 *
 * Changer de piste remet tout à zéro — c'est une autre écoute. Une piste déjà
 * comptée ne l'est pas deux fois tant qu'on ne la quitte pas.
 *
 * Le minuteur ne fait que réveiller le compteur, réglé sur la vitesse pour
 * sonner quand le seuil devrait être atteint, et recalé quand elle change
 * ([speedChanged]) : c'est la position qui décide.
 * Un réveil trop tôt se rendort, un réveil de trop ne compte rien.
 *
 * @param positionMs la position de lecture, lue à l'instant de la demande.
 * @param speed la vitesse de lecture, pour régler le réveil ; elle ne change
 *   rien à ce qui est compté.
 */
internal class ListeningCounter(
    private val scope: CoroutineScope,
    private val thresholdMs: Long,
    private val positionMs: () -> Long,
    private val speed: () -> Float,
    private val onListened: suspend (mediaId: String) -> Unit,
) {

    private var mediaId: String? = null
    private var isPlaying = false
    private var counted = false

    /** Ce qui a été parcouru avant [anchorMs], sauts exclus. */
    private var coveredMs = 0L

    /** La position d'où se mesure ce qui avance encore. */
    private var anchorMs = 0L

    private var wakeUp: Job? = null

    /**
     * Une autre piste, ou la même reprise depuis le début : le compte repart
     * de zéro, à [startMs].
     */
    fun trackChanged(mediaId: String?, startMs: Long) {
        this.mediaId = mediaId
        counted = false
        coveredMs = 0L
        anchorMs = startMs
        arm()
    }

    /**
     * La position a sauté de [fromMs] à [toMs] : un déplacement, ou le passage
     * à la piste suivante. Ce qui a été parcouru jusqu'à [fromMs] est compté
     * pour la piste en cours, puis la mesure repart de [toMs].
     */
    fun jumped(fromMs: Long, toMs: Long) {
        countIfReached(fromMs)
        coveredMs = coveredAt(fromMs)
        anchorMs = toMs
        arm()
    }

    fun playingChanged(isPlaying: Boolean) {
        this.isPlaying = isPlaying
        countIfReached(positionMs())
        arm()
    }

    /**
     * La vitesse a changé : le réveil, réglé sur l'ancienne, sonnerait trop
     * tard ou trop tôt. Il se recale sur la nouvelle.
     */
    fun speedChanged() {
        countIfReached(positionMs())
        arm()
    }

    private fun coveredAt(positionMs: Long) = coveredMs + (positionMs - anchorMs).coerceAtLeast(0L)

    /** Compte la piste si, à [positionMs], le seuil est atteint. */
    private fun countIfReached(positionMs: Long) {
        val id = mediaId ?: return
        if (counted || coveredAt(positionMs) < thresholdMs) return
        counted = true
        scope.launch { onListened(id) }
    }

    /**
     * Réveille le compteur quand le seuil devrait être atteint, tant que la
     * lecture avance et que la piste n'est pas comptée. Un réveil en cours est
     * toujours remplacé : seul compte le dernier état.
     */
    private fun arm() {
        wakeUp?.cancel()
        wakeUp = null
        if (!isPlaying || counted || mediaId == null) return

        val remainingMs = thresholdMs - coveredAt(positionMs())
        val inMs = (remainingMs / speed().coerceAtLeast(MIN_SPEED)).toLong()
        wakeUp = scope.launch {
            delay(inMs.coerceAtLeast(MIN_WAKE_UP_MS))
            wakeUp = null
            countIfReached(positionMs())
            arm()
        }
    }

    private companion object {
        /**
         * Le plus court des réveils : quand la position stagne près du seuil
         * (un tampon qui se vide), le compteur ne tourne pas à vide.
         */
        const val MIN_WAKE_UP_MS = 250L

        /** Une vitesse aberrante, nulle ou presque, ne repousse pas le réveil sans fin. */
        const val MIN_SPEED = 0.1f
    }
}
