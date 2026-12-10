package app.waveflow.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/**
 * Décide quand signaler au serveur la piste en cours d'écoute
 * (`docs/ecoutes-vers-le-serveur.md`, N14 à N18).
 *
 * Une fois par piste, quand elle commence à jouer : une piste posée pendant
 * la pause attend la reprise, et la reprise d'une piste déjà signalée ne
 * renvoie rien (N17). Une piste qui commence annule le signal de la
 * précédente encore en vol, et le sien n'est lancé qu'une fois cette
 * annulation faite (N18). Il attend tous les signaux encore en vol, et non le
 * dernier seul : un signal annulé pendant qu'il attend son prédécesseur finit
 * aussitôt, et le suivant partirait sinon avant ce prédécesseur.
 *
 * Appelé par la boucle du lecteur, qui seule lit et écrit son état.
 *
 * @param signaler envoie le signal de la piste, sous le compte noté à son
 *   début ; ne lève pas pour un échec du serveur, qu'il journalise (N16).
 */
internal class SignalEnCours(
    private val scope: CoroutineScope,
    private val signaler: suspend (mediaId: String, compteDeLaPiste: String?) -> Unit,
) {

    /** La piste commencée et pas encore signalée, avec le compte de son début. */
    private var aSignaler: PisteCommencee? = null

    /** Les signaux lancés et pas encore finis, annulation comprise. */
    private val envois = mutableListOf<Job>()

    /**
     * La piste [mediaId] commence, sous [compteDeLaPiste]. Elle est signalée
     * tout de suite si le lecteur joue déjà ([enLecture]), sinon à sa
     * première lecture. `null` : plus aucune piste, rien à signaler.
     */
    fun pisteCommencee(mediaId: String?, compteDeLaPiste: String?, enLecture: Boolean) {
        aSignaler = mediaId?.let { PisteCommencee(it, compteDeLaPiste) }
        // Le signal de la piste quittée est périmé, même si celle-ci n'en
        // envoie pas : une piste de l'appareil ne remplace rien sur le serveur.
        envois.forEach { it.cancel() }
        if (enLecture) signalerSiAttendu()
    }

    /** Le lecteur joue, ou s'arrête : la piste commencée part à sa première lecture. */
    fun lectureChangee(enLecture: Boolean) {
        if (enLecture) signalerSiAttendu()
    }

    private fun signalerSiAttendu() {
        val piste = aSignaler ?: return
        aSignaler = null
        envois.removeAll { it.isCompleted }
        val precedents = envois.toList()
        envois += scope.launch {
            precedents.forEach { it.cancelAndJoin() }
            signaler(piste.mediaId, piste.compte)
        }
    }

    private class PisteCommencee(val mediaId: String, val compte: String?)
}
