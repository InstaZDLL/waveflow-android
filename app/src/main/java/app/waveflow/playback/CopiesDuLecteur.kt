package app.waveflow.playback

import app.waveflow.data.remote.compteHache
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Les copies entières du compte ouvert (HO25 de `docs/hors-ligne.md`).
 *
 * @property compte haché, voir [compteHache] ; `null` sans session ouverte.
 * @property cles la clé de la copie, par identifiant de piste du serveur.
 */
internal data class CopiesGardees(val compte: String?, val cles: Map<String, String> = emptyMap())

/**
 * Ce que le lecteur sait des copies gardées, tenu à jour : une piste se marque à
 * l'entrée en file sans lire de base ni bloquer le fil principal.
 *
 * Tant que le contrôle du démarrage n'est pas fini, le moteur ne dit rien, et
 * les copies sont inconnues plutôt qu'absentes ([copies] nul). Une file posée à
 * ce moment-là l'attend, [attente] au plus ; au-delà ses pistes entrent depuis
 * le serveur, et celles qui n'ont pas commencé prennent leur copie quand le
 * contrôle finit ([PistesAVenir.marquer]).
 *
 * @param compteOuvert le compte de la session, en clair ; `null` sans session.
 * @param copiesDe les copies d'un compte, au fil de leurs changements ; rien
 *   tant qu'elles ne sont pas connues.
 */
internal class CopiesDuLecteur(
    private val sessionRelue: Flow<Boolean>,
    private val sessions: Flow<*>,
    private val compteOuvert: () -> String?,
    private val copiesDe: (compte: String) -> Flow<Map<String, String>>,
    private val portee: CoroutineScope,
    private val attente: Duration = ATTENTE,
) {
    private val etat = MutableStateFlow<CopiesGardees?>(null)

    /** Les copies connues ; `null` tant qu'aucune réponse n'est venue. */
    val copies: StateFlow<CopiesGardees?> get() = etat

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun tourner() {
        // Avant cela, la session se dit fermée sans qu'on en sache rien.
        val _ = sessionRelue.first { it }
        sessions.map { compteOuvert() }.distinctUntilChanged()
            .flatMapLatest { compte ->
                if (compte == null) {
                    flowOf(CopiesGardees(compte = null))
                } else {
                    val hache = compteHache(compte)
                    copiesDe(compte).map { CopiesGardees(hache, it) }
                }
            }
            .collect { etat.value = it }
    }

    /** Les copies du compte ouvert à l'instant ; aucune si elles ne sont pas connues. */
    fun aPresent(): CopiesGardees = connues() ?: CopiesGardees(compteOuvert()?.let(::compteHache))

    /**
     * Ce qu'une file prend en entrant : le compte ouvert et ses copies. Terminé
     * aussitôt en régime établi. Se termine toujours, même si [portee] tombe
     * avant.
     */
    fun aLEntree(): ListenableFuture<CopiesGardees> {
        connues()?.let { return Futures.immediateFuture(it) }
        val futur = SettableFuture.create<CopiesGardees>()
        portee.launch {
            // Hors du délai : sans compte connu, la piste n'aurait ni copie ni
            // cache de toute l'écoute. La relecture finit toujours.
            val _ = sessionRelue.first { it }
            futur.set(withTimeoutOrNull(attente) { etat.filterNotNull().first { it.duCompteOuvert() } } ?: aPresent())
        }.invokeOnCompletion { cause -> if (cause != null) futur.setException(cause) }
        return futur
    }

    private fun connues(): CopiesGardees? = etat.value?.takeIf { it.duCompteOuvert() }

    /** La session a pu changer sans que l'état ait encore suivi. */
    private fun CopiesGardees.duCompteOuvert() = compte == compteOuvert()?.let(::compteHache)

    private companion object {
        /** Au-delà, mieux vaut jouer depuis le serveur que laisser un appui sans effet. */
        val ATTENTE = 3.seconds
    }
}
