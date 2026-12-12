package app.waveflow.playback

import android.os.SystemClock
import android.util.Log
import app.waveflow.data.remote.ServerException
import app.waveflow.model.RadioStation
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Les stations du compte ouvert, telles que la voiture et la recherche vocale
 * les lisent (`docs/radios.md`, D19 à D23).
 *
 * Aucune table : la liste se relit à chaque ouverture de la section (D20),
 * comme dans l'écran Serveur (D2). La dernière lecture, échec compris, n'est
 * gardée que pour découper les pages suivantes et retrouver une station que
 * l'hôte demande ; elle ne vaut que pour le compte qui l'a lue.
 *
 * @param compteOuvert la clé du compte ouvert, `null` sans compte.
 * @param lire la lecture des stations, et le compte qui a répondu,
 *   `CatalogRepository.radioStationsDuCompte`.
 * @param portee la portée des lectures : elles n'ont plus de destinataire une
 *   fois le service détruit.
 * @param maintenant l'horloge des relectures, en millisecondes monotones.
 */
class RadiosDuServeur internal constructor(
    private val compteOuvert: () -> String?,
    private val lire: suspend () -> Pair<String, List<RadioStation>>,
    private val portee: CoroutineScope,
    private val maintenant: () -> Long = SystemClock::elapsedRealtime,
) {

    /** Ce qu'une lecture a rendu : les stations, ou la raison de l'échec. */
    sealed interface Lecture {
        data class Stations(val stations: List<RadioStation>) : Lecture

        data class Echec(val raison: Raison) : Lecture
    }

    /** Pourquoi la section ne liste rien (D20). */
    enum class Raison { AucunCompte, SessionExpiree, Injoignable, Refus }

    /**
     * La dernière lecture et le compte qui l'a faite. `@Volatile` : écrite par
     * la coroutine de lecture, lue du fil de la session.
     */
    @Volatile
    private var derniere: Lue? = null

    /**
     * Les lectures en cours, par compte : un passage A, B, puis A pendant que
     * celle de A est en vol la retrouve au lieu d'en lancer une autre.
     */
    private val enVol = ConcurrentHashMap<String, ListenableFuture<Lecture>>()

    /** Une lecture rangée : son compte, ce qu'elle a rendu, et quand. */
    private class Lue(val compte: String, val lecture: Lecture, val aMs: Long)

    /**
     * Relit les stations du compte ouvert. Une lecture finie sous un autre
     * compte que celui qui l'a lancée ne se rend pas : elle est refaite pour le
     * compte ouvert. De même pour une réponse d'un autre compte que celui-là,
     * même s'il est rouvert depuis : la session a pu basculer pendant l'appel
     * et revenir. Le futur se termine toujours, même si [portee] est annulée
     * avant la réponse.
     *
     * Une lecture déjà en vol pour le compte ouvert est rendue au lieu d'en
     * lancer une autre, et une lecture de moins de [INTERVALLE_MIN_MS] aussi
     * (D20). Le futur rendu est à l'appelant seul : l'annuler n'annule pas la
     * lecture que d'autres attendent.
     */
    fun relire(): ListenableFuture<Lecture> {
        val compte = compteOuvert() ?: return Futures.immediateFuture(Lecture.Echec(Raison.AucunCompte))
        return dejaLueOuEnVol(compte) ?: lancer(compte)
    }

    /**
     * La lecture en vol pour [compte], ou sa dernière lecture si elle a moins de
     * [INTERVALLE_MIN_MS] : le service est ouvert à tout contrôleur, et un
     * navigateur qui demande la section en boucle ne fait pas partir une
     * requête avec jeton par appel.
     */
    private fun dejaLueOuEnVol(compte: String): ListenableFuture<Lecture>? =
        enVol[compte]?.let(Futures::nonCancellationPropagating)
            ?: derniere?.takeIf { it.compte == compte && maintenant() - it.aMs < INTERVALLE_MIN_MS }
                ?.let { Futures.immediateFuture(it.lecture) }

    private fun lancer(compte: String): ListenableFuture<Lecture> {
        val futur = SettableFuture.create<Lecture>()
        enVol[compte] = futur
        portee.launch {
            // Un échec n'a pas de compte qui réponde : il vaut pour celui qui a lancé la lecture.
            var repondant = compte
            val lecture = try {
                val (qui, stations) = lire()
                repondant = qui
                Lecture.Stations(stations)
            } catch (echec: ServerException) {
                Lecture.Echec(echec.raison())
            } catch (annulation: CancellationException) {
                throw annulation
            } catch (echec: Exception) {
                // Une réponse indécodable, par exemple : sans cette capture,
                // l'exception sortirait de la portée du service et le ferait
                // tomber.
                Log.w(TAG, "Lecture des stations en échec", echec)
                Lecture.Echec(Raison.Refus)
            }
            // Avant de relire : sans quoi la relecture rendrait cette lecture-ci.
            // Seulement elle : une autre a pu partir pour ce compte depuis.
            enVol.remove(compte, futur)
            if (compteOuvert() == compte && repondant == compte) {
                derniere = Lue(compte, lecture, maintenant())
                futur.set(lecture)
            } else {
                futur.setFuture(relire())
            }
        }.invokeOnCompletion { cause ->
            if (cause != null) {
                enVol.remove(compte, futur)
                futur.setException(cause)
            }
        }
        return Futures.nonCancellationPropagating(futur)
    }

    /** La clé du compte ouvert, `null` sans compte. */
    fun compte(): String? = compteOuvert()

    /** La dernière lecture sous le compte ouvert, échec compris ; `null` s'il n'y en a pas. */
    fun derniereLecture(): Lecture? = derniere?.takeIf { it.compte == compteOuvert() }?.lecture

    /** La dernière liste lue sous le compte ouvert, `null` s'il n'y en a pas ou si elle a échoué. */
    fun dejaLues(): List<RadioStation>? = (derniereLecture() as? Lecture.Stations)?.stations

    /**
     * La station [id] du compte ouvert : dans la dernière liste lue, à défaut
     * en la relisant ; `null` si elle n'existe pas, ou si la lecture échoue.
     */
    fun station(id: String): ListenableFuture<RadioStation?> {
        dejaLues()?.firstOrNull { it.id == id }?.let { return Futures.immediateFuture(it) }
        return Futures.transform(
            relire(),
            { lecture -> (lecture as? Lecture.Stations)?.stations?.firstOrNull { it.id == id } },
            MoreExecutors.directExecutor(),
        )
    }

    private fun ServerException.raison(): Raison = when (this) {
        // Sans session, `CatalogRepository` lève aussi ce refus.
        is ServerException.Unauthorized -> if (compteOuvert() == null) Raison.AucunCompte else Raison.SessionExpiree
        is ServerException.Unreachable -> Raison.Injoignable
        else -> Raison.Refus
    }

    internal companion object {
        private const val TAG = "RadiosDuServeur"

        /** Le délai sous lequel une nouvelle ouverture rend la dernière lecture du compte (D20). */
        const val INTERVALLE_MIN_MS = 5_000L
    }
}
