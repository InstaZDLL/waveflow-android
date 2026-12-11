package app.waveflow.data.remote

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.RemoteSong
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeCatalogApi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Les fiches des données personnelles (`docs/donnees-personnelles.md`, D27) :
 * demandées par les lignes composées, jamais en rafale, jamais deux fois à la
 * fois, et annulées quand plus aucune ligne ne les attend.
 *
 * La base est la vraie, et les demandes tournent sur de vrais fils : la
 * concurrence se mesure dans le faux catalogue, qui retient chaque requête
 * jusqu'à ce que le test la libère.
 */
@RunWith(RobolectricTestRunner::class)
class FichesDuServeurTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var base: WaveFlowDatabase
    private val dao: DonneesPersoDao get() = base.donneesPersoDao()
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val catalogue = CatalogueRetenu()

    @Before
    fun setUp() {
        effacerLaBase()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        portee.cancel()
        base.close()
        effacerLaBase()
    }

    @Test
    fun `au plus quatre fiches sont demandees a la fois`() = runBlocking {
        val fiches = fiches()
        val lignes = (1..6).map { n -> launch(Dispatchers.Default) { fiches.demander(COMPTE, piste(n)) } }

        // Les lignes partent sur plusieurs fils : on ne sait pas lesquelles
        // entrent les premières.
        val entrees = List(4) { attendreUneEntree() }
        // La cinquième attend qu'une place se libère.
        assertNull(withTimeoutOrNull(ATTENTE_COURTE_MS) { catalogue.entrees.receive() })
        assertEquals(4, catalogue.enVol.get())

        catalogue.liberer(entrees.first())
        attendreUneEntree()
        (1..6).forEach { catalogue.liberer(pisteId(it)) }
        withTimeout(ATTENTE_LONGUE_MS) { lignes.joinAll() }

        assertEquals(4, catalogue.auPlusEnVol.get())
        assertEquals((1..6).map { "Piste $it" }, (1..6).map { dao.fiche(COMPTE, "track", pisteId(it))?.titre })
    }

    @Test
    fun `deux lignes qui veulent la meme fiche font une seule requete`() = runBlocking {
        val fiches = fiches()
        val premiere = launch(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        attendreUneEntree()
        val seconde = launch(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        // La seconde ligne doit attendre la même requête avant que la première
        // s'en aille, sinon la première l'annulerait à bon droit.
        withTimeout(ATTENTE_LONGUE_MS) {
            while (fiches.attentes(COMPTE, piste(1)) < 2) yield()
        }

        // La première ligne sort de l'écran : la requête continue pour l'autre.
        premiere.cancelAndJoin()
        catalogue.liberer(pisteId(1))
        withTimeout(ATTENTE_LONGUE_MS) { seconde.join() }

        assertEquals(1, catalogue.appels.get())
        assertEquals("Piste 1", dao.fiche(COMPTE, "track", pisteId(1))?.titre)
    }

    @Test
    fun `la derniere ligne qui s'en va annule la requete`() = runBlocking {
        val fiches = fiches()
        val ligne = launch(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        attendreUneEntree()

        ligne.cancelAndJoin()
        withTimeout(ATTENTE_LONGUE_MS) { catalogue.annulees.receive() }

        assertNull(dao.fiche(COMPTE, "track", pisteId(1)))
        // Une ligne qui revient redemande : rien n'est resté compté.
        val retour = launch(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        attendreUneEntree()
        catalogue.liberer(pisteId(1))
        withTimeout(ATTENTE_LONGUE_MS) { retour.join() }
        assertEquals("Piste 1", dao.fiche(COMPTE, "track", pisteId(1))?.titre)
    }

    @Test
    fun `une fiche connue ne se redemande pas, une piste disparue se range absente`() = runBlocking {
        dao.rangerFiches(listOf(FicheEntity(COMPTE, "track", pisteId(1), titre = "Connue")))
        val fiches = fiches()

        fiches.demander(COMPTE, piste(1))
        catalogue.absentes += pisteId(2)
        fiches.demander(COMPTE, piste(2))

        assertEquals(listOf(pisteId(2)), catalogue.demandees)
        assertTrue(dao.fiche(COMPTE, "track", pisteId(2))!!.absente)
    }

    @Test
    fun `un 404 tardif ne remplace pas une fiche rangee pendant la requete`() = runBlocking {
        val fiches = fiches()
        catalogue.absentesApresAttente += pisteId(1)
        val ligne = async(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        attendreUneEntree()

        // La relève, ou le catalogue, range la fiche pendant que la requête est en vol.
        dao.rangerFiches(listOf(FicheEntity(COMPTE, "track", pisteId(1), titre = "Rangée")))
        catalogue.liberer(pisteId(1))
        withTimeout(ATTENTE_LONGUE_MS) { ligne.await() }

        val fiche = dao.fiche(COMPTE, "track", pisteId(1))!!
        assertEquals("Rangée", fiche.titre)
        assertFalse(fiche.absente)
    }

    @Test
    fun `une fiche en echec le dit, et se relit quand la ligne redemande`() = runBlocking {
        val fiches = fiches()
        catalogue.enPanne += pisteId(1)

        // La ligne le dit, et propose de réessayer.
        assertFalse(fiches.demander(COMPTE, piste(1)))
        catalogue.enPanne -= pisteId(1)
        catalogue.liberer(pisteId(1))

        assertTrue(fiches.demander(COMPTE, piste(1)))
        assertEquals("Piste 1", dao.fiche(COMPTE, "track", pisteId(1))?.titre)
    }

    @Test
    fun `une fiche que la base ne sait pas lire le dit, sans requete`() = runBlocking {
        val illisible = object : DonneesPersoDao by dao {
            override suspend fun fiche(compte: String, sorte: String, entiteId: String): FicheEntity? =
                throw SQLiteException("disque illisible")
        }

        assertFalse(FichesDuServeur(illisible, catalogue, sessionOuverte(), portee).demander(COMPTE, piste(1)))
        assertEquals(0, catalogue.appels.get())
    }

    @Test
    fun `une fiche que la base ne sait plus lire au depart de la requete le dit aussi`() = runBlocking {
        val lectures = AtomicInteger()
        // La ligne lit la base, puis la requête la relit avant de partir.
        val illisibleEnSuite = object : DonneesPersoDao by dao {
            override suspend fun fiche(compte: String, sorte: String, entiteId: String): FicheEntity? =
                if (lectures.incrementAndGet() == 1) null else throw SQLiteException("disque illisible")
        }

        assertFalse(FichesDuServeur(illisibleEnSuite, catalogue, sessionOuverte(), portee).demander(COMPTE, piste(1)))
        assertEquals(0, catalogue.appels.get())
    }

    @Test
    fun `une fiche dont le compte est efface pendant la requete ne se range pas`() = runBlocking {
        val effacements = AtomicInteger()
        val fiches = FichesDuServeur(
            dao,
            catalogue,
            sessionOuverte(),
            portee,
            effacement = { effacements.get() },
            // Comme la relève : rien sous un compte effacé depuis le départ.
            ranger = { _, effacement, lues ->
                (effacement == effacements.get()).also { if (it) dao.rangerFiches(lues) }
            },
        )
        val ligne = async(Dispatchers.Default) { fiches.demander(COMPTE, piste(1)) }
        attendreUneEntree()

        // « Se déconnecter et effacer », puis la reconnexion au même compte,
        // pendant que la requête est en vol.
        effacements.incrementAndGet()
        catalogue.liberer(pisteId(1))

        assertFalse(withTimeout(ATTENTE_LONGUE_MS) { ligne.await() })
        assertNull(dao.fiche(COMPTE, "track", pisteId(1)))
    }

    @Test
    fun `rien ne part sous un autre compte que celui ouvert`() = runBlocking {
        val fiches = fiches()

        fiches.demander(cleDuCompte(URL_DU_SERVEUR, "bruno"), piste(1))

        assertEquals(0, catalogue.appels.get())
    }

    private suspend fun fiches() = FichesDuServeur(dao, catalogue, sessionOuverte(), portee)

    private suspend fun attendreUneEntree(): String = withTimeout(ATTENTE_LONGUE_MS) { catalogue.entrees.receive() }

    private suspend fun sessionOuverte(): ServerSessionRepository = ServerSessionRepository(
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

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    /**
     * Un catalogue dont chaque `track` attend que le test le libère, et qui
     * compte combien sont en vol à la fois.
     */
    private class CatalogueRetenu : CatalogApi by FakeCatalogApi() {
        val appels = AtomicInteger()
        val enVol = AtomicInteger()
        val auPlusEnVol = AtomicInteger()
        val entrees = Channel<String>(Channel.UNLIMITED)
        val annulees = Channel<String>(Channel.UNLIMITED)
        val demandees: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val absentes: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Celles qui répondent `404`, mais seulement une fois libérées. */
        val absentesApresAttente: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Celles dont la requête échoue, comme un serveur en panne. */
        val enPanne: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val portes = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

        fun liberer(id: String) {
            portes.getOrPut(id) { CompletableDeferred() }.complete(Unit)
        }

        override suspend fun track(serverUrl: String, accessToken: String, trackId: String): RemoteSong? {
            appels.incrementAndGet()
            demandees += trackId
            if (trackId in absentes) return null
            if (trackId in enPanne) throw ServerException.Unexpected("Réponse 500", httpCode = 500)
            auPlusEnVol.accumulateAndGet(enVol.incrementAndGet(), ::maxOf)
            entrees.send(trackId)
            try {
                portes.getOrPut(trackId) { CompletableDeferred() }.await()
            } catch (annule: CancellationException) {
                annulees.send(trackId)
                throw annule
            } finally {
                enVol.decrementAndGet()
            }
            if (trackId in absentesApresAttente) return null
            return RemoteSong(
                id = trackId,
                title = "Piste ${trackId.takeLast(1).toInt()}",
                album = null,
                albumId = null,
                artist = null,
                trackNumber = null,
                durationMs = 0L,
                artworkUri = null,
            )
        }
    }

    private companion object {
        const val URL_DU_SERVEUR = "https://musique.example"
        val COMPTE = cleDuCompte(URL_DU_SERVEUR, "admin")
        const val ATTENTE_COURTE_MS = 300L
        const val ATTENTE_LONGUE_MS = 10_000L

        fun pisteId(n: Int) = "0b6f3c8e-1d2a-4c5b-9e7f-0a1b2c3d4e5$n"

        fun piste(n: Int) = EntiteDuServeur(SORTE_PISTE, pisteId(n))
    }
}
