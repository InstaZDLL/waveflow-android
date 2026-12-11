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
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.player.DECK_GLOW_ALPHA
import app.waveflow.ui.player.EnDirect
import app.waveflow.ui.player.LyricsPane
import app.waveflow.ui.player.LyricsUiState
import app.waveflow.ui.player.NowPlayingActions
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.Sillage
import app.waveflow.ui.player.Transport
import app.waveflow.ui.player.loopBoundsDescription
import app.waveflow.ui.player.loopMarks
import app.waveflow.ui.player.loopOfTrack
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
 * Un appui sur la pochette ouvre le lecteur plein écran ([onExpand] : vitesse,
 * minuterie, boucle A-B) ; « Tout voir » ouvre la file entière ([onOpenQueue]),
 * où l'on réorganise. Le reste passe par les actions du lecteur plein écran.
 * La coquille le compose à sa place ([WaveFlowShell], son paramètre `panel`) ;
 * [lyrics] y est lu, et seul le panneau se recompose quand elles avancent.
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
    actions: NowPlayingActions,
    lyrics: LyricsUiState,
    onExpand: () -> Unit,
    onOpenQueue: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.track ?: return
    val colors = WaveFlowTheme.colors
    val nappe = rememberAtmosphere(track.artworkUri)
    // Une radio n'a pas de paroles (`docs/radios.md`, D17) : le panneau montre
    // la suite, même si les paroles étaient ouvertes sur le morceau d'avant.
    val parolesVisibles = lyrics.shown && !state.enDirect

    // Les paroles ne se cherchent que tant qu'elles sont à l'écran (P6). Le
    // panneau n'est pas composé sous le lecteur plein écran, qui signale les
    // siennes.
    if (parolesVisibles) {
        val signaler by rememberUpdatedState(actions.onLyricsOnScreen)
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
        if (parolesVisibles) {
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
                            .clickable(onClickLabel = "Ouvrir le lecteur", onClick = onExpand)
                            .padding(vertical = 8.dp),
                    ) {
                        Artwork(
                            artworkUri = track.artworkUri,
                            seed = track.album ?: track.title,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        TrackTitles(state, track, compact = true)
                    }
                    PlaybackControls(state, track, actions)
                    PanelTabs(lyricsShown = true, enDirect = state.enDirect, onToggleLyrics = actions.onToggleLyrics)
                }
                LyricsPane(
                    state = lyrics,
                    trackKey = track.mediaId,
                    source = track.source,
                    positionMs = state.positionMs,
                    playing = state.isPlaying,
                    playbackSpeed = state.playbackSpeed,
                    onSeek = actions.onSeek,
                    onHide = actions.onToggleLyrics,
                    onRetry = actions.onRetryLyrics,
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
                                    onClick = onExpand,
                                )
                                .semantics { contentDescription = "Pochette" },
                        )
                        Spacer(Modifier.height(16.dp))
                        TrackTitles(state, track, compact = false)
                        PlaybackControls(state, track, actions)
                        PanelTabs(
                            lyricsShown = false,
                            enDirect = state.enDirect,
                            onToggleLyrics = actions.onToggleLyrics,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "À SUIVRE",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.ink3,
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics { heading() },
                            )
                            SonicPill(text = "Tout voir", onClick = onOpenQueue, compact = true)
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
                        onClick = { actions.onPlayQueueItem(rang) },
                        horizontalPadding = 0.dp,
                        showDuration = false,
                    )
                }
            }
        }
    }
}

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
private fun TrackTitles(state: PlayerUiState, track: PlayingTrack, compact: Boolean) {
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
            // Sous le nom d'une radio, le morceau qu'elle annonce (`docs/radios.md`, D13).
            if (state.enDirect) {
                state.ligneDuDirect
            } else {
                listOfNotNull(track.artist.orUnknownArtist(), track.album).joinToString(" · ")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Le sillage, où l'on se déplace, puis le transport du lecteur plein écran.
 * Une radio ne se déplace pas : « En direct » prend la place du sillage
 * (`docs/radios.md`, D17).
 */
@Composable
private fun PlaybackControls(state: PlayerUiState, track: PlayingTrack, actions: NowPlayingActions) {
    if (state.enDirect) {
        EnDirect(state)
        Transport(state, actions)
        return
    }
    Sillage(
        positionMs = state.positionMs,
        durationMs = state.durationMs,
        trackKey = rememberPlayingOccurrence(state, track),
        playing = state.isPlaying,
        onSeek = actions.onSeek,
        loop = loopMarks(state.abLoop, track.mediaId, state.durationMs),
        // Le panneau n'a pas de pastille : le sillage dit seul la boucle.
        loopDescription = loopBoundsDescription(loopOfTrack(state.abLoop, track.mediaId)),
    )
    Transport(state, actions)
}

/**
 * La suite ou les paroles : deux pastilles, l'ouverte à l'accent. Pendant une
 * radio ([enDirect]), la suite seule : un direct n'a pas de paroles.
 */
@Composable
private fun PanelTabs(lyricsShown: Boolean, enDirect: Boolean, onToggleLyrics: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
    ) {
        SonicPill(
            text = "À suivre",
            selected = !lyricsShown,
            compact = true,
            onClick = { if (lyricsShown) onToggleLyrics() },
        )
        if (!enDirect) {
            SonicPill(
                text = "Paroles",
                selected = lyricsShown,
                compact = true,
                onClick = { if (!lyricsShown) onToggleLyrics() },
            )
        }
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
