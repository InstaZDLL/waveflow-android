package app.waveflow.data.remote

import androidx.lifecycle.viewModelScope
import app.waveflow.data.LibraryStore
import app.waveflow.data.MusicRepository
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Song
import app.waveflow.testing.FakePreferencesStore
import app.waveflow.testing.song
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LibraryViewModel
import app.waveflow.ui.search.PartieDuServeur
import app.waveflow.ui.search.SearchViewModel
import app.waveflow.ui.search.VueDeLaRecherche
import app.waveflow.ui.search.vueDeLaRecherche
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La recherche commune de bout en bout : la vraie copie, sa vraie relève, le
 * vrai client et un serveur de test (`docs/bibliotheque-unifiee.md`, U19 à U21).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
internal class RechercheUnifieeTest : BancDuCatalogue() {

    private lateinit var bibliotheque: LibraryViewModel
    private lateinit var recherche: SearchViewModel

    @Before
    fun ouvrirLaRecherche() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val file = FileDesEcritures(
            file = principale.ecrituresEnAttenteDao(),
            api = HttpSynchroApi(),
            session = session,
            reseau = object : SuiviDuReseau {
                override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
            },
            ouverte = principale::fileDEcrituresOuverte,
        )
        bibliotheque = LibraryViewModel(
            LibraryStore(
                object : MusicRepository {
                    override fun observeSongs(): Flow<List<Song>> = flowOf(listOf(song(1L, "Titre b1 local")))
                },
                portee,
            ),
            session,
            FiltresDesComptes(
                FakePreferencesStore(),
                DonneesPersonnelles(principale.donneesPersoDao(), file, donnees, session),
            ),
            CatalogueDuServeur(dao, session, releve, ServerHttp()),
            releve,
        )
        recherche = SearchViewModel(bibliotheque.etat, CatalogRepository(HttpCatalogApi(), session)::chercher)
        val _ = portee.launch { recherche.trouvaille.collect {} }
        bibliotheque.onAudioAccessGranted()
        bibliotheque.rechercheOuverte()
        recherche.ecranOuvert(true)
    }

    @After
    fun fermer() {
        // Attendues avant de retirer Dispatchers.Main, qu'une coroutine qui finit ailleurs lirait encore.
        runBlocking {
            for (modele in listOf(recherche, bibliotheque)) {
                modele.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
        Dispatchers.resetMain()
    }

    private val etat: EtatDeLaBibliotheque get() = bibliotheque.aMontrer(bibliotheque.etat.value)

    private fun vue() = vueDeLaRecherche(
        recherche.query.value,
        etat,
        recherche.trouvaille.value,
        recherche.reponse.value,
        sansPermission = false,
    )

    private suspend fun attendre(condition: (VueDeLaRecherche) -> Boolean): VueDeLaRecherche {
        while (true) vue().let { if (condition(it)) return it else delay(5) }
    }

    private val VueDeLaRecherche.titres get() = resultats.titres.sous(FiltreDeSource.Tout).size
    private val VueDeLaRecherche.distants
        get() = (serveur as? PartieDuServeur.Montree)?.reponse?.takeIf {
            !it.enCours
        }?.trouve?.resultats?.songs?.map { it.id }

    private fun recherches() = serveur.demandes().filter { "/search" in it }

    @Test
    fun `tout copie, la copie repond avec l'appareil, et le serveur n'est pas demande`() = eprouver {
        serveur.remplir(3)
        releve.tournee()
        recherche.onQueryChange("titre b1")

        val vue = attendre { it.titres == 4 && it.serveur == PartieDuServeur.Absente }

        assertTrue(vue.marques)
        bibliotheque.filtrer(session.designee()!!, FiltreDeSource.Serveur)
        assertEquals(3, attendre { it.filtre == FiltreDeSource.Serveur && it.titres > 0 }.titres)
        assertTrue(recherches().isEmpty())
    }

    @Test
    fun `une bibliotheque rejointe se cherche sur le serveur, elle seule, jusqu'a sa copie`() = eprouver {
        serveur.remplir(3)
        releve.tournee()
        serveur.bibliotheques["b2"] = 5L
        serveur.remplir(2, "b2")
        liaisons.value = FACTUREE
        releve.reessayer()
        releve.tournee()
        serveur.demandes()
        recherche.onQueryChange("t0000")

        val proposee = attendre { it.serveur is PartieDuServeur.Proposee }.serveur as PartieDuServeur.Proposee
        assertEquals(setOf("b2"), proposee.demande.bibliotheques)
        recherche.chercherSurLeServeur(proposee.demande)

        assertEquals(listOf("b2-t00000", "b2-t00001"), attendre { it.distants != null }.distants)
        assertTrue(recherches().single().contains("library_id=b2"))

        liaisons.value = LIBRE
        releve.reessayer()
        releve.tournee()
        // La copie prend la suite : les mêmes titres, dans la liste cette fois.
        val _ = attendre { vue ->
            val copies = vue.resultats.titres.fileDuServeur().map { it.titre.id }
            vue.serveur == PartieDuServeur.Absente && copies.containsAll(listOf("b2-t00000", "b2-t00001"))
        }
    }

    @Test
    fun `sans copie, le serveur repond, et la session suivante ne montre rien de l'ancienne`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        releve.tournee()
        recherche.onQueryChange("b1-t")
        val proposee = attendre { it.serveur is PartieDuServeur.Proposee }.serveur as PartieDuServeur.Proposee
        recherche.chercherSurLeServeur(proposee.demande)
        assertEquals(3, attendre { it.distants != null }.distants?.size)

        rouvrir()

        assertEquals("dès l'instant où elle s'ouvre", null, vue().distants)
        val apres = attendre { it.serveur is PartieDuServeur.Proposee }.serveur as PartieDuServeur.Proposee
        assertEquals(session.designee(), apres.demande.session)
    }
}
