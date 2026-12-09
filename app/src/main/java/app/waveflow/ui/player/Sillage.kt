package app.waveflow.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.formatDuration
import app.waveflow.ui.theme.WaveFlowTheme
import kotlin.math.PI
import kotlin.math.sin

/**
 * La progression de Sonic Editorial : **le sillage**.
 *
 * La partie jouée est une ligne droite et nette ; seuls les derniers
 * millimètres avant la tête ondulent — l'onde que laisse le son en passant —,
 * et la tête est un point lumineux dans un halo de l'accent. Le bureau dessine
 * toute la partie jouée en onde ; sur un téléphone, une onde de trois cents dp
 * devient une texture, d'où ce resserrement (`docs/design/sonic-editorial.md`).
 *
 * - En pause, le sillage se pose : son amplitude retombe, la ligne redevient
 *   droite. Il n'ondule pas non plus quand les animations sont supprimées.
 * - Sous le doigt (ou au clavier), la tête grossit, le halo s'élargit.
 * - L'onde est un **tracé fixe** qui suit la tête : elle ne tourne pas sur
 *   l'horloge d'images, et la tête avance aux tics de position (deux par
 *   seconde) sans glisser entre eux. Une écoute ne redessine donc le sillage
 *   que deux fois par seconde — la version précédente, qui ondulait et
 *   glissait, en redessinait soixante (mesuré, `docs/design/sonic-editorial.md`).
 *
 * Les gestes reprennent ceux de l'ancienne barre du lecteur (`PlayerSeekBar`,
 * #92), avec la même leçon : chaque `pointerInput` a le morceau dans ses clés, sinon un
 * geste commencé sur un morceau finissait dans le suivant.
 *
 * @param loop les bornes A-B à marquer, `null` pour aucune.
 * @param loopDescription ces bornes en toutes lettres ([loopBoundsDescription]),
 *   que le lecteur d'écran lit avec la position : le dessin ne se lit pas.
 * @param center ce qui se pose entre les deux durées, sur une rangée de
 *   hauteur constante : y paraître ne déplace rien. Ce sont des cibles (les
 *   pastilles d'état de Now Playing) : la rangée leur réserve 48 dp de haut
 *   sous la ligne, et le sillage, pour garder lui aussi ses 48 dp au-dessus
 *   d'elles, prend [STATUS_REACH] de plus vers le haut, dans l'air qui le
 *   sépare du titre (#135). La rangée est ainsi plus haute de 6 dp que celle
 *   des durées seules : à l'appelant de les reprendre.
 * @param centerMinWidth la largeur dont [center] a besoin entre les durées ;
 *   s'il ne l'y trouve pas, il passe sur sa propre ligne, sous elles (#144).
 */
