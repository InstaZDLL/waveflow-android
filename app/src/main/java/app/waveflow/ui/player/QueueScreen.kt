package app.waveflow.ui.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.components.WaveMark
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Sonic Queue — la file de Sonic Editorial (`docs/design/sonic-editorial.md`,
 * troisième version), portée du prototype au lot 3.
 *
 * Trois parties, dans l'**ordre réel de lecture** ([queueSections]) : ce qui est
 * déjà passé (replié par défaut, il ne fait que retenir), ce qui joue, ce qui
 * vient. En aléatoire, « À suivre » est l'ordre que le lecteur a tiré, pas
 * celui de la liste.
 *
 * Hors aléatoire, chaque morceau à venir porte une **poignée** : on le glisse à
 * sa place, et la file ne bouge qu'au lâcher — un seul déplacement envoyé au
 * lecteur. En aléatoire, l'ordre est tiré : il ne se réorganise pas, et les
 * poignées n'y sont pas. Pour le lecteur d'écran, « Monter », « Descendre » et
 * « Retirer de la file » sont des actions de la ligne ; un appui long ouvre le
 * même menu (lire maintenant, monter, descendre, retirer) pour tout le monde,
 * et au clavier la touche Menu ou Maj+F10.
 */
@Composable
fun PlayQueue(
    state: PlayerUiState,
    actions: NowPlayingActions,
    modifier: Modifier = Modifier,
) {
    val sections = queueSections(state)
    val reordonnable = !state.shuffleEnabled
    var precedentsOuverts by rememberSaveable { mutableStateOf(false) }
    val liste = rememberLazyListState()

    // Le glissement en cours ; il se recale sur la file à chaque changement
    // de celle-ci.
    // Une ligne est un morceau, pas une place : après « Monter », le lecteur
    // d'écran suit le morceau déplacé au lieu de rester sur la place.
    val cles = rememberQueueKeys(state.queue)
    val glissement = remember(sections.upcoming, state.queue) { QueueDrag(sections.upcoming, cles, state.queue) }
    val aVenir = glissement.order
    // « Monter » et « Descendre » envoient des rangs de la file publiée : tant
    // que l'écran montre un autre ordre, ils déplaceraient la mauvaise ligne.
    val deplacable = reordonnable && !glissement.reordered

    ScrollAtEdges(glissement, liste)
    SwapAfterLayout(glissement, liste)
    AwaitMovedQueue(glissement)

    // La fin de la liste remonte au-dessus de la barre du système.
    LazyColumn(
        state = liste,
        contentPadding = WindowInsets.navigationBars.asPaddingValues(),
        modifier = modifier.queueListId(),
    ) {
        item(key = "titre") { QueueHeader(state, sections) }

        if (sections.previous.isNotEmpty()) {
            item(key = "passes") {
                PreviousToggle(
                    count = sections.previous.size,
                    open = precedentsOuverts,
                    onToggle = { precedentsOuverts = !precedentsOuverts },
                )
            }
            if (precedentsOuverts) {
                // Par morceau, comme « À suivre » : un menu ouvert reste à son morceau
                // quand la file change sous lui. S'il est l'une de plusieurs
                // occurrences d'un titre et qu'une autre part, il se ferme plutôt
                // que de passer à la voisine (QueueKeyTracker).
                items(sections.previous, key = { "precedent-" + cles[it] }) { rang ->
                    QueueRow(
                        track = state.queue[rang],
                        previous = true,
                        onPlay = { actions.onPlayQueueItem(rang) },
                        onRemove = { actions.onRemoveQueueItem(rang) },
                    )
                }
            }
        }

        if (sections.current >= 0) {
            item(key = "en-cours") {
                SectionLabel("EN COURS", accent = true)
                // Liée à l'occurrence qui joue : un menu ouvert sur un morceau se
                // ferme quand le suivant commence, au lieu de retirer celui-ci.
                key(cles[sections.current]) {
                    CurrentRow(
                        track = state.queue[sections.current],
                        status = currentRowStatus(state),
                        onRemove = { actions.onRemoveQueueItem(sections.current) },
                    )
                }
                HorizontalDivider(
                    color = WaveFlowTheme.colors.hairline,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }

        item(key = "a-suivre") {
            SectionLabel(
                text = "À SUIVRE",
                supporting = upcomingNote(state, aVenir.size),
            )
        }
        items(aVenir, key = { "suite-" + cles[it] }) { rang ->
            val position = aVenir.indexOf(rang)
            val enMain = glissement.held == rang
            QueueRow(
                track = state.queue[rang],
                previous = false,
                onPlay = { glissement.ifSettled { actions.onPlayQueueItem(rang) } },
                onRemove = { glissement.ifSettled { actions.onRemoveQueueItem(rang) } },
                onMoveUp = if (deplacable && position > 0) ({ actions.onMoveQueueItem(rang, rang - 1) }) else null,
                onMoveDown = if (deplacable && position < aVenir.lastIndex) {
                    { actions.onMoveQueueItem(rang, rang + 1) }
                } else {
                    null
                },
                handle = Modifier.dragHandle(rang, glissement, liste, actions.onMoveQueueItem).takeIf { reordonnable },
                modifier = Modifier
                    .zIndex(if (enMain) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (enMain) glissement.offset else 0f
                        shadowElevation = if (enMain) 8.dp.toPx() else 0f
                    }
                    // Seule la ligne en main se lève ; les autres restent sur la feuille.
                    .background(if (enMain) WaveFlowTheme.colors.raised else Color.Transparent),
            )
        }
        if (aVenir.isEmpty()) item(key = "fin") { QueueEnd(state) }
        item(key = "pied") { Spacer(Modifier.height(24.dp)) }
    }
}

/**
 * La feuille de la file, **ouverte déployée**. Une feuille à mi-hauteur laissait
 * le pied de la liste hors de l'écran, sous la barre du système : faire défiler
 * la liste n'y menait pas, il fallait d'abord tirer la feuille. La couleur est
 * celle des feuilles de l'application (`WaveFlowSheet`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    state: PlayerUiState,
    actions: NowPlayingActions,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            // Sans mi-hauteur : la feuille s'ouvre déployée, le pied de la file au-dessus de la barre système.
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        PlayQueue(
            state = state,
            actions = actions,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(QUEUE_SHEET_SHARE),
        )
    }
}

/**
 * La liste de la file se nomme pour les parcours de mesure (module
 * `benchmark`) : sous le lecteur, la liste de la page reste dans l'arbre
 * d'accessibilité, plus haute, et rien d'autre dans chaque ligne ne la désigne
 * — ses actions sont celles du lecteur d'écran, que UiAutomator ne lit pas.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.queueListId(): Modifier = semantics { testTagsAsResourceId = true }.testTag(QUEUE_LIST_ID)

/** L'identifiant de la liste de la file, que lit `Parcours.kt` du module de mesure. */
private const val QUEUE_LIST_ID = "file-d-attente"

/** La hauteur de la feuille de la file, en part de la fenêtre. */
private const val QUEUE_SHEET_SHARE = 0.85f

/**
 * Le glissement d'une ligne à suivre : l'ordre affiché ([order]), la ligne en
 * main ([held]) et son décalage sous le doigt ([offset]). La file ne bouge
 * qu'au lâcher, d'un seul déplacement.
 *
 * Un glissement par file publiée : tant que l'ordre affiché n'est pas celui de
 * la file ([reordered]), aucune autre ligne ne se prend. Le geste se
 * calculerait sur des rangs que le lecteur n'a pas encore déplacés.
 */
@Stable
private class QueueDrag(
    private val upcoming: List<Int>,
    private val keys: List<String>,
    private val queue: List<PlayingTrack>,
) {
    /** Le rang de chaque ligne à suivre, par sa clé : une fois par glissement, pas à chaque mouvement. */
    private val rangs = upcoming.associateBy { "suite-" + keys[it] }

    var order by mutableStateOf(upcoming)
        private set
    var held by mutableStateOf<Int?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    /** Le lâcher qu'une mise en page en retard fait attendre ([release]) : où envoyer le déplacement. */
    private var pendingRelease: ((Int, Int) -> Unit)? = null

    /**
     * L'ordre affiché n'est pas celui de la file publiée : pendant un
     * glissement qui a déjà échangé des places, puis du lâcher jusqu'à ce que
     * le lecteur publie la file déplacée. Les rangs de la file ne disent plus
     * alors la place d'une ligne à l'écran.
     */
    val reordered: Boolean
        get() = order != upcoming

    /**
     * Lire et Retirer visent un rang de la file publiée. Un déplacement
     * accepté, le contrôleur l'a déjà fait : jusqu'à ce que la file déplacée
     * arrive, ce rang désignerait un autre morceau. Lu à l'appui, l'ordre en
     * attente rend [action] sans effet.
     */
    fun ifSettled(action: () -> Unit) {
        if (!reordered) action()
    }

    fun start(rang: Int) {
        if (held != null || reordered) return
        held = rang
        offset = 0f
    }

    fun drag(rang: Int, dy: Float, liste: LazyListState) {
        // Un geste refusé par [start] ne déplace rien ; un doigt reposé sur
        // la poignée pendant qu'un lâcher attend sa mesure non plus.
        if (held != rang || pendingRelease != null) return
        carry(rang, dy, liste)
    }

    /** Porte la ligne en main de [dy], et lui fait prendre la place de la ligne que son centre atteint. */
    private fun carry(rang: Int, dy: Float, liste: LazyListState) {
        offset += dy
        swapTarget(liste, rang, offset, order, rangs)?.let { (place, rendu) ->
            // La liste garde en place sa première ligne visible, par sa clé :
            // si c'est la ligne tenue ou celle qu'elle remplace, elle suivrait
            // la permutation et la ligne sauterait sous le doigt. Ancrée par
            // rang, elle ne bouge pas ; seul [rendu] replace la ligne tenue.
            liste.requestScrollToItem(liste.firstVisibleItemIndex, liste.firstVisibleItemScrollOffset)
            order = order.moved(rang, place)
            offset += rendu
        }
    }

    /**
     * Fait défiler [liste], une image après l'autre, tant que [rang] est en
     * main près d'un bord et que la liste peut encore aller de ce côté. Ce que
     * la liste a défilé est rendu au décalage : la ligne reste sous le doigt,
     * et les lignes qui défilent passent sous elle comme si on la glissait.
     */
    suspend fun scrollAtEdge(liste: LazyListState, rang: Int, bord: Float, vitesseMax: Float) {
        while (held == rang && pendingRelease == null) {
            withFrameNanos { }
            // Lâchée pendant l'attente de l'image : plus rien à défiler, et
            // l'ordre envoyé au lecteur ne doit plus bouger.
            if (held != rang || pendingRelease != null) return
            val v = edgeSpeed(liste, rang, bord, vitesseMax)
            if (v == 0f) return
            val fait = liste.scrollBy(v)
            if (fait == 0f) return
            drag(rang, fait, liste)
        }
    }

    /**
     * La vitesse du défilement, en pixels par image : nulle loin des bords,
     * jusqu'à [vitesseMax] quand la ligne en main touche un bord (à moins de
     * [bord] pixels), d'autant plus forte qu'elle en est près. Négative vers le
     * haut.
     */
    fun edgeSpeed(liste: LazyListState, rang: Int, bord: Float, vitesseMax: Float): Float {
        val info = liste.layoutInfo
        val moi = info.visibleItemsInfo.firstOrNull { it.key == "suite-" + keys[rang] } ?: return 0f
        val haut = moi.offset + offset
        val bas = haut + moi.size
        val debut = info.viewportStartOffset.toFloat()
        val fin = (info.viewportEndOffset - info.afterContentPadding).toFloat()
        return when {
            bas > fin - bord -> vitesseMax * ((bas - fin + bord) / bord).coerceAtMost(1f)
            haut < debut + bord -> -vitesseMax * ((debut + bord - haut) / bord).coerceAtMost(1f)
            else -> 0f
        }
    }

    /**
     * Lâchée à une autre place : le déplacement à envoyer au lecteur. L'ordre
     * affiché tient jusqu'à ce que le lecteur publie la file déplacée, qui le
     * remplace — sauf quand le déplacement ne change pas la file (un titre
     * passé par-dessus une autre occurrence de lui-même) : aucune file nouvelle
     * ne viendrait, et les lignes garderaient les rangs d'avant. L'ordre revient
     * alors à celui de la file, qui se lit à l'identique.
     */
    private fun end(rang: Int, onMove: (Int, Int) -> Unit) {
        if (held != rang) return
        val depart = upcoming.indexOf(rang)
        val arrivee = order.indexOf(rang)
        if (depart >= 0 && arrivee >= 0 && depart != arrivee) {
            val vers = upcoming[arrivee]
            if (queue.indices.toList().moved(rang, vers).map { queue[it] } == queue) order = upcoming
            onMove(rang, vers)
        }
        held = null
        offset = 0f
        pendingRelease = null
    }

    /**
     * Le doigt se lève. Un mouvement écarté sur une mise en page en retard
     * ([swapTarget]) n'a peut-être pas encore échangé sa place : envoyé tout
     * de suite, le déplacement s'arrêterait à l'échange d'avant. Le lâcher
     * attend donc une mise en page qui suit l'ordre affiché ([afterLayout]) ;
     * si elle le suit déjà, il part aussitôt. D'ici là la ligne reste tenue :
     * aucune autre ne se prend.
     */
    fun release(rang: Int, liste: LazyListState, onMove: (Int, Int) -> Unit) {
        if (held != rang) return
        pendingRelease = onMove
        afterLayout(rang, liste)
    }

    /**
     * Sur une mise en page de [liste] qui suit l'ordre affiché, la ligne en
     * main fait l'échange qu'un mouvement avait remis, même si le doigt ne
     * bouge plus ; puis un lâcher qui attendait part ([release]).
     */
    fun afterLayout(rang: Int, liste: LazyListState) {
        if (held != rang || !laidOutAs(liste, order, rangs)) return
        carry(rang, 0f, liste)
        pendingRelease?.let { end(rang, it) }
    }

    fun cancel(rang: Int) {
        // Un geste refusé n'efface pas l'ordre qu'un déplacement attend. Un
        // lâcher qui attendait sa mesure est abandonné : rien n'est envoyé.
        if (held != rang) return
        order = upcoming
        held = null
        offset = 0f
        pendingRelease = null
    }

    /**
     * Attend, après un lâcher, la file déplacée. Le lecteur peut ignorer le
     * déplacement : un `MediaController` déconnecté (service tué) l'écarte
     * sans rien publier. Aucune file ne vient alors, rien ne recrée ce
     * glissement, et l'écran garderait un ordre faux, aux poignées inertes et
     * sans « Monter ». Passé [attente], l'ordre revient à celui de la file
     * publiée. Une file publiée plus tard remplace ce glissement, et l'écran
     * la montre.
     */
    suspend fun awaitMovedQueue(attente: Duration) {
        snapshotFlow { held == null && reordered }
            .collectLatest { enAttente ->
                if (enAttente) {
                    delay(attente)
                    order = upcoming
                }
            }
    }
}

/**
 * Un mouvement lu sur une mise en page en retard n'échange rien
 * ([swapTarget]) : à chaque mesure, la ligne en main reprend l'échange, et un
 * lâcher qui l'attendait part ([QueueDrag.afterLayout]).
 */
@Composable
private fun SwapAfterLayout(glissement: QueueDrag, liste: LazyListState) {
    LaunchedEffect(glissement, liste) {
        snapshotFlow { glissement.held?.let { it to liste.layoutInfo } }
            .collect { tenue -> if (tenue != null) glissement.afterLayout(tenue.first, liste) }
    }
}

/** Lève l'attente d'une file déplacée que le lecteur ne publie pas ([QueueDrag.awaitMovedQueue]). */
@Composable
private fun AwaitMovedQueue(glissement: QueueDrag) {
    LaunchedEffect(glissement) { glissement.awaitMovedQueue(QUEUE_MOVE_WAIT) }
}

/**
 * Tenue près d'un bord, la ligne en main fait défiler la liste : la file se
 * réordonne au-delà de ce qu'on voit, en un seul geste. Loin des bords, aucune
 * image n'est demandée.
 */
@Composable
private fun ScrollAtEdges(glissement: QueueDrag, liste: LazyListState) {
    val densite = LocalDensity.current
    val bord = with(densite) { QUEUE_EDGE_ZONE.toPx() }
    val vitesse = with(densite) { QUEUE_EDGE_SPEED.toPx() }
    LaunchedEffect(glissement, liste, bord, vitesse) {
        // Le bord visé fait partie de la valeur : une ligne portée d'un bord à
        // l'autre en une seule image ne passe par aucune valeur nulle, et le
        // défilement arrêté au bout de la liste ne repartirait pas vers
        // l'autre bord.
        snapshotFlow {
            glissement.held?.let { rang ->
                val v = glissement.edgeSpeed(liste, rang, bord, vitesse)
                if (v == 0f) null else rang to (v > 0f)
            }
        }.collectLatest { tenue -> if (tenue != null) glissement.scrollAtEdge(liste, tenue.first, bord, vitesse) }
    }
}

/**
 * La poignée d'une ligne à suivre : elle la prend, la glisse, la lâche.
 *
 * Le geste peut aussi mourir en route : la poignée quitte la composition (la
 * ligne sort de la liste, l'aléatoire s'allume et retire les poignées) ou sa
 * clé change. `detectDragGestures` (foundation 1.13) n'appelle
 * `onDragCancel` que sur un événement d'annulation : Compose en envoie un à
 * une poignée qui quitte la composition, mais l'annulation du coroutine
 * elle-même n'appelle rien. Le `finally` relâche donc la ligne tenue dans
 * tous les cas ; sans l'un ni l'autre, [QueueDrag.held] resterait posé et plus
 * aucune poignée ne répondrait jusqu'au prochain changement de file. Il ne
 * touche qu'à la ligne de ce geste : l'ordre qu'un déplacement déjà envoyé
 * attend reste. Un lâcher qui attend encore sa mesure ([QueueDrag.release])
 * est abandonné avec le geste : rien n'est envoyé, la ligne revient à sa
 * place. Non éprouvé : cette attente ne dure qu'une image.
 */
private fun Modifier.dragHandle(
    rang: Int,
    glissement: QueueDrag,
    liste: LazyListState,
    onMove: (Int, Int) -> Unit,
): Modifier = pointerInput(rang, glissement) {
    try {
        detectDragGestures(
            onDragStart = { glissement.start(rang) },
            onDrag = { change, delta ->
                change.consume()
                glissement.drag(rang, delta.y, liste)
            },
            onDragEnd = { glissement.release(rang, liste, onMove) },
            onDragCancel = { glissement.cancel(rang) },
        )
    } finally {
        glissement.cancel(rang)
    }
}

/**
 * La ligne sous laquelle passe le centre de la ligne glissée, et ce qu'il faut
 * rendre au décalage pour qu'elle reste sous le doigt une fois la place
 * échangée ; nul tant que le centre reste sur sa propre ligne, ou que la
 * mise en page ne suit pas encore [aVenir].
 */
private fun swapTarget(
    liste: LazyListState,
    rang: Int,
    decalage: Float,
    aVenir: List<Int>,
    rangs: Map<String, Int>,
): Pair<Int, Float>? {
    val visibles = liste.layoutInfo.visibleItemsInfo
    // Un échange n'est mesuré qu'à l'image suivante. D'ici là, les positions
    // disent l'ordre d'avant, et un second mouvement dans la même image (un
    // défilement au bord, un événement de plus) y lirait la mauvaise ligne :
    // la ligne en main reviendrait d'où elle part. Il attend la mesure
    // ([SwapAfterLayout]), le décalage cumulé garde où est le doigt.
    if (!laidOutAs(liste, aVenir, rangs)) return null
    val suite = visibles.filter { it.key in rangs }
    val moi = suite.firstOrNull { rangs[it.key] == rang } ?: return null
    // Un doigt au-delà des lignes visibles (plusieurs mouvements cumulés, ou
    // sous le bas de la liste) vise la dernière, ou la première : sans quoi
    // le centre ne passerait sur aucune ligne, et la ligne en main resterait
    // à sa place pendant que la liste défile.
    val centre = (moi.offset + decalage + moi.size / 2f)
        .coerceIn(suite.first().offset + 1f, suite.last().let { it.offset + it.size - 1f })
    val cible = suite.firstOrNull { info ->
        info.key != moi.key && centre > info.offset && centre < info.offset + info.size
    }
    return cible?.let { aVenir.indexOf(rangs.getValue(it.key as String)) to (moi.offset - it.offset).toFloat() }
}

/** Les lignes à suivre que [liste] montre sont-elles rangées comme [aVenir] ? */
private fun laidOutAs(liste: LazyListState, aVenir: List<Int>, rangs: Map<String, Int>): Boolean {
    val vus = liste.layoutInfo.visibleItemsInfo.mapNotNull { rangs[it.key] }
    val ensemble = vus.toHashSet()
    return aVenir.filter { it in ensemble } == vus
}

/**
 * La clé de chaque morceau de la file : son identifiant, et son rang parmi les
 * morceaux de même identifiant (une file peut tenir deux fois le même titre).
 * Elle ne dépend pas de la place : un morceau déplacé garde la sienne. Les
 * occurrences d'un titre présent plusieurs fois, que rien ne distingue,
 * prennent une génération nouvelle à chaque déplacement ([QueueKeyTracker]).
 *
 * @param generations pour un identifiant, combien de fois son nombre
 *   d'occurrences ou leurs places ont changé ([QueueKeyTracker]) ; absent,
 *   zéro.
 */
internal fun queueKeys(queue: List<PlayingTrack>, generations: Map<String, Int> = emptyMap()): List<String> {
    val vus = HashMap<String, Int>()
    return queue.map { piste ->
        val n = vus.getOrDefault(piste.mediaId, 0)
        vus[piste.mediaId] = n + 1
        when (val generation = generations[piste.mediaId] ?: 0) {
            0 -> "${piste.mediaId}#$n"
            else -> "${piste.mediaId}~$generation#$n"
        }
    }
}

/**
 * Les clés de la file d'une version à l'autre. Le rang parmi les occurrences
 * d'un titre ne dit pas laquelle est partie quand leur nombre change : dans
 * `[A, X, X, B]`, retirer le premier X ferait passer `X#0` au second, et un
 * menu ouvert ou un geste commencé sur l'un finirait sur l'autre. Quand le
 * nombre d'occurrences d'un titre change, toutes ses clés changent donc : ce
 * qui tenait à l'une d'elles se referme. Les autres titres gardent les leurs,
 * et une file égale à la précédente (un tic, une timeline relue) aussi.
 *
 * Les occurrences d'un titre présent au moins deux fois ne se distinguent pas
 * non plus quand elles changent de place : une occurrence passée par-dessus
 * une autre prendrait sa clé, et un menu ouvert sur l'une passerait à l'autre,
 * prêt à agir sur la mauvaise. Dès que les places de ses occurrences changent,
 * leurs clés changent donc aussi : ce qui tenait à l'une d'elles se referme,
 * même quand elles ne se sont pas croisées, ce que la file seule ne dit pas.
 * Pour un tel titre, le lecteur d'écran ne suit plus la ligne après « Monter »
 * ou « Descendre ». Un titre présent une seule fois garde sa clé quand il se
 * déplace, et ce suivi avec. Une identité propre à chaque occurrence dans la
 * file lèverait cette limite (#137).
 */
internal class QueueKeyTracker {
    private var derniere: List<PlayingTrack>? = null
    private var places: Map<String, List<Int>> = emptyMap()
    private val generations = HashMap<String, Int>()
    private var cles: List<String> = emptyList()

    fun keysOf(queue: List<PlayingTrack>): List<String> {
        if (queue == derniere) return cles
        val nouvelles = queue.indices.groupBy { queue[it].mediaId }
        if (derniere != null) {
            for (id in nouvelles.keys + places.keys) {
                val avant = places[id].orEmpty()
                val apres = nouvelles[id].orEmpty()
                // Un nombre qui change, ou des doublons qui changent de place.
                val change = avant.size != apres.size || (apres.size > 1 && avant != apres)
                if (change) generations[id] = (generations[id] ?: 0) + 1
            }
        }
        derniere = queue
        places = nouvelles
        cles = queueKeys(queue, generations)
        return cles
    }
}

/** Les clés de la file ([QueueKeyTracker]), suivies d'une version à l'autre. */
@Composable
internal fun rememberQueueKeys(queue: List<PlayingTrack>): List<String> {
    val suivi = remember { QueueKeyTracker() }
    return remember(queue) { suivi.keysOf(queue) }
}

/**
 * L'occurrence qui joue : la clé ([rememberQueueKeys]) du morceau à sa place
 * dans la file, son identifiant s'il n'y est pas. Un même titre deux fois de
 * suite dans la file a deux occurrences : un glissement du sillage commencé sur
 * l'une ne finit pas dans l'autre, même quand l'une est retirée pendant le
 * geste. Un tic de position ne la change pas.
 */
@Composable
internal fun rememberPlayingOccurrence(state: PlayerUiState, track: PlayingTrack): String {
    val cles = rememberQueueKeys(state.queue)
    return cles.getOrNull(state.queueIndex) ?: track.mediaId
}

/** Plus rien à suivre : la fin de la file, ou son recommencement. */
@Composable
private fun QueueEnd(state: PlayerUiState) {
    Text(
        queueEndNote(state.repeatMode),
        style = MaterialTheme.typography.bodyMedium,
        color = WaveFlowTheme.colors.ink2,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

/** [element] déplacé à la position [to] de la liste. */
internal fun <T> List<T>.moved(element: T, to: Int): List<T> {
    val reste = this - element
    return reste.toMutableList().apply { add(to.coerceIn(0, reste.size), element) }
}

@Composable
private fun QueueHeader(state: PlayerUiState, sections: QueueSections) {
    val colors = WaveFlowTheme.colors
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
        Text(
            "File d'attente",
            style = MaterialTheme.typography.headlineSmall,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        WaveMark(color = colors.accent, modifier = Modifier.size(28.dp, 7.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            queueHeaderCount(state.queue.size, sections.upcoming.size),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
        )
    }
}

@Composable
private fun PreviousToggle(count: Int, open: Boolean, onToggle: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = if (open) "Replier" else "Déplier", onClick = onToggle)
            .semantics { stateDescription = if (open) "Déplié" else "Replié" }
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "PRÉCÉDENTS · $count",
            style = MaterialTheme.typography.labelSmall,
            color = colors.ink3,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Icon(
            if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = colors.ink3,
        )
    }
}

@Composable
private fun SectionLabel(text: String, accent: Boolean = false, supporting: String? = null) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (accent) colors.accent else colors.ink3,
            modifier = Modifier.semantics { heading() },
        )
        if (supporting != null) {
            Spacer(Modifier.width(8.dp))
            Text(supporting, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        }
    }
}

/**
 * Ce que la ligne du morceau en cours dit de lui : en lecture (ou en
 * chargement pour jouer, [playingOrStarting]), écoute terminée au bout de la file, en pause sinon — les mots
 * de [playbackLabel].
 */
internal fun currentRowStatus(state: PlayerUiState): String = when {
    playingOrStarting(state) -> "En lecture"
    playbackFinished(state) -> "Écoute terminée"
    else -> "En pause"
}

/**
 * Ce qui joue : la pochette sous l'onde de WaveFlow, le titre à l'accent.
 *
 * Elle se retire comme les autres — par un appui long, ou par l'action
 * « Retirer de la file » du lecteur d'écran —, sans s'y déplacer : seul « À
 * suivre » se réordonne. Sans cela, un morceau seul dans sa file n'en sortait
 * plus. Un appui simple ne fait rien : le morceau joue déjà. Au clavier, elle
 * prend le focus, et la touche Menu ou Maj+F10 ouvre son menu ([menuKeys]).
 */
@Composable
private fun CurrentRow(track: PlayingTrack, status: String, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val focus = remember { MutableInteractionSource() }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .pointerInput(Unit) { detectTapGestures(onLongPress = { menu = true }) }
                .menuKeys { menu = true }
                .focusable(interactionSource = focus)
                .indication(focus, LocalIndication.current)
                // Fusionnée : le titre et son état se lisent ensemble, sur la ligne.
                .semantics(mergeDescendants = true) {
                    stateDescription = status
                    onLongClick(label = "Options") {
                        menu = true
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction("Retirer de la file") {
                            onRemove()
                            true
                        },
                    )
                }
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            CurrentRowContent(track)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Retirer de la file") },
                onClick = {
                    menu = false
                    onRemove()
                },
            )
        }
    }
}

