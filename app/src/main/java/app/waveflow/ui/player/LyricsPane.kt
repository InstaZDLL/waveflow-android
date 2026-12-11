package app.waveflow.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.waveflow.data.lyrics.LyricsResult
import app.waveflow.model.Lyrics
import app.waveflow.model.SyncedLine
import app.waveflow.playback.TrackSource
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.formatDuration
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Sonic Lyrics — les paroles de Sonic Editorial
 * (`docs/design/sonic-editorial.md`, troisième version) ; leurs règles sont
 * celles de `docs/paroles.md` (P11 à P19).
 *
 * La ligne chantée est **forte** : l'encre pleine, un peu plus grande. Les
 * autres s'effacent par **opacité**, jamais par flou : les lignes passées plus
 * que celles à venir, qu'on lit d'avance. La liste suit la ligne chantée vers
 * le tiers haut ; un défilement de l'utilisateur suspend le suivi, qui reprend
 * cinq secondes après ou d'un appui. Un appui sur une ligne s'y rend.
 *
 * Le suivi, l'extrapolation de la position entre deux tics et la reprise après
 * un parcours sont ceux de l'écran d'avant (P13 à P15), à une différence près :
 * la position ne se prolonge plus à chaque image, mais jusqu'au début de la
 * ligne suivante seulement. Le **mot à mot** n'est pas fait :
 * `Lrc.kt` retire les horodatages de mots, et le modèle ne connaît que le début
 * de chaque ligne — en simuler le chant serait inventer un minutage.
 *
 * Sans paroles, l'écran le dit, et dit où WaveFlow les cherche : il n'existe
 * pas d'action pour en importer, et il n'en propose pas.
 */
@Composable
fun LyricsPane(
    state: LyricsUiState,
    trackKey: String,
    source: TrackSource,
    positionMs: Long,
    playing: Boolean,
    playbackSpeed: Float,
    onSeek: (Long) -> Unit,
    onHide: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val masquer by rememberUpdatedState(onHide)
    val result = state.result.takeIf { state.mediaId == trackKey }

    Box(
        modifier = modifier
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Revenir à la pochette") {
                        masquer()
                        true
                    },
                )
            }
            // Ce que les lignes ne prennent pas ramène la pochette.
            .pointerInput(Unit) { detectTapGestures { masquer() } },
    ) {
        when (result) {
            null -> LyricsNote(
                title = "Recherche des paroles…",
                detail = null,
                waiting = true,
            )
            LyricsResult.None -> LyricsNote(
                title = "Pas de paroles pour ce morceau.",
                detail = missingLyricsDetail(source),
                action = "Revenir à la pochette" to onHide,
            )
            LyricsResult.Unavailable -> LyricsNote(
                title = "Paroles indisponibles.",
                detail = "Le serveur n'a pas répondu.",
                action = "Réessayer" to onRetry,
            )
            is LyricsResult.Found -> when (val lyrics = result.lyrics) {
                is Lyrics.Synced -> SyncedLines(
                    lines = lyrics.lines,
                    trackKey = trackKey,
                    positionMs = positionMs,
                    playing = playing,
                    playbackSpeed = playbackSpeed,
                    onSeek = onSeek,
                )
                is Lyrics.Plain -> key(trackKey) { PlainLines(lyrics.lines) }
            }
        }
    }
}

/**
 * Où WaveFlow cherche les paroles qu'il n'a pas trouvées : pour une piste de
 * l'appareil, ses tags puis un `.lrc` du même nom à côté d'elle (décision du
 * 25/11, sans réseau) ; pour une piste du serveur, le serveur.
 */
internal fun missingLyricsDetail(source: TrackSource): String = when (source) {
    TrackSource.Local ->
        "WaveFlow les lit dans les tags du fichier, ou dans un fichier .lrc du même nom posé à côté de lui."
    TrackSource.Remote -> "Le serveur n'en connaît pas pour ce morceau."
    // Le lecteur ne propose pas les paroles d'une radio (D17 de
    // `docs/radios.md`) ; dit au cas où un panneau resté ouvert les montrerait.
    TrackSource.Radio -> "Une radio en direct n'a pas de paroles."
    // Le serveur n'en garde pour aucun épisode (P5 de `docs/podcasts.md`).
    TrackSource.Episode -> "Un épisode de podcast n'a pas de paroles."
}

/**
 * L'opacité d'une ligne de paroles synchronisées. La ligne chantée est pleine ;
 * celles à venir s'estompent avec la distance (on les lit d'avance), celles déjà
 * chantées plus encore. Pendant un parcours, toutes à égalité.
 *
 * @param sung la ligne chantée, -1 avant la première.
 */
internal fun lyricLineAlpha(index: Int, sung: Int, browsing: Boolean): Float = when {
    index == sung -> 1f
    browsing -> BROWSING_ALPHA
    index == sung - 1 -> PAST_NEIGHBOR_ALPHA
    index < sung -> PAST_ALPHA
    else -> NEXT_ALPHAS[(index - sung).coerceIn(1, NEXT_ALPHAS.lastIndex)]
}

