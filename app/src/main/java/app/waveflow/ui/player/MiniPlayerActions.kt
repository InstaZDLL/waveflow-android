package app.waveflow.ui.player

/**
 * Ce que le mini-lecteur et le panneau de lecture savent faire : tout passe
 * par le lecteur réel.
 */
data class MiniPlayerActions(
    /** Ouvrir le lecteur plein écran. */
    val onExpand: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onSkipNext: () -> Unit,
    val onSkipPrevious: () -> Unit,
)
