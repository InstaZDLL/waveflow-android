package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Looper
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.HorsLigneDatabase
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.horsligne.Geste
import app.waveflow.horsligne.SuiteDuGeste
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * L'écoute d'une piste du serveur, de la lecture jusqu'au serveur, sur la
 * vraie chaîne : le service, son compteur, l'historique, la file et l'envoi
 * que l'application a lancés (`docs/ecoutes-vers-le-serveur.md`, N1). Et le
 * signal « en cours d'écoute » de la piste qui commence (N14, N15).
 *
 * La reprise après une pause (N17) ne s'éprouve pas ici : sous Robolectric, la
 * piste du serveur mise en pause reste en tampon, et la reprise ne la fait
 * jamais rejouer. Elle s'éprouve dans `SignalEnCoursTest`.
 *
 * La piste est un WAV de silence servi par le serveur de test, derrière un
 * vrai ticket de diffusion. Le seuil ne s'observe pas ici, la position d'un
 * WAV ne valant rien sous Robolectric (voir `PlaybackServiceHistoryTest`) :
 * le test montre que l'écoute notée par l'historique est celle qui part, à la
 * même date.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceEcoutesTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container get() = (app as WaveFlowApp).container

    private lateinit var server: MockWebServer

    /** Les écoutes terminées reçues (`submission: true`). */
    private val ecoutesRecues: MutableList<Recue> = CopyOnWriteArrayList()

    /** Les signaux « en cours d'écoute » reçus (`submission: false`). */
    private val signauxRecus: MutableList<Recue> = CopyOnWriteArrayList()
    private val fluxOuverts: MutableList<RecordedRequest> = CopyOnWriteArrayList()

    /** Le serveur ne répond plus : chaque connexion se ferme sans réponse. */
    @Volatile
    private var horsLigne = false
    private val ecoutesRefusees = AtomicInteger()
    private val ticketsDemandes = AtomicInteger()

    private var service: ServiceController<PlaybackService>? = null

    /**
     * La base de l'application, ouverte à côté de la sienne : le test y lit la
     * file d'envoi, que le conteneur ne montre pas.
     */
    private val fileDEnvoi by lazy { WaveFlowDatabase.build(app) }
    private var controller: Media3PlaybackController? = null

    /** Une requête à `/api/v2/scrobbles`, lue à son arrivée. */
    private class Recue(val corps: JSONObject, val autorisation: String?, val operation: String?)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val chemin = request.requestUrl!!.encodedPath
                if (horsLigne) {
                    if (chemin == "/api/v2/scrobbles" &&
                        JSONObject(request.body.readUtf8()).getBoolean("submission")
                    ) {
                        ecoutesRefusees.incrementAndGet()
                    }
                    if (chemin.endsWith("/stream-ticket")) ticketsDemandes.incrementAndGet()
                    return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                return when {
                    chemin == "/api/v2/auth/login" -> {
                        // Un jeton par compte : le test voit sous quel compte part
                        // une requête.
                        val utilisateur = JSONObject(request.body.readUtf8()).getString("username")
                        MockResponse().setBody(
                            CONNEXION.replace("\"alice\"", "\"$utilisateur\"").replace("wfa_acces", "wfa_$utilisateur"),
                        )
                    }
                    chemin.endsWith("/stream-ticket") ->
                        MockResponse().setBody("""{"url":"/api/v2/stream/ticket-1","expires_at":4102444800000}""")
                    chemin.startsWith("/api/v2/stream/") -> {
                        fluxOuverts += request
                        MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(WAV))
                    }
                    chemin == "/api/v2/scrobbles" -> {
                        val corps = JSONObject(request.body.readUtf8())
                        val recue = Recue(
                            corps,
                            request.getHeader("Authorization"),
                            request.getHeader("X-WaveFlow-Operation-Id"),
                        )
                        if (corps.getBoolean("submission")) ecoutesRecues += recue else signauxRecus += recue
                        MockResponse().setResponseCode(204)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        runBlocking {
            container.serverSessionRepository.connect(adresse(), "alice", "secret")
        }
    }

    @After
    fun tearDown() {
        controller?.release()
        service?.destroy()
        fileDEnvoi.close()
        // La session vit dans un DataStore propre au processus : laissée
        // ouverte, la classe suivante la trouverait.
        runBlocking { container.serverSessionRepository.disconnect() }
        server.shutdown()
    }

    @Test
    fun `une ecoute d'une piste du serveur part une fois, a la date de l'historique`() {
        val controleur = controleurConnecte()

        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = DUREE_S * 1_000L)), startIndex = 0)
        attendre("l'écoute reçue par le serveur", avancerHorloge = true) { ecoutesRecues.isNotEmpty() }
        // Une écoute notée deux fois partirait juste après la première, dans la
        // même tournée : on attend la file vide, réponses reçues, avant de
        // compter.
        attendre("la file vidée", avancerHorloge = true) {
            runBlocking { fileDEnvoi.ecoutesEnAttenteDao().toutes().isEmpty() }
        }
        assertEquals("une seule fois", 1, ecoutesRecues.size)

        val notee = runBlocking { container.playHistoryRepository.observeRecent(LIMITE).first() }
            .single { it.mediaId == "remote:$PISTE" }
        val corps = ecoutesRecues.single().corps
        assertEquals(PISTE, corps.getString("track_id"))
        assertEquals(true, corps.getBoolean("submission"))
        assertEquals("la date de l'historique", notee.lastPlayedAtMs, corps.getLong("played_at"))
    }

    @Test
    fun `une ecoute faite hors ligne sur une copie gardee part au retour du reseau`() {
        // HO29 de `docs/hors-ligne.md` : rien n'est construit pour elle, une
        // copie se note comme une piste diffusée, sous le même compte.
        planterUneCopie()
        horsLigne = true
        val controleur = controleurConnecte()

        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = DUREE_S * 1_000L)), startIndex = 0)
        attendre("l'écoute en file", avancerHorloge = true) {
            runBlocking { fileDEnvoi.ecoutesEnAttenteDao().toutes().isNotEmpty() }
        }
        val enFile = runBlocking { fileDEnvoi.ecoutesEnAttenteDao().toutes().single() }
        assertEquals(PISTE, enFile.trackId)
        assertTrue("la copie n'a rien demandé", fluxOuverts.isEmpty() && ticketsDemandes.get() == 0)
        attendre("un essai sans réseau", avancerHorloge = true) { ecoutesRefusees.get() > 0 }

        horsLigne = false
        leReseauRevient()
        attendre("l'écoute reçue par le serveur") { ecoutesRecues.isNotEmpty() }

        attendre("la file vidée") { runBlocking { fileDEnvoi.ecoutesEnAttenteDao().toutes().isEmpty() } }

        assertEquals(enFile.playedAtMs, ecoutesRecues.single().corps.getLong("played_at"))
        assertEquals("Bearer wfa_alice", ecoutesRecues.single().autorisation)
        assertTrue(fluxOuverts.isEmpty())
    }

    /**
     * Pose la copie de [PISTE] dans le vrai magasin de l'application. Aucun
     * écran n'y est ouvert, et rien ne se télécharge donc : le geste passe par
     * le moteur, et ses octets sont écrits à sa place.
     */
    private fun planterUneCopie() = runBlocking {
        val moteur = container.moteurHorsLigne
        val compte = checkNotNull(container.serverSessionRepository.designee()).compte
        val fait = moteur.garder(compte, Geste(SorteDeGeste.PISTE, PISTE), listOf(PISTE))
        assertEquals(SuiteDuGeste.FAIT, fait)

        val cache = checkNotNull(moteur.cache)
        CacheWriter(
            CacheDataSource(cache, ByteArrayDataSource(WAV)),
            DataSpec.Builder().setUri("waveflow://copie").setKey(CLE).build(),
            /* temporaryBuffer = */ null,
            /* progressListener = */ null,
        ).cache()
        val base = HorsLigneDatabase.build(app)
        val dao = base.horsLigneDao()
        val ligne = dao.pistesDe(compte, PISTE).single()
        dao.modifier(ligne.copy(etat = EtatDePiste.GARDEE.name, cle = CLE, taille = WAV.size.toLong()))
        base.close()
    }

    /** Ce qu'Android dit à l'application quand le réseau est perdu, puis revenu. */
    private fun leReseauRevient() {
        val connectivite = app.getSystemService(ConnectivityManager::class.java)
        val reseau = connectivite.activeNetwork!!
        shadowOf(connectivite).networkCallbacks.toList().forEach {
            it.onLost(reseau)
            it.onAvailable(reseau)
            it.onBlockedStatusChanged(reseau, false)
        }
    }

    @Test
    fun `une ecoute commencee sous un compte s'arrete quand un autre s'ouvre, et ne part pas sous lui`() {
        // La déconnexion laisse finir la piste ouverte sous alice ; bruno
        // connecté avant qu'elle atteigne son seuil, elle sort de la file (HO35).
        val controleur = controleurConnecte()
        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = DUREE_S * 1_000L)), startIndex = 0)
        attendre("le flux ouvert sous alice") { fluxOuverts.isNotEmpty() }

        runBlocking {
            container.serverSessionRepository.disconnect()
            container.serverSessionRepository.connect(adresse(), "bruno", "secret")
        }
        attendre("la piste sortie de la file") { lecteurDuService().mediaItemCount == 0 }
        // Mise en file à tort, elle partirait aussitôt.
        attendreEnVain()

        assertEquals(0, ecoutesRecues.size)
        assertTrue(runBlocking { fileDEnvoi.ecoutesEnAttenteDao().toutes().isEmpty() })
    }

    @Test
    fun `la file que la deconnexion raccourcit ne remplace pas celle du serveur`() {
        // HO35 de `docs/hors-ligne.md`. Sans serveur, rien ne quitte la file
        // d'écritures : ce qui s'y trouve est ce qui partirait.
        horsLigne = true
        val controleur = controleurConnecte()
        val files = {
            runBlocking { fileDEnvoi.ecrituresEnAttenteDao().toutes() }.filter { it.corps.orEmpty().contains(PISTE) }
        }
        controleur.playRemote(listOf(remoteSong(id = PISTE), remoteSong(id = AUTRE_PISTE)), startIndex = 0)
        attendre("la file entière mise en route") { files().any { it.corps!!.contains(AUTRE_PISTE) } }

        runBlocking { container.serverSessionRepository.disconnect() }
        attendre("la file raccourcie") { lecteurDuService().mediaItemCount < 2 }
        lecteurDuService().pause()
        attendreEnVain()

        val restees = runBlocking { fileDEnvoi.ecrituresEnAttenteDao().toutes() }
        assertTrue(restees.isNotEmpty())
        assertTrue(restees.toString(), restees.all { it.corps.orEmpty().contains(AUTRE_PISTE) })
    }

    @Test
    fun `une piste du serveur qui commence est signalee en cours une fois, au compte ouvert`() {
        val controleur = controleurConnecte()

        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = DUREE_S * 1_000L)), startIndex = 0)
        attendre("le signal reçu par le serveur", avancerHorloge = true) { signauxRecus.isNotEmpty() }
        // Un second signal de la même piste partirait à un autre événement du
        // lecteur : l'écoute terminée, que la lecture atteint ensuite, en est un.
        attendre("l'écoute reçue par le serveur", avancerHorloge = true) { ecoutesRecues.isNotEmpty() }
        attendreEnVain()

        val signal = signauxRecus.single()
        assertEquals("Bearer wfa_alice", signal.autorisation)
        assertEquals(PISTE, signal.corps.getString("track_id"))
        assertEquals(false, signal.corps.getBoolean("submission"))
        assertEquals(
            "sans played_at : le serveur date le début lui-même",
            setOf("track_id", "submission"),
            signal.corps.keys().asSequence().toSet(),
        )
        assertNull("le signal n'est jamais renvoyé", signal.operation)
    }

    @Test
    fun `une piste de l'appareil n'est pas signalee en cours`() {
        val controleur = controleurConnecte()
        val wav = File.createTempFile("silence", ".wav").apply {
            deleteOnExit()
            writeBytes(WAV)
        }

        controleur.play(listOf(song(1L).copy(uri = Uri.fromFile(wav), durationMs = DUREE_S * 1_000L)), startIndex = 0)
        // Notée par l'historique, elle a joué : un signal serait parti avant.
        attendre("l'écoute notée par l'historique", avancerHorloge = true) {
            runBlocking { container.playHistoryRepository.observeRecent(LIMITE).first() }
                .any { it.mediaId == "local:1" }
        }
        attendreEnVain()

        assertEquals(0, signauxRecus.size)
    }

    @Test
    fun `une piste commencee sous un compte n'est pas signalee sous le suivant`() {
        // La piste commence sous alice, en pause : elle n'a pas encore joué, et
        // rien n'est parti. bruno se connecte, et elle sort de la file (HO35).
        val controleur = controleurConnecte()
        controleur.playRemote(listOf(remoteSong(id = PISTE, durationMs = DUREE_S * 1_000L)), startIndex = 0)
        controleur.playPause()
        attendre("le flux ouvert sous alice", avancerHorloge = true) { fluxOuverts.isNotEmpty() }
        assertEquals("rien avant la première lecture", 0, signauxRecus.size)

        runBlocking {
            container.serverSessionRepository.disconnect()
            container.serverSessionRepository.connect(adresse(), "bruno", "secret")
        }
        attendre("la piste sortie de la file") { lecteurDuService().mediaItemCount == 0 }
        controleur.playPause()
        attendreEnVain()

        assertEquals(0, signauxRecus.size)
    }

    @Test
    fun `un signal pose sous un compte est refuse sous le suivant`() {
        // Entre la connexion de bruno et l'arrêt de la piste d'alice, son
        // signal peut encore partir : l'envoi compare les comptes à son tour.
        val alice = checkNotNull(container.envoiDesEcoutes.compteOuvert())
        runBlocking {
            container.serverSessionRepository.disconnect()
            container.serverSessionRepository.connect(adresse(), "bruno", "secret")
        }

        runBlocking { container.envoiDesEcoutes.signalerEnCours("remote:$PISTE", alice) }

        assertTrue(ShadowLog.getLogs().any { it.msg == EnvoiDesEcoutes.PAS_AU_COMPTE_DE_LA_PISTE })
        assertEquals(0, signauxRecus.size)
    }

    private fun lecteurDuService() = checkNotNull(service).get().sessions.single().player

    private fun adresse() = server.url("/").toString().trimEnd('/')

    private fun controleurConnecte(): Media3PlaybackController {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent,
            composant,
            demarre.get().onBind(intent),
        )

        return Media3PlaybackController(app).also {
            controller = it
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }
    }

    /** Voir `PlaybackServiceHistoryTest.attendre`. */
    private fun attendre(quoi: String, avancerHorloge: Boolean = false, condition: () -> Boolean) {
        repeat(TOURS_MAX) {
            ecouler(avancerHorloge)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    /**
     * Une absence ne s'attend pas : la lecture continue, horloge poussée, un
     * temps borné, au-delà de ce que prend l'envoi d'une requête.
     */
    private fun attendreEnVain() {
        repeat(TOURS_SILENCE) {
            ecouler(avancerHorloge = true)
            Thread.sleep(PAUSE_MS)
        }
    }

    private fun ecouler(avancerHorloge: Boolean) {
        if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle ->
                try {
                    shadowOf(boucle).idle()
                } catch (arretee: IllegalStateException) {
                    if (arretee.message?.contains("quit", ignoreCase = true) != true) throw arretee
                }
            }
    }

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val AUTRE_PISTE = "1c7a3d2f-4e5b-4c6d-9eaf-1a2b3c4d5e6f"
        const val CLE = "copie-plantee"
        const val LIMITE = 10

        /** Dix minutes : voir `PlaybackServiceHistoryTest.lancerDeuxPistes`. */
        const val DUREE_S = 600

        const val TOURS_MAX = 3_000
        const val PAUSE_MS = 5L
        const val TICK_MS = 100L

        /** Une absence ne s'attend pas : un temps borné, au-delà de l'envoi d'une écoute. */
        const val TOURS_SILENCE = 100

        val CONNEXION = """
            {
              "access_token": "wfa_acces",
              "refresh_token": "wfr_rafraichir",
              "token_type": "Bearer",
              "expires_in": 900,
              "user": {"id": "10cafbdc-282f-4783-98c1-7a4139c269d6", "username": "alice", "role": "user"},
              "device_id": "da5adeb0-2eb7-4904-94fd-97c1e5534be2"
            }
        """.trimIndent()

        /** Un WAV PCM 16 bits mono à 8 kHz, tout en silence. */
        val WAV: ByteArray = run {
            val donnees = 8_000 * 2 * DUREE_S
            ByteBuffer.allocate(44 + donnees).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()).putInt(36 + donnees).put("WAVE".toByteArray())
                put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                putInt(8_000).putInt(8_000 * 2).putShort(2).putShort(16)
                put("data".toByteArray()).putInt(donnees)
            }.array()
        }
    }
}