@Composable
private fun SyncedLines(
    lines: List<SyncedLine>,
    trackKey: String,
    positionMs: Long,
    playing: Boolean,
    playbackSpeed: Float,
    onSeek: (Long) -> Unit,
) {
    val reduced = WaveFlowTheme.motion.reduced
    val position = rememberLyricsPosition(lines, positionMs, playing, playbackSpeed, trackKey)
    // Lue sur la position de chaque image, la ligne ne recompose qu'en changeant.
    val chantee by remember(lines, position) { derivedStateOf { currentLineIndex(lines, position.longValue) } }
    val liste = rememberLazyListState()
    var parcours by remember(trackKey) { mutableStateOf(false) }
    val defilements = remember { Defilements() }

    SuivreLeParcours(liste, defilements, onBrowse = { parcours = it })

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val hauteur = maxHeight
        SuivreLaLigne(liste, defilements, cible = chantee.coerceAtLeast(0), suivre = !parcours, reduced, trackKey)

        LazyColumn(
            state = liste,
            // La ligne posée en tête de liste tombe au tiers haut ; la dernière
            // peut y monter elle aussi.
            contentPadding = PaddingValues(top = hauteur / 3, bottom = hauteur * 2 / 3),
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(defilements)
                .fondu(),
        ) {
            itemsIndexed(lines) { index, ligne ->
                SyncedLyricLine(
                    line = ligne,
                    sung = index == chantee,
                    alpha = lyricLineAlpha(index, chantee, parcours),
                    onClick = {
                        parcours = false
                        onSeek(ligne.startMs)
                    },
                )
            }
        }

        if (parcours) {
            SonicPill(
                text = "Revenir à la ligne",
                onClick = { parcours = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

/** Une ligne synchronisée : la chantée à l'encre pleine et un peu plus grande. */
@Composable
private fun SyncedLyricLine(line: SyncedLine, sung: Boolean, alpha: Float, onClick: () -> Unit) {
    val colors = WaveFlowTheme.colors
    val motion = WaveFlowTheme.motion
    val opacite by animateFloatAsState(alpha, motion.tone(), label = "ligne")
    // L'échelle et non la police : la ligne grandit sans changer la mise en
    // page, donc sans faire sauter les lignes voisines.
    val echelle by animateFloatAsState(if (sung) SUNG_SCALE else 1f, motion.shape(), label = "echelle")
    Text(
        // Une ligne vide est un pont : une note la tient, pour que la pause se
        // voie quand elle est la ligne chantée.
        text = line.text.ifEmpty { "♪" },
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        color = if (sung) colors.ink else colors.ink2,
        modifier = Modifier
            // La ligne se compose dans la largeur qu'elle aura une fois
            // agrandie : chantée, elle ne déborde pas du bord.
            .fillMaxWidth(1f / SUNG_SCALE)
            .clickable(onClickLabel = "Aller à ${formatDuration(line.startMs)}", role = Role.Button, onClick = onClick)
            // Au lecteur d'écran, la ligne chantée est la ligne choisie.
            .semantics { selected = sung }
            .padding(vertical = LINE_GAP)
            .graphicsLayer {
                this.alpha = opacite
                scaleX = echelle
                scaleY = echelle
                transformOrigin = TransformOrigin(0f, 0.5f)
            },
    )
}

/** Des paroles simples : un texte qui défile, sans ligne chantée. */
@Composable
private fun PlainLines(lines: List<String>) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = 24.dp),
        modifier = Modifier
            .fillMaxSize()
            .fondu(),
    ) {
        item {
            Text(
                "PAROLES",
                style = MaterialTheme.typography.labelSmall,
                color = WaveFlowTheme.colors.ink3,
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .semantics { heading() },
            )
        }
        itemsIndexed(lines) { _, ligne ->
            if (ligne.isBlank()) {
                Spacer(Modifier.height(LINE_GAP * 3))
            } else {
                Text(
                    text = ligne,
                    style = MaterialTheme.typography.titleLarge,
                    color = WaveFlowTheme.colors.ink2,
                    modifier = Modifier.padding(vertical = LINE_GAP),
                )
            }
        }
    }
}

/**
 * L'attente, l'absence, l'erreur : la marque de WaveFlow, une phrase, ce qu'on
 * peut faire. Centré, borné en largeur : jamais un grand écran vide.
 *
 * Dans une fenêtre plus basse que la note (les 160 dp de [LYRICS_MIN], une
 * grande police), elle défile : sans cela, la colonne donnait au bouton la
 * place qui restait, aucune, et l'écrasait hors de vue. Elle reste centrée
 * quand elle tient.
 */
@Composable
private fun LyricsNote(
    title: String,
    detail: String?,
    waiting: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
) {
    val colors = WaveFlowTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WaveFlowSymbol(playing = waiting, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = NOTE_MAX_WIDTH),
            )
            if (detail != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = NOTE_MAX_WIDTH),
                )
            }
            if (action != null) {
                Spacer(Modifier.height(20.dp))
                SonicPill(text = action.first, selected = null, onClick = action.second)
            }
        }
    }
}

