package app.waveflow.data.remote

import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * La vie d'une session serveur.
 *
 * L'horloge est injectée : l'échéance d'un jeton d'accès est de quinze minutes,
 * et aucun test n'a vocation à les attendre.
 *
 * Robolectric parce que le dépôt journalise ses fermetures de session par
 * `android.util.Log`, qui lève sur une JVM nue.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ServerSessionRepositoryTest {

    private var maintenant = 1_000_000L

    private fun repository(
        api: FakeServerApi = FakeServerApi(),
        store: FakeSessionStore = FakeSessionStore(),
    ) = ServerSessionRepository(
        api = api,
        store = store,
        deviceName = "Pixel de test",
        now = { maintenant },
    )

    /**
     * Session déjà persistée avant le test.
     *
     * Ses jetons portent un suffixe distinct de ceux qu'émet [FakeServerApi] :
     * sans ça, un renouvellement rendrait la même valeur que le jeton stocké et
     * aucune assertion ne pourrait distinguer « renouvelé » de « inchangé ».
     */
    private fun connectedSession(
        accessToken: String = "wfa_stocke",
        expiresAtMs: Long = maintenant + 900_000L,
    ) = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = accessToken,
        refreshToken = "wfr_stocke",
        deviceId = "appareil-1",
        accessExpiresAtMs = expiresAtMs,
    )

    @Test
    fun `la connexion expose la session et la persiste`() = runTest {
        val store = FakeSessionStore()
        val repository = repository(store = store)

        repository.connect("https://musique.test", "admin", "secret")

        val session = repository.session.value as ServerSession.Connected
        assertEquals("https://musique.test", session.serverUrl)
        assertEquals("admin", session.username)
        assertEquals("appareil-1", session.deviceId)
        // `expires_in` est relatif ; l'échéance est absolue.
        assertEquals(maintenant + 900_000L, session.accessExpiresAtMs)
        assertEquals(session, store.written)
    }

    @Test
    fun `la session ne se dit relue qu'une fois le disque lu, meme quand la lecture echoue`() = runTest {
        val relue = repository(store = FakeSessionStore(stored = connectedSession()))
        assertFalse("avant la relecture, rien n'est sûr", relue.restored.value)
        relue.restore()
        assertTrue(relue.restored.value)

        val panne = IllegalStateException("disque")
        val illisible = repository(store = FakeSessionStore(readFailure = panne))
        val echec = runCatching { illisible.restore() }.exceptionOrNull()
        // Lu, l'échec prouve que le test passe bien par la lecture ratée qu'il
        // nomme : un faux qui ne lèverait plus le laisserait vert sans elle.
        assertSame("la lecture échoue, et l'échec remonte à l'appelant", panne, echec)
        assertEquals(ServerSession.Disconnected, illisible.session.value)
        // Sans quoi les pages restaurées attendraient une relecture qui ne viendra plus.
        assertTrue("une lecture échouée compte comme faite", illisible.restored.value)
    }

    @Test
    fun `une connexion vaut relecture`() = runTest {
        val repository = repository()

        repository.connect("https://musique.test", "admin", "secret")

        assertTrue(repository.restored.value)
    }

    @Test
    fun `la connexion transmet le nom d'appareil`() = runTest {
        val api = FakeServerApi()

        repository(api = api).connect("https://musique.test", "admin", "secret")

        assertEquals("Pixel de test", api.lastDeviceName)
    }

    @Test
    fun `une connexion refusee remonte et n'ouvre rien`() = runTest {
        val repository = repository(api = FakeServerApi(loginFailure = ServerException.Unauthorized("refusé")))
        repository.restore()

        val error = runCatching {
            repository.connect("https://autre.test", "admin", "faux")
        }.exceptionOrNull()

        assertTrue(error is ServerException.Unauthorized)
        assertEquals(ServerSession.Disconnected, repository.session.value)
    }

    @Test
    fun `une session ouverte n'est jamais remplacee, meme pas encore relue`() = runTest {
        // D7 de `docs/connexion-navigateur.md`. Avant la relecture, seul le
        // disque sait qu'une session est ouverte.
        listOf(true, false).forEach { relue ->
            val store = FakeSessionStore(stored = connectedSession())
            val api = FakeServerApi()
            val repository = repository(api = api, store = store)
            if (relue) repository.restore()

            val error = runCatching {
                repository.connect("https://autre.test", "bruno", "secret")
            }.exceptionOrNull()

            assertTrue("relue : $relue", error is ServerException.Rejected)
            assertNull("rien ne part au serveur", api.lastDeviceName)
            assertNull("rien ne s'écrit", store.written)
            assertEquals("la session reste", connectedSession(), store.read())
            if (relue) assertEquals(connectedSession(), repository.session.value)
        }
    }

    @Test
    fun `la session persistee est relue au demarrage`() = runTest {
        val repository = repository(store = FakeSessionStore(stored = connectedSession()))

        repository.restore()

        assertEquals(connectedSession(), repository.session.value)
    }

    @Test
    fun `un jeton encore valide est rendu sans appeler le serveur`() = runTest {
        val api = FakeServerApi()
        val repository = repository(api = api, store = FakeSessionStore(stored = connectedSession()))
        repository.restore()

        val autorise = repository.authorize()
        assertEquals("wfa_stocke", autorise?.accessToken)
        // L'adresse compte autant que le jeton : c'est leur appariement qui
        // empêche d'adresser à un serveur le jeton d'un autre.
        assertEquals("https://musique.test", autorise?.serverUrl)
        assertEquals(0, api.refreshCalls)
    }

    @Test
    fun `un jeton proche de l'echeance est renouvele avant d'etre rendu`() = runTest {
        val api = FakeServerApi()
        val repository = repository(
            api = api,
            // Encore valide une demi-minute : moins que la marge de sécurité.
            store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant + 30_000L)),
        )
        repository.restore()

        val autorise = repository.authorize()
        assertEquals("wfa_1", autorise?.accessToken)
        // Le renouvellement ne change pas de serveur.
        assertEquals("https://musique.test", autorise?.serverUrl)
        assertEquals(1, api.refreshCalls)
    }

    @Test
    fun `le renouvellement enregistre le nouveau jeton de rafraichissement`() = runTest {
        // Le serveur invalide l'ancien dès qu'il en émet un nouveau : conserver
        // le précédent condamnerait le renouvellement suivant.
        val store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant))
        val repository = repository(store = store)
        repository.restore()

        repository.authorize()

        val session = repository.session.value as ServerSession.Connected
        assertEquals("wfr_1", session.refreshToken)
        assertEquals(session, store.written)
    }

    @Test
    fun `un disque qui refuse la session renouvelee donne une panne du serveur, pas une IOException`() = runTest {
        val store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant))
        val repository = repository(store = store)
        repository.restore()
        store.writeFailure = java.io.IOException("disque plein")

        // Les appelants ne rattrapent que les pannes du serveur : une IOException
        // traverserait leur portée et fermerait l'application.
        val panne = runCatching { repository.authorize() }.exceptionOrNull()
        assertTrue("$panne", panne is ServerException.Unexpected)
    }

    @Test
    fun `le renouvellement suivant repart du jeton renouvele`() = runTest {
        // C'est tout l'enjeu de la rotation : réutiliser l'ancien vaudrait 401.
        val api = FakeServerApi()
        val repository = repository(
            api = api,
            store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant)),
        )
        repository.restore()

        repository.authorize()
        assertEquals("wfr_stocke", api.lastRefreshToken)

        maintenant += 900_000L
        repository.authorize()
        assertEquals("wfr_1", api.lastRefreshToken)
    }

    @Test
    fun `deux demandes concurrentes ne declenchent qu'un renouvellement`() = runTest {
        // Le serveur invalide l'ancien jeton dès qu'il en émet un nouveau :
        // deux renouvellements partis du même jeton en perdraient un. Le portail
        // maintient le premier appel en vol le temps que le second se présente,
        // sans quoi ils ne se croiseraient jamais.
        val portail = CompletableDeferred<Unit>()
        val api = FakeServerApi(refreshGate = portail)
        val repository = repository(
            api = api,
            store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant)),
        )
        repository.restore()

        val premier = async { repository.authorize()?.accessToken }
        val second = async { repository.authorize()?.accessToken }
        runCurrent()

        portail.complete(Unit)

        assertEquals("wfa_1", premier.await())
        // Le second trouve un jeton frais et n'a plus rien à renouveler.
        assertEquals("wfa_1", second.await())
        assertEquals(1, api.refreshCalls)
    }

    @Test
    fun `un renouvellement refuse ferme la session`() = runTest {
        val api = FakeServerApi(refreshFailure = ServerException.Unauthorized("périmé"))
        val store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant))
        val repository = repository(api = api, store = store)
        repository.restore()

        assertNull(repository.authorize()?.accessToken)
        assertEquals(ServerSession.Disconnected, repository.session.value)
        assertTrue("la session doit aussi être effacée du disque", store.cleared)
    }

    @Test
    fun `un serveur injoignable au renouvellement conserve la session`() = runTest {
        // Contrairement à un refus : il n'y a rien à ressaisir, seulement à
        // réessayer plus tard.
        val api = FakeServerApi(refreshFailure = ServerException.Unreachable("coupure"))
        val repository = repository(
            api = api,
            store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant)),
        )
        repository.restore()

        val error = runCatching { repository.authorize()?.accessToken }.exceptionOrNull()

        assertTrue(error is ServerException.Unreachable)
        assertTrue(repository.session.value is ServerSession.Connected)
    }

    @Test
    fun `sans session il n'y a pas de jeton`() = runTest {
        assertNull(repository().authorize()?.accessToken)
    }

    @Test
    fun `perimer le jeton refuse force un renouvellement`() = runTest {
        // Le serveur refuse un jeton que l'horloge locale croit encore bon.
        // Sans le périmer, l'essai suivant reservirait le même.
        val api = FakeServerApi()
        val repository = repository(api = api, store = FakeSessionStore(stored = connectedSession()))
        repository.restore()

        repository.expireAccessToken("wfa_stocke")

        assertEquals("wfa_1", repository.authorize()?.accessToken)
        assertEquals(1, api.refreshCalls)
    }

    @Test
    fun `perimer un jeton deja remplace laisse le neuf en place`() = runTest {
        // Deux appels essuient un refus en même temps et le premier renouvelle.
        // Si le second périmait à l'aveugle, il jetterait un jeton neuf et
        // provoquerait un renouvellement de plus — le serveur faisant tourner
        // son jeton de rafraîchissement pour rien.
        val api = FakeServerApi()
        val repository = repository(
            api = api,
            store = FakeSessionStore(stored = connectedSession(expiresAtMs = maintenant)),
        )
        repository.restore()
        assertEquals("wfa_1", repository.authorize()?.accessToken)

        repository.expireAccessToken("wfa_stocke")

        assertEquals("wfa_1", repository.authorize()?.accessToken)
        assertEquals("un seul renouvellement", 1, api.refreshCalls)
    }

    @Test
    fun `la deconnexion revoque cote serveur puis oublie la session`() = runTest {
        val api = FakeServerApi()
        val store = FakeSessionStore(stored = connectedSession())
        val repository = repository(api = api, store = store)
        repository.restore()

        repository.disconnect()

        assertEquals("wfa_stocke", api.revokedAccessToken)
        assertEquals(ServerSession.Disconnected, repository.session.value)
        assertTrue(store.cleared)
    }

    @Test
    fun `un renouvellement redirige vers une page qui refuse ne ferme pas la session`() = runTest {
        // Par le vrai client : un relais renvoie le renouvellement vers sa page
        // de connexion, qui répond `401`. Suivie, la redirection ferait lire ce
        // refus comme celui du jeton de rafraîchissement, et la session
        // tomberait sans que le serveur ait rien jugé.
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/connexion"))
            server.enqueue(MockResponse().setResponseCode(401).setBody("<html>Refusé</html>"))
            val stockee = connectedSession(expiresAtMs = maintenant).copy(
                serverUrl = server.url("/").toString().trimEnd('/'),
            )
            val store = FakeSessionStore(stored = stockee)
            val repository = ServerSessionRepository(
                api = HttpServerApi(),
                store = store,
                deviceName = "Pixel de test",
                now = { maintenant },
            )
            repository.restore()

            val echec = runCatching { repository.authorize() }.exceptionOrNull()

            assertTrue(echec.toString(), echec is ServerException.Unexpected)
            assertEquals(stockee, repository.session.value)
            assertFalse(store.cleared)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `seule une connexion ecrite sur le disque compte comme une ouverture du compte`() = runTest {
        // Le disque refuse : la session ne s'ouvre pas, et ne compte pas.
        val refusee = repository(store = FakeSessionStore(writeFailure = IOException("disque plein")))
        val compte = cleDuCompte("https://musique.test", "admin")

        val refus = runCatching { refusee.connect("https://musique.test", "admin", "secret") }.exceptionOrNull()

        assertTrue(refus is IOException)
        assertEquals(ServerSession.Disconnected, refusee.session.value)
        assertEquals(0, refusee.ouvertures(compte))
        // Une connexion écrite compte, une par ouverture.
        val acceptee = repository()
        acceptee.connect("https://musique.test", "admin", "secret")
        acceptee.disconnect()
        acceptee.connect("https://musique.test", "admin", "secret")
        assertEquals(2, acceptee.ouvertures(compte))
    }

    @Test
    fun `une deconnexion ne ferme que la session designee a sa demande`() = runTest {
        val compte = cleDuCompte("https://musique.test", "admin")
        val repository = repository(store = FakeSessionStore(stored = connectedSession(expiresAtMs = 0L)))
        repository.restore()
        val demandee = repository.designee()
        assertEquals(SessionDesignee(compte, 0), demandee)

        // Un jeton renouvelé laisse la session la même.
        repository.authorize()
        assertTrue(repository.disconnect(demandee))
        assertEquals(ServerSession.Disconnected, repository.session.value)

        // Fermée entre-temps, sans que le compte se rouvre : rien ne bouge,
        // et ce qui devait suivre peut suivre.
        assertTrue(repository.disconnect(demandee))

        // Rouvert depuis, au même compte ou sous un autre : rien ne se ferme.
        repository.connect("https://musique.test", "admin", "secret")
        assertFalse(repository.disconnect(demandee))
        assertTrue(repository.session.value is ServerSession.Connected)
        repository.disconnect()
        repository.connect("https://autre.test", "bruno", "secret")
        assertFalse(repository.disconnect(demandee))
        assertTrue(repository.session.value is ServerSession.Connected)
        assertFalse("sans session attendue, celle-ci n'est pas fermée", repository.disconnect(null))
        assertTrue(repository.session.value is ServerSession.Connected)
    }

    @Test
    fun `une revocation impossible n'empeche pas la deconnexion`() = runTest {
        // Se déconnecter hors ligne doit marcher : l'utilisateur l'a demandé.
        val api = FakeServerApi(logoutFailure = ServerException.Unreachable("hors ligne"))
        val store = FakeSessionStore(stored = connectedSession())
        val repository = repository(api = api, store = store)
        repository.restore()

        repository.disconnect()

        assertEquals(ServerSession.Disconnected, repository.session.value)
        assertTrue(store.cleared)
    }

    @Test
    fun `les effacements confirmes se reprennent avant que la session relue soit publiee`() = runTest {
        // Bruno a été fermé pour être effacé, puis admin s'est connecté.
        val store = FakeSessionStore()
        store.fermerPourEffacer(BRUNO)
        store.write(connectedSession())
        val repository = repository(store = store)
        var vuPendantLaReprise: Pair<Boolean, ServerSession>? = null

        repository.restore { fermees ->
            vuPendantLaReprise = repository.restored.value to repository.session.value
            fermees
        }

        // Rien de publié : ni écran ni relève ni déconnexion ne passe avant.
        assertEquals(false to ServerSession.Disconnected, vuPendantLaReprise)
        assertEquals(connectedSession(), repository.session.value)
        assertEquals("les comptes effacés ne sont plus à reprendre", emptySet<String>(), store.fermees)
    }

    @Test
    fun `des fermetures pour effacer illisibles n'effacent rien, et la session se publie`() = runTest {
        val store = FakeSessionStore(stored = connectedSession(), fermeesFailure = IOException("illisible"))
        val repository = repository(store = store)
        var reprises = 0

        repository.restore { fermees ->
            reprises++
            fermees
        }

        assertEquals(0, reprises)
        assertEquals(connectedSession(), repository.session.value)
        assertTrue(repository.restored.value)
    }

    @Test
    fun `une reprise qui leve hors de la base laisse les fermetures, et la session se publie`() = runTest {
        // Bruno a été fermé pour être effacé, puis admin s'est connecté.
        val store = FakeSessionStore()
        store.fermerPourEffacer(BRUNO)
        store.write(connectedSession())
        val repository = repository(store = store)

        repository.restore { throw IllegalStateException("base qui ne s'ouvre pas") }

        assertEquals(
            "la session d'admin ne dépend pas de l'effacement de bruno",
            connectedSession(),
            repository.session.value,
        )
        assertTrue(repository.restored.value)
        assertEquals("l'effacement de bruno reste à reprendre", setOf(BRUNO), store.fermees)
    }

    @Test
    fun `l'effacement fait d'une session rouverte depuis laisse a reprendre la fermeture suivante`() = runTest {
        val store = FakeSessionStore()
        val repository = repository(store = store)
        repository.restore()
        repository.connect("https://musique.test", "admin", "secret")
        val premiere = repository.designee()
        assertTrue(repository.disconnect(premiere, pourEffacer = true))
        // Avant que l'effacement de la première se dise fait, admin se
        // reconnecte, puis se déconnecte de nouveau pour effacer.
        repository.connect("https://musique.test", "admin", "secret")
        assertTrue(repository.disconnect(repository.designee(), pourEffacer = true))

        repository.effacementFait(requireNotNull(premiere))

        assertEquals("la seconde fermeture reste à reprendre", setOf(ADMIN), store.fermees)
    }

    @Test
    fun `une fermeture pour effacer annulee apres son ecriture est publiee quand meme`() = runTest {
        val store = FakeSessionStore(stored = connectedSession())
        val repository = repository(store = store)
        repository.restore()
        val demandee = repository.designee()
        val acquittement = CompletableDeferred<Unit>()
        store.acquittement = acquittement
        val fermeture = launch { repository.disconnect(demandee, pourEffacer = true) }
        try {
            runCurrent()
            assertEquals("la fermeture est sur le disque", setOf(ADMIN), store.fermees)

            // La portée de l'écran meurt pendant que DataStore acquitte.
            fermeture.cancel()
            acquittement.complete(Unit)
            fermeture.join()

            // Sinon le compte resterait ouvert en mémoire, et ce qu'il écrirait
            // serait effacé au démarrage suivant.
            assertEquals(ServerSession.Disconnected, repository.session.value)
        } finally {
            // Une assertion ratée avant l'acquittement laisserait la fermeture
            // attendre sans fin, hors d'atteinte de l'annulation : le test
            // finirait sur le délai de runTest, pas sur l'assertion.
            acquittement.complete(Unit)
        }
    }

    private companion object {
        val ADMIN = cleDuCompte("https://musique.test", "admin")
        val BRUNO = cleDuCompte("https://musique.test", "bruno")
    }
}
