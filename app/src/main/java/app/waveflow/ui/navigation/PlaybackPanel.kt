package app.waveflow.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.PlayingTrack
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.PocketPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.player.DECK_GLOW_ALPHA
import app.waveflow.ui.player.LyricsPane
import app.waveflow.ui.player.LyricsUiState
import app.waveflow.ui.player.MiniPlayerActions
import app.waveflow.ui.player.NowPlayingActions
import app.waveflow.ui.player.PanelPlayback
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.Sillage
import app.waveflow.ui.player.Transport
import app.waveflow.ui.player.loopMarks
import app.waveflow.ui.player.playbackContext
import app.waveflow.ui.player.playbackLabel
import app.waveflow.ui.player.queueEndNote
import app.waveflow.ui.player.queueSections
import app.waveflow.ui.player.rememberAtmosphere
import app.waveflow.ui.player.rememberPlayingOccurrence
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le panneau de lecture des fenêtres étendues, à côté de la page : ce qui
 * joue — sa pochette sur sa lumière, son titre, le sillage, les commandes —,
 * puis, au choix, **la suite de la file** ou **les paroles**. Il remplace le
 * dock : une tablette en paysage a la place de montrer la lecture sans la
 * cacher derrière un geste.
 *
 * Un appui sur la pochette ouvre le lecteur plein écran (vitesse, minuterie,
 * boucle A-B) ; « Tout voir » ouvre la file entière, où l'on réorganise.
 * Sans [MiniPlayerActions.panel], il garde ce qui joue et les commandes : ni
 * paroles, ni déplacement dans le morceau, et « Tout voir » ouvre le lecteur.
 *
 * Il se masque ([onHide]) : la page prend alors toute la largeur, et le rail
 * le rouvre. Ce n'est pas une destination de navigation : on le montre ou on
 * le cache, Retour ne le connaît pas.
 *
 * Rien n'y est coupé à police agrandie ou dans une fenêtre basse : la suite
 * défile d'un bloc avec ce qui joue, et la pochette rétrécit plutôt que de
 * pousser les commandes dehors ; avec les paroles, ce qui joue défile
 * au-dessus d'elles, qui gardent toujours [PANEL_LYRICS_MIN].
 */
@Composable
fun PlaybackPanel(
    state: PlayerUiState,
    actions: MiniPlayerActions,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.track ?: return
    val colors = WaveFlowTheme.colors
    val panneau = actions.panel ?: PanelPlayback(
        actions = actions.reduced(),
        lyrics = { LyricsUiState() },
        onOpenQueue = actions.onExpand,
    )
    val lecteur = panneau.actions
    val lyrics = panneau.lyrics()
    val nappe = rememberAtmosphere(track.artworkUri)

    // Les paroles ne se cherchent que tant qu'elles sont à l'écran (P6). Le
    // panneau n'est pas composé sous le lecteur plein écran, qui signale les
    // siennes.
    if (lyrics.shown) {
        val signaler by rememberUpdatedState(lecteur.onLyricsOnScreen)
        DisposableEffect(Unit) {
            signaler(true)
            onDispose { signaler(false) }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .background(colors.raised)
            // La lumière de la pochette descend du haut du panneau.
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to nappe.copy(alpha = DECK_GLOW_ALPHA),
                        PANEL_GLOW_END to Color.Transparent,
                    ),
                )
            }
            .windowInsetsPadding(
                // Les barres du système, et la barre de titre d'une fenêtre de
                // bureau : la page, à côté, évite les mêmes.
                WindowInsets.systemBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
            )
            .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
    ) {
        val cote = panelCoverSide(maxWidth, maxHeight)
        val enTete = (maxHeight - PANEL_LYRICS_MIN).coerceAtLeast(0.dp)
        if (lyrics.shown) {
            // Les paroles prennent la place de la pochette et de la suite ; ce
            // qui joue se range sur une ligne.
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .heightIn(max = enTete)
                        .verticalScroll(rememberScrollState()),
                ) {
                    PanelHeader(state, track, onHide)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClickLabel = "Ouvrir le lecteur", onClick = actions.onExpand)
                            .padding(vertical = 8.dp),
                    ) {
                        Artwork(
                            artworkUri = track.artworkUri,
                            seed = track.album ?: track.title,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        TrackTitles(track, compact = true)
                    }
                    PlaybackControls(state, track, lecteur)
                    PanelTabs(lyricsShown = true, onToggleLyrics = lecteur.onToggleLyrics)
                }
                LyricsPane(
                    state = lyrics,
                    trackKey = track.mediaId,
                    source = track.source,
                    positionMs = state.positionMs,
                    playing = state.isPlaying,
                    playbackSpeed = state.playbackSpeed,
                    onSeek = lecteur.onSeek,
                    onHide = lecteur.onToggleLyrics,
                    onRetry = lecteur.onRetryLyrics,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        } else {
            val suite = queueSections(state).upcoming
            // Une seule liste qui défile : à police agrandie, ou dans une
            // fenêtre basse, ce qui joue ne repousse jamais la suite hors
            // d'atteinte.
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = "lecture") {
                    Column {
                        PanelHeader(state, track, onHide)
                        Spacer(Modifier.height(8.dp))
                        Artwork(
                            artworkUri = track.artworkUri,
                            seed = track.album ?: track.title,
                            shape = WaveFlowTheme.shapes.cover,
                            modifier = Modifier
                                // Plus étroite que le panneau dans une fenêtre basse : centrée.
                                .align(Alignment.CenterHorizontally)
                                .size(cote)
                                .shadow(20.dp, WaveFlowTheme.shapes.cover, ambientColor = nappe, spotColor = nappe)
                                .clip(WaveFlowTheme.shapes.cover)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Ouvrir le lecteur",
                                    onClick = actions.onExpand,
                                )
                                .semantics { contentDescription = "Pochette" },
                        )
                        Spacer(Modifier.height(16.dp))
                        TrackTitles(track, compact = false)
                        PlaybackControls(state, track, lecteur)
                        PanelTabs(lyricsShown = false, onToggleLyrics = lecteur.onToggleLyrics)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "À SUIVRE",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.ink3,
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics { heading() },
                            )
                            PocketPill(text = "Tout voir", onClick = panneau.onOpenQueue, compact = true)
                        }
                        if (suite.isEmpty()) {
                            Text(
                                queueEndNote(state.repeatMode),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.ink2,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
                items(suite, key = { rang -> "suite-$rang" }) { rang ->
                    val piste = state.queue[rang]
                    TrackRow(
                        title = piste.title,
                        subtitle = piste.artist.orUnknownArtist(),
                        durationMs = 0L,
                        current = false,
                        artworkUri = piste.artworkUri,
                        coverSeed = piste.album ?: piste.title,
                        onClick = { lecteur.onPlayQueueItem(rang) },
                        horizontalPadding = 0.dp,
                        showDuration = false,
                    )
                }
            }
        }
    }
}

