package app.waveflow.ui.horsligne

import app.waveflow.model.RemoteSong

/** Ce que fait la page « Musique gardée ». Chaque geste reçoit le compte que la page montrait. */
@Suppress("LongParameterList") // Un rappel par geste de la page.
internal class ActionsDeLaMusiqueGardee(
    val onBack: () -> Unit,
    val onOuvrir: (CibleGardee) -> Unit,
    val onLire: (queue: List<RemoteSong>, index: Int) -> Unit,
    val onRetirer: (compte: String, CibleGardee) -> Unit,
    val onRetirerTout: (compte: String) -> Unit,
    val onEffacerLesAutres: (ouvert: String?) -> Unit,
    val onReessayer: (compte: String, pistes: Collection<String>) -> Unit,
    val onPause: (Boolean) -> Unit,
    val onContinuer: (compte: String) -> Unit,
    val onToujoursSurMobiles: (Boolean) -> Unit,
    val onLimiter: (Long?) -> Unit,
)
