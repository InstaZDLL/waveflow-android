package app.waveflow.ui.playlists

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.waveflow.model.Song
import app.waveflow.ui.theme.WaveFlowTheme
import kotlin.math.roundToInt

/**
 * Geste de déplacement en cours.
 *
 * `internal` plutôt que `private` : c'est la seule partie du glisser-déposer
 * qui soit du calcul pur, donc la seule vérifiable sans appareil. Le reste —
 * détection du geste, rendu — ne l'est pas.
 *
 * @property fromIndex rang au moment de la saisie, origine du calcul de
 *   destination — le rang courant, lui, bouge sous le doigt.
 * @property offset déplacement vertical cumulé depuis la saisie.
 * @property rowHeight hauteur mesurée de la ligne saisie, en pixels. Mesurée
 *   plutôt que supposée : elle dépend de la densité et de l'échelle de police.
 */
internal data class DragState(
    val songId: Long,
    val fromIndex: Int,
    val toIndex: Int,
    val offset: Float,
    val rowHeight: Float,
) {

    init {
        // [startDrag] l'assure déjà, mais le type est `internal` et donc
        // constructible ailleurs : une hauteur nulle rendrait le rang visé
        // infini, et une hauteur négative l'inverserait.
        require(rowHeight > 0f) { "hauteur de ligne invalide : $rowHeight" }
    }

    /** Reporte un delta vertical et en déduit le nouveau rang. */
    fun advance(deltaY: Float, lastIndex: Int): DragState {
        val moved = offset + deltaY
        val target = (fromIndex + (moved / rowHeight).roundToInt()).coerceIn(0, lastIndex)
        return copy(offset = moved, toIndex = target)
    }

    /**
     * Décalage visuel restant pour la ligne saisie.
     *
     * Le déplacement déjà absorbé par le changement de rang est retranché :
     * la ligne suit le doigt sans sauter d'une hauteur à chaque permutation.
     */
    fun translationFor(candidateId: Long): Float =
        if (candidateId == songId) offset - (toIndex - fromIndex) * rowHeight else 0f
}

/**
 * Ouvre un geste, ou renvoie `null` si la ligne n'est pas mesurable.
 *
 * Sans hauteur, la destination ne se calcule pas ; mieux vaut ignorer le
 * geste que déplacer au hasard.
 */
internal fun startDrag(songId: Long, songs: List<Song>, listState: LazyListState): DragState? {
    val index = songs.indexOfFirst { it.id == songId }
    if (index < 0) return null

    val height = listState.layoutInfo.visibleItemsInfo
        .firstOrNull { it.key == songId }
        ?.size
        ?.takeIf { it > 0 }
        ?.toFloat()
        ?: return null

    return DragState(songId, fromIndex = index, toIndex = index, offset = 0f, rowHeight = height)
}

/**
 * Un pas du geste : le geste avancé, et l'ordre affiché où la ligne saisie a
 * pris son nouveau rang — le même ordre si le rang n'a pas changé.
 */
internal data class DragStep<T>(val state: DragState, val order: List<T>)

/**
 * Avance le geste de [deltaY] sur l'ordre affiché [shown], dont [idOf] donne
 * l'identifiant de chaque ligne.
 *
 * Null quand la ligne saisie n'est plus au rang que le geste lui donne : la
 * base a changé l'ordre affiché sous le doigt (une écriture précédente, un
 * fichier disparu), et la page n'a pas encore abandonné le geste — elle le
 * fait après la composition qui montre le nouvel ordre, et un mouvement du
 * doigt peut arriver entre les deux. Les rangs du geste ne disent alors plus
 * rien : permuter déplacerait une autre ligne, ou tomberait au-delà du bout
 * d'une liste raccourcie. Le geste est à abandonner.
 */
internal fun <T> DragState.dragBy(deltaY: Float, shown: List<T>, idOf: (T) -> Long): DragStep<T>? {
    val saisie = shown.getOrNull(toIndex) ?: return null
    if (idOf(saisie) != songId) return null
    val next = advance(deltaY, shown.lastIndex)
    val order = if (next.toIndex == toIndex) shown else shown.moved(toIndex, next.toIndex)
    return DragStep(next, order)
}

/** Déplace l'élément de [from] vers [to] sans modifier la liste d'origine. */
internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

/**
 * La poignée d'une ligne, comme celles de la file du prototype : une cible de
 * 48 dp, l'icône dans la troisième encre — un doigt ne vise pas 24 dp.
 *
 * Sans libellé pour le lecteur d'écran : elle ne fait rien qu'il puisse
 * déclencher, et la ligne porte « Monter » et « Descendre », le même
 * déplacement en actions nommées.
 */
@Composable
internal fun DragHandle(modifier: Modifier = Modifier) {
    Box(contentAlignment = Alignment.Center, modifier = modifier.size(48.dp)) {
        Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = WaveFlowTheme.colors.ink3)
    }
}
