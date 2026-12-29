package app.waveflow.data.remote

import androidx.lifecycle.viewModelScope
import app.waveflow.data.LibraryStore
import app.waveflow.data.MusicRepository
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.testing.FakePreferencesStore
import app.waveflow.testing.song
import app.waveflow.ui.library.ElementDeListe
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LectureDeLaCopie
import app.waveflow.ui.library.LibraryViewModel
import app.waveflow.ui.library.SortOrder
import app.waveflow.ui.library.vueDe
import app.waveflow.ui.navigation.LibraryTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * L'état de la bibliothèque unifiée, avec la vraie copie, sa vraie relève et un
 * serveur de test : une seule session par état, l'appareil sans attendre, le
 * filtre par compte (`docs/bibliotheque-unifiee.md`, U2, U3, U5, U7, U13, U14).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
internal class BibliothequeUnifieeTest : BancDuCatalogue() {

    private val morceaux = MutableStateFlow<List<Song>?>(listOf(song(1L, "Aube"), song(2L, "Brume")))
    private var lecture: Flow<List<Song>> = morceaux.filterNotNull()
    private var accorde = true
    private val calcul = CalculRetenable()
    private val reglages = FakePreferencesStore()
    private lateinit var appareil: LibraryStore
    private lateinit var modele: LibraryViewModel

