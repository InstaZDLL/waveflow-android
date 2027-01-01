package app.waveflow.horsligne

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Le vrai WorkManager, initialisé au premier travail prévu (HO20 et HO21 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReveilsParWorkManagerTest.ApplicationSansInitialiseur::class)
class ReveilsParWorkManagerTest {

    class ApplicationSansInitialiseur : Application(), Configuration.Provider {
        // Robolectric ne nomme pas le processus comme le manifeste, et un
        // processus secondaire ne lance aucun travail lui-même.
        override val workManagerConfiguration: Configuration
            get() = Configuration.Builder().setDefaultProcessName(getProcessName()).build()
    }

    /** Un travail qui dure tant que le test ne l'a pas relâché. */
    class TravailQuiDure(context: Context, parametres: WorkerParameters) : CoroutineWorker(context, parametres) {
        override suspend fun doWork(): Result {
            relache.await()
            return Result.success()
        }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val reveils = ReveilsParWorkManager(context)

    /** Le WorkManager du processus survit d'un test à l'autre, avec l'application d'avant. */
    @Before
    @After
    fun oublierWorkManager() {
        relache.complete(Unit)
        relache = CompletableDeferred()
        listOf("sDelegatedInstance", "sDefaultInstance").forEach { champ ->
            Class.forName("androidx.work.impl.WorkManagerImpl").getDeclaredField(champ)
                .apply { isAccessible = true }
                .set(null, null)
        }
    }

    private fun travaux(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReveilsParWorkManager.NOM).get(10, TimeUnit.SECONDS)

    private fun prevu() = travaux().single { !it.state.isFinished }

    private fun attendre(quoi: String, condition: () -> Boolean) {
        val limite = System.nanoTime() + 30_000_000_000L
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < limite) { "Toujours pas : $quoi" }
            Thread.sleep(10)
        }
    }

    private fun prevoir(surMobiles: Boolean = false, aNeuf: Boolean = false) =
        runBlocking { reveils.prevoir(surMobiles, aNeuf) }

    @Test
    fun `rien ne s'initialise avant le premier travail prevu`() {
        assertFalse(WorkManager.isInitialized())
        prevoir()
        assertTrue(WorkManager.isInitialized())
    }

    @Test
    fun `le travail attend le reseau permis et un telephone qui n'est pas plein`() {
        prevoir(surMobiles = false)

        assertEquals(WorkInfo.State.ENQUEUED, prevu().state)
        assertEquals(NetworkType.UNMETERED, prevu().constraints.requiredNetworkType)
        assertTrue(prevu().constraints.requiresStorageNotLow())
    }

    @Test
    fun `redemander le meme travail garde l'attente des essais precedents`() {
        prevoir()
        val premier = prevu().id

        prevoir()
        assertEquals(premier, prevu().id)

        prevoir(aNeuf = true)
        assertNotEquals(premier, prevu().id)
    }

    @Test
    fun `un accord sur les donnees mobiles change le reseau attendu`() {
        prevoir(surMobiles = false)
        prevoir(surMobiles = true)

        assertEquals(NetworkType.CONNECTED, prevu().constraints.requiredNetworkType)
    }

    @Test
    fun `un travail qui tourne n'est jamais coupe, et la suite se prevoit apres lui`() {
        val enRoute = OneTimeWorkRequestBuilder<TravailQuiDure>().build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ReveilsParWorkManager.NOM, ExistingWorkPolicy.REPLACE, enRoute)
        attendre("le travail en route") { travaux().any { it.state == WorkInfo.State.RUNNING } }

        val demande = CoroutineScope(Dispatchers.Default).async { reveils.prevoir(surMobiles = false, aNeuf = true) }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(WorkInfo.State.RUNNING, prevu().state)

        // Une suite qui change annule cette demande : ce n'est pas une panne.
        var rendu: Boolean? = null
        val annulee = CoroutineScope(Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            rendu = reveils.prevoir(surMobiles = true, aNeuf = false)
        }
        annulee.cancel()
        attendre("l'annulation") { annulee.isCompleted }
        assertNull(rendu)

        relache.complete(Unit)
        attendre("la demande") { demande.isCompleted }
        assertNotEquals(enRoute.id, prevu().id)
        assertEquals(WorkInfo.State.ENQUEUED, prevu().state)
    }

    @Test
    fun `un travail devenu inutile s'oublie`() {
        prevoir()
        runBlocking { reveils.oublier() }
        assertTrue(travaux().all { it.state.isFinished })
    }

    private companion object {
        @Volatile
        var relache = CompletableDeferred<Unit>()
    }
}
