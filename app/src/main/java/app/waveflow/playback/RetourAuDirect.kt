package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

/**
 * Ramène une radio au direct quand on la reprend après une pause
 * (`docs/radios.md`, D14).
 *
 * En pause, le lecteur garde son tampon : reprise telle quelle, la station
 * rejouerait ce qu'elle diffusait au moment de la pause, avec tout le retard
 * accumulé depuis. La reprise ferme donc le flux et le rouvre : ce qu'on
 * entend est ce que la station diffuse maintenant.
 *
 * Seule une pause compte : la radio doit avoir été mise en pause alors que
 * son flux était ouvert. Un premier lancement — la file posée, puis la
 * lecture demandée — n'ouvre le flux qu'une fois, et un lecteur arrêté sur
 * une panne se prépare de lui-même à la reprise.
 *
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme les reprises d'un
 * transcodage : la réouverture se fait sous l'enveloppe, qui n'y voit qu'un
 * flux rechargé, sans changement de piste.
 */
internal class RetourAuDirect(
    private val lecteur: Player,
) : Player.Listener {

    /** Vrai quand la radio courante a été mise en pause, son flux ouvert. */
    private var enPause = false

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (lecteur.currentMediaItem?.estUneRadio != true) {
            enPause = false
            return
        }
        if (!playWhenReady) {
            enPause = lecteur.playbackState != Player.STATE_IDLE
            return
        }
        if (!enPause) return
        enPause = false
        lecteur.stop()
        // Repartir de la position par défaut, et non de celle de la pause :
        // préparé à une position non nulle, un flux qu'on ne peut déplacer
        // ramène le déplacement à zéro et relance son chargement, et le flux
        // s'ouvrait deux fois.
        lecteur.seekToDefaultPosition()
        lecteur.prepare()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Une autre station : son flux s'ouvre de toute façon, il n'y a rien
        // à rouvrir.
        enPause = false
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        // La même station posée de nouveau : ExoPlayer n'annonce aucun
        // changement de piste pour un élément égal, mais il en ouvre le flux.
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) enPause = false
    }
}