/** La pochette voilée sous l'onde, puis le titre et l'artiste de la ligne en cours. */
@Composable
private fun RowScope.CurrentRowContent(track: PlayingTrack) {
    val colors = WaveFlowTheme.colors
    Box(Modifier.size(ROW_THUMB).clip(WaveFlowTheme.shapes.thumbnail), contentAlignment = Alignment.Center) {
        Artwork(track.artworkUri, seed = track.album ?: track.title, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(colors.canvas.copy(alpha = CURRENT_SCRIM)))
        WaveFlowSymbol(playing = false, color = colors.accent, modifier = Modifier.size(20.dp))
    }
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        Text(
            track.title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.artist.orUnknownArtist(),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Une ligne de la file : un appui la joue, un appui long ouvre son menu, la
 * poignée (hors aléatoire) la déplace. Les déplacements et le retrait sont
 * aussi des actions de la ligne pour le lecteur d'écran. Au clavier, la ligne
 * a le focus, Entrée la joue, et la touche Menu ou Maj+F10 ouvre le menu de
 * l'appui long ([menuKeys]). Ce menu, le même au doigt et au clavier, porte
 * « Monter » et « Descendre » quand la ligne se déplace ([onMoveUp],
 * [onMoveDown] : ni en aléatoire, ni au bord, ni tant qu'un déplacement
 * attend sa file), aux mêmes conditions que les
 * actions du lecteur d'écran — les entrées que porte aussi le menu (⋮) d'une
 * ligne de playlist, qui s'ouvre, lui, par son bouton.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueRow(
    track: PlayingTrack,
    previous: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    handle: Modifier? = null,
) {
    val colors = WaveFlowTheme.colors
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .menuKeys { menu = true }
                .combinedClickable(
                    onClickLabel = "Lire maintenant",
                    onLongClickLabel = "Options",
                    onClick = onPlay,
                    onLongClick = { menu = true },
                )
                .semantics {
                    customActions = buildList {
                        onMoveUp?.let {
                            add(
                                CustomAccessibilityAction("Monter") {
                                    it()
                                    true
                                },
                            )
                        }
                        onMoveDown?.let {
                            add(
                                CustomAccessibilityAction("Descendre") {
                                    it()
                                    true
                                },
                            )
                        }
                        add(
                            CustomAccessibilityAction("Retirer de la file") {
                                onRemove()
                                true
                            },
                        )
                    }
                }
                .padding(start = 20.dp, end = if (handle != null) 4.dp else 20.dp, top = 6.dp, bottom = 6.dp)
                .graphicsLayer { alpha = if (previous) PREVIOUS_ALPHA else 1f },
        ) {
            Artwork(
                track.artworkUri,
                seed = track.album ?: track.title,
                modifier = Modifier.size(ROW_THUMB),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.artist.orUnknownArtist(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (handle != null) {
                // La poignée : une cible de 48 dp, sans libellé pour le lecteur
                // d'écran, qui a les actions « Monter » et « Descendre ».
                Box(Modifier.size(48.dp).then(handle), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = colors.ink3)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Lire maintenant") },
                onClick = {
                    menu = false
                    onPlay()
                },
            )
            onMoveUp?.let { monter ->
                DropdownMenuItem(
                    text = { Text("Monter") },
                    onClick = {
                        menu = false
                        monter()
                    },
                )
            }
            onMoveDown?.let { descendre ->
                DropdownMenuItem(
                    text = { Text("Descendre") },
                    onClick = {
                        menu = false
                        descendre()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Retirer de la file") },
                onClick = {
                    menu = false
                    onRemove()
                },
            )
        }
    }
}

/**
 * Au clavier, la touche Menu ou Maj+F10 ouvre le menu de la ligne qui a le
 * focus, comme l'appui long au doigt : sans elle, qui n'a ni écran tactile ni
 * lecteur d'écran ne pouvait plus ni retirer ni déplacer un morceau de la file.
 * La touche est prise à l'appui et au relâcher, le menu s'ouvre à l'appui.
 */
private fun Modifier.menuKeys(open: () -> Unit): Modifier = onKeyEvent { evenement ->
    val touche = evenement.key == Key.Menu || (evenement.key == Key.F10 && evenement.isShiftPressed)
    if (touche && evenement.type == KeyEventType.KeyDown) open()
    touche
}

private const val PREVIOUS_ALPHA = 0.55f
private const val CURRENT_SCRIM = 0.45f

/** La bande, près d'un bord de la file, où la ligne en main la fait défiler. */
private val QUEUE_EDGE_ZONE = 64.dp

/** Le défilement le plus rapide, par image, la ligne tout contre le bord. */
private val QUEUE_EDGE_SPEED = 12.dp

/**
 * Combien de temps l'ordre lâché attend la file déplacée. Un déplacement
 * accepté se publie dès que le lecteur l'a fait ; passé ce délai sans file
 * nouvelle, on le tient pour ignoré.
 */
private val QUEUE_MOVE_WAIT = 2.seconds

/** La hauteur d'une ligne de la file, et sa vignette. */
private val ROW_HEIGHT = 56.dp
private val ROW_THUMB = 44.dp