@Composable
fun Sillage(
    positionMs: Long,
    durationMs: Long,
    trackKey: String,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    loop: LoopMarks? = null,
    loopDescription: String? = null,
    center: (@Composable () -> Unit)? = null,
    centerMinWidth: Dp = 0.dp,
) {
    val hasDuration = durationMs > 0L
    var scrub by remember(trackKey, hasDuration) { mutableStateOf<Float?>(null) }
    // L'avancement suit les tics de position (deux par seconde) sans glisser
    // entre eux : un glissement redessinait la ligne à chaque image, pendant
    // toute l'écoute, pour un déplacement d'un dp à peine.
    val glisse = playbackProgress(positionMs, durationMs)
    val affichee = scrub?.let { (it * durationMs).toLong() } ?: positionMs

    val duree by rememberUpdatedState(durationMs)
    val position by rememberUpdatedState(positionMs)
    val chercher by rememberUpdatedState(onSeek)

    val interactions = remember { MutableInteractionSource() }
    val focalisee by interactions.collectIsFocusedAsState()
    val vif = scrub != null || focalisee

    val reduced = WaveFlowTheme.motion.reduced
    val coule = playing && !reduced
    val amplitude by animateFloatAsState(if (coule) 1f else 0f, WaveFlowTheme.motion.tone(), label = "sillage")
    val tete by animateFloatAsState(if (vif) 1f else 0f, WaveFlowTheme.motion.tone(), label = "tete")

    val colors = WaveFlowTheme.colors
    // Avec une rangée d'état, la zone de toucher monte au-dessus de la ligne
    // sans que la mise en page grandisse : la ligne reste où elle était.
    val reach = if (center != null) STATUS_REACH else 0.dp

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .layout { mesurable, contraintes ->
                    val haut = reach.roundToPx()
                    val place = mesurable.measure(contraintes.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    layout(place.width, (place.height - haut).coerceAtLeast(0)) { place.place(0, -haut) }
                }
                .height(TOUCH_HEIGHT + reach)
                .pointerInput(hasDuration, trackKey) {
                    if (!hasDuration) return@pointerInput
                    detectTapGestures { point -> chercher((part(point.x, size.width) * duree).toLong()) }
                }
                .pointerInput(hasDuration, trackKey) {
                    if (!hasDuration) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { point -> scrub = part(point.x, size.width) },
                        onDragEnd = {
                            scrub?.let { chercher((it * duree).toLong()) }
                            scrub = null
                        },
                        onDragCancel = { scrub = null },
                    ) { change, _ ->
                        change.consume()
                        scrub = part(change.position.x, size.width)
                    }
                }
                .onKeyEvent { evenement ->
                    if (!hasDuration || evenement.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val cible = keyboardSeekTarget(evenement.key, position, duree)
                    cible?.let(chercher)
                    cible != null
                }
                .focusable(enabled = hasDuration, interactionSource = interactions)
                .sillageSemantics(affichee, durationMs, loopDescription) { chercher(it) },
        ) {
            // La ligne au milieu des 48 dp du bas : ce qui dépasse en haut ne
            // sert qu'au toucher.
            translate(top = reach.toPx() / 2f) {
                drawSillage(
                    frame = SillageFrame(scrub ?: glisse, amplitude, WAKE_STILL_PHASE, tete),
                    look = SillageLook(colors.accent, colors.ink.copy(alpha = TRACK_ALPHA), compact = false),
                    loop = loop,
                )
            }
        }
        SillageTimes(affichee, durationMs, center, centerMinWidth)
    }
}

/**
 * Les deux durées sous la ligne, et entre elles la rangée d'état ([center])
 * quand il y en a une.
 *
 * Les durées gardent la place de leur forme la plus large pour ce morceau
 * ([widestTimes]) : ce qui reste entre elles ne change pas pendant l'écoute,
 * quand « 9:59 » devient « 10:00 », et la rangée d'état ne change pas de
 * place en cours de morceau.
 *
 * La rangée d'état reste entre les durées tant qu'elle y trouve
 * [centerMinWidth]. Sinon (fenêtre étroite, police agrandie, piste longue),
 * elle passe sur sa propre ligne, sous les durées, sur toute la largeur
 * (#144).
 */
