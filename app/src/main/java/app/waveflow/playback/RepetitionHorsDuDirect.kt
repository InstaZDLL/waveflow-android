package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

/**
 * Suspend la répétition pendant une radio, et la rend à la piste suivante
 * (`docs/radios.md`, D12).
 *
 * Une station se répéterait d'elle-même : son flux terminé, le lecteur la
 * rouvrirait en boucle, alors que le bouton de la répétition est grisé pendant
 * le direct et ne permet pas de l'arrêter. Comme la vitesse, le réglage n'est
 * pas perdu : il est mis de côté à l'entrée en radio, et revient dès que la
 * radio cesse d'être courante — une autre piste, ou la file vidée. Pendant le direct, l'enveloppe
 * retire la commande de la répétition ([duDirect]) : aucun contrôleur ne peut
 * la régler, et ce qui revient est bien le réglage d'avant.
 *
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme [RetourAuDirect] : il
 * règle le lecteur qui joue, et l'enveloppe ne fait que le rapporter.
 */
internal class RepetitionHorsDuDirect(
    private val lecteur: Player,
) : Player.Listener {

    /** La répétition d'avant la radio, à rendre à la piste suivante ; `null` sans rien de suspendu. */
    private var suspendue: @Player.RepeatMode Int? = null

    // Les rappels un à un, et non `onEvents` : ExoPlayer les livre pendant
    // l'appel qui change la file, alors qu'il ne livre `onEvents` qu'au
    // message suivant. Rendu là, le réglage d'avant écraserait celui qu'un
    // contrôleur aurait choisi aussitôt la radio sortie.
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = suivreLaSource()

    override fun onTimelineChanged(timeline: Timeline, reason: Int) = suivreLaSource()

    private fun suivreLaSource() {
        val enDirect = lecteur.currentMediaItem?.estUneRadio == true
        if (enDirect && lecteur.repeatMode != Player.REPEAT_MODE_OFF) {
            suspendue = lecteur.repeatMode
            lecteur.repeatMode = Player.REPEAT_MODE_OFF
        } else if (!enDirect) {
            // Dès la sortie du direct, file vide comprise : la commande y
            // redevient disponible, et un réglage choisi là ne doit pas être
            // écrasé, à l'ajout d'une piste, par celui d'avant la radio.
            val rendue = suspendue ?: return
            suspendue = null
            lecteur.repeatMode = rendue
        }
    }
}
