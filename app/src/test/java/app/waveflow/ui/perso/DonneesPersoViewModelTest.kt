package app.waveflow.ui.perso

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.remote.DonneesPersonnelles
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.FichesDuServeur
import app.waveflow.data.remote.FileDesEcritures
import app.waveflow.data.remote.HttpSynchroApi
import app.waveflow.data.remote.ReleveDesDonnees
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.data.remote.SuiviDuReseau
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.model.ServerSession
import app.waveflow.playback.MagasinDeSignets
import app.waveflow.playback.RepriseAuSignet
import app.waveflow.playback.SignetsDuLecteur
import app.waveflow.testing.FakeCatalogApi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Ce que le ViewModel des données personnelles montre et réessaie
 * (`docs/donnees-personnelles.md`, D1, D8 bis, D27, D29).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DonneesPersoViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var base: WaveFlowDatabase

    /**
     * Les fiches de chaque compte, comme Room les rendrait : sans valeur à
     * l'abonnement, elles arrivent après. Le ViewModel s'y abonne parfois
     * sur un autre fil que celui du test : la table est partagée.
     */
    private val fichesDe = ConcurrentHashMap<String, MutableSharedFlow<List<FicheEntity>>>()

    /** Les comptes dont la prochaine observation des fiches tombe, comme sur une base illisible. */
    private val observationsEnPanne: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Les comptes dont la prochaine observation des fiches tombe, mais au signal seulement. */
    private val pannesDifferees = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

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
    fun `les fiches d'un compte quitte ne reviennent pas au premier abonne du suivant`() =
        runTest(main.dispatcher) {
            val session = sessionOuverte()
            val vm = vm(session)
            val abonne = launch { vm.fichesConnues.collect {} }
            fiches(ADMIN).emit(listOf(FicheEntity(ADMIN, "track", PISTE, titre = "Aube")))
            assertEquals("Aube", vm.fichesConnues.value[EntiteDuServeur("track", PISTE)]?.titre)

            // La page des favoris se ferme ; l'observation s'arrête.
            abonne.cancel()
            advanceTimeBy(ARRET_MS + 1)
            session.disconnect()
            session.connect(URL_DU_SERVEUR, "bruno", "secret")

            assertTrue(vm.fichesConnues.first().values.none { it.compte == ADMIN })
        }

    @Test
    fun `un ecran rouvert pendant la lecture garde le compte de son debut`() = runTest(main.dispatcher) {
        val session = sessionOuverte()
        val signets = SignetsDuLecteur(FauxMagasin(), portee = this, filDuLecteur = EmptyCoroutineContext)
        // Le service commence la piste sous admin.
        signets.lectureCommencee("remote:$PISTE", ADMIN)
        // Bruno se connecte sans arrêter la lecture, puis la tâche se ferme et
        // se rouvre : un nouveau ViewModel.
        session.disconnect()
        session.connect(URL_DU_SERVEUR, "bruno", "secret")
        val vm = vm(session, signets = signets)

        assertEquals(ADMIN, vm.lecture.value?.compte)
        // Ni cœur ni note sous bruno pour la piste d'admin (D24).
        val sousBruno = VueDesDonnees(compte = cleDuCompte(URL_DU_SERVEUR, "bruno"))
        assertNull(
            persoDeLaPiste("remote:$PISTE", vm.lecture.value, sousBruno) {
                PersoDeLEntite(false, 0, {}, {}, ADMIN)
            },
        )
    }

    @Test
    fun `depuis le debut d'un avis dont la lecture n'est plus en cours n'efface rien`() = runTest(main.dispatcher) {
        val magasin = FauxMagasin()
        val signets = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)
        val vm = vm(sessionOuverte(), signets = signets)
        val reprise = repriseDe(signets.lectureCommencee("remote:$PISTE", ADMIN))

        // Le même titre relancé pendant que l'avis est encore là.
        val relance = signets.lectureCommencee("remote:$PISTE", ADMIN)
        assertFalse(vm.depuisLeDebut(reprise) { true })
        advanceUntilIdle()
        assertTrue(magasin.effaces.isEmpty())

        assertTrue(vm.depuisLeDebut(reprise.copy(lecture = relance)) { true })
        advanceUntilIdle()
        assertEquals(listOf(PISTE), magasin.effaces)
    }

    @Test
    fun `depuis le debut que le service refuse n'efface pas le signet`() = runTest(main.dispatcher) {
        val magasin = FauxMagasin()
        val signets = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)
        val vm = vm(sessionOuverte(), signets = signets)
        val reprise = repriseDe(signets.lectureCommencee("remote:$PISTE", ADMIN))
        val sauts = mutableListOf<Long>()

        // Le service refuse le saut, ou l'écran n'est pas lié à lui.
        assertFalse(
            vm.depuisLeDebut(reprise) {
                sauts += it
                false
            },
        )
        advanceUntilIdle()

        assertEquals(listOf(reprise.lecture), sauts)
        assertTrue(magasin.effaces.isEmpty())
    }

    @Test
    fun `depuis le debut va au bout meme si l'ecran qui l'a demande s'en va`() = runTest(main.dispatcher) {
        val magasin = FauxMagasin()
        val signets = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)
        val vm = vm(sessionOuverte(), signets = signets)
        val reprise = repriseDe(signets.lectureCommencee("remote:$PISTE", ADMIN))
        val saut = CompletableDeferred<Boolean>()

        // L'écran tourne pendant que le service répond : son effet est annulé.
        val ecran = launch { vm.depuisLeDebut(reprise) { saut.await() } }
        advanceUntilIdle()
        ecran.cancel()
        saut.complete(true)
        advanceUntilIdle()

        assertEquals(listOf(PISTE), magasin.effaces)
    }

    @Test
    fun `un signet que la base refuse d'effacer se dit, et se reessaie`() = runTest(main.dispatcher) {
        val magasin = FauxMagasin(refuser = true)
        val signets = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)
        val vm = vm(sessionOuverte(), signets = signets)
        val echecs = mutableListOf<EchecPerso>()
        // Dans la portée du test : advanceUntilIdle ne fait pas tourner backgroundScope.
        val ecoute = launch { vm.echecs.collect { echecs += it } }
        val reprise = repriseDe(signets.lectureCommencee("remote:$PISTE", ADMIN))

        vm.depuisLeDebut(reprise) { true }
        advanceUntilIdle()
        magasin.refuser = false
        vm.reessayer(echecs.single())
        advanceUntilIdle()

        assertEquals(listOf(EchecPerso.SignetNonEfface(reprise)), echecs)
        assertEquals(listOf(PISTE), magasin.effaces)
        ecoute.cancel()
    }

    @Test
    fun `des donnees que la base refuse d'effacer se disent, sans faire tomber l'ecran`() =
        runTest(main.dispatcher) {
            val enPanne = object : DonneesPersoDao by base.donneesPersoDao() {
                override suspend fun effacerLeCompte(compte: String) = throw SQLiteException("disque plein")
            }
            val session = sessionOuverte()
            val vm = vm(session, dao = enPanne)
            // « Se déconnecter et effacer » : la session se ferme d'abord.
            session.disconnect()

            // L'écran qui l'a demandé est déjà fermé : personne n'écoute encore.
            vm.effacerLesDonnees(SessionDesignee(ADMIN, session.ouvertures(ADMIN)))

            // L'échec attend le premier qui écoute.
            assertEquals(EchecPerso.DonneesNonEffacees(ADMIN, 0), withTimeout(1_000) { vm.echecs.first() })
        }

    @Test
    fun `un effacement tombe sur une autre panne que la base le dit aussi`() = runTest(main.dispatcher) {
        val ferme = object : DonneesPersoDao by base.donneesPersoDao() {
            override suspend fun effacerLeCompte(compte: String) = error("base fermée")
        }
        val session = sessionOuverte()
        val vm = vm(session, dao = ferme)
        session.disconnect()

        vm.effacerLesDonnees(SessionDesignee(ADMIN, session.ouvertures(ADMIN)))

        assertEquals(EchecPerso.DonneesNonEffacees(ADMIN, 0), withTimeout(1_000) { vm.echecs.first() })
    }

    @Test
    fun `le reessai d'un signet d'une lecture qui n'est plus en cours n'efface rien`() = runTest(main.dispatcher) {
        val magasin = FauxMagasin(refuser = true)
        val signets = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)
        val vm = vm(sessionOuverte(), signets = signets)
        val echecs = mutableListOf<EchecPerso>()
        // Dans la portée du test : advanceUntilIdle ne fait pas tourner backgroundScope.
        val ecoute = launch { vm.echecs.collect { echecs += it } }
        vm.depuisLeDebut(repriseDe(signets.lectureCommencee("remote:$PISTE", ADMIN))) { true }
        advanceUntilIdle()

        // Le même titre est relancé avant « Réessayer » : la nouvelle lecture a son propre signet.
        signets.lectureCommencee("remote:$PISTE", ADMIN)
        magasin.refuser = false
        vm.reessayer(echecs.single())
        advanceUntilIdle()

        assertTrue(magasin.effaces.isEmpty())
        ecoute.cancel()
    }

    @Test
    fun `une observation des fiches tombee repart a la demande de fiche suivante`() = runTest(main.dispatcher) {
        // La base refuse la première observation des fiches.
        observationsEnPanne += ADMIN
        val vm = vm(sessionOuverte())
        val abonne = launch { vm.fichesConnues.collect {} }
        val abonneVue = launch { vm.vue.collect {} }
        // La fiche est déjà rangée : la demande répond aussitôt.
        base.donneesPersoDao().rangerFiches(listOf(FicheEntity(ADMIN, "track", PISTE, titre = "Aube")))
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.vue.first { it != null } } }

        assertTrue(vm.demanderFiche(EntiteDuServeur("track", PISTE)))
        // Revenu de Room, le test tourne sur un fil de Room, et la relance sur
        // un autre : advanceUntilIdle() ne l'attend pas. Sans abonné, la fiche
        // émise se perdrait ; Room, lui, la rendrait à l'abonnement.
        withContext(Dispatchers.Default) { withTimeout(5_000) { fiches(ADMIN).subscriptionCount.first { it > 0 } } }
        fiches(ADMIN).emit(listOf(FicheEntity(ADMIN, "track", PISTE, titre = "Aube")))

        // L'observation a pu passer sur un fil de Room en attendant la vue : on l'attend en temps réel.
        val vues =
            withContext(Dispatchers.Default) { withTimeout(5_000) { vm.fichesConnues.first { it.isNotEmpty() } } }
        assertEquals("Aube", vues[EntiteDuServeur("track", PISTE)]?.titre)
        assertFalse(vm.fichesEnPanne.value)
        abonne.cancel()
        abonneVue.cancel()
    }

    @Test
    fun `la panne de l'observation des fiches ne passe pas au compte suivant`() = runTest(main.dispatcher) {
        observationsEnPanne += ADMIN
        val session = sessionOuverte()
        val vm = vm(session)
        val abonne = launch { vm.fichesConnues.collect {} }
        advanceUntilIdle()
        assertTrue(vm.fichesEnPanne.value)

        session.disconnect()
        session.connect(URL_DU_SERVEUR, "bruno", "secret")
        advanceUntilIdle()

        assertFalse(vm.fichesEnPanne.value)
        abonne.cancel()
    }

    @Test
    fun `une observation relancee qui retombe apres la reponse le dit a la ligne`() = runTest(main.dispatcher) {
        observationsEnPanne += ADMIN
        val vm = vm(sessionOuverte())
        val abonne = launch { vm.fichesConnues.collect {} }
        val abonneVue = launch { vm.vue.collect {} }
        base.donneesPersoDao().rangerFiches(listOf(FicheEntity(ADMIN, "track", PISTE, titre = "Aube")))
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.vue.first { it != null } } }
        advanceUntilIdle()
        assertTrue(vm.fichesEnPanne.value)

        // La relance retombera, mais après que la demande a répondu.
        val panne = CompletableDeferred<Unit>()
        pannesDifferees[ADMIN] = panne
        assertTrue(vm.demanderFiche(EntiteDuServeur("track", PISTE)))
        advanceUntilIdle()
        assertFalse(vm.fichesEnPanne.value)
        panne.complete(Unit)

        // L'observation tourne sur un fil de Room : on attend sa chute en temps réel.
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.fichesEnPanne.first { it } } }
        abonne.cancel()
        abonneVue.cancel()
    }

    private fun fiches(compte: String) = fichesDe.getOrPut(compte) { MutableSharedFlow() }

    private fun repriseDe(lecture: Long) = RepriseAuSignet("remote:$PISTE", PISTE, ADMIN, 0, 12 * MINUTE, lecture)

    private fun TestScope.vm(
        session: ServerSessionRepository,
        magasin: MagasinDeSignets = FauxMagasin(),
        dao: DonneesPersoDao = base.donneesPersoDao(),
        signets: SignetsDuLecteur = SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext),
    ): DonneesPersoViewModel {
        val observees = object : DonneesPersoDao by dao {
            override fun observerFiches(compte: String): Flow<List<FicheEntity>> {
                val signal = pannesDifferees.remove(compte)
                return when {
                    observationsEnPanne.remove(compte) -> flow { throw SQLiteException("disque illisible") }
                    signal != null -> flow {
                        signal.await()
                        throw SQLiteException("disque illisible")
                    }
                    else -> fiches(compte)
                }
            }
        }
        val releve = ReleveDesDonnees(observees, HttpSynchroApi(), session)
        return DonneesPersoViewModel(
            donnees = DonneesPersonnelles(
                dao = observees,
                file = FileDesEcritures(
                    file = base.ecrituresEnAttenteDao(),
                    api = HttpSynchroApi(),
                    session = session,
                    reseau = object : SuiviDuReseau {
                        override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
                    },
                    ouverte = base::fileDEcrituresOuverte,
                ),
                releve = releve,
                session = session,
            ),
            fiches = FichesDuServeur(observees, FakeCatalogApi(), session, backgroundScope),
            signets = signets,
        )
    }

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

    /** Un magasin en mémoire qui note les signets effacés, ou refuse comme une base en panne. */
    private class FauxMagasin(var refuser: Boolean = false) : MagasinDeSignets {
        val effaces = mutableListOf<String>()

        override fun epoque(compte: String): Int = 0

        override suspend fun signet(compte: String, trackId: String): Long? = null

        override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long) = !refuser

        override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String): Boolean {
            if (refuser) return false
            effaces += trackId
            return true
        }
    }

    private companion object {
        const val URL_DU_SERVEUR = "https://musique.example"
        val ADMIN = cleDuCompte(URL_DU_SERVEUR, "admin")
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val MINUTE = 60_000L

        /** Celui du ViewModel : l'observation s'arrête 5 s après le dernier abonné. */
        const val ARRET_MS = 5_000L
    }
}