    @Before
    fun ouvrirLaBibliotheque() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        appareil = LibraryStore(
            object : MusicRepository {
                override fun observeSongs(): Flow<List<Song>> = lecture
            },
            portee,
            accesAccorde = { accorde },
        )
        modele = LibraryViewModel(
            appareil,
            session,
            FiltresDesComptes(reglages, donneesPersonnelles()),
            CatalogueDuServeur(dao, session, releve, ServerHttp()),
            releve,
            calcul,
        )
    }

    private fun donneesPersonnelles() = DonneesPersonnelles(
        dao = principale.donneesPersoDao(),
        file = FileDesEcritures(
            file = principale.ecrituresEnAttenteDao(),
            api = HttpSynchroApi(),
            session = session,
            reseau = object : SuiviDuReseau {
                override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
            },
            ouverte = principale::fileDEcrituresOuverte,
        ),
        releve = donnees,
        session = session,
    )

    @After
    fun fermer() {
        // Attendues, pas seulement annulées : une coroutine qui finit sur un autre
        // fil lirait encore Dispatchers.Main pendant qu'il se retire.
        runBlocking { modele.viewModelScope.coroutineContext.job.cancelAndJoin() }
        Dispatchers.resetMain()
    }

    private val etat: EtatDeLaBibliotheque get() = modele.etat.value

    private suspend fun attendre(condition: (EtatDeLaBibliotheque) -> Boolean): EtatDeLaBibliotheque {
        while (!condition(etat)) delay(5)
        return etat
    }

    private fun EtatDeLaBibliotheque.titres(filtre: FiltreDeSource = FiltreDeSource.Tout) =
        listes.titres(SortOrder.Titre).sous(filtre)

    private fun EtatDeLaBibliotheque.duServeur() = listes.titres(SortOrder.Titre).fileDuServeur().size

    private fun EtatDeLaBibliotheque.deLAppareil() = listes.titres(SortOrder.Titre).fileDeLAppareil().size

    /**
     * Les morceaux de l'appareil, dont le mélange avec le serveur attend que
     * l'appareil seul ait été vu : sans cela, l'état suivant peut l'écraser
     * avant qu'un collecteur ne le lise, et le test en dépendrait.
     *
     * Le mélange se reconnaît à la fonction qui lit, pas au nombre de lectures :
     * une vue de plus à ranger d'avance ne le déplace pas. [retenu] dit s'il a
     * bien eu lieu : une fonction renommée ferait tomber les tests, pas la garde.
     */
    private inner class MorceauxRetenus : AbstractList<Song>() {
        private val chansons = listOf(song(1L, "Aube"), song(2L, "Brume"))
        private val vu = CountDownLatch(1)

        @Volatile
        var retenu = false
            private set

        override val size get() = chansons.size

        override fun get(index: Int): Song {
            if (index == 0 && Throwable().stackTrace.any { it.methodName == "meler" }) {
                retenu = true
                assertTrue("l'appareil seul ne s'est pas montré", vu.await(5, TimeUnit.SECONDS))
            }
            return chansons[index]
        }

        fun voir(etat: EtatDeLaBibliotheque) {
            if (etat.titres(FiltreDeSource.Appareil).size == 2) vu.countDown()
        }
    }

    /** Le fil des listes, qui peut se tenir en suspens : les états publiés entre-temps se fondent en un seul. */
    private class CalculRetenable : CoroutineDispatcher() {
        private val file = mutableListOf<Pair<CoroutineContext, Runnable>>()
        private var retenu = false

        override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(file) {
            if (retenu) file += context to block else Dispatchers.Default.dispatch(context, block)
        }

        fun retenir() = synchronized(file) { retenu = true }

        fun liberer() = synchronized(file) {
            retenu = false
            file.forEach { (contexte, bloc) -> Dispatchers.Default.dispatch(contexte, bloc) }
            file.clear()
        }
    }

    /** Fait lire à l'appareil des [MorceauxRetenus]. Pas par [morceaux], qui garderait sa liste, égale. */
    private fun retenirLesMorceaux() = MorceauxRetenus().also {
        lecture = flow {
            emit(it)
            awaitCancellation()
        }
    }

    private suspend fun copierTrois() {
        serveur.remplir(3)
        releve.tournee()
    }

    @Test
    fun `l'appareil et la copie se montrent ensemble, sous leur session`() = eprouver {
        copierTrois()
        modele.onAudioAccessGranted()
        modele.bibliothequeOuverte()

        val vu = attendre { it.copie == LectureDeLaCopie.PRETE && it.deLAppareil() == 2 }

        assertEquals(session.designee(), vu.session)
        assertEquals(5, vu.titres().size)
        assertEquals(3, vu.duServeur())
    }

    @Test
    fun `l'appareil se montre avant la copie, meme quand celle-ci est deja lue`() = eprouver {
        copierTrois()
        val retenus = retenirLesMorceaux()
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it.also(retenus::voir) } }
        modele.bibliothequeOuverte()
        attendre { it.duServeur() == 3 }

        modele.onAudioAccessGranted()
        attendre { it.deLAppareil() == 2 && it.duServeur() == 3 }
        suivi.cancel()

        assertTrue("le mélange n'a pas été retenu", retenus.retenu)
        val premier = vus.first { it.deLAppareil() == 2 }
        assertEquals("sans attendre le mélange", 2, premier.titres().size)
    }

    @Test
    fun `sous serveur, l'appareil qui finit de se lire ne retire pas la liste montree`() = eprouver {
        copierTrois()
        val retenus = retenirLesMorceaux()
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it.also(retenus::voir) } }
        modele.bibliothequeOuverte()
        val montree = attendre { it.duServeur() == 3 }

        modele.onAudioAccessGranted()
        attendre { it.deLAppareil() == 2 && it.titres().size == 5 }
        suivi.cancel()

        assertTrue("le mélange n'a pas été retenu", retenus.retenu)
        val apres = vus.dropWhile { it !== montree }
        assertTrue("l'étape de l'appareil seul", apres.any { it.deLAppareil() == 2 && it.titres().size == 2 })
        for (vu in apres) {
            assertEquals(3, vu.titres(FiltreDeSource.Serveur).size)
            assertEquals(LectureDeLaCopie.PRETE, vu.copie)
        }
    }

    @Test
    fun `l'acces accorde apres une lecture sans lui ne dit jamais l'appareil vide`() = eprouver {
        copierTrois()
        // Le service, démarré par un titre du serveur, a lu l'appareil avant l'accord.
        accorde = false
        lecture = flow {
            emit(emptyList())
            awaitCancellation()
        }
        appareil.load()
        modele.bibliothequeOuverte()
        attendre { it.duServeur() == 3 && it.listes.appareil.sansAcces }
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it } }

        accorde = true
        val suite = CompletableDeferred<Unit>()
        lecture = morceaux.filterNotNull().onStart { suite.await() }
        modele.onAudioAccessGranted()
        attendre { it.listes.appareil.isLoading && !it.listes.appareil.sansAcces }
        suite.complete(Unit)
        attendre { it.titres().size == 5 }
        suivi.cancel()

        for (vu in vus) {
            val tout = vueDe(vu, LibraryTab.Songs, SortOrder.Titre, sansPermission = false)
            assertTrue("les lignes du serveur restent", tout.nombre >= 3)
            val seul = vueDe(
                EtatDeLaBibliotheque(vu.session, FiltreDeSource.Appareil, vu.listes, vu.copie, vu.catalogue),
                LibraryTab.Songs,
                SortOrder.Titre,
                sansPermission = false,
            )
            assertTrue("vide à tort", seul.enLecture || seul.nombre == 2)
        }
    }

    @Test
    fun `relire l'appareil apres un echec ne retire jamais les lignes du serveur`() = eprouver {
        copierTrois()
        lecture = flow { error("illisible") }
        modele.onAudioAccessGranted()
        modele.bibliothequeOuverte()
        val enEchec = attendre { it.duServeur() == 3 && it.listes.appareil.errorMessage != null }
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it } }
        val suite = CompletableDeferred<Unit>()
        lecture = flow {
            suite.await()
            // Lente à mêler : l'étape d'avant le mélange se voit.
            emit(
                object : AbstractList<Song>() {
                    override val size = 1
                    override fun get(index: Int): Song {
                        if (!appareil.library.value.isLoading) Thread.sleep(100)
                        return song(1L, "Aube")
                    }
                },
            )
            awaitCancellation()
        }

        modele.retry()
        attendre { it.listes.appareil.relecture }
        suite.complete(Unit)
        attendre { it.titres().size == 4 }
        suivi.cancel()

        assertTrue(vus.first() === enEchec)
        // Sous « Appareil », les morceaux relus n'attendent pas d'être mêlés (U13).
        assertTrue(vus.any { it.titres(FiltreDeSource.Appareil).size == 1 && it.titres().size == 3 })
        for (vu in vus) {
            val vue = vueDe(vu, LibraryTab.Songs, SortOrder.Titre, sansPermission = false)
            assertNull(vue.attendue)
            assertEquals(3, vu.titres(vue.montre).count { it is ElementDeListe.DuServeur })
        }
    }

    @Test
    fun `apres un echec, une relecture trop breve pour se voir montre l'appareil et garde le serveur`() = eprouver {
        lecture = flow { error("illisible") }
        relireSansSeVoir({ it.errorMessage != null }) { modele.retry() }
    }

    @Test
    fun `apres l'accord, une relecture trop breve pour se voir montre l'appareil et garde le serveur`() = eprouver {
        accorde = false
        lecture = flow {
            emit(emptyList())
            awaitCancellation()
        }
        relireSansSeVoir({ it.sansAcces }) {
            accorde = true
            modele.onAudioAccessGranted()
        }
    }

    /** Lit l'appareil jusqu'à [depart], puis [relire] aboutit pendant que les listes sont retenues. */
    private suspend fun CoroutineScope.relireSansSeVoir(depart: (Library) -> Boolean, relire: () -> Unit) {
        copierTrois()
        appareil.load()
        modele.bibliothequeOuverte()
        attendre { it.duServeur() == 3 && depart(it.listes.appareil) }
        // Le calcul de cet état se termine avant qu'on le retienne.
        delay(100)
        val retenus = retenirLesMorceaux()
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it.also(retenus::voir) } }

        calcul.retenir()
        try {
            relire()
            assertFalse("la relecture a abouti", appareil.library.value.isLoading)
        } finally {
            // Retenu, le modèle ne finirait jamais de s'annuler : l'échec figerait la suite.
            calcul.liberer()
        }
        attendre { it.titres().size == 5 }
        suivi.cancel()

        val relus = vus.drop(1)
        assertTrue("la lecture ne s'est pas vue", relus.none { it.listes.appareil.isLoading })
        assertTrue("le mélange n'a pas été retenu", retenus.retenu)
        // Le mélange attendait cette étape : l'appareil seul, sans lui.
        assertEquals(2, relus.first().titres(FiltreDeSource.Appareil).size)
        for (vu in relus) assertEquals(3, vu.titres().count { it is ElementDeListe.DuServeur })
    }

    @Test
    fun `la copie ne se lit pas avant l'ouverture de la bibliotheque`() = eprouver {
        copierTrois()
        modele.onAudioAccessGranted()
        attendre { it.deLAppareil() == 2 && it.session != null }
        delay(200)

        assertEquals(0, etat.duServeur())
        modele.bibliothequeOuverte()
        attendre { it.duServeur() == 3 }
    }

    @Test
    fun `ouvrir la bibliotheque releve le catalogue s'il date`() = eprouver {
        copierTrois()
        serveur.demandes()
        heure = 16 * 60_000L

        modele.bibliothequeOuverte()
        releve.tournee()

        assertTrue(serveur.demandes().any { it.startsWith("/api/v2/libraries") })
    }

    @Test
    fun `le filtre est celui de chaque compte, et revient a la reconnexion`() = eprouver {
        val alice = attendre { it.session != null }.session!!
        assertEquals(FiltreDeSource.Tout, etat.filtre)
        modele.filtrer(alice, FiltreDeSource.Serveur)
        attendre { it.filtre == FiltreDeSource.Serveur }

        session.disconnect()
        attendre { it.session == null }
        session.connect(serveur.adresse, "bruno", "x")
        assertEquals(FiltreDeSource.Tout, attendre { it.session != null }.filtre)

        session.disconnect()
        attendre { it.session == null }
        session.connect(serveur.adresse, COMPTE, "x")
        assertEquals(FiltreDeSource.Serveur, attendre { it.session != null }.filtre)
    }

    @Test
    fun `un changement de compte ne montre jamais l'ancien, filtre et copie changent ensemble`() = eprouver {
        copierTrois()
        reglages.setFiltreDeSource(compte(), FiltreDeSource.Serveur)
        modele.onAudioAccessGranted()
        modele.bibliothequeOuverte()
        val alice = session.designee()
        val vus = CopyOnWriteArrayList<EtatDeLaBibliotheque>()
        val suivi = launch(Dispatchers.Unconfined) { modele.etat.collect { vus += it } }
        val avant = attendre { it.duServeur() == 3 }

        session.disconnect()
        // L'état publié peut avoir une session de retard : ce qui se montre, non.
        assertEquals(0, modele.aMontrer(avant).duServeur())
        session.connect(serveur.adresse, "bruno", "x")
        val bruno = session.designee()
        attendre { it.session == bruno && it.copie == LectureDeLaCopie.PRETE && it.deLAppareil() == 2 }
        suivi.cancel()

        for (vu in vus) {
            val siens = vu.titres().filterIsInstance<ElementDeListe.DuServeur<*>>().size
            if (vu.session != alice) assertEquals("${vu.session}", 0, siens)
            assertEquals(vu.session == alice, vu.filtre == FiltreDeSource.Serveur && vu.session != null)
            assertTrue(vu.catalogue == null || vu.catalogue.session == vu.session)
        }
    }

    @Test
    fun `une releve en echec garde la copie et le dit`() = eprouver {
        copierTrois()
        modele.bibliothequeOuverte()
        attendre { it.duServeur() == 3 }
        serveur.avant = { MockResponse().setResponseCode(503) }

        modele.reessayerLeCatalogue()
        releve.tournee()

        val vu = attendre { it.catalogue?.panne == PanneDuCatalogue.SERVEUR }
        assertEquals(3, vu.duServeur())
    }

    @Test
    fun `accepter une demande remplacee ne donne rien, et la nouvelle reste a montrer`() = eprouver {
        serveur.remplir(3)
        val ancienne = estimer()
        modele.refuser(ancienne)
        attendre { it.catalogue != null && it.catalogue.demande == null }
        modele.releverMaintenant()
        releve.tournee()
        val nouvelle = attendre { it.catalogue?.demande != null }.catalogue!!.demande!!

        modele.accepter(ancienne)
        assertFalse(etat.catalogue!!.sousAccord)
        assertEquals(nouvelle, etat.catalogue!!.demande)

        modele.accepter(nouvelle)
        assertNull(attendre { it.catalogue!!.sousAccord }.catalogue!!.demande)
    }

    @Test
    fun `une fois publiees, les titres n'ont plus rien a ranger pour l'ecran`() = eprouver {
        val lectures = CopyOnWriteArrayList<Int>()
        // Un tri fait après coup, pendant une composition, relirait la liste.
        morceaux.value = object : AbstractList<Song>() {
            override val size = 1
            override fun get(index: Int): Song = song(1L, "Aube").also { lectures += index }
        }
        copierTrois()
        modele.onAudioAccessGranted()
        modele.bibliothequeOuverte()
        // Attendue sans lire ses listes : les lire les rangerait, à la place du ViewModel.
        val etat = attendre { it.copie == LectureDeLaCopie.PRETE && it.listes.appareil.songs.size == 1 }
        lectures.clear()

        // Celles qui restent quand la session se ferme aussi.
        for (listes in listOf(etat.listes, etat.sous(null).listes)) {
            for (ordre in SortOrder.entries) {
                for (filtre in FiltreDeSource.entries) {
                    listes.titres(ordre).sous(filtre)
                }
            }
        }

        assertEquals(emptyList<Int>(), lectures)
    }
}
