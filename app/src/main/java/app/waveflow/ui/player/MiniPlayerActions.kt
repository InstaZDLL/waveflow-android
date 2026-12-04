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
    /**
     * Ce que le panneau de lecture d'une fenêtre étendue fait de plus que le
     * dock. Absent, le panneau garde ce qui joue et les commandes, sans
     * paroles ni file à part.
     */
    val panel: PanelPlayback? = null,
)

/**
 * Le panneau de lecture montre aussi la suite de la file et les paroles, et
 * l'on s'y déplace dans le morceau : il lui faut les actions du lecteur plein
 * écran, ses paroles, et de quoi ouvrir la file entière.
 */
class PanelPlayback(
    val actions: NowPlayingActions,
    /** Les paroles du morceau courant, lues pendant la composition du panneau. */
    val lyrics: () -> LyricsUiState,
    /** Ouvrir la file entière, en feuille, où l'on réorganise. */
    val onOpenQueue: () -> Unit,
)
