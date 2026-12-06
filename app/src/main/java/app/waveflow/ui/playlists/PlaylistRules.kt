// Le fichier tient les règles de la page, comme les autres *Rules.kt ; PlaylistBody
// n'en est que la première, et le seul type.
@file:Suppress("MatchingDeclarationName")

package app.waveflow.ui.playlists

import app.waveflow.model.Song
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.trackCountLabel

/*
 * Les règles des pages de playlists qui ne dessinent rien : ce que montre la
 * page d'une playlist, son nom, sa ligne de compte. Elles se calculent, et
 * s'éprouvent sur la JVM sans composer d'écran.
 */

/** Ce que montre la page d'une playlist sous son en-tête. */
enum class PlaylistBody {
    /**
     * Les playlists ou la bibliothèque se lisent encore : une page restaurée
     * après la mort du processus s'ouvre avant elles.
     */
    Waiting,

    /** Les playlists, ou la bibliothèque qui résout leurs titres, n'ont pas pu être lues. */
    Failed,

    /** La playlist n'existe plus : supprimée, ou jamais créée sur cet appareil. */
    Missing,

    /** La playlist n'a aucun titre, ou plus aucun sur l'appareil. */
    Empty,

    /** Ses titres. */
    Songs,
}

/**
 * Ce que montre la page de [playlistId] dans [state].
 *
 * Une page restaurée **attend** ([PlaylistBody.Waiting]) au lieu de se dire
 * introuvable : l'ancien écran annonçait « Cette playlist n'existe plus »
 * pendant la relecture. Un échec de la bibliothèque compte aussi : sans elle,
 * aucun titre ne se résout, et une playlist pleine se dirait vide.
 *
 * @param libraryError l'échec de lecture de la bibliothèque, s'il en est un.
 */
fun playlistBodyOf(state: PlaylistsUiState, playlistId: Long, libraryError: String?): PlaylistBody = when {
    state.errorMessage != null || libraryError != null -> PlaylistBody.Failed
    state.isLoading -> PlaylistBody.Waiting
    state.playlist(playlistId) == null -> PlaylistBody.Missing
    state.songs(playlistId).isEmpty() -> PlaylistBody.Empty
    else -> PlaylistBody.Songs
}

/**
 * Le nom de la page : celui de la playlist, « Playlist introuvable » quand elle
 * n'existe plus, et rien tant que la page attend ou a échoué, où elle n'est
 * pas introuvable, seulement pas encore lue.
 */
fun playlistTitleOf(name: String?, body: PlaylistBody): String = when {
    name != null -> name
    body == PlaylistBody.Missing -> "Playlist introuvable"
    else -> ""
}

/** « Playlist · 9 titres · 42 min » : ce qu'est la page, et ce qu'elle tient. */
fun playlistMetaLine(songs: List<Song>): String =
    listOf("Playlist", trackCountLabel(songs.size), formatTotal(songs.sumOf { it.durationMs }))
        .joinToString(" · ")

/**
 * Le compte de la liste des playlists : rien tant qu'elle se lit, a échoué ou
 * est vide — l'état vide le dit déjà.
 */
fun playlistCountLabel(state: PlaylistsUiState): String? = when {
    state.isLoading || state.errorMessage != null || state.playlists.isEmpty() -> null
    state.playlists.size == 1 -> "1 playlist"
    else -> "${state.playlists.size} playlists"
}

/**
 * Les actions du menu d'une ligne de la page : celles de toute ligne de titre
 * ([songActions], « Ajouter à une playlist », « Voir l'album »…), les
 * déplacements de la ligne ([moveActions], « Monter », « Descendre »), puis le
 * retrait, en dernier, comme toute action qui défait.
 */
fun playlistRowActions(
    songActions: List<RowAction>,
    moveActions: List<RowAction>,
    onRemove: () -> Unit,
): List<RowAction> = songActions + moveActions + RowAction("Retirer de la playlist", onRemove)