/**
 * Les actions du lecteur plein écran que le panneau sait rendre sans
 * [MiniPlayerActions.panel] : le transport ; le reste ne fait rien.
 */
private fun MiniPlayerActions.reduced() = NowPlayingActions(
    onCollapse = {},
    onTogglePlayPause = onTogglePlayPause,
    onSkipNext = onSkipNext,
    onSkipPrevious = onSkipPrevious,
    onSeek = {},
    onToggleShuffle = {},
    onCycleRepeat = {},
    onPlayQueueItem = {},
    onMoveQueueItem = { _, _ -> },
    onRemoveQueueItem = {},
    onStartSleepTimer = {},
    onCancelSleepTimer = {},
    onSleepTimerRemainingMs = { null },
    onSetPlaybackSpeed = {},
    onMarkAbLoop = {},
    onToggleLyrics = {},
    onRetryLyrics = {},
    onLyricsOnScreen = {},
)

/** « EN LECTURE », la place dans la lecture, et de quoi masquer le panneau. */
@Composable
private fun PanelHeader(state: PlayerUiState, track: PlayingTrack, onHide: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        WaveFlowSymbol(playing = false, color = colors.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            playbackLabel(state),
            style = MaterialTheme.typography.labelSmall,
            color = colors.ink3,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            playbackContext(state, track),
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onHide) {
            Icon(Icons.Rounded.KeyboardDoubleArrowRight, contentDescription = "Masquer le panneau", tint = colors.ink2)
        }
    }
}

@Composable
private fun TrackTitles(track: PlayingTrack, compact: Boolean) {
    val colors = WaveFlowTheme.colors
    Column {
        Text(
            track.title,
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
            color = colors.ink,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(track.artist.orUnknownArtist(), track.album).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Le sillage, où l'on se déplace, puis le transport du lecteur plein écran. */
@Composable
private fun PlaybackControls(state: PlayerUiState, track: PlayingTrack, actions: NowPlayingActions) {
    Sillage(
        positionMs = state.positionMs,
        durationMs = state.durationMs,
        trackKey = rememberPlayingOccurrence(state, track),
        playing = state.isPlaying,
        onSeek = actions.onSeek,
        loop = loopMarks(state.abLoop, track.mediaId, state.durationMs),
    )
    Transport(state, actions)
}

/** La suite ou les paroles : deux pastilles, l'ouverte à l'accent. */
@Composable
private fun PanelTabs(lyricsShown: Boolean, onToggleLyrics: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
    ) {
        PocketPill(
            text = "À suivre",
            selected = !lyricsShown,
            compact = true,
            onClick = { if (lyricsShown) onToggleLyrics() },
        )
        PocketPill(
            text = "Paroles",
            selected = lyricsShown,
            compact = true,
            onClick = { if (!lyricsShown) onToggleLyrics() },
        )
    }
}

/**
 * Le côté de la pochette du panneau : toute sa largeur quand la hauteur le
 * permet, sinon ce que lui laissent le titre, le sillage, les commandes et le
 * début de la suite — dans une fenêtre étendue basse, la pochette rétrécit
 * plutôt que de pousser les commandes hors du panneau.
 */
internal fun panelCoverSide(width: Dp, height: Dp): Dp =
    minOf(width, (height - PANEL_RESERVED).coerceAtLeast(PANEL_COVER_MIN))

/** La hauteur que les paroles gardent toujours dans le panneau : les commandes défilent au-dessus. */
internal val PANEL_LYRICS_MIN = 160.dp

private const val PANEL_GLOW_END = 0.35f

/** Ce que le panneau garde sous la pochette : titre sur deux lignes, sillage, commandes, onglets, début de la suite. */
private val PANEL_RESERVED = 380.dp
private val PANEL_COVER_MIN = 96.dp
