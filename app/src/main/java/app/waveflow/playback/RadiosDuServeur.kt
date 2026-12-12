package app.waveflow.playback

import android.util.Log
import app.waveflow.data.remote.ServerException
import app.waveflow.model.RadioStation
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
 */
class RadiosDuServeur internal constructor(
    private val compteOuvert: () -> String?,
    private val lire: suspend () -> Pair<String, List<RadioStation>>,
    private val portee: CoroutineScope,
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
    private var derniere: Pair<String, Lecture>? = null

    /**
     * Relit les stations du compte ouvert. Une lecture finie sous un autre
     * compte que celui qui l'a lancée ne se rend pas : elle est refaite pour le
     * compte ouvert. De même pour une réponse d'un autre compte que celui-là,
     * même s'il est rouvert depuis : la session a pu basculer pendant l'appel
     * et revenir. Le futur se termine toujours, même si [portee] est annulée
     * avant la réponse.
     */
    fun relire(): ListenableFuture<Lecture> {
        val compte = compteOuvert() ?: return Futures.immediateFuture(Lecture.Echec(Raison.AucunCompte))
        val futur = SettableFuture.create<Lecture>()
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
            if (compteOuvert() == compte && repondant == compte) {
                derniere = compte to lecture
                futur.set(lecture)
            } else {
                futur.setFuture(relire())
            }
        }.invokeOnCompletion { cause -> if (cause != null) futur.setException(cause) }
        return futur
    }

    /** La clé du compte ouvert, `null` sans compte. */
    fun compte(): String? = compteOuvert()

    /** La dernière lecture sous le compte ouvert, échec compris ; `null` s'il n'y en a pas. */
    fun derniereLecture(): Lecture? = derniere?.takeIf { it.first == compteOuvert() }?.second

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

    private companion object {
        const val TAG = "RadiosDuServeur"
    }
}
