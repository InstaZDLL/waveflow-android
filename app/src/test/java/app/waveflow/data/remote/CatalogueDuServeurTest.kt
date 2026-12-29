package app.waveflow.data.remote

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.CatalogueDao
import app.waveflow.data.local.CatalogueDatabase
import app.waveflow.data.local.SignetEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.testing.AlbumServi
import app.waveflow.testing.ArtisteServi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FauxServeurDuCatalogue
import app.waveflow.testing.TitreServi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

/**
 * Ce que les écrans lisent de la copie, et son effacement avec le compte, sur
 * deux bases (`docs/bibliotheque-unifiee.md`, U7, U13, C1, C3 ;
 * `docs/donnees-personnelles.md`, D8 bis et D8 ter).
 */
@RunWith(RobolectricTestRunner::class)
class CatalogueDuServeurTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val serveur = FauxServeurDuCatalogue()
    private lateinit var catalogue: CatalogueDatabase
    private lateinit var principale: WaveFlowDatabase
    private val magasin = FakeSessionStore()
    private lateinit var session: ServerSessionRepository
    private lateinit var donnees: ReleveDesDonnees
    private lateinit var releve: ReleveDuCatalogue
    private lateinit var copie: CatalogueDuServeur
    private val dao: CatalogueDao get() = catalogue.catalogueDao()
    private val liaisons = MutableStateFlow(EtatDeLiaison(Liaison.LIBRE, 1))
    private val portee = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val compte: String get() = cleDuCompte(serveur.adresse, "admin")

    @Before
    fun preparer() {
        effacerLesBases()
        serveur.demarrer()
        catalogue = CatalogueDatabase.build(context)
        principale = WaveFlowDatabase.build(context)
        session = ServerSessionRepository(FakeServerApi(), magasin, "Pixel")
        donnees = ReleveDesDonnees(principale.donneesPersoDao(), HttpSynchroApi(), session, dao::effacerLeCompte)
        releve = ReleveDuCatalogue(dao, ClientDuCatalogue(ServerHttp()), session, donnees, liaisons) { 0 }
        copie = CatalogueDuServeur(dao, session, releve, ServerHttp())
        val _ = portee.launch { releve.ecouter() }
    }

    @After
    fun ranger() {
        portee.cancel()
        catalogue.close()
        principale.close()
        serveur.web.shutdown()
        effacerLesBases()
    }

    @Test
    fun `la copie se lit avec ses comptes, ceux d'artiste sans les autres credits`() = eprouver {
        serveur.albums += AlbumServi("a1", artiste = "p1")
        serveur.artistes += listOf("p1", "p2", "compositeur").map { ArtisteServi(it) }
        serveur.titres += TitreServi("t1", artistes = listOf("p1", "p2"), contributeurs = listOf("compositeur"))
        serveur.titres += TitreServi("t2", artistes = listOf("p1"))
        ouvrir()
        releve.tournee()

        val pret = pret { it.titres.size == 2 }

        assertEquals(
            mapOf("p1" to 2, "p2" to 1, "compositeur" to 0),
            pret.artistes.associate {
                it.artiste.id to
                    it.titres
            },
        )
        assertEquals(1, pret.artistes.single { it.artiste.id == "p1" }.artiste.albumCount)
        val album = pret.albums.single()
        assertEquals(2, album.titres)
        assertEquals("b1", album.bibliotheque)
        assertEquals("${serveur.adresse}/api/v2/artwork/pochette-a1", album.album.artworkUri.toString())
        val titre = pret.titres.single { it.titre.id == "t1" }
        assertEquals("empreinte-t1", titre.fullHash)
        assertEquals("a1", titre.titre.albumId)
    }

    @Test
    fun `avant la relecture de la session, la copie se charge, et sans session elle le dit`() = eprouver {
        assertEquals(ContenuDuCatalogue.Chargement, copie.contenu.first())
        session.restore()
        assertEquals(ContenuDuCatalogue.SansSession, copie.contenu.first())
    }

    @Test
    fun `un changement de compte ne montre jamais une ligne de l'ancien`() = eprouver {
        serveur.remplir(3)
        ouvrir()
        releve.tournee()
        val vus = CopyOnWriteArrayList<ContenuDuCatalogue>()
        val suivi = launch(Dispatchers.Default) { copie.contenu.collect { vus += it } }
        attendre { vus.any { it is ContenuDuCatalogue.Pret && it.titres.size == 3 } }

        session.disconnect()
        session.connect(serveur.adresse, "bruno", "x")
        val bruno = session.designee()!!
        attendre { vus.lastOrNull().let { it is ContenuDuCatalogue.Pret && it.session == bruno } }
        suivi.cancel()

        val pretes = vus.filterIsInstance<ContenuDuCatalogue.Pret>()
        assertTrue(pretes.filter { it.session == bruno }.all { it.titres.isEmpty() })
        assertTrue(pretes.filter { it.session != bruno }.all { it.session.compte == compte })
    }

    @Test
    fun `l'etat nomme la bibliotheque qui attend, et propose de la relever sur le forfait`() = eprouver {
        serveur.remplir(3)
        liaisons.value = EtatDeLiaison(Liaison.FACTUREE, 2)
        ouvrir()
        releve.tournee()

        val attente = copie.etat.first { it.bibliotheques.isNotEmpty() }
        assertEquals(
            BibliothequeDuCompte("b1", "Bibliothèque b1", copiee = false, releveDu = true),
            attente.bibliotheques.single(),
        )
        assertTrue(attente.peutReleverMaintenant)

        releve.releverMaintenant()
        releve.tournee()
        val demandee = copie.etat.first { it.demande != null }
        assertFalse(demandee.peutReleverMaintenant)

        assertTrue(releve.accepter(demandee.demande!!))
        assertTrue(copie.etat.first { it.sousAccord }.sousAccord)
        releve.tournee()
        val fait = copie.etat.first { it.bibliotheques.singleOrNull()?.copiee == true && !it.sousAccord }
        assertFalse(fait.peutReleverMaintenant)
        assertEquals(ActiviteDuCatalogue.REPOS, fait.activite)
    }

    @Test
    fun `l'etat dit le releve que trois essais n'ont pas suffi a finir`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("artists" in it.path!!) serveur.annoncer("track", "b1-t00000")
            null
        }
        ouvrir()
        releve.tournee()
        assertTrue(copie.etat.first { it.bibliotheques.singleOrNull()?.enPause == true }.bibliotheques[0].releveDu)

        serveur.avant = { null }
        releve.reessayer()
        releve.tournee()
        assertFalse(copie.etat.first { it.bibliotheques.singleOrNull()?.copiee == true }.bibliotheques[0].enPause)
    }

    @Test
    fun `une estimation en panne, reprise sur un reseau libre, se dit un releve`() = eprouver {
        serveur.remplir(3)
        liaisons.value = EtatDeLiaison(Liaison.FACTUREE, 2)
        ouvrir()
        releve.tournee()
        serveur.avant = { MockResponse().setResponseCode(500) }
        releve.releverMaintenant()
        releve.tournee()
        val activites = CopyOnWriteArrayList<ActiviteDuCatalogue>()
        serveur.avant = {
            if ("songs" in
                it.path!!
            ) {
                activites += runBlocking { copie.etat.first { vu -> vu.session != null }.activite }
            }
            null
        }
        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 1)
        releve.reessayer()

        releve.tournee()

        assertEquals(listOf(ActiviteDuCatalogue.RELEVE), activites)
    }

    @Test
    fun `sans reseau, l'etat ne dit pas le serveur en panne`() = eprouver {
        serveur.avant = { MockResponse().setResponseCode(500) }
        ouvrir()
        releve.tournee()
        assertEquals(PanneDuCatalogue.SERVEUR, copie.etat.first { it.session != null }.panne)

        liaisons.value = EtatDeLiaison(Liaison.ABSENTE)

        val etat = copie.etat.first { it.session != null }
        assertNull(etat.panne)
        assertFalse(etat.peutReleverMaintenant)
    }

    @Test
    fun `une copie que la base refuse se dit illisible`() = eprouver {
        ouvrir()
        catalogue.openHelper.writableDatabase.execSQL("DROP TABLE titres_du_catalogue")

        val lue = copie.contenu.first { it != ContenuDuCatalogue.Chargement }

        assertEquals(ContenuDuCatalogue.Illisible(session.designee()!!), lue)
    }

    @Test
    fun `une lecture tombee repart au Reessayer, et l'etat dit le telephone en panne d'ici la`() = eprouver {
        serveur.remplir(3)
        ouvrir()
        releve.tournee()
        val sql = catalogue.openHelper.writableDatabase
        sql.execSQL("ALTER TABLE bibliotheques_du_catalogue RENAME TO mise_de_cote")
        val vus = CopyOnWriteArrayList<ContenuDuCatalogue>()
        val etats = CopyOnWriteArrayList<EtatDuCatalogue>()
        val suivis = listOf(
            launch(Dispatchers.Default) { copie.contenu.collect { vus += it } },
            launch(Dispatchers.Default) { copie.etat.collect { etats += it } },
        )
        attendre { vus.lastOrNull() is ContenuDuCatalogue.Illisible }
        attendre { etats.lastOrNull()?.panne == PanneDuCatalogue.TELEPHONE }

        sql.execSQL("ALTER TABLE mise_de_cote RENAME TO bibliotheques_du_catalogue")
        releve.reessayer()

        attendre { vus.last().let { it is ContenuDuCatalogue.Pret && it.titres.size == 3 } }
        attendre { etats.last().let { it.panne == null && it.bibliotheques.size == 1 } }
        suivis.forEach { it.cancel() }
    }

    // --- L'effacement, sur deux bases (C1, D8 ter) ---

    @Test
    fun `l'effacement d'un compte vide les deux bases`() = eprouver {
        copierAvecUnSignet()
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))

        donnees.effacerLeCompte(compte)

        assertTrue(dao.bibliotheques(compte).isEmpty())
        assertNull(principale.donneesPersoDao().signet(compte, "t"))
    }

    @Test
    fun `un arret entre les deux bases se reprend au demarrage, et rien ne se montre d'ici la`() = eprouver {
        copierAvecUnSignet()
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))
        // Le processus meurt une fois la copie effacée.
        dao.effacerLeCompte(compte)
        assertEquals(ContenuDuCatalogue.SansSession, copie.contenu.first())

        val relue = ServerSessionRepository(FakeServerApi(), magasin, "Pixel")
        relue.restore { fermees -> fermees.onEach { donnees.effacerLeCompte(it) } }

        assertNull(principale.donneesPersoDao().signet(compte, "t"))
        assertEquals(emptySet<String>(), magasin.fermees)
    }

    @Test
    fun `une copie qui refuse de s'effacer laisse effacer le reste, et l'effacement a reprendre`() = eprouver {
        copierAvecUnSignet()
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))
        var refuse = true
        val hesitante = ReleveDesDonnees(
            principale.donneesPersoDao(),
            HttpSynchroApi(),
            session,
            effacerLaCopie = {
                check(!refuse) { "disque plein" }
                dao.effacerLeCompte(it)
            },
        )

        val echec = runCatching { hesitante.effacerLeCompte(compte) }.exceptionOrNull()

        // La panne que la reprise du démarrage sait taire, et réessayer.
        assertTrue("$echec", echec is SQLiteException)
        assertNull(principale.donneesPersoDao().signet(compte, "t"))
        assertEquals(setOf(compte), magasin.fermees)
        assertEquals(ContenuDuCatalogue.SansSession, copie.contenu.first())
        refuse = false
        hesitante.effacerLeCompte(compte)
        assertTrue(dao.bibliotheques(compte).isEmpty())
    }

    @Test
    fun `une simple deconnexion garde la copie pour la reconnexion`() = eprouver {
        copierAvecUnSignet()

        session.disconnect()
        assertEquals(ContenuDuCatalogue.SansSession, copie.contenu.first())
        session.connect(serveur.adresse, "admin", "x")

        assertEquals(3, pret { it.titres.isNotEmpty() }.titres.size)
    }

    /** Une relève qui recommencerait sans fin tombe, au lieu de bloquer les tests. */
    private fun eprouver(essai: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000, essai) }

    private suspend fun ouvrir() {
        session.restore()
        session.connect(serveur.adresse, "admin", "x")
    }

    private suspend fun copierAvecUnSignet() {
        serveur.remplir(3)
        ouvrir()
        releve.tournee()
        assertEquals(3, dao.copie(compte).lignes.titres.size)
        principale.donneesPersoDao().insererSignets(
            listOf(SignetEntity(compte, "t", 1, commentaire = null, majLeMs = 1)),
        )
    }

    private suspend fun pret(condition: (ContenuDuCatalogue.Pret) -> Boolean): ContenuDuCatalogue.Pret =
        withTimeout(DELAI_MS) {
            copie.contenu.first { it is ContenuDuCatalogue.Pret && condition(it) } as ContenuDuCatalogue.Pret
        }

    private suspend fun attendre(condition: () -> Boolean) = withTimeout(DELAI_MS) {
        while (!condition()) delay(10)
    }

    private fun effacerLesBases() {
        val _ = context.deleteDatabase(CatalogueDatabase.NAME)
        val _ = context.deleteDatabase("waveflow.db")
    }

    private companion object {
        const val DELAI_MS = 10_000L
    }
}
