package app.waveflow.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.CurseurDeSynchroEntity
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.horsligne.EtatDesPlaylistsDuTelephone
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FausseMusiqueGardee
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que la relève du journal et la file des écritures disent à la preuve d'un
 * retrait (HO4 de `docs/hors-ligne.md`) : où s'arrête le journal, et ce que le
 * téléphone n'a pas encore vu revenir.
 */
@RunWith(RobolectricTestRunner::class)
class JournalDesPlaylistsGardeesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var base: WaveFlowDatabase
    private val dao: DonneesPersoDao get() = base.donneesPersoDao()

    @Volatile
    private var repondre: (requete: RecordedRequest) -> MockResponse? = { null }

    @Before
    fun setUp() {
        context.deleteDatabase(BASE)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                repondre(request) ?: MockResponse().setResponseCode(if (request.path!!.endsWith("/ack")) 204 else 404)
        }
        server.start()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        base.close()
        server.shutdown()
        context.deleteDatabase(BASE)
    }

    /** Une liste plus récente peut attendre dans la page qui n'est pas venue (HO4 de `docs/hors-ligne.md`). */
    @Test
    fun `le bout du journal ne se dit qu'apres sa derniere page`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        dao.poserCurseur(CurseurDeSynchroEntity(compteDe("admin"), 3))
        val premiere = page(suivant = 8, changementDePlaylist()).replace(""""has_more":false""", """"has_more":true""")
        var panne = true
        repondre = { requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(premiere)
                "/api/v2/sync/changes?after=8&limit=500" ->
                    if (panne) MockResponse().setResponseCode(503) else json(page(suivant = 9, changementDePlaylist()))
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }

        val coupee = runCatching { releve.releve() }.getOrNull()
        assertTrue("La seconde page a échoué", coupee != ReleveDesDonnees.Issue.AJour)
        assertEquals(listOf("début"), musique.journal)
        assertEquals(2, musique.dits.size)

        panne = false
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())
        // Après la liste de la dernière page, et la playlist qu'elle relit.
        assertEquals(listOf("début", "début", "bout après 4"), musique.journal)
    }

    /** La preuve d'un retrait lit la file : l'écriture n'en part qu'une fois dite la liste qui la porte (HO4). */
    @Test
    fun `une ecriture de playlist attend jusqu'a ce que sa liste soit dite`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val compte = compteDe("admin")
        val etat = EtatDesPlaylistsDuTelephone(base.playlistsDuServeurDao(), base.ecrituresEnAttenteDao())
        val ecritures = base.ecrituresEnAttenteDao()
        dao.poserCurseur(CurseurDeSynchroEntity(compte, 3))
        val ajout = Ecriture.ajout(PLAYLIST, PISTE)!!
        ecritures.ajouter(
            EcritureEnAttenteEntity(
                compte = compte,
                operationId = "o1",
                methode = ajout.requete.methode.name,
                chemin = ajout.requete.chemin,
                corps = ajout.requete.corps,
                cible = ajout.cible,
            ),
            plafond = 10,
        )
        assertTrue("Pas encore envoyée", etat.ecritureEnAttente(compte, PLAYLIST))
        assertFalse("Une autre playlist", etat.ecritureEnAttente(compte, ALBUM))
        assertFalse("Un autre compte", etat.ecritureEnAttente("autre", PLAYLIST))
        assertNull(etat.dateConnue(compte, PLAYLIST))
        assertEquals("L'écran la montre, le serveur non", emptySet<String>(), etat.montrees(compte, PLAYLIST))

        ecritures.marquerRemise(ecritures.toutes().single().id)
        val quandSaListeSeDit = mutableListOf<Boolean>()
        musique.avant = { quandSaListeSeDit += etat.ecritureEnAttente(compte, PLAYLIST) }
        repondre = { requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(page(suivant = 8, changementDePlaylist()))
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals("Reçue par le serveur, pas encore relue", listOf(true, true), quandSaListeSeDit)
        assertFalse(etat.ecritureEnAttente(compte, PLAYLIST))
        assertTrue(PISTE in etat.montrees(compte, PLAYLIST))
        assertEquals(5L, etat.dateConnue(compte, PLAYLIST))
    }

    private fun compteDe(username: String) = cleDuCompte(server.url("/").toString().trimEnd('/'), username)

    private suspend fun releve(musique: MusiqueGardee) = ReleveDesDonnees(
        dao = dao,
        api = HttpSynchroApi(),
        session = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = server.url("/").toString().trimEnd('/'),
                    username = "admin",
                    accessToken = "jeton",
                    refreshToken = "stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = Long.MAX_VALUE,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() },
        musique = musique,
    )

    private companion object {
        const val BASE = "waveflow.db"
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val ALBUM = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
        const val PLAYLIST = "4fa06051-7b8e-4f90-8b22-4d5e6f708192"

        /** Une playlist du compte : deux fois la même piste, la place compte. */
        val PLAYLIST_RELUE = """
            {
              "id": "$PLAYLIST", "name": "Route", "comment": null, "public": false, "updated_at": 5,
              "songs": [
                {"id": "$PISTE", "title": "Aube Grise", "duration_ms": 1000},
                {"id": "$ALBUM", "title": "Midi", "duration_ms": 1000},
                {"id": "$PISTE", "title": "Aube Grise", "duration_ms": 1000}
              ]
            }
        """.trimIndent()

        fun changementDePlaylist(vararg pistes: String = arrayOf(PISTE)): String =
            """{"entity_type":"playlist","entity_id":"$PLAYLIST","action":"upsert",""" +
                """"payload":{"id":"$PLAYLIST","name":"Route","track_ids":[${pistes.joinToString(",") {
                    "\"$it\""
                }}]},""" +
                """"changed_at":1}"""

        fun json(corps: String): MockResponse =
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(corps)

        fun page(suivant: Long, vararg changements: String): String =
            """{"changes":[${changements.joinToString(",")}],"next_cursor":$suivant,"has_more":false}"""
    }
}