@Composable
private fun SillageTimes(affichee: Long, durationMs: Long, center: (@Composable () -> Unit)?, centerMinWidth: Dp) {
    val colors = WaveFlowTheme.colors
    val style = MaterialTheme.typography.labelMedium
    val mesureur = rememberTextMeasurer()
    val (largeEcoule, largeReste) = remember(mesureur, style, durationMs) { widestTimes(mesureur, style, durationMs) }
    Layout(
        content = {
            Text(text = formatDuration(affichee), style = style, color = colors.ink3)
            Box(contentAlignment = Alignment.Center) { center?.invoke() }
            Text(
                // Le temps restant, en négatif : ce qu'on se demande en
                // écoutant, plus que la durée qu'on lit une fois.
                text = if (durationMs > 0L) remainingTimeLabel(durationMs, affichee) else "--:--",
                style = style,
                color = colors.ink3,
            )
        },
        modifier = Modifier.fillMaxWidth(),
    ) { (ecoule, milieu, reste), contraintes ->
        val libres = contraintes.copy(minWidth = 0, minHeight = 0)
        val gauche = ecoule.measure(libres)
        val droite = reste.measure(libres)
        val reserveGauche = maxOf(gauche.width, largeEcoule)
        val reserveDroite = maxOf(droite.width, largeReste)
        val largeur = contraintes.maxWidth
        val entre = (largeur - reserveGauche - reserveDroite).coerceAtLeast(0)
        val durees = maxOf(gauche.height, droite.height)

        // Remontée sous la ligne : la zone de toucher de 48 dp laisse un vide
        // sous le trait, que les durées viennent occuper. Elles ne prennent
        // pas de geste — le toucher les traverse.
        val placerLesDurees: Placeable.PlacementScope.(Int) -> Unit = { milieuY ->
            gauche.placeRelative(0, milieuY - gauche.height / 2)
            droite.placeRelative(largeur - droite.width, milieuY - droite.height / 2)
        }
        when {
            center == null -> {
                val rangee = maxOf(TIMES_HEIGHT.roundToPx(), durees)
                val remonte = TIMES_LIFT.roundToPx()
                layout(largeur, (rangee - remonte).coerceAtLeast(0)) { placerLesDurees(rangee / 2 - remonte) }
            }
            entre >= centerMinWidth.roundToPx() -> {
                // La rangée d'état entre les durées : plus haute, elle remonte
                // davantage et commence 4 dp sous la ligne ; les durées
                // redescendent de ce que son milieu monte, et restent où les
                // durées seules les posaient.
                val pastilles = milieu.measure(libres.copy(maxWidth = entre))
                val rangee = maxOf(STATUS_HEIGHT.roundToPx(), pastilles.height, durees)
                val remonte = STATUS_LIFT.roundToPx()
                layout(largeur, (rangee - remonte).coerceAtLeast(0)) {
                    placerLesDurees(rangee / 2 - remonte + STATUS_TIMES_DROP.roundToPx())
                    pastilles.placeRelative(
                        reserveGauche + (entre - pastilles.width) / 2,
                        (rangee - pastilles.height) / 2 - remonte,
                    )
                }
            }
            else -> {
                // Sa propre ligne, sous les durées, qui gardent leur place
                // de toujours : elle ne touche pas la zone du sillage.
                val pastilles = milieu.measure(libres)
                val rangee = maxOf(TIMES_HEIGHT.roundToPx(), durees)
                val remonte = TIMES_LIFT.roundToPx()
                val ligne = maxOf(STATUS_HEIGHT.roundToPx(), pastilles.height)
                layout(largeur, (rangee - remonte).coerceAtLeast(0) + ligne) {
                    placerLesDurees(rangee / 2 - remonte)
                    pastilles.placeRelative(
                        (largeur - pastilles.width) / 2,
                        rangee - remonte + (ligne - pastilles.height) / 2,
                    )
                }
            }
        }
    }
}

/**
 * La largeur, en pixels, des formes les plus larges que prennent le temps
 * écoulé et le temps restant d'un morceau de [durationMs] : sa durée écrite
 * avec le chiffre le plus large de [style] partout, et le signe moins devant
 * pour le temps restant.
 *
 * Sans durée (un transcodage dont le serveur ne publie pas la durée, un
 * morceau pas encore préparé), le temps écoulé garde la place d'une écoute
 * de moins de dix heures ([UNKNOWN_DURATION_SPAN_MS]) : sinon la rangée
 * d'état changerait de ligne à « 10:00 » ou à « 1:00:00 », en pleine écoute.
 * Le temps restant s'écrit alors « --:-- », qui ne change pas : rien à
 * réserver. Quand la durée arrive, la décision se reprend une fois, au
 * début du morceau.
 */
private fun widestTimes(mesureur: TextMeasurer, style: TextStyle, durationMs: Long): Pair<Int, Int> {
    val chiffre = ('0'..'9').maxBy { mesureur.measure(it.toString(), style).size.width }
    val forme = formatDuration(if (durationMs > 0L) durationMs else UNKNOWN_DURATION_SPAN_MS)
        .map { if (it.isDigit()) chiffre else it }
        .joinToString("")
    val ecoule = mesureur.measure(forme, style).size.width
    return if (durationMs > 0L) ecoule to mesureur.measure("−$forme", style).size.width else ecoule to 0
}

/** L'écoute dont le temps écoulé garde la place quand la durée est inconnue : 9:59:59. */
private const val UNKNOWN_DURATION_SPAN_MS = 35_999_000L

/**
 * Le sillage du mini-lecteur : une ligne de 2 dp et sa tête, sans onde — il
 * reste à l'écran pendant toute la navigation, et rien n'y tourne sans fin.
 */
@Composable
fun CompactSillage(progress: () -> Float, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    Canvas(modifier = modifier) {
        drawSillage(
            frame = SillageFrame(progress(), amplitude = 0f, phase = 0f, head = 0f),
            look = SillageLook(colors.accent, colors.ink.copy(alpha = TRACK_ALPHA), compact = true),
            loop = null,
        )
    }
}

/**
 * Où mène [key] depuis [positionMs] dans un morceau de [durationMs], ou
 * `null` si la touche n'est pas l'une de celles d'un curseur.
 */
