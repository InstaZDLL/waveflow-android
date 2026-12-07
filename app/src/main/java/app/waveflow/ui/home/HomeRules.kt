package app.waveflow.ui.home

import app.waveflow.model.Album
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.playback.mediaId
import app.waveflow.suggestion.PisteDeLAppareil
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.playbackFinished
import app.waveflow.ui.player.playingOrStarting
import java.util.Locale

/*
 * Les règles de l'accueil, tirées de l'état qui fait foi : ce que la carte de
 * lecture dit du morceau chargé, quand la suggestion s'efface, quels albums
 * ont été écoutés, dans l'ordre réel de lecture exposé depuis #117.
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
 * charger pour jouer, [playingOrStarting]), en pause, ou l'écoute terminée — le dernier morceau de la file
 * joué jusqu'au bout, rien à suivre.
 */
internal fun listeningKicker(player: PlayerUiState): String = listeningState(player).uppercase(Locale.FRENCH)

/** L'état du morceau chargé, en toutes lettres, tel que la carte de lecture le dit. */
internal fun listeningState(player: PlayerUiState): String = when {
    playingOrStarting(player) -> "En écoute"
    playbackFinished(player) -> "Écoute terminée"
    else -> "En pause"
}

/**
 * La carte de lecture montre-t-elle déjà le morceau de la suggestion : chargé
 * dans le lecteur, ou, rien n'étant chargé, à reprendre ([resume], la reprise
 * résolue) ? La suggestion ne fait double emploi ni avec « En écoute » ni avec
 * « Reprendre » (#118).
 */
internal fun suggestionShownByCard(band: SuggestionBand, player: PlayerUiState, resume: ResolvedResume?): Boolean =
    when (val piste = band.piste) {
        is PisteDeLAppareil -> when (val charge = player.track) {
            null -> resume?.song?.id == piste.song.id
            else -> charge.localSongId == piste.song.id
        }
        // La reprise ne relance qu'un morceau de l'appareil : seule la carte
        // du morceau chargé peut montrer une piste du serveur (S24).
        is PisteDuServeur -> player.track?.mediaId == piste.song.mediaId
    }
