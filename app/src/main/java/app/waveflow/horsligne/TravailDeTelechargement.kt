package app.waveflow.horsligne

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** Le travail de fond qui finit les téléchargements. [ArrierePlan.travailler] fait tout. */
class TravailDeTelechargement(context: Context, parametres: WorkerParameters) : CoroutineWorker(context, parametres) {
    override suspend fun doWork(): Result {
        val arrierePlan = applicationContext.arrierePlan ?: return Result.failure()
        return if (arrierePlan.travailler()) Result.retry() else Result.success()
    }
}

/**
 * Un seul travail WorkManager, qui attend un réseau permis et un téléphone qui
 * n'est pas presque plein. Android le garde d'un redémarrage à l'autre, et
 * espace de plus en plus ses essais.
 */
class ReveilsParWorkManager(private val context: Context) : Reveils {

    override suspend fun prevoir(surMobiles: Boolean, aNeuf: Boolean): Boolean = sansTomber {
        val travaux = WorkManager.getInstance(context)
        // Un travail sur le point de finir se laisse finir : le remplacer le
        // couperait, et le tenir pour prévu laisserait la suite à personne.
        val prevu = travaux.getWorkInfosForUniqueWorkFlow(NOM)
            .first { infos -> infos.none { it.state == WorkInfo.State.RUNNING } }
            .firstOrNull { !it.state.isFinished }
        val reseau = if (surMobiles) NetworkType.CONNECTED else NetworkType.UNMETERED
        if (!aNeuf && prevu?.constraints?.requiredNetworkType == reseau) return@sansTomber
        val travail = OneTimeWorkRequestBuilder<TravailDeTelechargement>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(reseau)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .build()
        val _ = travaux.enqueueUniqueWork(NOM, ExistingWorkPolicy.REPLACE, travail).await()
    }

    override suspend fun oublier() {
        val _ = sansTomber {
            val _ = WorkManager.getInstance(context).cancelUniqueWork(NOM).await()
        }
    }

    /** Fait [geste] ; faux si la base de WorkManager ne s'ouvre ou ne s'écrit pas. */
    private suspend fun sansTomber(geste: suspend () -> Unit): Boolean = try {
        geste()
        true
    } catch (annule: CancellationException) {
        // Une `IllegalStateException` aussi, mais celle-ci n'est pas une panne.
        throw annule
    } catch (panne: IllegalStateException) {
        Log.w(TAG, "WorkManager indisponible", panne)
        false
    } catch (panne: SQLiteException) {
        Log.w(TAG, "WorkManager indisponible", panne)
        false
    }

    internal companion object {
        const val NOM = "telechargements"
        private const val TAG = "Reveils"
    }
}