internal fun keyboardSeekTarget(key: Key, positionMs: Long, durationMs: Long): Long? {
    val cible = when (key) {
        Key.DirectionLeft, Key.DirectionDown -> positionMs - KEY_STEP_MS
        Key.DirectionRight, Key.DirectionUp -> positionMs + KEY_STEP_MS
        Key.PageDown -> positionMs - KEY_PAGE_MS
        Key.PageUp -> positionMs + KEY_PAGE_MS
        Key.MoveHome -> 0L
        Key.MoveEnd -> durationMs
        else -> return null
    }
    return cible.coerceIn(0L, durationMs)
}

private const val KEY_STEP_MS = 5_000L
private const val KEY_PAGE_MS = 30_000L

/**
 * Le temps restant, en négatif — « −1:07 » —, sauf dans la dernière seconde :
 * « −0:00 » n'est pas un temps qu'on lit, la fin s'écrit « 0:00 ».
 */
internal fun remainingTimeLabel(durationMs: Long, positionMs: Long): String {
    val reste = (durationMs - positionMs).coerceAtLeast(0L)
    return if (reste < LAST_SECOND_MS) formatDuration(0L) else "−" + formatDuration(reste)
}

private const val LAST_SECOND_MS = 1_000L

/**
 * L'avancement à dessiner : la position sur la durée, bornée — zéro tant que
 * la durée est inconnue. Il change aux tics de position, pas à chaque image.
 */
fun playbackProgress(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

/**
 * Dessine la ligne, la partie jouée, le sillage et la tête.
 *
 * L'instant du dessin, dans [SillageFrame] :
 *
 * @param amplitude de 0 (posé) à 1 (qui coule) : l'onde du sillage.
 * @param phase de 0 à 1, l'avancement de l'ondulation.
 * @param head de 0 (au repos) à 1 (sous le doigt) : la taille de la tête.
 */
internal fun DrawScope.drawSillage(frame: SillageFrame, look: SillageLook, loop: LoopMarks?) {
    val progress = frame.progress
    val amplitude = frame.amplitude
    val phase = frame.phase
    val head = frame.head
    val (accent, track, compact) = look
    val y = size.height / 2f
    val trait = (if (compact) COMPACT_STROKE else STROKE).dp.toPx()
    val x = (progress.coerceIn(0f, 1f) * size.width)

    drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = trait, cap = StrokeCap.Round)

    loop?.let { marks ->
        val a = marks.start * size.width
        val b = (marks.end ?: marks.start) * size.width
        val bande = LOOP_BAND.dp.toPx()
        drawRect(
            accent.copy(alpha = LOOP_ALPHA),
            Offset(a, y - bande / 2f),
            androidx.compose.ui.geometry.Size(b - a, bande),
        )
        for (borne in listOfNotNull(a, marks.end?.let { it * size.width })) {
            drawLine(accent, Offset(borne, y - bande), Offset(borne, y + bande), strokeWidth = LOOP_STROKE.dp.toPx())
        }
    }

    val sillage = (WAKE_LENGTH.dp.toPx()).coerceAtMost(x)
    val debutSillage = x - sillage
    if (debutSillage > 0f) {
        drawLine(accent, Offset(0f, y), Offset(debutSillage, y), strokeWidth = trait, cap = StrokeCap.Round)
    }
    if (sillage > 0f) {
        val onde = Path()
        val ampl = WAKE_AMPLITUDE.dp.toPx() * amplitude
        val pas = WAKE_SEGMENTS
        for (i in 0..pas) {
            val t = i.toFloat() / pas
            // L'enveloppe ramène l'onde sur la ligne à ses deux bouts : le
            // sillage naît de la ligne et y retourne sous la tête.
            val enveloppe = sin(PI * t).toFloat()
            val dy = ampl * enveloppe * sin(2f * PI.toFloat() * (WAKE_CYCLES * t - phase))
            val px = debutSillage + sillage * t
            if (i == 0) onde.moveTo(px, y + dy) else onde.lineTo(px, y + dy)
        }
        drawPath(onde, accent, style = Stroke(width = trait, cap = StrokeCap.Round))
    }

    if (compact) {
        drawCircle(accent, radius = COMPACT_HEAD.dp.toPx(), center = Offset(x, y))
        return
    }
    val rayon = (HEAD + (HEAD_SCRUB - HEAD) * head).dp.toPx()
    val halo = (HALO + (HALO_SCRUB - HALO) * head).dp.toPx()
    drawCircle(accent.copy(alpha = HALO_ALPHA), radius = halo, center = Offset(x, y))
    drawCircle(accent, radius = rayon, center = Offset(x, y))
}

