package app.waveflow.data.remote

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.EcouteEnAttenteEntity
import app.waveflow.data.local.EcoutesEnAttenteDao
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Collections
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * L'envoi des écoutes face à un serveur de test qui répond comme
 * `waveflow-server` (`docs/ecoutes-vers-le-serveur.md`).
 *
 * La file est la vraie table Room, dans le fichier de la vraie base
 * ([WaveFlowDatabase.build]) : c'est elle qui doit survivre à un redémarrage.
 * La requête part par le vrai client HTTP. Une coupure du réseau se simule
 * au-dessus de lui ([ReseauCoupable]) : le client ne voit alors que ce que
 * [ServerHttp] lui rend d'une connexion impossible, `Unreachable`.
 */
@RunWith(RobolectricTestRunner::class)
class EnvoiDesEcoutesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var base: WaveFlowDatabase

    /** La file du dernier envoi construit par [envoi]. */
    private lateinit var file: FileGuettee

    /** Ce que le serveur a reçu, dans l'ordre. */
    private val recues: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

    /** Le code que le serveur rend à la prochaine écoute ; `204` par défaut. */
    @Volatile
    private var reponse: Int = 204

    /** La connexion se coupe au milieu du corps de la réponse. */
    @Volatile
    private var corpsCoupe = false

    /**
     * Un relais qui renvoie les écoutes vers sa page de connexion, par un
     * `302` ; la page répond `200`.
     */
    @Volatile
    private var redirigees = false

    /** Une réponse d'erreur demande de reprendre sans délai (`Retry-After: 0`). */
    @Volatile
    private var reprendreSansDelai = false

    @Before
    fun setUp() {
        effacerLaBase()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recues += request
                if (request.path == PAGE_DE_CONNEXION) {
                    return MockResponse().setResponseCode(200).setBody("<html>Connexion</html>")
                }
                if (redirigees) {
                    return MockResponse().setResponseCode(302).setHeader("Location", PAGE_DE_CONNEXION)
                }
                val code = reponse
                return if (code == 204) {
                    MockResponse().setResponseCode(204)
                } else {
                    MockResponse().setResponseCode(code)
                        .setBody("""{"code":"erreur","message":"Réponse $code"}""")
                        .apply { if (corpsCoupe) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
                        .apply { if (reprendreSansDelai) setHeader("Retry-After", "0") }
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
    fun `une ecoute notee part une fois, en millisecondes, avec son identifiant d'operation`() = runTest {
        val envoi = envoi()

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        val requete = recues.single()
        assertEquals("POST", requete.method)
        assertEquals("/api/v2/scrobbles", requete.path)
        assertEquals("Bearer wfa_stocke", requete.getHeader("Authorization"))
        val operation = requete.getHeader("X-WaveFlow-Operation-Id")
        assertEquals("un UUID, comme le serveur l'exige", operation, UUID.fromString(operation).toString())

        // `played_at` en millisecondes : le serveur le compare à `now_ms()`.
        // La date a des millisecondes à elle, que des secondes perdraient.
        val corps = JSONObject(requete.body.readUtf8())
        assertEquals(PISTE, corps.getString("track_id"))
        assertEquals(true, corps.getBoolean("submission"))
        assertEquals(ECOUTEE_LE, corps.getLong("played_at"))
        assertEquals(setOf("track_id", "submission", "played_at"), corps.keys().asSequence().toSet())

        // Une seule fois : la tournée suivante ne trouve plus rien.
        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals(1, recues.size)
    }

    @Test
    fun `une redirection vers une page qui repond ne fait pas tenir l'ecoute pour recue`() = runTest {
        // Suivi, le `302` changerait l'envoi en `GET` sans corps vers la page
        // de connexion, dont le `200` passerait pour l'écoute reçue (N8).
        redirigees = true
        val envoi = envoi()

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        assertEquals(EnvoiDesEcoutes.Issue.Echec, envoi.tournee())
        assertEquals("la redirection n'est pas suivie", listOf("POST"), recues.map { it.method })
        val enFile = base.ecoutesEnAttenteDao().toutes().single()
        assertEquals("sans essai compté", 0, enFile.essais)
    }

    @Test
    fun `une ecoute commencee sous un autre compte n'entre pas en file`() = runTest {
        // La piste a commencé sous le compte de bruno, sur un autre serveur ;
        // celui d'admin est ouvert quand le seuil est atteint (N3).
        val envoi = envoi()

        assertNull(
            envoi.preparer(
                PISTE_DU_SERVEUR,
                ECOUTEE_LE,
                compteDeLaPiste = cleDuCompte("https://ailleurs.test", "bruno"),
            ),
        )
        assertNotNull(envoi.preparer(PISTE_DU_SERVEUR, ECOUTEE_LE, compteDeLaPiste = envoi.compteOuvert()))
    }

    @Test
    fun `une ecoute commencee sans session ne part pas sous celle ouverte depuis`() = runTest {
        // Une piste du serveur jouée depuis le cache après une déconnexion,
        // puis un compte ouvert avant le seuil : elle n'est pas la sienne.
        val session = sessionOuverte()
        val envoi = envoi(session = session)
        session.disconnect()
        val auDebutDeLaPiste = envoi.compteOuvert()
        session.connect(server.url("/").toString().trimEnd('/'), "bruno", "mot de passe de test")

        assertNull(envoi.preparer(PISTE_DU_SERVEUR, ECOUTEE_LE, compteDeLaPiste = auDebutDeLaPiste))
    }

    @Test
    fun `un 404 dont le corps se coupe abandonne quand meme l'ecoute`() = runTest {
        // Le statut est arrivé : la piste a disparu. Une coupure dans le corps
        // n'en fait pas un serveur injoignable, qui garderait l'écoute en
        // tête de file devant les suivantes (N8).
        reponse = 404
        corpsCoupe = true
        val envoi = envoi()

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals(1, recues.size)
        assertTrue(base.ecoutesEnAttenteDao().toutes().isEmpty())
    }

    @Test
    fun `une piste de l'appareil ne part jamais`() = runTest {
        val envoi = envoi()

        envoi.noter("local:42", ecouteeLeMs = ECOUTEE_LE)

        assertEquals(emptyList<EcouteEnAttenteEntity>(), base.ecoutesEnAttenteDao().toutes())
        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals(0, recues.size)
    }

    @Test
    fun `une 404 abandonne l'ecoute sans la renvoyer`() = runTest {
        val envoi = envoi()
        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        reponse = 404

        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())

        assertEquals(emptyList<EcouteEnAttenteEntity>(), base.ecoutesEnAttenteDao().toutes())
        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals("partie une fois, jamais renvoyée", 1, recues.size)
    }

    @Test
    fun `une erreur du serveur garde l'ecoute et compte un essai`() = runTest {
        val envoi = envoi()
        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        reponse = 500

        assertEquals(EnvoiDesEcoutes.Issue.Echec, envoi.tournee())

        assertEquals(1, base.ecoutesEnAttenteDao().toutes().single().essais)
    }

    @Test
    fun `apres dix essais comptes l'ecoute est abandonnee`() = runTest {
        val envoi = envoi()
        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        reponse = 500

        repeat(EnvoiDesEcoutes.ESSAIS_MAX - 1) { envoi.tournee() }
        assertEquals(EnvoiDesEcoutes.ESSAIS_MAX - 1, base.ecoutesEnAttenteDao().toutes().single().essais)

        envoi.tournee()
        assertEquals(emptyList<EcouteEnAttenteEntity>(), base.ecoutesEnAttenteDao().toutes())
    }

    @Test
    fun `un relais qui ne joint pas le serveur ne coute pas d'essai`() = runTest {
        val envoi = envoi()
        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        reponse = 502

        assertEquals(EnvoiDesEcoutes.Issue.Echec, envoi.tournee())

        assertEquals(0, base.ecoutesEnAttenteDao().toutes().single().essais)
    }

    @Test
    fun `une session refusee garde l'ecoute sans compter d'essai`() = runTest {
        val envoi = envoi()
        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        reponse = 401

        assertEquals(EnvoiDesEcoutes.Issue.Bloquee, envoi.tournee())

        // Le jeton refusé, puis le renouvelé : comme le catalogue. Le faux
        // serveur renouvelle au nom de « admin », le compte de la session.
        assertEquals(listOf("Bearer wfa_stocke", "Bearer wfa_1"), recues.map { it.getHeader("Authorization") })
        assertEquals(0, base.ecoutesEnAttenteDao().toutes().single().essais)
    }

    @Test
    fun `un envoi refuse repart quand un autre appel renouvelle la session, pas sur le jeton refuse`() =
        runBlocking {
            val session = sessionOuverte()
            val envoi = envoi(session = session)
            val boucle = tournerEnFond(envoi)
            reponse = 401

            envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
            // Le jeton d'origine, puis le renouvelé : refusés tous les deux.
            attendre("les deux refus") { recues.size >= 2 }
            // En temps réel : une boucle relancée par son propre renouvellement aurait renvoyé.
            Thread.sleep(REFUS_SANS_SUITE_MS)
            assertEquals("le jeton refusé ne relance rien", 2, recues.size)

            // Un autre appel (le catalogue, la relève) renouvelle la session du même compte.
            reponse = 204
            val refuse = (session.session.value as ServerSession.Connected).accessToken
            session.expireAccessToken(refuse)
            val neuf = session.authorize()!!.accessToken
            assertTrue(neuf != refuse)

            attendre("l'écoute reçue sous le jeton neuf et sortie de la file") {
                recues.size >= 3 && base.ecoutesEnAttenteDao().toutes().isEmpty()
            }
            boucle.cancelAndJoin()
            assertEquals("Bearer $neuf", recues[2].getHeader("Authorization"))
            assertEquals(3, recues.size)
        }

    @Test
    fun `une ecoute ne part que vers le compte qui l'a notee`() = runTest {
        envoi().noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        val autreCompte = envoi(session = sessionOuverte(username = "bruno"))

        assertEquals(EnvoiDesEcoutes.Issue.Videe, autreCompte.tournee())
        assertEquals(0, recues.size)
        assertEquals(1, base.ecoutesEnAttenteDao().toutes().size)
    }

    @Test
    fun `une ecoute repart vers le meme serveur ecrit sans barre finale`() = runTest {
        // Notée sous `http://hôte:port/`, puis reconnexion sous
        // `http://hôte:port` : c'est le même serveur, les requêtes partent
        // vers la même adresse, l'écoute est la sienne (N3).
        val adresse = server.url("/").toString()
        envoi(session = sessionOuverte(serverUrl = adresse)).noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        val reconnecte = envoi(session = sessionOuverte(serverUrl = adresse.trimEnd('/')))

        assertEquals(EnvoiDesEcoutes.Issue.Videe, reconnecte.tournee())
        assertEquals(1, recues.size)
        assertTrue(base.ecoutesEnAttenteDao().toutes().isEmpty())
    }

    @Test
    fun `une ecoute faite hors ligne part au retour du reseau, une fois, avec le meme identifiant`() = runBlocking {
        val reseau = ReseauCoupable(HttpEcoutesApi(), coupe = true)
        val suivi = SuiviDeTest()
        // Une heure d'attente après l'échec : seul le retour du réseau peut
        // relancer la tournée pendant le test.
        val envoi = envoi(api = reseau, attenteMin = 1.hours, suivi = suivi)
        val boucle = tournerEnFond(envoi)

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        attendre("l'essai hors ligne") { reseau.essaisCoupes > 0 }
        val enFile = base.ecoutesEnAttenteDao().toutes().single()
        assertEquals(0, recues.size)

        reseau.coupe = false
        suivi.revient()
        // Reçue par le serveur ne suffit pas : la réponse doit être revenue et
        // l'écoute sortie de la file. Annulée avant, la boucle la laisserait en
        // file, et la tournée ci-dessous la renverrait sans défaut du code.
        attendre("l'écoute reçue et sortie de la file") {
            recues.isNotEmpty() && base.ecoutesEnAttenteDao().toutes().isEmpty()
        }
        boucle.cancelAndJoin()

        assertEquals(enFile.operationId, recues.single().getHeader("X-WaveFlow-Operation-Id"))
        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals("une seule fois", 1, recues.size)
    }

    @Test
    fun `un reseau revenu pendant l'envoi rate relance l'essai`() = runBlocking {
        // La requête part sur un réseau qui tombe ; un autre prend la main
        // avant qu'elle n'échoue. Suivi après l'échec seulement, ce retour
        // serait manqué, et l'écoute attendrait une heure.
        val suivi = SuiviDeTest()
        val reseau = ReseauCoupable(HttpEcoutesApi(), coupe = true) {
            it.coupe = false
            suivi.revient()
        }
        val envoi = envoi(api = reseau, attenteMin = 1.hours, suivi = suivi)
        val boucle = tournerEnFond(envoi)

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        attendre("l'écoute reçue après l'essai raté") { recues.isNotEmpty() }
        boucle.cancel()

        assertEquals(1, reseau.essaisCoupes)
        assertEquals(1, recues.size)
    }

    @Test
    fun `un suivi du reseau qui ne s'ouvre pas ne retient pas l'ecoute`() = runTest {
        // Au-delà de cent rappels réseau par application, le système lève une
        // RuntimeException à l'inscription. L'écoute part quand même.
        val envoi = envoi(suivi = { throw IllegalStateException("Trop de rappels réseau.") })

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)

        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals(1, recues.size)
    }

    @Test
    fun `le suivi du reseau se ferme une fois la file videe`() = runBlocking {
        // L'application ne tient pas de rappel du système pour une file vide.
        val suivi = SuiviDeTest()
        val envoi = envoi(suivi = suivi)
        val boucle = tournerEnFond(envoi)

        envoi.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        attendre("l'écoute reçue") { recues.isNotEmpty() }
        attendre("le suivi fermé") { !suivi.ouvert }
        boucle.cancel()

        assertEquals("ouvert pour l'envoi", 1, suivi.ouvertures)
        assertFalse(suivi.ouvert)
    }

    @Test
    fun `la file survit a une reconstruction de la base`() = runTest {
        val horsLigne = envoi(api = ReseauCoupable(HttpEcoutesApi(), coupe = true))
        horsLigne.noter(PISTE_DU_SERVEUR, ecouteeLeMs = ECOUTEE_LE)
        assertEquals(EnvoiDesEcoutes.Issue.Echec, horsLigne.tournee())
        val enFile = base.ecoutesEnAttenteDao().toutes().single()

        // Le redémarrage : une autre base sur le même fichier, un autre envoi,
        // une autre session relue du disque.
        base.close()
        base = WaveFlowDatabase.build(context)
        val apresRedemarrage = envoi()

        assertEquals(EnvoiDesEcoutes.Issue.Videe, apresRedemarrage.tournee())
        val requete = recues.single()
        assertEquals(enFile.operationId, requete.getHeader("X-WaveFlow-Operation-Id"))
        assertEquals(ECOUTEE_LE, JSONObject(requete.body.readUtf8()).getLong("played_at"))
    }

    @Test
    fun `un signal en cours qui echoue n'entre pas en file et ne repart pas`() = runTest {
        reponse = 500
        val envoi = envoi()

        // Rien ne remonte : l'échec est journalisé, et la lecture continue.
        envoi.signalerEnCours(PISTE_DU_SERVEUR, envoi.compteOuvert())

        assertEquals(1, recues.size)
        assertEquals(false, JSONObject(recues.single().body.readUtf8()).getBoolean("submission"))
        assertTrue(base.ecoutesEnAttenteDao().toutes().isEmpty())
        reponse = 204
        assertEquals(EnvoiDesEcoutes.Issue.Videe, envoi.tournee())
        assertEquals("aucun second essai", 1, recues.size)
    }

    @Test
    fun `un signal en cours n'est pas rejoue par le client http`() = runTest {
        // OkHttp reprend de lui-même un 408, et un 503 qui demande de reprendre
        // sans délai : le signal partirait deux fois (N16).
        reprendreSansDelai = true
        val envoi = envoi()
        for (code in listOf(408, 503)) {
            recues.clear()
            reponse = code

            envoi.signalerEnCours(PISTE_DU_SERVEUR, envoi.compteOuvert())

            assertEquals("un seul envoi sur un $code", 1, recues.size)
        }

        // Le corps qui ne se rejoue pas part bien : un 204 reste un succès.
        recues.clear()
        reponse = 204
        HttpEcoutesApi().signalerEnCours(server.url("/").toString().trimEnd('/'), "wfa_stocke", PISTE)
        assertEquals(PISTE, JSONObject(recues.single().body.readUtf8()).getString("track_id"))
    }

    @Test
    fun `un signal en cours redirige n'est pas suivi`() = runTest {
        redirigees = true
        val envoi = envoi()

        envoi.signalerEnCours(PISTE_DU_SERVEUR, envoi.compteOuvert())

        assertEquals(listOf("/api/v2/scrobbles"), recues.map { it.path })
    }

    @Test
    fun `un disque de session en panne pendant le renouvellement ne fait pas tomber le signal`() = runTest {
        // Le jeton d'accès a expiré : le signal le renouvelle, et l'écriture de
        // la session neuve échoue. Remontée, la panne tuerait le service.
        val session = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = server.url("/").toString().trimEnd('/'),
                    username = "admin",
                    accessToken = "wfa_perime",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = 0L,
                ),
                writeFailure = java.io.IOException("Disque plein"),
            ),
            deviceName = "Pixel de test",
            now = { 1_000_000L },
        ).also { it.restore() }
        val envoi = envoi(session = session)

        envoi.signalerEnCours(PISTE_DU_SERVEUR, envoi.compteOuvert())

        assertTrue(recues.isEmpty())
    }

    @Test
    fun `un signal sous un autre compte ne touche pas a la session de celui-ci`() = runTest {
        // La piste a commencé sous admin ; bruno est connecté depuis, son jeton
        // d'accès a expiré, et le serveur refusera son renouvellement. Lancé à
        // tort par le signal, ce renouvellement fermerait la session de bruno.
        val compteDAdmin = envoi().compteOuvert()
        val auth = FakeServerApi(refreshFailure = ServerException.Unauthorized("Jeton révoqué"))
        val session = ServerSessionRepository(
            api = auth,
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = server.url("/").toString().trimEnd('/'),
                    username = "bruno",
                    accessToken = "wfa_perime",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = 0L,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 1_000_000L },
        ).also { it.restore() }
        val envoi = envoi(session = session)

        envoi.signalerEnCours(PISTE_DU_SERVEUR, compteDAdmin)

        assertEquals("aucun renouvellement", 0, auth.refreshCalls)
        assertTrue(session.session.value is ServerSession.Connected)
        assertTrue(recues.isEmpty())
    }

    @Test
    fun `une piste commencee sans session n'est pas signalee sous la session ouverte depuis`() = runTest {
        // Jouée depuis le cache, sans session (N15) : le compte ouvert ensuite
        // ne l'a pas commencée.
        val envoi = envoi()

        envoi.signalerEnCours(PISTE_DU_SERVEUR, EnvoiDesEcoutes.SANS_COMPTE)

        assertTrue(recues.isEmpty())
    }

    private suspend fun envoi(
        api: EcoutesApi = HttpEcoutesApi(),
        session: ServerSessionRepository? = null,
        attenteMin: kotlin.time.Duration = EnvoiDesEcoutes.ATTENTE_MIN,
        suivi: SuiviDuReseau = SuiviDeTest(),
    ) = EnvoiDesEcoutes(
        file = FileGuettee(base.ecoutesEnAttenteDao()).also { file = it },
        api = api,
        session = session ?: sessionOuverte(),
        reseau = suivi,
        attenteMin = attenteMin,
        attenteMax = attenteMin,
    )

    private suspend fun sessionOuverte(
        username: String = "admin",
        serverUrl: String = server.url("/").toString().trimEnd('/'),
    ): ServerSessionRepository =
        ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = serverUrl,
                    username = username,
                    accessToken = "wfa_stocke",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = Long.MAX_VALUE,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }

    /**
     * Lance la boucle d'envoi et attend que sa première tournée ait trouvé la
     * file vide : le test part d'une boucle qui attend un réveil. Une écoute
     * notée plus tôt serait prise par cette première tournée, et son réveil,
     * resté en attente, relancerait de lui-même un essai raté.
     */
    private suspend fun CoroutineScope.tournerEnFond(envoi: EnvoiDesEcoutes): Job {
        val guettee = file
        val boucle = launch(Dispatchers.Default) { envoi.tourner() }
        attendre("la première tournée, sur une file vide") { guettee.videsVues > 0 }
        return boucle
    }

    /** Bornée : un état qui n'arrive pas fait échouer le test. */
    private suspend fun attendre(quoi: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(ATTENTE_MAX_TEST) {
                while (!condition()) {
                    yield()
                    Thread.sleep(PAUSE_MS)
                }
            }
        } catch (depasse: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Délai dépassé en attendant : $quoi", depasse)
        }
    }

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    /**
     * Le réseau, coupé ou non, devant le vrai client : coupé, l'appel échoue
     * comme [ServerHttp] le dit d'une connexion impossible.
     *
     * @param pendantLaCoupure ce qui arrive pendant une requête qui va échouer.
     */
    private class ReseauCoupable(
        private val api: EcoutesApi,
        @Volatile var coupe: Boolean,
        private val pendantLaCoupure: (ReseauCoupable) -> Unit = {},
    ) : EcoutesApi {

        @Volatile
        var essaisCoupes = 0
            private set

        override suspend fun envoyer(
            serverUrl: String,
            accessToken: String,
            operationId: String,
            trackId: String,
            playedAtMs: Long,
        ) {
            if (coupe) {
                essaisCoupes++
                pendantLaCoupure(this)
                throw ServerException.Unreachable("Pas de réseau.")
            }
            api.envoyer(serverUrl, accessToken, operationId, trackId, playedAtMs)
        }

        override suspend fun signalerEnCours(serverUrl: String, accessToken: String, trackId: String) {
            if (coupe) throw ServerException.Unreachable("Pas de réseau.")
            api.signalerEnCours(serverUrl, accessToken, trackId)
        }
    }

    /**
     * La file, qui compte les tournées qui l'ont trouvée vide : la boucle
     * attend alors un réveil, sans rien lire de plus.
     */
    private class FileGuettee(private val dao: EcoutesEnAttenteDao) : EcoutesEnAttenteDao by dao {

        @Volatile
        var videsVues = 0
            private set

        override suspend fun premiere(compte: String): EcouteEnAttenteEntity? =
            dao.premiere(compte).also { if (it == null) videsVues++ }
    }

    /** Le suivi du réseau, que le test fait revenir quand il l'est. */
    private class SuiviDeTest : SuiviDuReseau {

        @Volatile
        private var retour: (() -> Unit)? = null

        @Volatile
        var ouvertures = 0
            private set

        val ouvert: Boolean get() = retour != null

        override fun ouvrir(retour: () -> Unit): AutoCloseable {
            ouvertures++
            this.retour = retour
            return AutoCloseable { this.retour = null }
        }

        /** Le réseau revient : ne compte que si le suivi est ouvert. */
        fun revient() {
            retour?.invoke()
        }
    }

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val PISTE_DU_SERVEUR = "remote:$PISTE"

        /** Le 9 décembre 2026, avec des millisecondes à elle. */
        const val ECOUTEE_LE = 1_796_817_600_123L

        val ATTENTE_MAX_TEST = 10.seconds
        const val PAUSE_MS = 10L
        const val PAGE_DE_CONNEXION = "/login"

        /** Le temps laissé à une boucle fautive pour renvoyer sur le jeton refusé. */
        const val REFUS_SANS_SUITE_MS = 300L
    }
}
