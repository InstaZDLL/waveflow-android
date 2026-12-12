package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * Rattrape un direct HLS que le lecteur a laissé filer (`docs/radios.md`, D24).
 *
 * Une liste de lecture HLS en direct ne garde que ses derniers segments. Quand
 * le lecteur prend trop de retard — une liaison qui a calé plus longtemps que
 * la fenêtre —, le segment qu'il voulait charger n'y est plus, et Media3 s'arrête
 * sur `ERROR_CODE_BEHIND_LIVE_WINDOW` sans se reprendre lui-même. La reprise est
 * celle que la documentation de Media3 recommande : repartir de la position par
 * défaut, près du direct, et préparer de nouveau.
 *
 * Seul un flux en direct peut lever cette erreur : aucune autre piste n'est
 * concernée.
 *
 * **Au plus [RATTRAPAGES_AU_PLUS] de suite** sans que la station joue entre
 * deux : une station toujours hors de sa propre fenêtre ferait sinon relire sa
 * liste sans fin, en arrière-plan. Au-delà, l'erreur reste, et la station
 * s'arrête comme pour une autre panne. Le compte repart de zéro dès qu'elle
 * joue, et quand une station est posée, même la même, relancée par
 * l'utilisateur : le rattrapage lui-même ne pose rien, il ne fait que se
 * replacer et préparer.
 *
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme les reprises d'un
 * transcodage : réparée dans ce rappel, l'erreur n'atteint pas la session.
 */
internal class RattrapageDuDirect(
    private val lecteur: Player,
) : Player.Listener {

    /** Les rattrapages depuis que la station a joué pour la dernière fois. Sur le fil du lecteur. */
    private var deSuite = 0

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) deSuite = 0
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        deSuite = 0
    }

    override fun onPlayerError(error: PlaybackException) {
        if (error.errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return
        if (deSuite >= RATTRAPAGES_AU_PLUS) return
        deSuite++
        lecteur.seekToDefaultPosition()
        lecteur.prepare()
    }

    internal companion object {
        /** Le seuil des coupures rapprochées d'une station (D15), repris ici. */
        const val RATTRAPAGES_AU_PLUS = 8
    }
}
