package app.waveflow.ui.home

import app.waveflow.model.Album
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.playback.RepeatMode
import app.waveflow.ui.player.PlayerUiState
import java.util.Locale

/*
 * Les règles de l'accueil, tirées de l'état qui fait foi : ce que la carte de
 * lecture dit du morceau chargé, quand la suggestion s'efface, quels albums
 * ont été écoutés. Elles sont celles du prototype (`PocketHome.kt`), avec
 * l'ordre réel de lecture que la production expose depuis #117.
 */

/**
 * Les albums des écoutes [songs], dans l'ordre où on les a écoutés, chacun
 * une fois. Ceux qui ne sont plus dans la bibliothèque sont écartés.
 */
internal fun recentAlbums(songs: List<Song>, library: Library, limit: Int = RECENT_ALBUMS): List<Album> =
    songs.asSequence()
        .map { it.albumId }
        .distinct()
        .mapNotNull(library::album)
        .take(limit)
        .toList()

private const val RECENT_ALBUMS = 10

/**
 * Les dernières écoutes, la plus récente d'abord. `HomeViewModel` retire la
 * reprise de `recentlyPlayed` (elle a sa carte) : elle est remise en tête ici,
 * sans quoi la dernière écoute manquerait à tout ce qui se demande « écouté
 * récemment ? ».
 */
internal fun listenedSongs(state: HomeUiState): List<Song> = listOfNotNull(state.resume) + state.recentlyPlayed

/** Les identifiants de [listenedSongs]. */
internal fun listenedIds(state: HomeUiState): Set<Long> = listenedSongs(state).mapTo(HashSet()) { it.id }

/**
 * Ce que la carte du morceau chargé dit de lui : en écoute (ou en train de se
 * charger), en pause, ou l'écoute terminée — le dernier morceau de la file
 * joué jusqu'au bout, rien à suivre.
 */
internal fun listeningKicker(player: PlayerUiState): String = listeningState(player).uppercase(Locale.FRENCH)

/** L'état du morceau chargé, en toutes lettres, tel que la carte de lecture le dit. */
internal fun listeningState(player: PlayerUiState): String = when {
    player.isPlaying || player.isBuffering -> "En écoute"
    playbackFinished(player) -> "Écoute terminée"
    else -> "En pause"
}

/**
 * La file est-elle allée au bout : le morceau courant joué jusqu'à sa fin, rien
 * après lui dans l'ordre de lecture, et aucune répétition qui la relancerait.
 */
internal fun playbackFinished(player: PlayerUiState): Boolean =
    !player.isPlaying &&
        player.durationMs > 0L &&
        player.positionMs >= player.durationMs - END_MARGIN_MS &&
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
 * file à venir, comme les sections de la file du prototype.
 */
private fun nextInQueueOrder(player: PlayerUiState): Int? {
    val suivant = if (player.queueIndex in player.queue.indices) player.queueIndex + 1 else 0
    return suivant.takeIf { it in player.queue.indices }
}

/**
 * La carte de lecture montre-t-elle déjà le morceau de la suggestion : chargé
 * dans le lecteur, ou, rien n'étant chargé, à reprendre ([resume], la reprise
 * résolue) ? La suggestion ne fait double emploi ni avec « En écoute » ni avec
 * « Reprendre » (#118).
 */
internal fun suggestionShownByCard(band: SuggestionBand, player: PlayerUiState, resume: ResolvedResume?): Boolean =
    when (val charge = player.track) {
        null -> resume?.song?.id == band.song.id
        else -> charge.localSongId == band.song.id
    }

/** À moins d'une seconde de la fin, un morceau à l'arrêt est fini. */
private const val END_MARGIN_MS = 1_000L