/** L'instant d'un dessin du sillage : où en est la musique, l'onde, la tête. */
internal data class SillageFrame(val progress: Float, val amplitude: Float, val phase: Float, val head: Float)

/** L'apparence du sillage : ses deux encres, et s'il est la tranche du mini-lecteur. */
internal data class SillageLook(val accent: Color, val track: Color, val compact: Boolean)

/**
 * Ce que le lecteur d'écran lit et règle : la position sur la durée, et
 * l'action qui la déplace. Sans durée, la ligne se dit désactivée.
 *
 * @param displayedMs la position affichée — celle du doigt pendant un
 *   glissement —, que la description et la progression disent toutes deux.
 * @param loopDescription les bornes de la boucle, dites après la position.
 */
private fun Modifier.sillageSemantics(
    displayedMs: Long,
    durationMs: Long,
    loopDescription: String?,
    onSeek: (Long) -> Unit,
) =
    semantics {
        val hasDuration = durationMs > 0L
        contentDescription = "Position dans le morceau"
        val position = if (hasDuration) {
            "${formatDuration(displayedMs)} sur ${formatDuration(durationMs)}"
        } else {
            "Durée inconnue"
        }
        stateDescription = loopDescription?.let { "$position, boucle A-B : $it" } ?: position
        progressBarRangeInfo = ProgressBarRangeInfo(
            current = if (hasDuration) (displayedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            range = 0f..1f,
        )
        if (hasDuration) {
            setProgress { valeur ->
                onSeek((valeur.coerceIn(0f, 1f) * durationMs).toLong())
                true
            }
        } else {
            disabled()
        }
    }

private fun part(x: Float, largeur: Int): Float = if (largeur > 0) (x / largeur).coerceIn(0f, 1f) else 0f

/** La rangée des durées : elle accueille une pastille sans grandir. */
private val TIMES_HEIGHT = 32.dp

/** Ce que les durées remontent sous la ligne. */
private val TIMES_LIFT = 10.dp

/** La rangée d'état : la cible minimale de ses pastilles. */
private val STATUS_HEIGHT = 48.dp

/**
 * Ce qu'elle remonte : elle commence 4 dp sous la ligne, et son milieu tombe
 * 2 dp plus haut que celui de la rangée des durées seules.
 */
private val STATUS_LIFT = 20.dp

/**
 * Ces 2 dp, que les durées redescendent sous une rangée d'état : leur milieu
 * reste à 30 dp sous la ligne, avec ou sans elle.
 */
private val STATUS_TIMES_DROP = (STATUS_LIFT - TIMES_LIFT) - (STATUS_HEIGHT - TIMES_HEIGHT) / 2

/**
 * Ce que la zone de toucher du sillage prend au-dessus de ses 48 dp quand une
 * rangée d'état la suit : la rangée couvre le bas de la zone (de 4 dp sous la
 * ligne à 24), et le sillage garde ainsi 50 dp au-dessus des pastilles. Il
 * tient dans l'air entre le titre et le pont (24 dp).
 */
private val STATUS_REACH = 22.dp

/** La hauteur touchable : 48 dp, la cible minimale. */
private val TOUCH_HEIGHT = 48.dp

private const val TRACK_ALPHA = 0.14f
private const val STROKE = 3f
private const val COMPACT_STROKE = 2f
private const val WAKE_LENGTH = 44f
private const val WAKE_AMPLITUDE = 3.5f
private const val WAKE_CYCLES = 2f
private const val WAKE_SEGMENTS = 32

/**
 * Le tracé de l'onde, fixe : elle ne tourne plus, elle suit la tête. La phase
 * choisie fait naître l'onde de la ligne droite et la ramène à la tête.
 */
private const val WAKE_STILL_PHASE = 0f
private const val HEAD = 6f
private const val HEAD_SCRUB = 9f
private const val HALO = 13f
private const val HALO_SCRUB = 20f
private const val HALO_ALPHA = 0.22f
private const val COMPACT_HEAD = 3f
private const val LOOP_BAND = 10f
private const val LOOP_ALPHA = 0.18f
private const val LOOP_STROKE = 2f
