package app.waveflow.playback

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.PlayHistoryEntry
import app.waveflow.data.PlayHistoryRepository
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.remote.EcoutesApi
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SuggestionsDuCatalogue
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections

/**
 * Une écoute notée l'est dans l'historique et dans la file d'envoi au serveur,
 * même si le service tombe entre les deux écritures (N5 de
 * `docs/ecoutes-vers-le-serveur.md`).
 */
@RunWith(RobolectricTestRunner::class)
class NoterLEcouteTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val base = Room.inMemoryDatabaseBuilder(context, WaveFlowDatabase::class.java).build()

    @After
    fun tearDown() {
        base.close()
    }

    @Test
    fun `une ecoute gardee par l'historique entre en file meme si le service tombe entre les deux`() = runBlocking {
        val historique = HistoriqueInterrompu()
        val envoi = EnvoiDesEcoutes(
            file = base.ecoutesEnAttenteDao(),
            api = PasDEnvoi,
            session = sessionOuverte(),
            reseau = { AutoCloseable {} },
        )
        // La portée du service, que sa destruction annule.
        val service = CoroutineScope(Dispatchers.Default + Job())

        val ecriture = service.launch { noterLEcoute(historique, envoi, PISTE_DU_SERVEUR, ECOUTEE_LE) }
        historique.ecrite.await()
        service.cancel()
        historique.reprendre.complete(Unit)
        ecriture.join()

        assertEquals(listOf(PISTE_DU_SERVEUR to ECOUTEE_LE), historique.notees)
        val enFile = base.ecoutesEnAttenteDao().toutes().single()
        assertEquals(ECOUTEE_LE, enFile.playedAtMs)
    }

    @Test
    fun `une ecoute reste au compte qui l'a faite si la session change pendant l'historique`() = runBlocking {
        // L'utilisateur se déconnecte, puis ouvre le compte de bruno, pendant
        // que l'historique s'écrit. L'écoute était celle d'admin.
        val historique = HistoriqueInterrompu()
        val session = sessionOuverte()
        val compteDAdmin = SuggestionsDuCatalogue.compteDe(session.session.value as ServerSession.Connected)
        val envoi = EnvoiDesEcoutes(
            file = base.ecoutesEnAttenteDao(),
            api = PasDEnvoi,
            session = session,
            reseau = { AutoCloseable {} },
        )

        val ecriture = launch(Dispatchers.Default) { noterLEcoute(historique, envoi, PISTE_DU_SERVEUR, ECOUTEE_LE) }
        historique.ecrite.await()
        session.disconnect()
        session.connect("https://musique.test", "bruno", "mot de passe de test")
        historique.reprendre.complete(Unit)
        ecriture.join()

        assertEquals(compteDAdmin, base.ecoutesEnAttenteDao().toutes().single().compte)
    }

    private suspend fun sessionOuverte(): ServerSessionRepository = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(
            stored = ServerSession.Connected(
                serverUrl = "https://musique.test",
                username = "admin",
                accessToken = "wfa_stocke",
                refreshToken = "wfr_stocke",
                deviceId = "appareil-1",
                accessExpiresAtMs = Long.MAX_VALUE,
            ),
        ),
        deviceName = "Pixel de test",
        now = { 0L },
    ).also { it.restore() }

    /**
     * Un historique qui garde l'écoute, puis rend la main seulement quand on
     * le lui dit : l'annulation du service tombe juste après l'écriture.
     */
    private class HistoriqueInterrompu : PlayHistoryRepository {
        val notees: MutableList<Pair<String, Long>> = Collections.synchronizedList(mutableListOf())
        val ecrite = CompletableDeferred<Unit>()
        val reprendre = CompletableDeferred<Unit>()

        override suspend fun record(mediaId: String, playedAtMs: Long) {
            notees += mediaId to playedAtMs
            ecrite.complete(Unit)
            reprendre.await()
        }

        override fun observeRecent(limit: Int): Flow<List<PlayHistoryEntry>> = emptyFlow()

        override fun observeMostPlayed(limit: Int): Flow<List<PlayHistoryEntry>> = emptyFlow()
    }

    /** L'envoi n'est pas en jeu ici : seule la file compte. */
    private object PasDEnvoi : EcoutesApi {
        override suspend fun envoyer(
            serverUrl: String,
            accessToken: String,
            operationId: String,
            trackId: String,
            playedAtMs: Long,
        ) = error("Rien ne doit partir dans ce test")

        override suspend fun signalerEnCours(serverUrl: String, accessToken: String, trackId: String) =
            error("Rien ne doit partir dans ce test")
    }

    private companion object {
        const val PISTE_DU_SERVEUR = "remote:0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val ECOUTEE_LE = 1_796_817_600_123L
    }
}
