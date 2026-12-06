package app.waveflow.prototype

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.waveflow.playback.PlaybackService
import app.waveflow.playback.RepeatMode
import app.waveflow.ui.player.PlayerUiState
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * L'ordre réel de lecture, lu sur la session de lecture.
 *
 * `PlayerUiState.queue` est la file **dans l'ordre où elle a été posée** : en
 * aléatoire, le morceau d'après n'y est pas le suivant de la liste. Le `Timeline`
 * que la session transmet à ses contrôleurs porte, lui, l'ordre aléatoire
 * (`shuffledWindowIndices`). Plutôt que de toucher au contrôleur de production,
 * le prototype ouvre **son propre** `MediaController` sur la même session, ne
 * lui envoie aucune commande, et en tire l'ordre de lecture ([playOrderOf]).
 *
 * Il se branche au premier plan et se détache en arrière-plan ([start],
 * [stop]) : un contrôleur de plus, lié au temps où l'écran est visible.
 */
class PlayOrderWatcher(private val context: Context) {

    private val _order = MutableStateFlow<List<Int>?>(null)

    /** Les rangs de la file dans l'ordre de lecture ; nul tant que rien n'est lu. */
    val order: StateFlow<List<Int>?> = _order.asStateFlow()

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val ecoute = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
                relire(player)
            }
        }
    }

    fun start() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val attente = MediaController.Builder(context, token).buildAsync()
        future = attente
        attente.addListener(
            {
                // Arrêté entre-temps : le contrôleur arrivé trop tard est relâché
                // par [stop], qui a déjà rendu la promesse.
                if (future !== attente || !attente.isDone || attente.isCancelled) return@addListener
                val pret = runCatching { attente.get() }.getOrNull() ?: return@addListener
                controller = pret
                pret.addListener(ecoute)
                relire(pret)
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    fun stop() {
        controller?.removeListener(ecoute)
        controller = null
        future?.let { MediaController.releaseFuture(it) }
        future = null
        // L'ordre lu avant l'arrêt pourrait décrire une autre file au retour :
        // jusqu'à la relecture, les sections suivent l'ordre de la file.
        _order.value = null
    }

    private fun relire(player: Player) {
        _order.value = playOrderOf(player.currentTimeline, player.shuffleModeEnabled)
    }
}

/**
 * L'ordre réel de lecture, fourni par la coquille ([PlayOrderWatcher]) à ce qui
 * nomme la suite : Now Playing, sa file, le panneau. Nul quand on ne le sait
 * pas encore (les sections cèdent alors à l'ordre de la file).
 */
val LocalPlayOrder = compositionLocalOf<List<Int>?> { null }

/**
 * Les rangs de [timeline] dans l'ordre où ils seront joués, du premier au
 * dernier — sans boucler : la répétition se dit à part.
 */
fun playOrderOf(timeline: Timeline, shuffle: Boolean): List<Int> {
    if (timeline.isEmpty) return emptyList()
    return buildList {
        var rang = timeline.getFirstWindowIndex(shuffle)
        while (rang != C.INDEX_UNSET && size < timeline.windowCount) {
            add(rang)
            rang = timeline.getNextWindowIndex(rang, Player.REPEAT_MODE_OFF, shuffle)
        }
    }
}

/**
 * La file découpée comme on l'écoute : ce qui précède (pas forcément joué), ce
 * qui joue, ce qui vient — chacun en rangs de la file, dans l'ordre de lecture.
 */
data class QueueSections(val previous: List<Int>, val current: Int, val upcoming: List<Int>)

/**
 * [order] s'il décrit la file de [state] : chacun de ses rangs une fois, et
 * rien d'autre. Nul s'il est inconnu, ou s'il ne la décrit plus (elle vient de
 * changer et le contrôleur du prototype n'a pas encore relu).
 */
fun validPlayOrder(state: PlayerUiState, order: List<Int>?): List<Int>? {
    val taille = state.queue.size
    return order?.takeIf { ordre ->
        ordre.size == taille && ordre.toSet().size == taille && ordre.all { it in 0 until taille }
    }
}

/**
 * Les sections de la file de [state], dans l'ordre de lecture [order]. Un ordre
 * que [validPlayOrder] refuse cède à l'ordre de la file.
 */
fun queueSections(state: PlayerUiState, order: List<Int>?): QueueSections {
    val taille = state.queue.size
    val ordre = validPlayOrder(state, order) ?: List(taille) { it }
    val ici = ordre.indexOf(state.queueIndex)
    if (ici < 0) return QueueSections(previous = emptyList(), current = -1, upcoming = ordre)
    return QueueSections(
        previous = ordre.subList(0, ici),
        current = state.queueIndex,
        upcoming = ordre.subList(ici + 1, ordre.size),
    )
}

/**
 * Le rang qui jouera après le morceau courant, ou nul : en répétition d'un
 * titre, c'est lui-même, et la file n'a pas de « suivant » à nommer ; en
 * répétition de la file, après le dernier vient le premier — et dans une file
 * d'un seul morceau, ce morceau lui-même.
 */
fun nextUp(state: PlayerUiState, sections: QueueSections): Int? = when (state.repeatMode) {
    RepeatMode.One -> null
    RepeatMode.All -> sections.upcoming.firstOrNull()
        ?: sections.previous.firstOrNull()
        ?: sections.current.takeIf { it in state.queue.indices }
    RepeatMode.Off -> sections.upcoming.firstOrNull()
}

/** Ce qui vient quand plus rien n'est à suivre : le titre qui se répète, la file qui reprend, ou la fin. */
fun queueEndNote(repeatMode: RepeatMode): String = when (repeatMode) {
    RepeatMode.One -> "Ce titre se répète ensuite."
    RepeatMode.All -> "La file reprend ensuite au début."
    RepeatMode.Off -> "Fin de la file."
}
