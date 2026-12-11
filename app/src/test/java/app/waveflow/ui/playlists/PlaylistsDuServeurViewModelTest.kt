package app.waveflow.ui.playlists

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.remote.DonneesPersonnelles
import app.waveflow.data.remote.FileDesEcritures
import app.waveflow.data.remote.FileDuServeur
import app.waveflow.data.remote.HttpSynchroApi
import app.waveflow.data.remote.PlaylistEvaluee
import app.waveflow.data.remote.PlaylistIntelligente
import app.waveflow.data.remote.PlaylistsApi
import app.waveflow.data.remote.PlaylistsDuServeur
import app.waveflow.data.remote.ReleveDesDonnees
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SuiviDuReseau
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.model.RemoteSong
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ce que le ViewModel des playlists du serveur montre sous le compte ouvert
 * (`docs/playlists-du-serveur.md`, PL17, PL22).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlaylistsDuServeurViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var base: WaveFlowDatabase
    private val api = FauxPlaylistsApi()

    @Before
    fun setUp() {
        effacerLaBase()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        base.close()
        effacerLaBase()
    }

    @Test
    fun `une file effacee ailleurs ne se propose plus a la reouverture`() = runTest(main.dispatcher) {
        val vm = vm(MutableStateFlow(ADMIN))
        api.file = FileDuServeur(listOf(piste()), courante = PISTE, positionMs = 61_000, client = "Bureau")
        vm.ouvrir(ADMIN)
        attendre { vm.etat.first { it.file != null } }

        // L'autre appareil a vidé sa file : le serveur répond `null`.
        api.file = null
        vm.ouvrir(ADMIN)

        attendre { vm.etat.first { it.compte == ADMIN && it.file == null } }
    }

    @Test
    fun `la playlist intelligente d'un compte quitte ne se montre plus`() = runTest(main.dispatcher) {
        val compte = MutableStateFlow<String?>(ADMIN)
        val vm = vm(compte)
        api.intelligente = PlaylistEvaluee(INTELLIGENTE, "Récentes", listOf(piste()))
        vm.ouvrirIntelligente(ADMIN, INTELLIGENTE)
        attendre { vm.intelligente.first { it is EtatIntelligente.Prete } }

        compte.value = null

        attendre { vm.intelligente.first { it !is EtatIntelligente.Prete } }
    }

    @Test
    fun `la reponse lente d'une ouverture d'avant ne remet pas une file partie`() = runTest(main.dispatcher) {
        val vm = vm(MutableStateFlow(ADMIN))
        // La première ouverture lit une file, mais sa réponse traîne.
        val lente = CompletableDeferred<Unit>()
        api.porte = lente
        api.file = FileDuServeur(listOf(piste()), courante = PISTE, positionMs = 61_000, client = "Bureau")
        val demandee = CompletableDeferred<Unit>()
        api.entree = demandee
        vm.ouvrir(ADMIN)
        attendre { demandee.await() }
        api.entree = null
        // La seconde voit la file partie, et répond la première.
        api.porte = null
        api.file = null
        vm.ouvrir(ADMIN)
        attendre { while (api.repondues.get() < 1) delay(10) }

        lente.complete(Unit)

        assertNull(withContext(Dispatchers.Default) { withTimeoutOrNull(1_000) { vm.etat.first { it.file != null } } })
    }

    @Test
    fun `un lien revenu apres une bascule de compte ne se copie pas`() = runTest(main.dispatcher) {
        val compte = MutableStateFlow<String?>(ADMIN)
        val vm = vm(compte)
        vm.partager(ADMIN, listOf(PISTE), null)
        assertEquals(LIEN, attendre { vm.liens.first() })

        val lent = CompletableDeferred<Unit>()
        api.porte = lent
        vm.partager(ADMIN, listOf(PISTE), null)
        compte.value = null
        lent.complete(Unit)

        assertNull(withContext(Dispatchers.Default) { withTimeoutOrNull(1_000) { vm.liens.first() } })
    }

    @Test
    fun `un lien en attente de copie a la bascule de compte ne se copie pas`() = runTest(main.dispatcher) {
        val compte = MutableStateFlow<String?>(ADMIN)
        val vm = vm(compte)
        vm.partager(ADMIN, listOf(PISTE), null)
        // Le lien est créé, mais l'écran ne l'a pas encore reçu pour le copier.
        attendre { while (api.partages.get() < 1) delay(10) }

        compte.value = null

        assertNull(withContext(Dispatchers.Default) { withTimeoutOrNull(1_000) { vm.liens.first() } })
    }

    private suspend fun <T> attendre(lire: suspend () -> T): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { lire() } }

    private suspend fun vm(compteOuvert: MutableStateFlow<String?>): PlaylistsDuServeurViewModel {
        val session = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = URL_DU_SERVEUR,
                    username = "admin",
                    accessToken = "wfa_admin",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = Long.MAX_VALUE,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }
        val dao = base.donneesPersoDao()
        val donnees = DonneesPersonnelles(
            dao = dao,
            file = FileDesEcritures(
                file = base.ecrituresEnAttenteDao(),
                api = HttpSynchroApi(),
                session = session,
                reseau = object : SuiviDuReseau {
                    override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
                },
                ouverte = base::fileDEcrituresOuverte,
            ),
            releve = ReleveDesDonnees(dao, HttpSynchroApi(), session),
            session = session,
        )
        val depot = PlaylistsDuServeur(base.playlistsDuServeurDao(), dao, donnees, api, session)
        return PlaylistsDuServeurViewModel(depot, compteOuvert)
    }

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    /** Un serveur qui répond ce qu'on lui a posé, comme les routes de lecture directe. */
    private class FauxPlaylistsApi : PlaylistsApi {
        @Volatile var file: FileDuServeur? = null

        @Volatile var intelligente: PlaylistEvaluee? = null

        /** Posée, la file et le partage attendent qu'on l'ouvre : la réponse traîne. */
        @Volatile var porte: CompletableDeferred<Unit>? = null

        /** Les partages créés. */
        val partages = AtomicInteger()

        /** Les demandes de la file qui ont répondu. */
        val repondues = AtomicInteger()

        /** Posée, elle dit que la file a été demandée. */
        @Volatile var entree: CompletableDeferred<Unit>? = null

        override suspend fun intelligentes(serverUrl: String, accessToken: String): List<PlaylistIntelligente> =
            emptyList()

        override suspend fun intelligente(serverUrl: String, accessToken: String, id: String): PlaylistEvaluee? =
            intelligente?.takeIf { it.id == id }

        override suspend fun file(serverUrl: String, accessToken: String): FileDuServeur? {
            val reponse = file
            entree?.complete(Unit)
            porte?.await()
            repondues.incrementAndGet()
            return reponse
        }

        override suspend fun partager(
            serverUrl: String,
            accessToken: String,
            operationId: String,
            trackIds: List<String>,
            description: String?,
        ): String {
            porte?.await()
            partages.incrementAndGet()
            return LIEN
        }
    }

    private companion object {
        const val URL_DU_SERVEUR = "https://musique.example"
        val ADMIN = cleDuCompte(URL_DU_SERVEUR, "admin")
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val INTELLIGENTE = "5d2e8f1a-7b3c-4d9e-8a1f-2c3b4d5e6f70"
        const val LIEN = "https://musique.example/share/jeton"

        fun piste() = RemoteSong(
            id = PISTE,
            title = "Aube",
            album = null,
            albumId = null,
            artist = null,
            trackNumber = null,
            durationMs = 180_000,
            artworkUri = null,
        )
    }
}
