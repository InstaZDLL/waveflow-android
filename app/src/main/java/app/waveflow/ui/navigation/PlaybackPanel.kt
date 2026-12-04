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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.waveflow.ui.components.PlayButton
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.formatDuration
import app.waveflow.ui.home.CompactSillage
import app.waveflow.ui.home.playbackProgress
import app.waveflow.ui.player.MiniPlayerActions
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le panneau de lecture des fenêtres étendues, à côté de la page : ce qui
 * joue, sa pochette, son titre, sa progression et les commandes. Il remplace
 * le mini-lecteur : une tablette en paysage a la place de montrer la lecture
 * sans la cacher derrière un geste.
 *
 * Il montre ce que la production a aujourd'hui. Un appui sur la pochette ouvre
 * le lecteur plein écran, où sont le déplacement dans le morceau, la file et
 * les paroles ; « À suivre », les paroles et le sillage du prototype viennent
 * avec le lot 3.
 *
 * Il se masque ([onHide]) : la page prend alors toute la largeur, et le rail
 * le rouvre. Ce n'est pas une destination de navigation : on le montre ou on
 * le cache, Retour ne le connaît pas.
 *
 * Il défile d'un bloc : à police agrandie, ou dans une fenêtre basse, rien n'y
 * est coupé, et sa pochette rétrécit plutôt que de pousser les commandes
 * dehors.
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
    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .background(colors.raised)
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
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                    .clickable(role = Role.Button, onClickLabel = "Ouvrir le lecteur", onClick = actions.onExpand)
                    .semantics { contentDescription = "Pochette" },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                track.title,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(track.artist.orUnknownArtist(), track.album).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(16.dp))
            PanelProgress(state)
            Transport(state, actions)
        }
    }
}

/** « EN LECTURE » ou « EN PAUSE », l'album, et de quoi masquer le panneau. */
@Composable
private fun PanelHeader(state: PlayerUiState, track: PlayingTrack, onHide: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        WaveFlowSymbol(playing = false, color = colors.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            if (state.isPlaying || state.isBuffering) "EN LECTURE" else "EN PAUSE",
            style = MaterialTheme.typography.labelSmall,
            color = colors.ink3,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            track.album ?: track.source.label,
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

/**
 * La progression, aux tics de position : la ligne du mini-lecteur et les deux
 * durées. Le déplacement dans le morceau reste au lecteur plein écran.
 */
@Composable
private fun PanelProgress(state: PlayerUiState) {
    val colors = WaveFlowTheme.colors
    val avance = playbackProgress(state.positionMs, state.durationMs)
    CompactSillage(progress = { avance }, modifier = Modifier.fillMaxWidth().height(PROGRESS_HEIGHT))
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(formatDuration(state.positionMs), style = MaterialTheme.typography.labelMedium, color = colors.ink2)
        if (state.durationMs > 0L) {
            Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium, color = colors.ink2)
        }
    }
}

/** Le précédent, le disque, le suivant. */
@Composable
private fun Transport(state: PlayerUiState, actions: MiniPlayerActions) {
    val colors = WaveFlowTheme.colors
    Row(
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        IconButton(onClick = actions.onSkipPrevious, modifier = Modifier.size(56.dp)) {
            Icon(
                Icons.Rounded.SkipPrevious,
                contentDescription = "Morceau précédent",
                tint = colors.ink,
                modifier = Modifier.size(32.dp),
            )
        }
        PlayButton(
            playing = state.isPlaying,
            buffering = state.isBuffering,
            onClick = actions.onTogglePlayPause,
            size = 64.dp,
        )
        IconButton(onClick = actions.onSkipNext, modifier = Modifier.size(56.dp)) {
            Icon(
                Icons.Rounded.SkipNext,
                contentDescription = "Morceau suivant",
                tint = colors.ink,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

/**
 * Le côté de la pochette du panneau : toute sa largeur quand la hauteur le
 * permet, sinon ce que lui laissent l'en-tête, le titre, la progression et les
 * commandes. Dans une fenêtre étendue basse, la pochette rétrécit plutôt que
 * de pousser les commandes hors du panneau.
 */
internal fun panelCoverSide(width: Dp, height: Dp): Dp =
    minOf(width, (height - PANEL_RESERVED).coerceAtLeast(PANEL_COVER_MIN))

private val PROGRESS_HEIGHT = 6.dp

/** Ce que le panneau garde sous la pochette : en-tête, titre sur deux lignes, progression, commandes. */
private val PANEL_RESERVED = 300.dp
private val PANEL_COVER_MIN = 96.dp
