package app.waveflow.ui.player

import app.waveflow.model.PlaybackSpeed
import app.waveflow.playback.AbLoopState
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource

/**
 * État du lecteur, partagé par le mini-player et l'écran plein écran.
 *
 * @property track morceau courant, `null` quand rien n'est chargé — dans ce cas
 *   le lecteur ne s'affiche pas du tout. Décrit par le lecteur lui-même et non
 *   résolu dans la bibliothèque : il peut venir d'un serveur.
 * @property playWhenReady la lecture est demandée (voir
 *   `PlaybackState.playWhenReady`).
 * @property showsPlay le bouton de lecture propose « Lecture » plutôt que
 *   « Pause » (voir `PlaybackState.showsPlay`) : l'icône, et ce qu'en dit le
 *   lecteur d'écran, suivent la même règle que l'appui. C'est aussi elle qui
 *   dit si un chargement ([isBuffering]) est une lecture qui commence
 *   ([playingOrStarting]).
 * @property isEnded le lecteur est à l'arrêt en fin de file (`Player.STATE_ENDED`,
 *   voir `PlaybackState.isEnded`). C'est l'état brut du lecteur, pas une
 *   déduction de la position : un morceau mis en pause dans sa dernière seconde
 *   n'est pas fini. Il ne dit pas à lui seul que l'écoute est terminée (une
 *   file vidée y mène aussi, une répétition allumée depuis la relancerait) :
 *   c'est [playbackFinished] qui le conclut.
 * @property playOrder les rangs de [queue] dans l'ordre réel de lecture,
 *   aléatoire compris, sans boucler (voir `PlaybackState.playOrder`). [queue]
 *   reste dans l'ordre où elle a été posée ; c'est cet ordre-ci qui dit ce qui
 *   précède le morceau courant et ce qui vient ([queueSections], [nextUp]).
 * @property sleepTimerActive une minuterie de veille court. Un booléen et non le
 *   temps restant : l'état n'est reconstruit qu'aux tics de position, donc plus
 *   du tout quand la lecture est en pause, alors que la minuterie continue de
 *   courir. Le décompte se demande à la minuterie au moment de l'afficher — ce
 *   que fait la feuille de réglage, seul endroit où quelqu'un le lit.
 * @property playbackSpeed la vitesse de lecture. Elle vient des préférences et
 *   non du lecteur : le flux des préférences émet au moment du choix, quand
 *   celui du lecteur, lui, ne se rafraîchit qu'aux tics de position — donc plus
 *   du tout en pause, où l'on règle pourtant volontiers sa vitesse.
 * @property abLoop où en est la pose des bornes de boucle. Elle vient de son
 *   propre flux, pour la même raison que la vitesse : on pose une borne, on
 *   met en pause pour reprendre son instrument, et l'état du lecteur cesse
 *   alors d'émettre.
 * @property titreDiffuse le morceau qu'annonce la radio courante (voir
 *   `PlaybackState.titreDiffuse`).
 */
data class PlayerUiState(
    val track: PlayingTrack? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playWhenReady: Boolean = false,
    val showsPlay: Boolean = true,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val queue: List<PlayingTrack> = emptyList(),
    val queueIndex: Int = -1,
    val playOrder: List<Int> = emptyList(),
    val sleepTimerActive: Boolean = false,
    val playbackSpeed: Float = PlaybackSpeed.NORMALE,
    val abLoop: AbLoopState = AbLoopState.Off,
    val titreDiffuse: String? = null,
) {

    /**
     * Le morceau courant est une radio : ni durée, ni déplacement, ni vitesse,
     * ni paroles (`docs/radios.md`, D17).
     */
    val enDirect: Boolean
        get() = track?.source == TrackSource.Radio

    /**
     * La ligne sous le nom d'une radio : le morceau qu'elle annonce, ou « En
     * direct » tant qu'elle n'en annonce aucun (`docs/radios.md`, D13).
     */
    val ligneDuDirect: String
        get() = titreDiffuse ?: "En direct"

    /** Ce qui reste à jouer après le morceau courant. */
    val upNextCount: Int
        get() = (queue.size - queueIndex - 1).coerceAtLeast(0)

    /** Avancement dans le morceau, entre 0 et 1 (0 si la durée est inconnue). */
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}
