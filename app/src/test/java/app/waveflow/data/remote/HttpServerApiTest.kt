package app.waveflow.data.remote

import app.waveflow.model.ServerSession
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Le client HTTP face à un serveur de test.
 *
 * Les corps de réponse et d'erreur sont ceux relevés sur `waveflow-server`
 * 2.0.0-beta.0 — une réponse inventée ne prouverait pas grand-chose.
 */
class HttpServerApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: ServerApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = HttpServerApi()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(): String = server.url("/").toString().trimEnd('/')

    /** L'exception levée par [bloc], ou un échec de test s'il n'en lève aucune. */
    private suspend fun echecDe(bloc: suspend () -> Unit): Throwable =
        runCatching { bloc() }.exceptionOrNull()
            ?: throw AssertionError("aucune exception levée")

    /** Une redirection rendue telle quelle et classée à part, avec son code. */
    private fun assertRedirectionRendue(error: Throwable, code: Int): ServerException.Redirected {
        assertTrue(error.toString(), error is ServerException.Redirected)
        assertEquals(code, (error as ServerException.Redirected).httpCode)
        return error
    }

    @Test
    fun `la connexion envoie les identifiants et lit les jetons`() = runTest {
        server.enqueue(MockResponse().setBody(AUTH_BODY))

        val tokens = api.login(url(), "admin", "secret", "Pixel de test")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v2/auth/login", request.path)
        assertEquals("application/json; charset=utf-8", request.getHeader("Content-Type"))

        val body = request.body.readUtf8()
        assertTrue(body, body.contains("\"username\":\"admin\""))
        // Le serveur attend `device_name`, pas le nom Kotlin.
        assertTrue(body, body.contains("\"device_name\":\"Pixel de test\""))

        assertEquals("wfa_acces", tokens.accessToken)
        assertEquals("wfr_rafraichir", tokens.refreshToken)
        assertEquals("admin", tokens.username)
        assertEquals("da5adeb0-2eb7-4904-94fd-97c1e5534be2", tokens.deviceId)
        assertEquals(900L, tokens.expiresInSeconds)
    }

    @Test
    fun `un corps qui tarde ne retient pas un appel abandonne`() {
        for (code in listOf(200, 500)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("{}").setBodyDelay(5, TimeUnit.SECONDS))
            val debut = System.nanoTime()

            val rendu = runBlocking { withTimeoutOrNull(500) { ServerHttp().get(url(), "api/v2/albums") } }

            assertNull(rendu)
            val attendu = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - debut)
            assertTrue("$code : $attendu ms", attendu < 3_000)
        }
    }

    @Test
    fun `un 401 devient un refus d'identifiants et reprend le message`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"code":"unauthorized","message":"Authentication failed"}"""),
        )

        val error = echecDe { api.login(url(), "admin", "faux", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unauthorized)
        assertEquals("Authentication failed", error.message)
    }

    @Test
    fun `un 403 reste un refus, et garde de quoi le distinguer d'un 401`() = runTest {
        // Ailleurs qu'à la connexion, un `403` se traite comme un `401` (F3 de
        // `docs/connexion-navigateur.md`) : la classe ne change pas.
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"code":"password_sign_in_disabled","message":"Password sign-in is disabled"}"""),
        )
        server.enqueue(MockResponse().setResponseCode(401).setBody("<html>Refusé</html>"))

        val interdit = echecDe { api.login(url(), "admin", "secret", "Pixel") } as ServerException.Unauthorized
        val refuse = echecDe { api.login(url(), "admin", "secret", "Pixel") } as ServerException.Unauthorized

        assertEquals(403 to "password_sign_in_disabled", interdit.httpCode to interdit.code)
        assertEquals(401 to null, refuse.httpCode to refuse.code)
    }

    @Test
    fun `un 422 devient un rejet, pas un refus d'identifiants`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(422)
                .setBody("""{"code":"validation_error","message":"The request is invalid"}"""),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "") }

        assertTrue(error.toString(), error is ServerException.Rejected)
    }

    @Test
    fun `une erreur en texte brut ne fait pas echouer la lecture du message`() = runTest {
        // Relevé sur le vrai serveur : un corps mal formé lui fait renvoyer du
        // texte, pas le `{code, message}` habituel.
        server.enqueue(
            MockResponse()
                .setResponseCode(422)
                .setBody("Failed to deserialize the JSON body: missing field `password`"),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Rejected)
        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("missing field"))
    }

    @Test
    fun `une panne serveur est signalee comme inattendue, pas comme un rejet`() = runTest {
        // Rien à ressaisir : c'est le serveur qui va mal, l'appel est à refaire.
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setBody("""{"code":"unavailable","message":"Database unavailable"}"""),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unexpected)
        assertEquals("Database unavailable", error.message)
    }

    @Test
    fun `un serveur injoignable ne remonte pas comme un refus`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unreachable)
    }

    @Test
    fun `une coupure pendant la lecture du corps reste une exception de service`() = runTest {
        // L'en-tête est arrivé, la coupure survient ensuite : l'échec ne passe
        // donc pas par le rappel de l'appel mais par la lecture du corps. Une
        // IOException nue traverserait la pile jusqu'à faire tomber l'app.
        server.enqueue(
            MockResponse()
                .setBody(AUTH_BODY)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unreachable)
    }

    @Test
    fun `un refus dont le corps se coupe garde son statut et sa cause`() = runTest {
        // Le statut est arrivé avant la coupure : il classe l'échec. Un 2xx
        // coupé, lui, reste injoignable (le test précédent).
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("""{"code":"not_found","message":"Inconnu de ce serveur, coupé en route."}""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Rejected)
        assertEquals(404, (error as ServerException.Rejected).httpCode)
        assertTrue(error.cause.toString(), error.cause is java.io.IOException)
    }

    @Test
    fun `une reponse illisible est signalee comme inattendue`() = runTest {
        server.enqueue(MockResponse().setBody("""{"pas":"ce qu'on attend"}"""))

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unexpected)
    }

    @Test
    fun `une reponse illisible ne recopie aucun jeton dans l'exception`() = runTest {
        // Le message de l'analyseur JSON cite le corps autour de la faute : le
        // jeton y passerait, puis dans le journal (E2 de
        // `docs/connexion-navigateur.md`). Le corps est tronqué juste après lui.
        val tronque = """{"access_token":"wfa_jeton_factice","refresh_token":"wfr_jeton_factice","expires_in":"""
        val appels = listOf<suspend () -> Unit>(
            { api.login(url(), "admin", "secret", "Pixel") },
            { api.refresh(url(), "wfr_ancien") },
        )
        appels.forEach { appel ->
            server.enqueue(MockResponse().setBody(tronque))

            val error = echecDe(appel)

            assertTrue(error.toString(), error is ServerException.Unexpected)
            val trace = error.stackTraceToString()
            assertFalse(trace, trace.contains("jeton_factice"))
        }
    }

    @Test
    fun `les jetons ne paraissent dans aucun texte`() = runTest {
        server.enqueue(MockResponse().setBody(AUTH_BODY))
        val jetons = api.login(url(), "admin", "secret", "Pixel")
        val session = ServerSession.Connected(
            serverUrl = url(),
            username = jetons.username,
            accessToken = jetons.accessToken,
            refreshToken = jetons.refreshToken,
            deviceId = jetons.deviceId,
            accessExpiresAtMs = 0L,
        )

        listOf(jetons.toString(), session.toString()).forEach { texte ->
            assertTrue(texte, texte.contains("admin"))
            assertFalse(texte, texte.contains(jetons.accessToken))
            assertFalse(texte, texte.contains(jetons.refreshToken))
        }
    }

    @Test
    fun `les champs inconnus d'une reponse ne cassent rien`() = runTest {
        // Le serveur en ajoutera : une version installée ne doit pas tomber
        // parce qu'une réponse s'est enrichie.
        server.enqueue(MockResponse().setBody(AUTH_BODY_WITH_EXTRAS))

        val tokens = api.login(url(), "admin", "secret", "Pixel")

        assertEquals("wfa_acces", tokens.accessToken)
    }

    @Test
    fun `le rafraichissement envoie le jeton et lit le nouveau`() = runTest {
        server.enqueue(MockResponse().setBody(AUTH_BODY))

        val tokens = api.refresh(url(), "wfr_ancien")

        val request = server.takeRequest()
        assertEquals("/api/v2/auth/refresh", request.path)
        assertTrue(request.body.readUtf8().contains("\"refresh_token\":\"wfr_ancien\""))
        assertEquals("wfr_rafraichir", tokens.refreshToken)
    }

    @Test
    fun `la deconnexion presente le jeton d'acces`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        api.logout(url(), "wfa_acces")

        val request = server.takeRequest()
        assertEquals("/api/v2/auth/logout", request.path)
        assertEquals("Bearer wfa_acces", request.getHeader("Authorization"))
    }

    @Test
    fun `les methodes disent si l'emetteur sera nomme, et un champ absent vaut non`() = runTest {
        listOf(
            ""","authorization_response_iss_parameter_supported":true""" to true,
            ""","authorization_response_iss_parameter_supported":false""" to false,
            "" to false,
        ).forEach { (champ, annonce) ->
            server.enqueue(MockResponse().setBody("""{"password":true,"autostart":false,"oidc":null$champ}"""))
            assertEquals(champ, annonce, api.methodes(url()).emetteurAnnonce)
        }
    }

    @Test
    fun `les methodes se demandent sans jeton, et disent le fournisseur offert`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"password":false,"autostart":true,"oidc":{"name":"Authentik","available_here":true}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"password":true,"autostart":false,"oidc":{"name":"Authentik","available_here":false}}""",
            ),
        )
        server.enqueue(MockResponse().setBody("""{"password":true,"autostart":false,"oidc":null}"""))

        assertEquals(MethodesDuServeur(motDePasse = false, fournisseur = "Authentik"), api.methodes(url()))
        assertEquals(MethodesDuServeur(motDePasse = true, fournisseur = null), api.methodes(url()))
        assertEquals(MethodesDuServeur(motDePasse = true, fournisseur = null), api.methodes(url()))

        val request = server.takeRequest()
        assertEquals("GET /api/v2/web/auth/methods HTTP/1.1", request.requestLine)
        assertNull(request.getHeader("Authorization"))
    }

    @Test
    fun `la question des methodes ne suit pas une redirection, et propose HTTPS`() = runTest {
        val hote = server.url("/").host
        server.enqueue(
            MockResponse().setResponseCode(301)
                .setHeader("Location", "https://$hote:${server.port}/api/v2/web/auth/methods"),
        )

        val error = echecDe { api.methodes(url()) }

        assertEquals("https://$hote:${server.port}", assertRedirectionRendue(error, 301).adresseHttps)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `l'echange envoie le code et le verificateur, sans jeton`() = runTest {
        server.enqueue(MockResponse().setBody(AUTH_BODY))

        val jetons = api.echanger(url(), CODE, VERIFICATEUR)

        val request = server.takeRequest()
        assertEquals("POST /api/v2/oauth/token HTTP/1.1", request.requestLine)
        assertNull(request.getHeader("Authorization"))
        assertEquals(
            Json.parseToJsonElement(
                """{"code":"$CODE","code_verifier":"$VERIFICATEUR",""" +
                    """"client_id":"waveflow-android","redirect_uri":"app.waveflow:/connexion"}""",
            ),
            Json.parseToJsonElement(request.body.readUtf8()),
        )
        assertEquals("wfa_acces", jetons.accessToken)
    }

    @Test
    fun `l'echange ne part qu'une fois, meme quand le serveur invite a reprendre`() = runTest {
        // OkHttp reprend de lui-même un `408`, et un `503` qui demande de
        // reprendre sans délai : le code, déjà dépensé, serait refusé (E1).
        listOf(
            MockResponse().setResponseCode(408),
            MockResponse().setResponseCode(503).setHeader("Retry-After", "0"),
        ).forEachIndexed { rang, reponse ->
            server.enqueue(reponse)
            // Ce que recevrait un second envoi.
            server.enqueue(MockResponse().setBody(AUTH_BODY))

            val echec = runCatching { api.echanger(url(), CODE, VERIFICATEUR) }.exceptionOrNull()

            assertTrue(echec.toString(), echec is ServerException)
            assertEquals("un seul envoi", rang + 1, server.requestCount)
            server.dispatcher = QueueDispatcher()
        }
    }

    @Test
    fun `un echange redirige n'emporte pas le code ailleurs`() = runTest {
        val ailleurs = MockWebServer()
        ailleurs.start()
        try {
            ailleurs.enqueue(MockResponse().setBody(AUTH_BODY))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", ailleurs.url("/capture")))

            val error = echecDe { api.echanger(url(), CODE, VERIFICATEUR) }

            assertRedirectionRendue(error, 307)
            assertEquals("rien n'est parti vers l'autre hôte", 0, ailleurs.requestCount)
        } finally {
            ailleurs.shutdown()
        }
    }

    @Test
    fun `un echange ou un rafraichissement rate ne repete ni la requete ni la reponse`() = runTest {
        // Un relais peut recopier la requête dans sa page d'erreur ; un `200`
        // tronqué porte déjà les jetons (E2).
        val echo = """{"code":"refus","message":"$CODE $VERIFICATEUR wfr_jeton_factice"}"""
        val reponses = listOf(401, 403, 422, 500, 302).map { MockResponse().setResponseCode(it).setBody(echo) } +
            MockResponse().setBody("""{"access_token":"wfa_jeton_factice","refresh_token":"wfr_jeton_""")
        val appels = listOf<suspend () -> Unit>(
            { val _ = api.echanger(url(), CODE, VERIFICATEUR) },
            { val _ = api.refresh(url(), "wfr_jeton_factice") },
        )

        appels.forEach { appel ->
            reponses.forEach { reponse ->
                server.enqueue(reponse.clone())
                val error = echecDe { appel() }

                assertTrue(error.toString(), error is ServerException)
                val trace = error.stackTraceToString()
                listOf(CODE, VERIFICATEUR, "jeton_factice").forEach { secret ->
                    assertFalse(trace, trace.contains(secret))
                }
            }
        }
    }

    @Test
    fun `une reponse mal decoupee ne ressort pas dans l'erreur d'OkHttp`() = runTest {
        // Le serveur annonce un corps en morceaux, et OkHttp cite ce qu'il lit
        // à la place d'une taille : en clair, ou en hexadécimal si la ligne se
        // coupe (E2).
        val secret = "wfa_jeton_factice"
        val enHexadecimal = secret.encodeUtf8().hex()
        val corps = listOf("$secret\r\n", "5 $secret\r\nabcde\r\n0\r\n\r\n", secret, "5\r\nabcde$secret\r\n")
        val appels = listOf<suspend () -> Unit>(
            { val _ = api.echanger(url(), CODE, VERIFICATEUR) },
            { val _ = api.refresh(url(), "wfr_jeton_factice") },
        )

        for (appel in appels) {
            for (statut in listOf(200, 302, 401, 422, 500)) {
                for (morceaux in corps) {
                    server.enqueue(
                        MockResponse().setResponseCode(statut)
                            .setBody(morceaux)
                            .removeHeader("Content-Length")
                            .addHeader("Transfer-Encoding", "chunked")
                            .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
                    )
                    val erreur = echecDe { appel() }

                    assertTrue(erreur.toString(), erreur is ServerException)
                    val trace = erreur.stackTraceToString()
                    listOf(secret, enHexadecimal, "jeton").forEach {
                        assertFalse("$statut : $trace", trace.contains(it))
                    }
                }
            }
        }
    }

    @Test
    fun `une deconnexion redirigee n'est pas tenue pour faite`() = runTest {
        // Suivi, le `302` changerait le `POST` en `GET` sans corps vers la page
        // de connexion du relais, dont le `200` passerait pour la révocation
        // faite : le jeton resterait pourtant valide sur le serveur.
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", PAGE_DE_CONNEXION))
        server.enqueue(MockResponse().setBody("<html>Connexion</html>"))

        val error = echecDe { api.logout(url(), "wfa_acces") }

        assertRedirectionRendue(error, 302)
        assertEquals("la redirection n'est pas suivie", 1, server.requestCount)
    }

    @Test
    fun `une connexion redirigee vers une page qui refuse n'est pas un refus d'identifiants`() = runTest {
        // Suivie, la redirection ferait lire le `401` de la page d'arrivée
        // comme un mot de passe refusé : le serveur n'a pourtant rien jugé.
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", PAGE_DE_CONNEXION))
        server.enqueue(MockResponse().setResponseCode(401).setBody("<html>Refusé</html>"))

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertRedirectionRendue(error, 302)
        assertEquals("la redirection n'est pas suivie", 1, server.requestCount)
    }

    @Test
    fun `une redirection qui garde la methode n'emporte pas le mot de passe ailleurs`() = runTest {
        // Un `307` garde le `POST` et son corps : suivi vers un autre hôte, il
        // lui livrerait les identifiants, et sa réponse passerait pour des
        // jetons du serveur.
        val ailleurs = MockWebServer()
        ailleurs.start()
        try {
            ailleurs.enqueue(MockResponse().setBody(AUTH_BODY))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", ailleurs.url("/capture")))

            val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

            assertRedirectionRendue(error, 307)
            assertEquals("rien n'est parti vers l'autre hôte", 0, ailleurs.requestCount)
        } finally {
            ailleurs.shutdown()
        }
    }

    @Test
    fun `une redirection qui garde la methode n'emporte pas le jeton de rafraichissement ailleurs`() = runTest {
        val ailleurs = MockWebServer()
        ailleurs.start()
        try {
            ailleurs.enqueue(MockResponse().setBody(AUTH_BODY))
            server.enqueue(MockResponse().setResponseCode(308).setHeader("Location", ailleurs.url("/capture")))

            val error = echecDe { api.refresh(url(), "wfr_ancien") }

            assertRedirectionRendue(error, 308)
            assertEquals("rien n'est parti vers l'autre hôte", 0, ailleurs.requestCount)
        } finally {
            ailleurs.shutdown()
        }
    }

    @Test
    fun `une redirection vers HTTPS sur le meme hote propose l'adresse saisie en HTTPS`() = runTest {
        // Le cas d'une adresse saisie en `http://` devant un relais qui pousse
        // vers HTTPS : seul le schéma change, le chemin préfixé reste.
        val hote = server.url("/").host
        server.enqueue(
            MockResponse().setResponseCode(301)
                .setHeader("Location", "https://$hote:${server.port}/musique/api/v2/auth/login"),
        )

        val error = echecDe { api.login("${url()}/musique", "admin", "secret", "Pixel") }

        assertEquals("https://$hote:${server.port}/musique", assertRedirectionRendue(error, 301).adresseHttps)
    }

    @Test
    fun `une redirection vers un autre hote ne propose aucune adresse`() = runTest {
        // L'adresse viendrait du relais : elle ne se montre pas.
        server.enqueue(
            MockResponse().setResponseCode(301).setHeader("Location", "https://relais.test/api/v2/auth/login"),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertNull(assertRedirectionRendue(error, 301).adresseHttps)
    }

    @Test
    fun `une redirection vers une autre page du meme hote en HTTPS ne propose aucune adresse`() = runTest {
        // Une page de connexion en HTTPS n'est pas le serveur joint autrement :
        // proposer son adresse enverrait l'utilisateur la saisir.
        val hote = server.url("/").host
        server.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", "https://$hote:${server.port}$PAGE_DE_CONNEXION"),
        )

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertNull(assertRedirectionRendue(error, 302).adresseHttps)
    }

    @Test
    fun `un 304 reste une reponse inattendue, pas une redirection`() = runTest {
        // « Pas modifié » ne désigne aucune autre adresse : l'écran n'a pas à
        // faire vérifier celle qui a été saisie.
        server.enqueue(MockResponse().setResponseCode(304))

        val error = echecDe { api.login(url(), "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unexpected)
        assertFalse(error.toString(), error is ServerException.Redirected)
        assertEquals(304, (error as ServerException.Unexpected).httpCode)
    }

    @Test
    fun `une adresse sans schema est jointe en HTTPS`() = runTest {
        // Le serveur de test parle en clair : joint en HTTPS, il ne répond pas.
        // C'est précisément ce qui prouve le schéma retenu — une adresse restée
        // relative n'aurait même pas été tentée.
        val hostPort = server.hostName + ":" + server.port

        val error = echecDe { api.login(hostPort, "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Unreachable)
    }

    @Test
    fun `une adresse vide est refusee avant tout appel`() = runTest {
        val error = echecDe { api.login("   ", "admin", "secret", "Pixel") }

        assertTrue(error.toString(), error is ServerException.Rejected)
    }

    @Test
    fun `un chemin deja present dans l'adresse est conserve`() = runTest {
        server.enqueue(MockResponse().setBody(AUTH_BODY))

        api.login("${url()}/musique", "admin", "secret", "Pixel")

        assertEquals("/musique/api/v2/auth/login", server.takeRequest().path)
    }

    private companion object {
        /** La page de connexion d'un relais placé devant le serveur. */
        const val PAGE_DE_CONNEXION = "/connexion"

        const val CODE = "code_factice"
        const val VERIFICATEUR = "verificateur_factice"

        val AUTH_BODY = """
            {
              "access_token": "wfa_acces",
              "refresh_token": "wfr_rafraichir",
              "token_type": "Bearer",
              "expires_in": 900,
              "user": {
                "id": "10cafbdc-282f-4783-98c1-7a4139c269d6",
                "username": "admin",
                "role": "admin"
              },
              "device_id": "da5adeb0-2eb7-4904-94fd-97c1e5534be2"
            }
        """.trimIndent()

        val AUTH_BODY_WITH_EXTRAS = AUTH_BODY.replace(
            "\"token_type\": \"Bearer\",",
            "\"token_type\": \"Bearer\", \"capacites\": [\"sync\"], \"serveur\": {\"version\": \"3\"},",
        )
    }
}
