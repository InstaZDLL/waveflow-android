package app.waveflow.ui.player

import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode

/*
 * Ce que le lecteur dit de la lecture en toutes lettres : son état, la place du
 * morceau dans la file, ce qui vient. Des règles pures, lues par Now Playing,
 * le panneau de lecture, la file et l'accueil.
 */

/**
 * La file est-elle allée au bout : le lecteur le dit (`PlayerUiState.isEnded`,
 * #122), rien ne suit le morceau courant dans l'ordre de lecture, et aucune
 * répétition ne la relancerait.
 *
 * La fin vient du lecteur et non de la position : un morceau mis en pause dans
 * sa dernière seconde, au dernier rang, est en pause. L'ordre et la
 * répétition restent lus ici : ils peuvent changer après la fin (une
 * répétition allumée, un morceau ajouté), et l'écran dit alors ce qu'un appui
 * sur lecture ferait. Une file vide n'a rien fini : retirer son dernier
 * morceau laisse aussi le lecteur à l'arrêt, sans morceau courant.
 */
fun playbackFinished(player: PlayerUiState): Boolean =
    player.queue.isNotEmpty() &&
        player.isEnded &&
        !player.isPlaying &&
        isLastToPlay(player) &&
        player.repeatMode == RepeatMode.Off

/**
 * Le morceau courant est-il le dernier à jouer ?
 *
 * Sans aléatoire, l'ordre de la file le dit. En aléatoire, c'est l'ordre réel
 * de lecture (`PlayerUiState.playOrder`, #117) : le dernier rang qu'il tire.
 * Un ordre qui ne décrit pas la file (vide, d'une autre taille, sans le morceau
 * courant) ne dit pas ce qui reste : on ne conclut alors à la fin que pour un
 * morceau seul dans sa file, que l'aléatoire ne change pas.
 */
private fun isLastToPlay(player: PlayerUiState): Boolean = when {
    !player.shuffleEnabled -> nextInQueueOrder(player) == null
    playOrderDescribesQueue(player) -> player.playOrder.last() == player.queueIndex
    else -> player.queue.size <= 1
}

/** L'ordre de lecture couvre-t-il la file, chaque rang une fois, morceau courant compris ? */
private fun playOrderDescribesQueue(player: PlayerUiState): Boolean =
    player.queueIndex in player.queue.indices &&
        player.playOrder.size == player.queue.size &&
        player.playOrder.toSet() == player.queue.indices.toSet()

/**
 * Le rang qui jouera après le morceau courant dans l'ordre de la file, sans
 * répétition ; nul au dernier. Un rang courant hors de la file laisse toute la
 * file à venir.
 */
private fun nextInQueueOrder(player: PlayerUiState): Int? {
    val suivant = if (player.queueIndex in player.queue.indices) player.queueIndex + 1 else 0
    return suivant.takeIf { it in player.queue.indices }
}

/**
 * Le morceau joue, ou se charge pour jouer. Un chargement en pause — le temps
 * d'un déplacement — n'en est pas un : rien n'a été demandé, aucun son ne
 * viendra. Un chargement suspendu non plus (le focus audio pris par un appel) :
 * le libellé dit ce que propose le bouton de lecture
 * ([PlayerUiState.showsPlay]), qui offre alors « Lecture ».
 */
internal fun playingOrStarting(state: PlayerUiState): Boolean =
    state.isPlaying || (state.isBuffering && !state.showsPlay)

/**
 * L'état de la lecture, au-dessus du contexte : « EN LECTURE » quand le
 * morceau joue (ou se charge pour jouer, [playingOrStarting]), « TERMINÉ » quand la file est allée au bout,
 * « EN PAUSE » sinon — jamais « en lecture » sur un lecteur arrêté.
 */
fun playbackLabel(state: PlayerUiState): String = when {
    playingOrStarting(state) -> "EN LECTURE"
    playbackFinished(state) -> "TERMINÉ"
    else -> "EN PAUSE"
}

/**
 * Le contexte de lecture, sous « EN LECTURE » : la place du morceau **dans
 * l'ordre de lecture** — « Piste 3 sur 12 » — quand la file en a plusieurs ;
 * sinon l'album, ou la source quand l'album est inconnu. En aléatoire, sans
 * ordre tiré qui couvre la file, la place ne dit rien : l'album, là aussi.
 * Un rang courant hors de la file non plus.
 */
fun playbackContext(state: PlayerUiState, track: PlayingTrack): String {
    val ordreConnu = if (state.shuffleEnabled) {
        playOrderDescribesQueue(state)
    } else {
        state.queueIndex in
            state.queue.indices
    }
    return if (ordreConnu && state.queue.size > 1) {
        "Piste ${queueSections(state).previous.size + 1} sur ${state.queue.size}"
    } else {
        track.album ?: track.source.label
    }
}

/**
 * Ce que « À suivre » doit préciser : le compte, et ce que l'aléatoire ou la
 * répétition changent à l'ordre.
 */
fun upcomingNote(state: PlayerUiState, count: Int): String {
    val compte = countOf(count, "morceau", "morceaux")
    return when {
        state.repeatMode == RepeatMode.One -> "$compte · ce titre se répète"
        state.shuffleEnabled -> "$compte · ordre aléatoire"
        state.repeatMode == RepeatMode.All -> "$compte · puis la file reprend"
        else -> compte
    }
}

/**
 * Ce que l'en-tête de la file dit d'elle : combien de titres elle tient en
 * tout, puis combien sont à suivre (« 7 titres · 2 à suivre »).
 */
fun queueHeaderCount(total: Int, upcoming: Int): String = countOf(total, "titre", "titres") + " · $upcoming à suivre"

/**
 * Ce que le bouton de la file dit au lecteur d'écran : combien de morceaux
 * suivent, puis le prochain, [next]. Le passage fini, en répétition de la
 * file, le prochain ne vient pas « ensuite » d'un compte nul : la file
 * reprend avec lui.
 */
fun queueButtonDescription(upcoming: Int, next: String?): String = "Voir la file — " +
    if (upcoming == 0 && next != null) {
        "la file reprend avec $next"
    } else {
        countOf(upcoming, "morceau", "morceaux") + " ensuite" + (next?.let { " ; ensuite : $it" } ?: "")
    }

/** Ce qui vient quand plus rien n'est à suivre : le titre qui se répète, la file qui reprend, ou la fin. */
fun queueEndNote(repeatMode: RepeatMode): String = when (repeatMode) {
    RepeatMode.One -> "Ce titre se répète ensuite."
    RepeatMode.All -> "La file reprend ensuite au début."
    RepeatMode.Off -> "Fin de la file."
}

/** « 1 morceau », « 3 morceaux » : zéro et un au singulier. */
internal fun countOf(count: Int, singular: String, plural: String): String =
    "$count ${if (count > 1) plural else singular}"
