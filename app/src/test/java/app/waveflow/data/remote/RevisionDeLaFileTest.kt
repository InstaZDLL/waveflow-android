package app.waveflow.data.remote

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.EcrituresEnAttenteDao
import app.waveflow.data.local.RevisionDeLaFileEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.playback.SuiviDeLaFile
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * La révision de la file de lecture (`docs/playlists-du-serveur.md`, PL29 à
 * PL36) : la vraie file d'écritures, sur la vraie base Room, par le vrai
 * client HTTP, face à [ServeurDeLaFile], qui rejoue le contrat de
 * waveflow-server#520.
 */
@RunWith(RobolectricTestRunner::class)
class RevisionDeLaFileTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var base: WaveFlowDatabase
    private val dao: EcrituresEnAttenteDao get() = base.ecrituresEnAttenteDao()
    private val serveur = ServeurDeLaFile()

    @Before
    fun setUp() {
        effacerLaBase()
        server = MockWebServer()
        server.dispatcher = serveur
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
    fun `une premiere file relit la revision, la suivante nomme celle que sa remise a laissee, apres redemarrage`() =
        runTest {
            file().envoyer(fileDeLecture(PISTE))
            // Le processus meurt : la base se rouvre, la file d'écritures renaît.
            base.close()
            base = WaveFlowDatabase.build(context)

            file().envoyer(fileDeLecture(ALBUM))

            // Une seule relecture : la seconde nomme la révision que la première a laissée (PL29, PL32, PL36).
            assertEquals(listOf("GET", "PUT", "PUT"), serveur.envois.map { it.methode })
            assertEquals(listOf(0L, 1L), serveur.envois.filter { it.methode == "PUT" }.map { it.revision })
            assertEquals(listOf(204, 204), serveur.envois.filter { it.methode == "PUT" }.map { it.statut })
            assertEquals(listOf(ALBUM), serveur.pistes)
            assertEquals(2L, dao.revisionDeLaFile(compte()))
        }

    @Test
    fun `un vidage sans revision tenue ne part pas, et ne relit pas la file`() = runTest {
        serveur.autreAppareil(PISTE)
        val file = file()

        assertTrue(file.mettreEnFile(compte(), fileDeLecture()))
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Rien de ce téléphone n'est parti : la file de l'autre appareil reste (PL30).
        assertTrue(serveur.envois.isEmpty())
        assertEquals(listOf(PISTE), serveur.pistes)
        assertTrue(dao.toutes().isEmpty())
    }

    @Test
    fun `une file coupee repart a l'identique, et son rejeu est reconnu meme apres l'ecriture d'un autre appareil`() =
        runTest {
            val file = file()
            file.mettreEnFile(compte(), fileDeLecture(PISTE))
            // Le serveur l'applique, mais le relais perd sa réponse.
            serveur.perdreLaProchaineReponse = true
            assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
            serveur.autreAppareil(ALBUM)

            assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

            val (premier, second) = serveur.envois.filter { it.methode == "PUT" }
            assertEquals(premier.corps, second.corps)
            assertEquals(premier.operation, second.operation)
            assertEquals(0L, second.revision)
            // Le rejeu répond 204 sans rien réappliquer (PL31) ; la révision
            // tenue est celle que la file a laissée, déjà dépassée (PL32).
            assertEquals(204, second.statut)
            assertEquals(listOf(ALBUM), serveur.pistes)
            assertEquals(1L, dao.revisionDeLaFile(compte()))
        }

    @Test
    fun `une file dont la revision ne se relit pas n'est pas essayee, et reste remplacable`() = runTest {
        val file = file()
        serveur.statutDesLectures = 503
        file.mettreEnFile(compte(), fileDeLecture(PISTE))

        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
        file.mettreEnFile(compte(), fileDeLecture(ALBUM))

        assertEquals(listOf("GET"), serveur.envois.map { it.methode })
        val restante = dao.toutes().single()
        assertFalse(restante.essayee)
        assertEquals("[\"$ALBUM\"]", JSONObject(restante.corps!!).getJSONArray("track_ids").toString())
    }

    @Test
    fun `une lecture de la revision en panne compte un essai, une coupure non, et la file sort au dixieme`() =
        runTest {
            val file = file()
            file.mettreEnFile(compte(), fileDeLecture(PISTE))

            serveur.statutDesLectures = 503
            assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
            assertEquals(0, dao.toutes().single().essais)
            serveur.statutDesLectures = 500
            assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
            val comptee = dao.toutes().single()
            assertEquals(1, comptee.essais)
            assertFalse(comptee.essayee)
            repeat(FileDesEcritures.ESSAIS_MAX - 1) { file.tournee() }

            // Elle ne bloque pas sans fin les écritures d'après (PL31, D21).
            assertTrue(dao.toutes().isEmpty())
            assertTrue(serveur.envois.none { it.methode == "PUT" })
        }

    @Test
    fun `une lecture de la revision refusee par un 404 abandonne la file, et l'ecriture d'apres passe`() = runTest {
        val file = file()
        serveur.statutDesLectures = 404
        file.mettreEnFile(compte(), fileDeLecture(PISTE))
        file.mettreEnFile(compte(), Ecriture.signet(ALBUM, 60_000L)!!)

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Comme un envoi refusé par un 404 (D20, PL31) : elle sort sans partir.
        assertTrue(serveur.envois.none { it.methode == "PUT" && it.corps.contains("track_ids") })
        assertEquals(listOf("bookmark:$ALBUM"), dao.toutes().map { it.cible })
        assertTrue(dao.toutes().single().remise)
    }

    @Test
    fun `une lecture de la revision refusee en 401 se refait avec un jeton renouvele, et la file part avec lui`() =
        runTest {
            val file = file()
            // Le jeton de la session est révoqué sur le serveur ; le renouvelé passe.
            serveur.jetonAccepte = { it != "Bearer wfa_admin" }
            file.mettreEnFile(compte(), fileDeLecture(PISTE))

            assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

            // Relue une fois, sans attendre la tournée suivante, puis envoyée avec le même jeton (D20, PL31).
            assertEquals(
                listOf("GET" to 401, "GET" to 200, "PUT" to 204),
                serveur.envois.map { it.methode to it.statut },
            )
            assertEquals(serveur.envois[1].jeton, serveur.envois[2].jeton)
            assertEquals(listOf(PISTE), serveur.pistes)
        }

    @Test
    fun `une lecture de la revision refusee avec les deux jetons bloque la file, sans essai compte`() = runTest {
        val file = file()
        serveur.jetonAccepte = { false }
        file.mettreEnFile(compte(), fileDeLecture(PISTE))

        // Bloquée : elle attend une session qui n'a plus le jeton refusé, pas l'attente d'un échec (D20).
        assertEquals(FileDesEcritures.Issue.Bloquee, file.tournee())

        assertEquals(listOf("GET" to 401, "GET" to 401), serveur.envois.map { it.methode to it.statut })
        val restee = dao.toutes().single()
        assertFalse(restee.essayee)
        assertEquals(0, restee.essais)
    }

    @Test
    fun `une file remise pendant l'effacement de son compte ne lui rend pas de revision`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), fileDeLecture(PISTE))
        // Le serveur l'applique ; le compte s'efface avant que la réponse n'arrive.
        serveur.pendantLEnvoi = { runBlocking { base.donneesPersoDao().effacerLeCompte(compte()) } }

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        assertEquals(204, serveur.envois.last().statut)
        // Effacée avec le compte, elle ne revient pas (PL36).
        assertNull(dao.revisionDeLaFile(compte()))
    }

    @Test
    fun `un 412 abandonne la file sans boucle, et la file suivante relit la revision`() = runTest {
        val file = file()
        file.envoyer(fileDeLecture(PISTE))
        serveur.autreAppareil(ALBUM)

        file.mettreEnFile(compte(), fileDeLecture(AUTRE))
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Refusée une fois, elle ne repart pas : la file de l'autre appareil reste (PL33).
        assertEquals(listOf(204, 412), serveur.envois.filter { it.methode == "PUT" }.map { it.statut })
        assertEquals(listOf(ALBUM), serveur.pistes)
        assertTrue(dao.toutes().none { !it.remise })
        assertNull(dao.revisionDeLaFile(compte()))

        // La file suivante est une décision prise après : elle relit la révision et remplace.
        file.envoyer(fileDeLecture(PISTE))
        assertEquals(listOf(1L, 2L), serveur.envois.filter { it.methode == "PUT" }.drop(1).map { it.revision })
        assertEquals(listOf(PISTE), serveur.pistes)
    }

    @Test
    fun `un 412 abandonne aussi les files de son compte qui attendaient derriere`() = runTest {
        val file = file()
        file.envoyer(fileDeLecture(PISTE))
        // Une seconde file part sans atteindre le serveur, une troisième attend derrière.
        serveur.couperLeProchain = true
        file.mettreEnFile(compte(), fileDeLecture(ALBUM))
        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
        file.mettreEnFile(compte(), fileDeLecture(ALBUM, PISTE))
        serveur.autreAppareil(AUTRE)

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Décidées sur une file qui n'est plus là, aucune ne l'écrase (PL33).
        assertEquals(listOf(204, 504, 412), serveur.envois.filter { it.methode == "PUT" }.map { it.statut })
        assertEquals(listOf(AUTRE), serveur.pistes)
        assertTrue(dao.toutes().none { !it.remise })
    }

    @Test
    fun `un 412 arrive apres l'effacement du compte ne retire pas la file acceptee depuis`() = runTest {
        val file = file()
        file.envoyer(fileDeLecture(PISTE))
        serveur.autreAppareil(ALBUM)
        file.mettreEnFile(compte(), fileDeLecture(AUTRE))
        // Le serveur la refuse ; avant la réponse, le compte s'efface, se rouvre et accepte une file.
        serveur.pendantLeRefus = {
            serveur.pendantLeRefus = {}
            runBlocking {
                base.donneesPersoDao().effacerLeCompte(compte())
                file.mettreEnFile(compte(), fileDeLecture(PISTE, AUTRE))
            }
        }

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Décidée après l'effacement, elle n'est pas défaite par une réponse d'avant : elle part (PL33).
        assertEquals(listOf(204, 412, 204), serveur.envois.filter { it.methode == "PUT" }.map { it.statut })
        assertEquals(listOf(PISTE, AUTRE), serveur.pistes)
        assertTrue(dao.toutes().none { !it.remise })
    }

    @Test
    fun `une file en cours d'envoi dans une file d'ecritures pleine ne sort pas par le plafond`() = runTest {
        val file = file()
        file.mettreEnFile(compte(), fileDeLecture(AUTRE))
        // Derrière elle, la file d'écritures se remplit jusqu'au plafond, par un autre compte.
        val autre = compte("bruno")
        repeat(FileDesEcritures.PLAFOND_FILE - 1) { rang ->
            dao.inserer(
                EcritureEnAttenteEntity(
                    compte = autre,
                    operationId = "remplissage-$rang",
                    methode = "PUT",
                    chemin = "api/v2/bookmarks/$rang",
                    corps = "{}",
                    cible = "bookmark:$rang",
                ),
            )
        }
        // Un autre appareil écrit entre la lecture de la révision et l'envoi ;
        // pendant le refus, le lecteur envoie une nouvelle file, qui dépasse le plafond.
        serveur.apresLaLecture = {
            serveur.apresLaLecture = {}
            serveur.autreAppareil(ALBUM)
        }
        serveur.pendantLeRefus = {
            serveur.pendantLeRefus = {}
            runBlocking { file.mettreEnFile(compte(), fileDeLecture(PISTE)) }
        }

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Décidée avant le refus, la nouvelle file sort avec elle : celle de l'autre appareil reste (PL33, D21).
        assertEquals(listOf(412), serveur.envois.filter { it.methode == "PUT" }.map { it.statut })
        assertEquals(listOf(ALBUM), serveur.pistes)
        assertTrue(dao.toutes().none { it.compte == compte() && !it.remise })
    }

    @Test
    fun `le vidage tardif d'une file acceptee hors ligne recoit un 412, et la file de l'autre appareil reste`() =
        runTest {
            val file = file()
            val acceptees = Channel<Unit>(Channel.UNLIMITED)
            val portee = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val player = ExoPlayer.Builder(context).build()
            val suivi = SuiviDeLaFile(
                player = player,
                compteOuvert = { compte() },
                epoque = { 0 },
                client = "Pixel de test",
                portee = portee,
                envoyer = { compte, _, ecriture -> file.mettreEnFile(compte, ecriture).also { acceptees.send(Unit) } },
            )
            try {
                // Le téléphone joue une file ; elle part sur un réseau qui
                // flanche : le serveur l'applique, la réponse se perd.
                player.setMediaItems(listOf(distante(PISTE)))
                suivi.onMediaItemTransition(
                    player.currentMediaItem,
                    Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
                )
                acceptees.receive()
                serveur.perdreLaProchaineReponse = true
                assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
                // Hors ligne, la file est vidée ; le vidage attend derrière elle.
                player.clearMediaItems()
                suivi.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
                acceptees.receive()
                // Pendant ce temps, un autre appareil enregistre la sienne.
                serveur.autreAppareil(ALBUM)

                // Le réseau revient.
                assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
                assertEquals(FileDesEcritures.Issue.Videe, file.tournee())
            } finally {
                player.release()
                portee.cancel()
            }

            val vidage = serveur.envois.last()
            assertEquals("[]", vidage.pistes)
            assertEquals(1L, vidage.revision)
            assertEquals(412, vidage.statut)
            assertEquals(listOf(ALBUM), serveur.pistes)
            assertTrue(dao.toutes().none { !it.remise })
        }

    @Test
    fun `face a un serveur sans revision, la file part comme avant, sans relire la file a chaque envoi`() = runTest {
        serveur.avecRevision = false
        serveur.autreAppareil(AUTRE)
        val file = file()

        file.envoyer(fileDeLecture(PISTE))
        file.envoyer(fileDeLecture(ALBUM))
        file.envoyer(fileDeLecture())

        // Une seule lecture, et aucune révision nommée, vidage compris (PL34).
        assertEquals(listOf("GET", "PUT", "PUT", "PUT"), serveur.envois.map { it.methode })
        assertTrue(serveur.envois.none { it.methode == "PUT" && it.revision != null })
        assertTrue(serveur.pistes.isEmpty())
    }

    @Test
    fun `une file essayee avant la revision repart telle quelle, et fait oublier la revision tenue`() = runTest {
        repeat(3) { serveur.autreAppareil(AUTRE) }
        dao.retenirLaRevision(RevisionDeLaFileEntity(compte(), 3L))
        val corps = fileDeLecture(PISTE).requete.corps
        dao.inserer(
            EcritureEnAttenteEntity(
                compte = compte(),
                operationId = "op-d-avant",
                methode = "PUT",
                chemin = "api/v2/queue",
                corps = corps,
                cible = CIBLE_DE_LA_FILE,
                essayee = true,
            ),
        )

        assertEquals(FileDesEcritures.Issue.Videe, file().tournee())

        val envoi = serveur.envois.single()
        assertEquals(corps, envoi.corps)
        assertNull(envoi.revision)
        // Le serveur a avancé d'un cran depuis une révision inconnue (PL32).
        assertNull(dao.revisionDeLaFile(compte()))
    }

    @Test
    fun `un 409 garde la revision du premier envoi`() = runTest {
        val file = file()
        serveur.conflitAuProchain = true
        file.mettreEnFile(compte(), fileDeLecture(PISTE))
        assertEquals(FileDesEcritures.Issue.Echec, file.tournee())
        serveur.autreAppareil(ALBUM)

        assertEquals(FileDesEcritures.Issue.Videe, file.tournee())

        // Un nouvel identifiant, le même corps : la révision du premier envoi (PL35).
        val (premier, second) = serveur.envois.filter { it.methode == "PUT" }
        assertNotEquals(premier.operation, second.operation)
        assertEquals(premier.corps, second.corps)
        assertEquals(412, second.statut)
        assertEquals(listOf(ALBUM), serveur.pistes)
    }

    @Test
    fun `effacer les donnees d'un compte oublie sa revision, pas celle d'un autre`() = runTest {
        dao.retenirLaRevision(RevisionDeLaFileEntity(compte(), 4L))
        dao.retenirLaRevision(RevisionDeLaFileEntity(compte("bruno"), 7L))

        base.donneesPersoDao().effacerLeCompte(compte())

        assertNull(dao.revisionDeLaFile(compte()))
        assertEquals(7L, dao.revisionDeLaFile(compte("bruno")))
    }

    /** Met [ecriture] en file et la remet, en une tournée qui vide la file. */
    private suspend fun FileDesEcritures.envoyer(ecriture: Ecriture) {
        assertTrue(mettreEnFile(compte(), ecriture))
        assertEquals(FileDesEcritures.Issue.Videe, tournee())
    }

    /** La file de lecture faite de [pistes], la première en cours ; vide sans piste. */
    private fun fileDeLecture(vararg pistes: String): Ecriture =
        Ecriture.fileDeLecture(pistes.toList(), pistes.firstOrNull(), 0L, "Pixel de test")!!

    // Une adresse, sans quoi ExoPlayer refuse l'item ; rien ne la lit.
    private fun distante(id: String): MediaItem =
        MediaItem.Builder().setMediaId("remote:$id").setUri("https://wf.test/$id").build()

    private suspend fun file() = FileDesEcritures(
        file = dao,
        api = HttpSynchroApi(),
        session = sessionOuverte(),
        reseau = object : SuiviDuReseau {
            override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
        },
        ouverte = base::fileDEcrituresOuverte,
    )

    private fun compte(username: String = "admin") =
        cleDuCompte(server.url("/").toString().trimEnd('/'), username)

    private suspend fun sessionOuverte(): ServerSessionRepository = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(
            stored = ServerSession.Connected(
                serverUrl = server.url("/").toString().trimEnd('/'),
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

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val ALBUM = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
        const val AUTRE = "2d8a4e3f-5f6c-4d7e-8f9a-2b3c4d5e6f7a"
    }
}
