package app.waveflow.horsligne

import app.waveflow.data.local.CatalogueDatabase
import app.waveflow.data.local.CurseurDeSynchroEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.remote.Actualisation
import app.waveflow.data.remote.ClientDuCatalogue
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.HttpSynchroApi
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.ReleveDesDonnees
import app.waveflow.data.remote.ReleveDuCatalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Un seul geste, et la musique gardée suit l'ajout et le retrait d'une playlist
 * (HO3 et HO4 de `docs/hors-ligne.md`) : les deux relèves, le moteur et le
 * suivi, entiers, face au faux serveur.
 */
@RunWith(RobolectricTestRunner::class)
internal class ActualisationDeLaMusiqueGardeeTest : BancHorsLigne() {

    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var principale: WaveFlowDatabase
    private lateinit var catalogue: CatalogueDatabase
    private lateinit var actualisation: Actualisation

    @Volatile
    private var tete = 1L

    @Volatile
    private var catalogueServi = true

    @After
    fun fermer() {
        portee.cancel()
        if (::principale.isInitialized) principale.close()
        if (::catalogue.isInitialized) catalogue.close()
    }

    private fun json(corps: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(corps)

    private fun repondre(requete: RecordedRequest): MockResponse? {
        val chemin = requete.requestUrl!!.encodedPath.removePrefix("/api/v2/")
        val pistes = serveur.playlists["p1"].orEmpty()
        return when {
            chemin.endsWith("/ack") -> MockResponse().setResponseCode(204)
            chemin == "sync/changes" -> {
                val neuf = requete.requestUrl!!.queryParameter("after")!!.toLong() < tete
                val liste = pistes.joinToString(",") { "\"$it\"" }
                val changement = """{"entity_type":"playlist","entity_id":"p1","action":"upsert","changed_at":1,""" +
                    """"payload":{"id":"p1","name":"Route","track_ids":[$liste]}}"""
                json("""{"changes":[${if (neuf) changement else ""}],"next_cursor":$tete,"has_more":false}""")
            }
            chemin == "playlists/p1" -> json(
                """{"id":"p1","name":"Route","comment":null,"public":false,"updated_at":1,"songs":[""" +
                    pistes.joinToString(",") { """{"id":"$it","title":"Titre $it","duration_ms":1000}""" } + "]}",
            )
            chemin == "libraries" ->
                if (catalogueServi) json("""[{"id":"b1","name":"B","events_cursor":1}]""") else null
            chemin.startsWith("libraries/") ->
                json("""{"events":[],"next_cursor":1,"has_more":false,"purged_through":0}""")
            chemin in setOf("songs", "albums", "artists") -> json("[]")
            else -> null
        }
    }

    private fun brancher() {
        serveur.avant = ::repondre
        principale = WaveFlowDatabase.build(context)
        catalogue = CatalogueDatabase.build(context)
        val donnees = ReleveDesDonnees(principale.donneesPersoDao(), HttpSynchroApi(), session, musique = moteur)
        val releve = ReleveDuCatalogue(
            catalogue.catalogueDao(),
            ClientDuCatalogue(http),
            session,
            donnees,
            MutableStateFlow(EtatDeLiaison(Liaison.LIBRE, 1)),
        ) { heure }
        faire { principale.donneesPersoDao().poserCurseur(CurseurDeSynchroEntity(compte, tete)) }
        actualisation = Actualisation(donnees, releve, moteur, session)
        val _ = portee.launch { donnees.tourner() }
        val _ = portee.launch { releve.tourner() }
        // Ce que l'ouverture de l'application relève, premier relevé complet compris.
        attendre("le premier relevé") { faire { actualisation.actualiser() } == Actualisation.Bilan.FAIT }
    }

    @Test
    fun `un seul geste efface le titre retire et telecharge le titre ajoute`() {
        garderLaPlaylist("t1", "t2")
        brancher()
        val octets = serveur.poser("t3")
        serveur.playlists["p1"] = listOf("t2", "t3")
        tete++

        assertEquals(Actualisation.Bilan.FAIT, faire { actualisation.actualiser() })

        // Sans attendre : à la fin du geste, le suivi a déjà jugé.
        assertEquals(listOf("t2", "t3"), contenu("p1"))
        assertEquals(setOf("t2", "t3"), pistes().map { it.pisteId }.toSet())
        attendreGardees("t3")
        verifierLaCopie("t3", octets)
    }

    @Test
    fun `sans le catalogue, le geste ajoute mais ne juge aucun retrait`() {
        garderLaPlaylist("t1", "t2")
        brancher()
        catalogueServi = false
        serveur.playlists["p1"] = listOf("t2")
        tete++

        assertEquals(Actualisation.Bilan.INJOIGNABLE, faire { actualisation.actualiser() })

        assertEquals(setOf("t1", "t2"), pistes().map { it.pisteId }.toSet())
    }

    @Test
    fun `un suivi en panne se dit, et le geste suivant le reprend`() {
        garderLaPlaylist("t1", "t2")
        brancher()
        serveur.poser("t3")
        serveur.playlists["p1"] = listOf("t2", "t3")
        tete++
        serveur.avant = { requete ->
            if (requete.path!!.endsWith("catalog/lookup")) MockResponse().setResponseCode(503) else repondre(requete)
        }
        assertEquals(Actualisation.Bilan.ECHEC, faire { actualisation.actualiser() })

        serveur.avant = ::repondre
        assertEquals(Actualisation.Bilan.FAIT, faire { actualisation.actualiser() })
        assertEquals(listOf("t2", "t3"), contenu("p1"))
    }

    @Test
    fun `un suivi que le telephone refuse d'ecrire n'est pas une reussite`() {
        garderLaPlaylist("t1", "t2")
        brancher()
        serveur.poser("t3")
        serveur.playlists["p1"] = listOf("t2", "t3")
        tete++
        sur(baseDesFiches) {
            execSQL("CREATE TRIGGER pleine BEFORE INSERT ON pistes_gardees BEGIN SELECT RAISE(ABORT, 'plein'); END")
        }

        assertEquals(Actualisation.Bilan.ECHEC, faire { actualisation.actualiser() })

        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }
        assertEquals(Actualisation.Bilan.FAIT, faire { actualisation.actualiser() })
        assertEquals(listOf("t2", "t3"), contenu("p1"))
    }
}
