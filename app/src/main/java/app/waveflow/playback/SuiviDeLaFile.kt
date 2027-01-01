package app.waveflow.playback

import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.waveflow.data.remote.Ecriture
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.data.remote.TITRES_MAX
import app.waveflow.data.remote.fileDeLecture
import app.waveflow.suggestion.pisteDuServeurDe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * La file du lecteur telle qu'elle part vers le serveur
 * (`docs/playlists-du-serveur.md`, PL24 à PL26) : les titres dans l'ordre du
 * lecteur, le titre en cours et sa position, ou `null` si la file n'est pas
 * faite que de titres du serveur, ou qu'elle est trop longue. Vide, elle
 * part vide : le serveur oublie la sienne.
 */
internal fun fileDuLecteur(mediaIds: List<String>, indexCourant: Int, positionMs: Long, client: String): Ecriture? {
    if (mediaIds.size > TITRES_MAX) return null
    val titres = mediaIds.map { pisteDuServeurDe(it) ?: return null }
    return Ecriture.fileDeLecture(titres, titres.getOrNull(indexCourant), positionMs, client)
}

/**
 * Envoie la file du lecteur au serveur quand la piste change, quand la
 * lecture se met en pause et quand le service s'arrête ([arreter]) : jamais
 * sur une minuterie, ni à chaque saut (PL24).
 *
 * La file part sous le compte ouvert quand la piste en cours a commencé (N3),
 * avec l'époque de ce compte à cet instant (D8 bis) ; sans compte, rien ne
 * part. Le lecteur est l'enveloppe : la position est logique (R16).
 *
 * @param envoyer met la file en file d'écriture sous un compte et une époque.
 * @param portee celle de l'application : l'envoi de l'arrêt survit au service.
 */
internal class SuiviDeLaFile(
    private val player: Player,
    private val compteOuvert: () -> String?,
    private val epoque: (String) -> Int,
    private val client: String,
    private val portee: CoroutineScope,
    private val envoyer: suspend (compte: String, epoque: Int, ecriture: Ecriture) -> Boolean,
) : Player.Listener {

    /** Le compte de la piste en cours, et son époque, lus quand elle a commencé. */
    private var compte: Pair<String, Int>? = null

    /** Le dernier envoi lancé : le suivant l'attend, la file la plus récente part en dernier. */
    private var dernier: Job? = null

    /**
     * Le compte et l'époque de la dernière file non vide que la file
     * d'écritures a acceptée : vidée, la file part vide sous eux, et sous eux
     * seuls. Une file que le serveur ne peut pas garder (un titre de
     * l'appareil) l'oublie : elle n'est plus la sienne, et la vider n'efface
     * rien. Lu et écrit dans la chaîne des envois seulement, une étape après
     * l'autre.
     */
    @Volatile
    private var envoiNonVide: Pair<String, Int>? = null

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem == null && player.mediaItemCount == 0) vider()
        val ouvert = compteOuvert()?.takeIf { it != EnvoiDesEcoutes.SANS_COMPTE }
        compte = if (mediaItem != null && ouvert != null) ouvert to epoque(ouvert) else null
        if (mediaItem != null) envoyerLaFile()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) envoyerLaFile()
    }

    /**
     * Le compte de la file s'est fermé, et ses titres en sortent, celui qui joue
     * une fois fini (HO35 de `docs/hors-ligne.md`) : ni ce qui en reste, ni son
     * vidage, ne remplacent la file qu'il garde sur le serveur.
     */
    fun oublierLeCompte() {
        compte = null
        enchainer { envoiNonVide = null }
    }

    /** Le service s'arrête : la file part une dernière fois, avec sa position. */
    fun arreter() {
        envoyerLaFile()
    }

    /**
     * Vidée, la file part vide sous le compte de la dernière file acceptée,
     * sans quoi le serveur proposerait encore l'ancienne ailleurs. Dans la
     * chaîne : une file encore en route est acceptée, ou refusée, d'abord. Le
     * droit d'effacer ne se perd qu'à l'acceptation du vidage : refusé, il se
     * réessaie au prochain événement de la file vide (pause, arrêt).
     *
     * La file d'écritures dit si l'écriture que le vidage remplace a été
     * essayée : jamais partie, et sans autre file encore à remettre, elle
     * sort avec le vidage, et rien ne part. Le serveur n'a rien reçu de ce
     * téléphone que le vidage aurait à effacer, et la file qu'il garde, peut-
     * être laissée par un autre appareil, reste. Le vidage compte alors comme
     * accepté : le droit d'effacer se perd aussi.
     */
    private fun vider() = enchainer {
        val quiAvaitEnvoye = envoiNonVide ?: return@enchainer
        val vide = fileDuLecteur(emptyList(), 0, 0L, client) ?: return@enchainer
        if (envoyerSous(quiAvaitEnvoye, vide)) envoiNonVide = null
    }

    private fun envoyerLaFile() {
        val mediaIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        // Vide, la file n'a plus de piste en cours, ni de compte : elle passe
        // par le vidage, sous le compte de la dernière file acceptée.
        if (mediaIds.isEmpty()) {
            vider()
            return
        }
        val ecriture = fileDuLecteur(mediaIds, player.currentMediaItemIndex, player.currentPosition, client)
        if (ecriture == null) {
            enchainer { envoiNonVide = null } // Plus celle du serveur : la vider n'effacera rien.
            return
        }
        val quiEnvoie = compte ?: return
        enchainer {
            if (envoyerSous(quiEnvoie, ecriture)) envoiNonVide = quiEnvoie
        }
    }

    /** Lance [etape] après la précédente : la file la plus récente part en dernier. */
    private fun enchainer(etape: suspend () -> Unit) {
        val precedent = dernier
        dernier = portee.launch {
            precedent?.join()
            etape()
        }
    }

    /** Met [ecriture] en file sous [quiEnvoie] ; vrai si la file d'écritures l'a acceptée. */
    private suspend fun envoyerSous(quiEnvoie: Pair<String, Int>, ecriture: Ecriture): Boolean {
        val (compte, epoque) = quiEnvoie
        return try {
            envoyer(compte, epoque, ecriture).also { if (!it) Log.i(TAG, "File de lecture non mise en file") }
        } catch (annule: CancellationException) {
            throw annule
        } catch (panne: Exception) {
            // La lecture continue : une file non envoyée ne vaut pas une piste arrêtée.
            Log.w(TAG, "File de lecture non envoyée", panne)
            false
        }
    }

    private companion object {
        const val TAG = "SuiviDeLaFile"
    }
}