/**
 * La position que les paroles suivent : celle du lecteur, et, entre deux tics,
 * prolongée **jusqu'au début de la ligne suivante** seulement — une attente
 * réglée sur ce début, et non une mise à jour à chaque image. La ligne change
 * à l'heure ; rien ne se redessine entre deux lignes. Le temps écoulé se lit
 * sur l'horloge d'images, et la prolongation s'arrête à un tic : un lecteur
 * qui cale sans le dire ne fait pas défiler des paroles qu'il ne chante pas
 * (P13). En pause, celle du lecteur.
 */
@Composable
private fun rememberLyricsPosition(
    lines: List<SyncedLine>,
    positionMs: Long,
    playing: Boolean,
    speed: Float,
    trackKey: String,
): LongState {
    val position = remember(trackKey) { mutableLongStateOf(positionMs) }
    LaunchedEffect(trackKey, positionMs, playing, speed, lines) {
        position.longValue = positionMs
        if (!playing) return@LaunchedEffect
        val depart = withFrameMillis { it }
        var ecoule = 0L
        // Au-delà d'un tic, la position ne bouge plus : attendre ne sert à rien.
        while (ecoule < POSITION_TICK_MS) {
            val prochaine = nextLineStartMs(lines, position.longValue) ?: break
            delay(((prochaine - position.longValue) / speed).toLong().coerceAtLeast(1L))
            ecoule = withFrameMillis { it } - depart
            position.longValue = extrapolatedPositionMs(positionMs, ecoule, speed)
        }
    }
    return position
}

/** Le début de la première ligne après [positionMs], ou nul après la dernière. */
internal fun nextLineStartMs(lines: List<SyncedLine>, positionMs: Long): Long? =
    lines.firstOrNull { it.startMs > positionMs }?.startMs

/** Ce qui fait défiler les paroles, pour distinguer l'utilisateur du suivi. */
@Stable
private class Defilements : NestedScrollConnection {
    var programmes by mutableIntStateOf(0)
        private set
    var pas by mutableIntStateOf(0)
        private set

    suspend fun programme(defilement: suspend () -> Unit) {
        programmes++
        try {
            defilement()
        } finally {
            programmes--
        }
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed != Offset.Zero) pas++
        return Offset.Zero
    }
}

/** Un défilement de l'utilisateur suspend le suivi ; il reprend cinq secondes après. */
@Composable
private fun SuivreLeParcours(liste: LazyListState, defilements: Defilements, onBrowse: (Boolean) -> Unit) {
    val signaler by rememberUpdatedState(onBrowse)
    LaunchedEffect(liste, defilements) {
        var pasVus = defilements.pas
        snapshotFlow { (liste.isScrollInProgress && defilements.programmes == 0) to defilements.pas }
            .collectLatest { (enCours, pas) ->
                val aDefile = pas != pasVus
                pasVus = pas
                if (enCours || aDefile) signaler(true)
                if (!enCours) {
                    delay(BROWSE_RESUME_MS)
                    signaler(false)
                }
            }
    }
}

/** Amène la ligne [cible] au tiers haut : d'un coup la première fois, en glissant ensuite. */
@Composable
private fun SuivreLaLigne(
    liste: LazyListState,
    defilements: Defilements,
    cible: Int,
    suivre: Boolean,
    reduced: Boolean,
    trackKey: String,
) {
    var place by remember(trackKey) { mutableStateOf(false) }
    val glissement = WaveFlowTheme.motion.shape<Float>()
    LaunchedEffect(cible, suivre, trackKey) {
        if (!suivre) return@LaunchedEffect
        val visible = liste.layoutInfo.visibleItemsInfo.firstOrNull { it.index == cible }
        defilements.programme {
            if (!place || reduced || visible == null) {
                liste.scrollToItem(cible)
            } else {
                liste.animateScrollBy(visible.offset.toFloat(), glissement)
            }
        }
        place = true
    }
}

/** Les bords haut et bas s'effacent dans la page plutôt que de couper une ligne net. */
private fun Modifier.fondu(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val bord = (EDGE_FADE.toPx() / size.height).coerceIn(0f, MAX_FADE)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                bord to Color.Black,
                1f - bord to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/** Les lignes à venir, par distance : voisine, deux plus loin, au-delà. */
private val NEXT_ALPHAS = floatArrayOf(1f, 0.74f, 0.54f, 0.38f)

/** La ligne tout juste chantée, encore lisible ; les plus anciennes, effacées. */
private const val PAST_NEIGHBOR_ALPHA = 0.5f
private const val PAST_ALPHA = 0.3f
private const val BROWSING_ALPHA = 0.7f
private const val SUNG_SCALE = 1.05f
private const val MAX_FADE = 0.5f
private val LINE_GAP = 6.dp
private val EDGE_FADE = 40.dp
private val NOTE_MAX_WIDTH = 340.dp
private const val BROWSE_RESUME_MS = 5_000L
