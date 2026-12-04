package app.waveflow.ui.player

/**
 * Ce que le lecteur plein écran, sa file et ses paroles savent faire : tout
 * passe par le lecteur réel ([PlayerViewModel]).
 */
data class NowPlayingActions(
    /** Replier le lecteur. */
    val onCollapse: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onSkipNext: () -> Unit,
    val onSkipPrevious: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onToggleShuffle: () -> Unit,
    val onCycleRepeat: () -> Unit,
    /** Jouer le rang donné de la file. */
    val onPlayQueueItem: (Int) -> Unit,
    /** Déplacer un rang de la file vers un autre (`moveMediaItem`). */
    val onMoveQueueItem: (from: Int, to: Int) -> Unit,
    val onRemoveQueueItem: (Int) -> Unit,
    val onStartSleepTimer: (Long) -> Unit,
    val onCancelSleepTimer: () -> Unit,
    val onSleepTimerRemainingMs: () -> Long?,
    val onSetPlaybackSpeed: (Float) -> Unit,
    val onMarkAbLoop: () -> Unit,
    val onToggleLyrics: () -> Unit,
    val onRetryLyrics: () -> Unit,
    /** La zone des paroles entre à l'écran, ou en sort (P6 de `docs/paroles.md`). */
    val onLyricsOnScreen: (Boolean) -> Unit,
)
