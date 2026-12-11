package app.waveflow.playback

import androidx.media3.common.Player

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
 * Et seule la source mise en pause se rouvre. Une autre station, ou la même
 * posée de nouveau, ouvre déjà son flux : il n'y a rien à rouvrir. Une file
 * qui change sans toucher à la source courante — une station ajoutée après
 * elle par un contrôleur — laisse en revanche son tampon à la station en
 * pause, qui se rouvre à la reprise.
 *
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme les reprises d'un
 * transcodage : la réouverture se fait sous l'enveloppe, qui n'y voit qu'un
 * flux rechargé, sans changement de piste.
 */
internal class RetourAuDirect(
    private val lecteur: Player,
) : Player.Listener {

    /**
     * La période de la radio mise en pause, son flux ouvert ; `null` sans
     * pause à rattraper. Une période, et non un élément : la même station
     * posée de nouveau reçoit une nouvelle période, avec son propre flux.
     */
    private var periodeEnPause: Any? = null

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (lecteur.currentMediaItem?.estUneRadio != true) {
            periodeEnPause = null
            return
        }
        if (!playWhenReady) {
            periodeEnPause = periodeCourante().takeIf { lecteur.playbackState != Player.STATE_IDLE }
            return
        }
        val enPause = periodeEnPause
        periodeEnPause = null
        if (enPause != null && periodeCourante() == enPause) revenirAuDirect()
    }

    private fun revenirAuDirect() {
        lecteur.stop()
        // Repartir de la position par défaut, et non de celle de la pause :
        // préparé à une position non nulle, un flux qu'on ne peut déplacer
        // ramène le déplacement à zéro et relance son chargement, et le flux
        // s'ouvrait deux fois.
        lecteur.seekToDefaultPosition()
        lecteur.prepare()
    }

    private fun periodeCourante(): Any? {
        val timeline = lecteur.currentTimeline
        val index = lecteur.currentPeriodIndex
        return if (timeline.isEmpty || index !in 0 until timeline.periodCount) null else timeline.getUidOfPeriod(index)
    }
}
