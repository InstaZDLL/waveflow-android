package app.waveflow.ui.search

import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.PageDeRecherche
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.SESSION_DE_TEST
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LectureDeLaCopie
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.search.SearchViewModel.Companion.DELAI_DE_FRAPPE_MS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/** Ce que la recherche demande, à qui, et quand (`docs/bibliotheque-unifiee.md`, U19 à U21). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SearchViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val appareil = Library(isLoading = false, songs = listOf(song(1L, "Nuit"), song(2L, "Aube")))
    private val b1 = copieDe(titres = listOf(titreCopie("s1", "Nuit claire")))
    private val reouverte = SessionDesignee(SESSION_DE_TEST.compte, SESSION_DE_TEST.ouvertures + 1)
    private val demandes = mutableListOf<Pair<SessionDesignee, PageDeRecherche>>()
    private var servir: suspend (PageDeRecherche) -> RemoteSearchResults = { page(1) }

    private fun etat(
        filtre: FiltreDeSource,
        contenu: ContenuDuCatalogue.Pret? = null,
        session: SessionDesignee? = SESSION_DE_TEST,
        bibliotheques: List<String> = listOf("b1"),
    ) = EtatDeLaBibliotheque(
        session,
        filtre,
        ListesMelees(appareil, contenu),
        LectureDeLaCopie.PRETE,
        EtatDuCatalogue(session, bibliotheques.map { BibliothequeDuCompte(it, it, copiee = true, releveDu = false) }),
    )

    private val etats = MutableStateFlow(etat(FiltreDeSource.Tout))

    private fun page(nombre: Int, depuis: Int = 0) =
        RemoteSearchResults(songs = List(nombre) { titreCopie("t${depuis + it}", "T%04d".format(depuis + it)).titre })

    private fun modele(calcul: CoroutineDispatcher = mainDispatcherRule.dispatcher) = SearchViewModel(
        etats,
        demander = { session, page ->
            demandes += session to page
            servir(page)
        },
        calcul = calcul,
    )

    private fun eprouver(
        calcul: CoroutineDispatcher = mainDispatcherRule.dispatcher,
        essai: suspend TestScope.(SearchViewModel) -> Unit,
    ) = runTest(mainDispatcherRule.dispatcher) {
        val modele = modele(calcul)
        val suivi = launch(UnconfinedTestDispatcher(testScheduler)) { modele.trouvaille.collect {} }
        modele.ecranOuvert(true)
        essai(modele)
        suivi.cancel()
    }

    private fun SearchViewModel.appuyer() =
        chercherSurLeServeur(checkNotNull(demandeAuServeur(etats.value, query.value, sansPermission = false)))

    private fun TestScope.laisserFinir() {
        advanceTimeBy(DELAI_DE_FRAPPE_MS + 1)
        runCurrent()
    }

    private val SearchViewModel.trouves get() = reponse.value?.trouve?.resultats?.songs.orEmpty().size

    @Test
    fun `la requete cherche dans les listes de la bibliotheque, et les suit`() = eprouver { modele ->
        modele.onQueryChange(" nuit ")
        assertEquals("nuit", modele.trouvaille.value?.requete)
        assertEquals(1, modele.trouvaille.value?.resultats?.titres?.sous(FiltreDeSource.Tout)?.size)

        etats.value = etat(FiltreDeSource.Tout, b1)
        assertEquals(2, modele.trouvaille.value?.resultats?.titres?.sous(FiltreDeSource.Tout)?.size)

        etats.value = etat(FiltreDeSource.Serveur, b1)
        assertEquals(FiltreDeSource.Serveur, modele.trouvaille.value?.fonds?.source)
        assertEquals(1, modele.trouvaille.value?.resultats?.titres?.sous(FiltreDeSource.Tout)?.size)
    }

    @Test
    fun `sans permission, le serveur seul se cherche`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Appareil, b1)
        modele.accesALAppareil(accorde = false)
        modele.onQueryChange("nuit")

        assertEquals(FiltreDeSource.Serveur, modele.trouvaille.value?.fonds?.source)
        modele.accesALAppareil(accorde = true)
        assertEquals(FiltreDeSource.Appareil, modele.trouvaille.value?.fonds?.source)
    }

    @Test
    fun `sous tout, rien ne part sans l'appui, qui n'attend pas`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        laisserFinir()
        assertTrue(demandes.isEmpty())

        modele.appuyer()

        assertEquals(1, demandes.size)
        assertEquals(1, modele.trouves)
    }

    @Test
    fun `sous tout avec l'appareil en echec, l'appui reste demande`() = eprouver { modele ->
        val enEchec = Library(isLoading = false, errorMessage = "Panne")
        etats.value = etats.value.let {
            EtatDeLaBibliotheque(it.session, it.filtre, ListesMelees(enEchec), it.copie, it.catalogue)
        }
        modele.onQueryChange("nuit")
        laisserFinir()

        assertTrue(demandes.isEmpty())
    }

    @Test
    fun `une requete modifiee ne repart pas d'elle-meme, et la reponse d'avant s'en va`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        modele.appuyer()

        modele.onQueryChange("nuits")
        laisserFinir()

        assertEquals(1, demandes.size)
        assertNull(modele.reponse.value)
    }

    @Test
    fun `sous serveur, une seule demande pour un mot tape d'affilee`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        for (lettre in listOf("n", "nu", "nui", "nuit")) {
            modele.onQueryChange(lettre)
            advanceTimeBy(DELAI_DE_FRAPPE_MS / 2)
        }
        assertTrue(demandes.isEmpty())
        laisserFinir()

        assertEquals(listOf("nuit"), demandes.map { it.second.requete })
    }

    @Test
    fun `sous serveur, la demande attend la fin de la frappe, sans plus, et repart avec une autre requete`() =
        eprouver { modele ->
            // Le délai est épinglé à sa valeur, des deux côtés : un délai démesuré
            // passerait sous une avance qui se règle sur lui.
            etats.value = etat(FiltreDeSource.Serveur)
            modele.onQueryChange("nuit")
            advanceTimeBy(299)
            runCurrent()
            assertTrue("rien tant que la frappe peut continuer", demandes.isEmpty())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf("nuit"), demandes.map { it.second.requete })

            modele.onQueryChange("aube")
            laisserFinir()

            assertEquals(listOf("nuit", "aube"), demandes.map { it.second.requete })
        }

    @Test
    fun `sous serveur, vider le champ ou n'y laisser que des espaces ne demande rien`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        listOf("", "   ").forEachIndexed { rang, blanche ->
            modele.onQueryChange("nuit")
            laisserFinir()
            assertEquals(1, modele.trouves)

            modele.onQueryChange(blanche)
            laisserFinir()

            assertEquals("une requête vide ne vaut pas un appel", rang + 1, demandes.size)
            assertNull("la réponse d'avant s'en va", modele.reponse.value)
        }
    }

    @Test
    fun `une frappe coupe la demande en vol`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        var coupee = false
        servir = {
            try {
                awaitCancellation()
            } finally {
                coupee = true
            }
        }
        modele.onQueryChange("nuit")
        laisserFinir()
        assertFalse(coupee)

        modele.onQueryChange("nuits")

        assertTrue(coupee)
    }

    @Test
    fun `sous appareil, tout copie, ou sans session, rien ne part`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        for (muet in listOf(
            etat(FiltreDeSource.Appareil),
            etat(FiltreDeSource.Serveur, b1),
            etat(FiltreDeSource.Serveur, session = null),
        )) {
            etats.value = muet
            laisserFinir()
        }

        assertTrue(demandes.isEmpty())
        assertNull(modele.reponse.value)
    }

    @Test
    fun `une session rouverte sur le meme compte ne reprend pas l'appui de l'ancienne`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        modele.appuyer()

        etats.value = etat(FiltreDeSource.Tout, session = reouverte)
        laisserFinir()

        assertEquals(listOf(SESSION_DE_TEST), demandes.map { it.first })
        assertNull(modele.reponse.value)
    }

    @Test
    fun `sous serveur, la session suivante porte ses propres demandes`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        modele.onQueryChange("nuit")
        laisserFinir()
        etats.value = etat(FiltreDeSource.Serveur, session = reouverte)
        laisserFinir()

        assertEquals(listOf(SESSION_DE_TEST, reouverte), demandes.map { it.first })
        assertEquals(reouverte, modele.reponse.value?.demande?.session)
    }

    @Test
    fun `une bibliotheque copiee entre-temps restreint la recherche deja demandee`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        modele.appuyer()

        etats.value = etat(FiltreDeSource.Tout, b1, bibliotheques = listOf("b1", "b2"))
        laisserFinir()

        assertEquals(listOf(null, "b2"), demandes.map { it.second.bibliotheque })
    }

    @Test
    fun `l'ecran quitte garde la reponse, et rien de neuf ne part`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        modele.onQueryChange("nuit")
        laisserFinir()
        modele.ecranOuvert(false)

        etats.value = etat(FiltreDeSource.Serveur, session = reouverte)
        laisserFinir()
        assertEquals(1, demandes.size)

        etats.value = etat(FiltreDeSource.Serveur)
        modele.ecranOuvert(true)
        laisserFinir()
        assertEquals("le retour retrouve ses pages sans redemander", 1, demandes.size)
        assertEquals(1, modele.trouves)
    }

    @Test
    fun `la suite ajoute une page, un double appui n'en demande qu'une`() = eprouver { modele ->
        servir = { page(it.limite, it.titres) }
        modele.onQueryChange("nuit")
        modele.appuyer()
        val limite = demandes.single().second.limite
        val reprise = CompletableDeferred<Unit>()
        servir = {
            reprise.await()
            // Pleine : une page courte finirait la lecture, et tairait à elle seule l'appui en trop.
            page(it.limite, it.titres)
        }

        modele.suiteDuServeur()
        assertTrue(modele.reponse.value!!.enCours)
        assertEquals("les pages lues restent", limite, modele.trouves)
        modele.suiteDuServeur()
        reprise.complete(Unit)
        runCurrent()

        assertEquals(listOf(0, limite), demandes.map { it.second.titres })
        assertEquals(2 * limite, modele.trouves)
        assertTrue(modele.reponse.value!!.trouve.encoreDesTitres)

        servir = { page(3, it.titres) }
        modele.suiteDuServeur()

        assertEquals(2 * limite + 3, modele.trouves)
        assertFalse(modele.reponse.value!!.trouve.encoreDesTitres)
    }

    @Test
    fun `une page qui echoue garde les autres, et se refait`() = eprouver { modele ->
        servir = { page(it.limite, it.titres) }
        modele.onQueryChange("nuit")
        modele.appuyer()
        val limite = modele.trouves

        servir = { error("panne") }
        modele.suiteDuServeur()
        assertTrue(modele.reponse.value!!.erreur != null)
        assertEquals(limite, modele.trouves)

        servir = { page(1, it.titres) }
        modele.suiteDuServeur()
        assertNull(modele.reponse.value!!.erreur)
        assertEquals(limite + 1, modele.trouves)
        assertEquals(listOf(0, limite, limite), demandes.map { it.second.titres })
    }

    @Test
    fun `revenir en tapant a une requete deja demandee ne la redemande pas`() = eprouver { modele ->
        modele.onQueryChange("nuit")
        modele.appuyer()
        modele.onQueryChange("nuit ")
        assertEquals("un espace ne change pas la requête", 1, modele.trouves)

        modele.onQueryChange("nui")
        modele.onQueryChange("nuit")
        laisserFinir()

        assertEquals(1, demandes.size)
        assertNull(modele.reponse.value)
    }

    @Test
    fun `l'ecran quitte pendant le delai de frappe, la demande attend son retour`() = eprouver { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        modele.onQueryChange("nuit")
        modele.ecranOuvert(false)
        laisserFinir()
        assertTrue(demandes.isEmpty())

        modele.ecranOuvert(true)
        laisserFinir()

        assertEquals(1, demandes.size)
    }

    @Test
    fun `une demande retenue ne part pas au retour si le filtre est passe a appareil`() =
        rienNePartAuRetour(etat(FiltreDeSource.Appareil))

    @Test
    fun `une demande retenue ne part pas au retour si tout a ete copie`() =
        rienNePartAuRetour(etat(FiltreDeSource.Serveur, b1))

    /**
     * L'ordre qui trahit une attente du seul retour : signalé depuis une
     * coroutine, il réveille l'attente avant que la demande nouvelle ne soit
     * calculée, et un fil de calcul libre envoie la requête aussitôt.
     */
    private fun rienNePartAuRetour(entreTemps: EtatDeLaBibliotheque) = eprouver(FilLibre) { modele ->
        etats.value = etat(FiltreDeSource.Serveur)
        modele.onQueryChange("nuit")
        modele.ecranOuvert(false)
        laisserFinir()

        etats.value = entreTemps
        launch(UnconfinedTestDispatcher(testScheduler)) { modele.ecranOuvert(true) }
        laisserFinir()

        assertTrue("$demandes", demandes.isEmpty())
        assertNull(modele.reponse.value)
    }

    @Test
    fun `chaque page se fond sur le fil de calcul`() = runTest(mainDispatcherRule.dispatcher) {
        val calcul = FilDeCalcul(StandardTestDispatcher(testScheduler))
        val lectures = mutableListOf<Boolean>()
        servir = { demande ->
            val titres = page(demande.limite, demande.titres).songs
            RemoteSearchResults(
                songs = object : AbstractList<RemoteSong>() {
                    override val size = titres.size
                    override fun get(index: Int) = titres[index].also { lectures += calcul.enTravail }
                },
            )
        }
        val modele = modele(calcul)
        modele.ecranOuvert(true)
        modele.onQueryChange("nuit")
        modele.appuyer()
        runCurrent()
        modele.suiteDuServeur()
        runCurrent()

        assertEquals(2, demandes.size)
        assertEquals(2 * demandes.first().second.limite, modele.trouves)
        assertEquals("lu hors du fil de calcul", setOf(true), lectures.toSet())
    }

    /** Un autre fil, que rien n'occupe : ce qu'on lui confie s'exécute aussitôt. */
    private object FilLibre : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    /** Dit si ce qui s'exécute lui a été confié. */
    private class FilDeCalcul(private val fil: CoroutineDispatcher) : CoroutineDispatcher() {
        var enTravail = false
            private set

        override fun dispatch(context: CoroutineContext, block: Runnable) = fil.dispatch(context) {
            enTravail = true
            try {
                block.run()
            } finally {
                enTravail = false
            }
        }
    }
}
