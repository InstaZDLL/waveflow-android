package app.waveflow.ui.actualisation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** Le nom du geste, partout où il s'écrit ou se dit. */
internal const val ACTUALISER = "Actualiser"

/** Ce que fait le geste sur l'écran autour ; `null` là où il n'existe pas, ou n'aurait rien à relire. */
internal val LocalActualiser = compositionLocalOf<(() -> Unit)?> { null }

/** La voie du lecteur d'écran, qui ne tire pas une liste : « Actualiser » parmi les actions du titre de la page. */
@Composable
internal fun Modifier.actualisable(): Modifier {
    val actualiser = LocalActualiser.current ?: return this
    return semantics {
        customActions = listOf(
            CustomAccessibilityAction(ACTUALISER) {
                actualiser()
                true
            },
        )
    }
}

/**
 * « Tirer pour actualiser », branché sur [viewModel].
 *
 * @param possible faux quand [content] ne montre rien du serveur.
 * @param ensuite ce que cet écran relit de plus que les relèves du compte.
 */
@Composable
internal fun TirerPourActualiser(
    viewModel: ActualisationViewModel,
    possible: Boolean = true,
    ensuite: suspend (compte: String) -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val sessionOuverte by viewModel.possible.collectAsStateWithLifecycle()
    val etat by viewModel.etat.collectAsStateWithLifecycle()
    TirerPourActualiser(
        etat = etat,
        onActualiser = { viewModel.actualiser(ensuite) }.takeIf { possible && sessionOuverte },
        content = content,
    )
}

/**
 * Pose le geste au-dessus de [content], dont la liste défile. Sans
 * [onActualiser], ni geste ni indicateur ; l'arbre reste le même, et la liste
 * garde sa position quand une session s'ouvre ou se ferme.
 */
@Composable
internal fun TirerPourActualiser(
    etat: EtatDActualisation,
    onActualiser: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = onActualiser != null && etat == EtatDActualisation.EN_COURS,
        // Un doigt posé avant la fermeture de la session se lève encore après.
        onRefresh = { onActualiser?.invoke() },
        enabled = onActualiser != null,
        modifier = modifier.fillMaxSize(),
    ) {
        CompositionLocalProvider(LocalActualiser provides onActualiser) { content() }
        if (onActualiser != null) Annonce(etat)
    }
}

/**
 * Dit au lecteur d'écran le début et la fin, que l'indicateur ne fait que
 * montrer. Un échec se dit par son avis. Une actualisation finie avant que
 * l'écran s'ouvre ne s'y annonce pas.
 */
@Composable
private fun Annonce(etat: EtatDActualisation) {
    var suivie by remember { mutableStateOf(false) }
    LaunchedEffect(etat) {
        if (etat == EtatDActualisation.EN_COURS) {
            suivie = true
        } else {
            // Le temps de dire la fin ; ensuite, ce ne serait qu'un arrêt de plus sur la page.
            delay(DUREE_DE_L_ANNONCE)
            suivie = false
        }
    }
    if (etat != EtatDActualisation.EN_COURS && !(suivie && etat == EtatDActualisation.FAITE)) return
    Box(
        Modifier
            .size(1.dp)
            .semantics {
                contentDescription = if (etat == EtatDActualisation.EN_COURS) EN_COURS else FAITE
                liveRegion = LiveRegionMode.Polite
                traversalIndex = 1f
            },
    )
}

/** Dit, d'où qu'on soit, ce qu'une actualisation n'a pas pu faire. */
@Composable
internal fun EffetsDActualisation(viewModel: ActualisationViewModel, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(viewModel) {
        viewModel.avis.collect { snackbarHostState.showSnackbar(it) }
    }
}

internal const val EN_COURS = "Actualisation en cours"
internal const val FAITE = "Actualisé"
private val DUREE_DE_L_ANNONCE = 5.seconds
