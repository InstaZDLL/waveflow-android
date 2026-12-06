package app.waveflow.ui.player

import app.waveflow.playback.AbLoopState
import app.waveflow.ui.formatDuration

/**
 * Les bornes d'une boucle A-B, en part de la durée du morceau.
 *
 * @property start A.
 * @property end B, `null` tant qu'il n'est pas posé.
 */
data class LoopMarks(val start: Float, val end: Float?)

/**
 * Les bornes de [abLoop] à dessiner sur la progression de [mediaId], ou
 * `null` s'il n'y a rien à dessiner : pas de boucle, une durée inconnue, ou
 * une boucle posée sur un autre morceau — le service l'efface au changement
 * de piste, mais l'écran peut recevoir la nouvelle piste un tic avant.
 */
fun loopMarks(abLoop: AbLoopState, mediaId: String, durationMs: Long): LoopMarks? {
    if (durationMs <= 0L || abLoop.mediaId != mediaId) return null
    fun part(ms: Long) = (ms.toFloat() / durationMs).coerceIn(0f, 1f)
    return when (abLoop) {
        AbLoopState.Off -> null
        is AbLoopState.Started -> LoopMarks(part(abLoop.startMs), null)
        is AbLoopState.Armed -> LoopMarks(part(abLoop.startMs), part(abLoop.endMs))
    }
}

/**
 * [abLoop] s'il appartient à [mediaId], [AbLoopState.Off] sinon : le bouton de
 * la boucle ne s'allume pas pour celle du morceau précédent, pour la même
 * raison que [loopMarks] ne la dessine pas.
 */
fun loopOfTrack(abLoop: AbLoopState, mediaId: String): AbLoopState =
    if (abLoop.mediaId == mediaId) abLoop else AbLoopState.Off

/**
 * Les bornes posées de [boucle], dites au lecteur d'écran : le sillage les
 * dessine, et la pastille comme la feuille « Lecture » ne montrent que l'état.
 * Le sillage (Now Playing et le panneau), la pastille et la feuille les
 * disent. `null` sans boucle.
 */
fun loopBoundsDescription(boucle: AbLoopState): String? = when (boucle) {
    AbLoopState.Off -> null
    is AbLoopState.Started -> "A à ${formatDuration(boucle.startMs)}, B à poser"
    is AbLoopState.Armed -> "de ${formatDuration(boucle.startMs)} à ${formatDuration(boucle.endMs)}"
}
