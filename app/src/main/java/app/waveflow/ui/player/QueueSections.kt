package app.waveflow.ui.player

import app.waveflow.playback.RepeatMode

/**
 * La file découpée comme on l'écoute : ce qui précède, ce qui joue, ce qui
 * vient. Chaque partie est faite de rangs de `PlayerUiState.queue`, dans
 * l'ordre réel de lecture.
 *
 * @property previous les rangs qui précèdent le morceau courant dans l'ordre de
 *   lecture, du premier au dernier. Ils n'ont pas forcément été joués : une
 *   lecture aléatoire démarre sur un rang tiré au hasard, qui n'est pas
 *   toujours le premier de l'ordre tiré, et un saut dans la file passe
 *   par-dessus ceux d'avant.
 * @property current le rang du morceau courant, `-1` quand rien ne joue.
 * @property upcoming les rangs qui viennent après lui, dans l'ordre où ils
 *   joueront.
 */
data class QueueSections(val previous: List<Int>, val current: Int, val upcoming: List<Int>)

/**
 * Les sections de la file de [state], sur son ordre de lecture
 * (`PlayerUiState.playOrder`).
 *
 * L'ordre et la file sont lus ensemble, sur la même timeline : l'ordre couvre
 * donc toujours la file, chaque rang une fois, et aucun repli n'est à prévoir
 * pour un ordre qui ne la décrirait plus. Quand le morceau courant n'y figure
 * pas (file vide, rang `-1`), rien n'est passé et tout est à venir.
 */
fun queueSections(state: PlayerUiState): QueueSections {
    val ordre = state.playOrder
    val ici = ordre.indexOf(state.queueIndex)
    if (ici < 0) return QueueSections(previous = emptyList(), current = -1, upcoming = ordre)
    return QueueSections(
        previous = ordre.subList(0, ici),
        current = state.queueIndex,
        upcoming = ordre.subList(ici + 1, ordre.size),
    )
}

/**
 * Le rang qui jouera après le morceau courant, ou `null` s'il n'y en a pas à
 * nommer.
 *
 * - **Sans répétition**, c'est le premier de ce qui vient ; après le dernier,
 *   la file s'arrête.
 * - **En répétition de la file**, après le dernier vient le premier de l'ordre
 *   de lecture — et dans une file d'un seul morceau, ce morceau lui-même. Media3
 *   reprend l'ordre tiré tel quel, sans retirer au sort.
 * - **En répétition d'un titre**, c'est lui-même : la file n'a pas de suivant à
 *   nommer.
 */
fun nextUp(state: PlayerUiState, sections: QueueSections = queueSections(state)): Int? =
    when (state.repeatMode) {
        RepeatMode.One -> null
        RepeatMode.All -> sections.upcoming.firstOrNull()
            ?: sections.previous.firstOrNull()
            ?: sections.current.takeIf { it in state.queue.indices }
        RepeatMode.Off -> sections.upcoming.firstOrNull()
    }
