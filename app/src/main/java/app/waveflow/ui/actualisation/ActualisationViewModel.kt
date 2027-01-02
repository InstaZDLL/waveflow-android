package app.waveflow.ui.actualisation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.Actualisation.Bilan
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Où en est « tirer pour actualiser ». */
enum class EtatDActualisation { REPOS, EN_COURS, FAITE }

/**
 * « Tirer pour actualiser », un seul état pour tous les écrans : le geste
 * relève tout le compte, et passer d'un écran à l'autre n'en lance pas un
 * second.
 *
 * @param possible une session est ouverte.
 * @param relever fait le travail, et ne rend la main qu'à sa fin ; son
 *   argument est ce que l'écran relit ensuite.
 */
class ActualisationViewModel(
    possible: Flow<Boolean>,
    private val relever: suspend (ensuite: suspend (compte: String) -> Unit) -> Bilan,
) : ViewModel() {

    val possible: StateFlow<Boolean> = possible.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _etat = MutableStateFlow(EtatDActualisation.REPOS)
    val etat: StateFlow<EtatDActualisation> = _etat.asStateFlow()

    private val _avis = Channel<String>(Channel.BUFFERED)

    /** Pourquoi une actualisation n'a pas tout fait. */
    val avis: Flow<String> = _avis.receiveAsFlow()

    /** Relève le compte ouvert ; rien si une actualisation se fait déjà. */
    fun actualiser(ensuite: suspend (compte: String) -> Unit = {}) {
        val avant = _etat.value
        if (avant == EtatDActualisation.EN_COURS || !_etat.compareAndSet(avant, EtatDActualisation.EN_COURS)) return
        viewModelScope.launch {
            var fin = EtatDActualisation.REPOS
            try {
                val bilan = relever(ensuite)
                if (bilan == Bilan.FAIT) fin = EtatDActualisation.FAITE
                avisDe(bilan)?.let { _avis.send(it) }
            } finally {
                _etat.value = fin
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp
                val actualisation = app.container.actualisation
                ActualisationViewModel(actualisation.possible, actualisation::actualiser)
            }
        }
    }
}

/** Ce que l'écran dit de [bilan] ; rien d'une réussite, ni d'un compte qu'on ne voit plus. */
internal fun avisDe(bilan: Bilan): String? = when (bilan) {
    Bilan.FAIT, Bilan.AUTRE_SESSION -> null
    Bilan.LA_SUITE_ATTEND -> "Catalogue du serveur en cours de lecture…"
    Bilan.SANS_RESEAU -> "Pas de réseau."
    Bilan.INJOIGNABLE -> "Serveur injoignable."
    Bilan.ECHEC -> "L'actualisation n'a pas abouti."
}
