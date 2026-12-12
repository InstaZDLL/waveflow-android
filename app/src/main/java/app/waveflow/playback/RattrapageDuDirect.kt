package app.waveflow.playback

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
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme les reprises d'un
 * transcodage : réparée dans ce rappel, l'erreur n'atteint pas la session.
 */
internal class RattrapageDuDirect(
    private val lecteur: Player,
) : Player.Listener {

    override fun onPlayerError(error: PlaybackException) {
        if (error.errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return
        lecteur.seekToDefaultPosition()
        lecteur.prepare()
    }
}
