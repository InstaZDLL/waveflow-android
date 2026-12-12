package app.waveflow.data.remote

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.EcrituresEnAttenteDao
import app.waveflow.data.local.FavoriEntity
import app.waveflow.data.local.SignetEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Collections
import java.util.UUID

/**
 * La file des écritures face à un serveur de test qui répond comme
 * `waveflow-server` (`docs/donnees-personnelles.md`, D14 à D22). La file est la
 * vraie table Room, et les requêtes partent par le vrai client HTTP.
 */
@RunWith(RobolectricTestRunner::class)
class FileDesEcrituresTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var base: WaveFlowDatabase
    private val dao: EcrituresEnAttenteDao get() = base.ecrituresEnAttenteDao()

    /** Les écritures reçues ; les lectures de la révision de la file n'y sont pas. */
    private val recues: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

    /** Le statut que rend la prochaine écriture, et le `code` de son corps d'erreur. */
    @Volatile
    private var reponse: Pair<Int, String> = 204 to ""

    /** Appelé par le serveur de test une fois la réponse choisie, avant de la rendre. */
    @Volatile
    private var apresLeChoix: () -> Unit = {}

    /** Les remises annoncées à la relève (D10). */
    @Volatile
    private var remisesAnnoncees = 0

    @Before
    fun setUp() {
        effacerLaBase()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // La révision d'une file de lecture, relue avant son premier
                // envoi : ce serveur ne garde pas de file (révision 0). La
                // révision a ses propres tests (RevisionDeLaFileTest).
                if (request.method == "GET") {
                    return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                        .setBody("null")
                }
                recues += request
                val (statut, code) = reponse
                apresLeChoix()
                return when {
                    statut == 204 -> MockResponse().setResponseCode(204)
                    statut in 300..399 -> MockResponse().setResponseCode(statut).setHeader("Location", "/login")
                    else -> MockResponse().setResponseCode(statut)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"code":"$code","message":"Réponse $statut"}""")
                }
            }
        }
        server.start()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        base.close()
        server.shutdown()
        effacerLaBase()
    }

    @Test
    fun `une ecriture part avec son identifiant d'operation, sans appareil, une fois, et reveille la releve`() =
        runTest {
            val file = file()

            file.mettreEnFile(compte(), Ecriture.note("track", PISTE, 4)!!)

            assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
            assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
            val requete = recues.single()
            assertEquals("PUT", requete.method)
            assertEquals("/api/v2/ratings/track/$PISTE", requete.path)
            assertEquals("""{"rating":4}""", requete.body.readUtf8())
            assertEquals("Bearer wfa_admin", requete.getHeader("Authorization"))
            val operation = requete.getHeader("X-WaveFlow-Operation-Id")
            assertEquals(operation, UUID.fromString(operation).toString())
            // D22 : un appareil révoqué ferait refuser toutes les écritures.
            assertNull(requete.getHeader("X-WaveFlow-Device-Id"))
            // Remise, elle reste pour l'affichage jusqu'à la relève (D16).
            assertEquals(listOf(true), dao.toutes().map { it.remise })
            assertEquals(1, remisesAnnoncees)
        }

    @Test
    fun `une ecriture remise reste sur l'affichage jusqu'a la releve, sans repartir`() = runTest {
        val file = file()
        val compte = compte()
        // Une piste écoutée jusqu'au bout : son vieux signet à 12 min s'efface.
        val projection = ProjectionDuCompte(signets = listOf(SignetEntity(compte, PISTE, 12 * 60_000L, null, 1L)))
        file.mettreEnFile(compte, Ecriture.sansSignet(PISTE)!!)

        file.tournee()

        // La projection porte encore le signet : la répétition ne doit pas y sauter.
        assertNull(superposer(compte, projection, dao.observer(compte).first()).signet(PISTE))
        assertNull(dao.premiere(compte))
    }

    @Test
    fun `une ecriture sans jeton n'est pas essayee et reste remplacable`() = runTest {
        // Le jeton a expiré, et son renouvellement échoue hors ligne.
        val file = file(sessionOuverte(expireLe = 0L, renouvellement = ServerException.Unreachable("hors ligne")))
        val compte = compte()
        file.mettreEnFile(compte, Ecriture.favori("track", PISTE, pose = true)!!)

        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
        file.mettreEnFile(compte, Ecriture.favori("track", PISTE, pose = false)!!)

        assertTrue(recues.isEmpty())
        assertEquals(listOf("DELETE"), dao.toutes().map { it.methode })
    }

    @Test
    fun `la releve est reveillee des que le serveur a recu, meme si la marque de la remise echoue`() = runTest {
        val vraie = dao
        val enPanne = object : EcrituresEnAttenteDao by vraie {
            override suspend fun marquerRemise(id: Long) = throw SQLiteException("disque plein")
        }
        val file = file(file = enPanne)
        file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!)

        assertThrows(SQLiteException::class.java) { runBlocking { file.tournee() } }

        assertEquals(1, remisesAnnoncees)
        // Elle repartira avec son identifiant : le serveur ne l'appliquera pas deux fois (D15).
        assertEquals(false, vraie.toutes().single().remise)
    }

    @Test
    fun `une ecriture renvoyee garde son identifiant d'operation et son corps`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.signet(PISTE, 754_000L)!!)
        reponse = 503 to "indisponible"
        file.tournee()

        reponse = 204 to ""
        file.tournee()

        val (premiere, seconde) = recues
        assertEquals(premiere.getHeader("X-WaveFlow-Operation-Id"), seconde.getHeader("X-WaveFlow-Operation-Id"))
        assertEquals("""{"position_ms":754000}""", seconde.body.readUtf8())
        assertEquals(1, remisesAnnoncees)
    }

    @Test
    fun `une nouvelle ecriture remplace celle qui n'a jamais ete essayee, pas celle qui est partie`() = runTest {
        val file = file()
        val compte = compte()
        // Dix touchers du cœur hors ligne : une écriture, la dernière (D17).
        repeat(10) { file.mettreEnFile(compte, Ecriture.favori("track", PISTE, pose = it % 2 == 0)!!) }
        assertEquals(listOf("DELETE"), dao.toutes().map { it.methode })

        // Partie une fois sans réponse qui tranche : le serveur a pu l'appliquer.
        reponse = 503 to "indisponible"
        file.tournee()
        file.mettreEnFile(compte, Ecriture.favori("track", PISTE, pose = true)!!)

        assertEquals(listOf("DELETE", "PUT"), dao.toutes().map { it.methode })
    }

    @Test
    fun `une file de lecture acceptee hors ligne puis videe avant d'etre partie n'envoie rien`() = runTest {
        val file = file()
        val compte = compte()
        // Hors ligne : la file part en file d'écritures, sans être essayée.
        file.mettreEnFile(compte, fileDeLecture(PISTE))

        // Vidée avant le retour du réseau : prise en charge, mais rien n'entre.
        assertTrue(file.mettreEnFile(compte, fileDeLecture()))

        assertTrue(dao.toutes().isEmpty())
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
        // Le serveur garde sa file, peut-être celle d'un autre appareil (PL25).
        assertTrue(recues.isEmpty())
    }

    @Test
    fun `une file de lecture partie puis videe part vide`() = runTest {
        val file = file()
        val compte = compte()
        file.mettreEnFile(compte, fileDeLecture(PISTE))
        file.tournee()

        assertTrue(file.mettreEnFile(compte, fileDeLecture()))
        file.tournee()

        assertEquals(2, recues.size)
        assertEquals("[]", JSONObject(recues.last().body.readUtf8()).getJSONArray("track_ids").toString())
    }

    @Test
    fun `une file videe part apres une file essayee encore en file, meme si elle en remplace une jamais partie`() =
        runTest {
            val file = file()
            val compte = compte()
            // La première file part sans réponse qui tranche : elle repartira.
            file.mettreEnFile(compte, fileDeLecture(PISTE))
            reponse = 503 to "indisponible"
            file.tournee()
            // Une seconde, hors ligne, puis le vidage, qui la remplace.
            file.mettreEnFile(compte, fileDeLecture(ALBUM))
            assertTrue(file.mettreEnFile(compte, fileDeLecture()))

            reponse = 204 to ""
            file.tournee()

            // La première repart, puis le vidage, qui l'efface.
            val pistes = recues.map { JSONObject(it.body.readUtf8()).getJSONArray("track_ids").toString() }
            assertEquals(listOf("[\"$PISTE\"]", "[\"$PISTE\"]", "[]"), pistes)
        }

    /** La file de lecture faite de [pistes], la première en cours ; vide sans piste. */
    private fun fileDeLecture(vararg pistes: String): Ecriture =
        Ecriture.fileDeLecture(pistes.toList(), pistes.firstOrNull(), 0L, "Pixel de test")!!

    @Test
    fun `un 404 ou un 422 abandonnent l'ecriture sans arreter la tournee`() = runTest {
        val file = file()
        val compte = compte()
        file.mettreEnFile(compte, Ecriture.favori("album", ALBUM, pose = true)!!)
        reponse = 404 to "not_found"

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
        file.mettreEnFile(compte, Ecriture.note("album", ALBUM, 2)!!)
        reponse = 422 to "invalid"
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        assertTrue(dao.toutes().isEmpty())
        assertEquals("rien de remis : la relève n'a rien à ramener", 0, remisesAnnoncees)
    }

    @Test
    fun `un 409 conflict donne un nouvel identifiant et compte un essai`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!)
        val avant = dao.toutes().single().operationId
        reponse = 409 to "conflict"

        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())

        val apres = dao.toutes().single()
        assertNotEquals(avant, apres.operationId)
        assertEquals(1, apres.essais)
    }

    @Test
    fun `un deplacement refuse par sa garde est abandonne, la suite part`() = runTest {
        val file = file()
        // L'album sert d'identifiant de playlist : un UUID comme un autre.
        file.mettreEnFile(compte(), Ecriture.deplacement(ALBUM, depuis = 2, vers = 0, trackId = PISTE)!!)
        file.mettreEnFile(compte(), Ecriture.renommage(ALBUM, "Route")!!)
        reponse = 409 to "conflict"
        apresLeChoix = { reponse = 204 to "" }

        // La piste n'est plus à la place dite : un nouvel identifiant n'y
        // changerait rien, l'écriture est abandonnée et la suivante part (PL11).
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        assertEquals(
            listOf("/api/v2/playlists/$ALBUM/move", "/api/v2/playlists/$ALBUM"),
            recues.map { it.path },
        )
        assertEquals("""{"from":2,"to":0,"track_id":"$PISTE"}""", recues.first().body.readUtf8())
        assertEquals(listOf("playlist:$ALBUM:nom"), dao.toutes().map { it.cible })
    }

    @Test
    fun `un retrait refuse par sa garde reveille la releve, sans rien remettre`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.retrait(ALBUM, position = 0, trackId = PISTE)!!)
        reponse = 409 to "conflict"

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // La liste affichée est périmée : la relève rapporte celle du serveur.
        assertEquals(1, remisesAnnoncees)
        assertTrue(dao.toutes().isEmpty())
    }

    @Test
    fun `un 409 d'un autre code compte un essai sans changer d'identifiant`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!)
        val avant = dao.toutes().single().operationId
        reponse = 409 to "cursor_expired"

        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())

        val apres = dao.toutes().single()
        assertEquals(avant, apres.operationId)
        assertEquals(1, apres.essais)
    }

    @Test
    fun `ce qui ne vient pas de l'ecriture la garde sans compter d'essai, le reste compte`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.sansSignet(PISTE)!!)

        for (statut in listOf(429, 502, 503, 504, 302)) {
            reponse = statut to "indisponible"
            assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
            assertEquals("$statut ne compte pas", 0, dao.toutes().single().essais)
        }
        reponse = 500 to "panne"
        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
        assertEquals(1, dao.toutes().single().essais)
    }

    @Test
    fun `une file fermee sans marque d'installation refuse l'ecriture`() = runTest {
        val file = file(ouverte = { false })

        assertFalse(file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!))
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        assertTrue(dao.toutes().isEmpty())
        assertTrue(recues.isEmpty())
    }

    @Test
    fun `une base qui refuse de s'ouvrir refuse l'ecriture sans lever`() = runTest {
        val file = file(ouverte = { throw SQLiteException("base illisible") })

        assertFalse(file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!))
        assertTrue(dao.toutes().isEmpty())
    }

    @Test
    fun `une ecriture ne part que vers le compte qui l'a faite`() = runTest {
        val file = file(sessionOuverte("bruno"))
        file.mettreEnFile(compte("admin"), Ecriture.favori("track", PISTE, pose = true)!!)

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        assertTrue(recues.isEmpty())
        assertEquals(0, dao.toutes().single().essais)
    }

    @Test
    fun `une ecriture effacee pendant un envoi refuse en 401 ne repart pas avec le nouveau jeton`() = runTest {
        val file = file()
        val compte = compte()
        file.mettreEnFile(compte, Ecriture.note("track", PISTE, 4)!!)
        // Le jeton est refusé ; pendant ce premier envoi, l'effacement du compte purge la file.
        reponse = 401 to "unauthorized"
        apresLeChoix = {
            apresLeChoix = {}
            reponse = 204 to ""
            runBlocking { base.donneesPersoDao().effacerLeCompte(compte) }
        }

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Une seule requête : le renouvellement n'a rien renvoyé.
        assertEquals(1, recues.size)
        assertTrue(dao.toutes().isEmpty())
        assertEquals(0, remisesAnnoncees)
    }

    @Test
    fun `une file refusee repart quand un autre appel renouvelle la session, pas sur le jeton refuse`() = runTest {
        val session = sessionOuverte()
        val file = file(session)
        reponse = 401 to "unauthorized"
        file.mettreEnFile(compte(), Ecriture.note("track", PISTE, 4)!!)
        // La boucle tourne sur un vrai fil : Room et OkHttp aussi.
        backgroundScope.launch(Dispatchers.Default) { file.tourner() }

        // Le jeton d'origine, puis le renouvelé : refusés tous les deux.
        attendre { recues.size >= 2 }
        // En temps réel : une boucle relancée par son propre renouvellement aurait renvoyé.
        withContext(Dispatchers.Default) { delay(300) }
        assertEquals("le jeton refusé ne relance rien", 2, recues.size)

        // Un autre appel renouvelle la session du même compte.
        reponse = 204 to ""
        val refuse = (session.session.value as ServerSession.Connected).accessToken
        session.expireAccessToken(refuse)
        val neuf = session.authorize()!!.accessToken
        assertNotEquals(refuse, neuf)

        attendre { recues.size >= 3 }
        assertEquals("Bearer $neuf", recues[2].getHeader("Authorization"))
        // Reçue : marquée remise, elle attend la relève qui la ramène (D16).
        attendre { dao.toutes().single().remise }
        assertEquals(3, recues.size)
    }

    /** Attend [condition] en temps réel : la boucle ne suit pas l'horloge du test. */
    private suspend fun attendre(condition: suspend () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            while (!condition()) delay(10)
        }
    }

    @Test
    fun `dix essais comptes abandonnent l'ecriture`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), Ecriture.favori("track", PISTE, pose = true)!!)
        reponse = 500 to "panne"

        repeat(FileDesEcritures.ESSAIS_MAX) { file.tournee() }

        assertTrue(dao.toutes().isEmpty())
    }

    @Test
    fun `les fabriques refusent ce que le serveur refuserait a chaque essai`() {
        assertNull(Ecriture.favori("playlist", PISTE, pose = true))
        assertNull(Ecriture.favori("track", "local:42", pose = true))
        assertNull(Ecriture.note("track", PISTE, 6))
        assertNull(Ecriture.signet(PISTE, -1))
        assertFalse(Ecriture.estUnUuid("pas-un-uuid"))
    }

    private suspend fun file(
        session: ServerSessionRepository? = null,
        file: EcrituresEnAttenteDao = dao,
        ouverte: suspend () -> Boolean = base::fileDEcrituresOuverte,
    ) = FileDesEcritures(
        file = file,
        api = HttpSynchroApi(),
        session = session ?: sessionOuverte(),
        reseau = object : SuiviDuReseau {
            override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
        },
        ouverte = ouverte,
        apresRemise = { remisesAnnoncees++ },
    )

    private fun compte(username: String = "admin") =
        cleDuCompte(server.url("/").toString().trimEnd('/'), username)

    private suspend fun sessionOuverte(
        username: String = "admin",
        expireLe: Long = Long.MAX_VALUE,
        renouvellement: Throwable? = null,
    ): ServerSessionRepository =
        ServerSessionRepository(
            api = FakeServerApi(refreshFailure = renouvellement),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = server.url("/").toString().trimEnd('/'),
                    username = username,
                    accessToken = "wfa_$username",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = expireLe,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val ALBUM = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
    }
}
