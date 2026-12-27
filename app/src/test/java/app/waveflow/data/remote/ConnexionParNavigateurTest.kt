package app.waveflow.data.remote

import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream

/**
 * La connexion par le navigateur, de la demande à la session
 * (`docs/connexion-navigateur.md`, B5, C3 à C8, D3 à D8, E1 à E5, G1).
 *
 * Robolectric pour `android.net.Uri` et `android.util.Log`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConnexionParNavigateurTest {

    private var maintenant = 1_000_000L
    private val api = FakeServerApi()
    private val store = FakeSessionStore()

    /** Un processus neuf sur [store] : ce que le précédent gardait en mémoire est perdu. */
    private inner class Processus(portee: TestScope, api: ServerApi = this@ConnexionParNavigateurTest.api) {
        val session = ServerSessionRepository(api, store, "Pixel de test", now = { maintenant })
        val connexion = ConnexionParNavigateur(
            api = api,
            store = store,
            session = session,
            appareil = "Pixel de test",
            portee = portee,
            now = { maintenant },
        )

        suspend fun demarrer() = apply {
            session.restore()
            connexion.relire()
        }

        /** Commence une demande et rend le `state` de sa page. */
        suspend fun demander(serverUrl: String = SERVEUR, choix: ChoixDeConnexion = CHOIX): String =
            requireNotNull(connexion.commencer(serverUrl, choix)).stateDeLaPage()
    }

    private fun String.stateDeLaPage() = requireNotNull(toHttpUrl().queryParameter("state"))

    private fun accord(state: String, code: String = CODE) = "$REDIRECTION?code=$code&state=$state"

    private fun terminee(echec: EchecDuNavigateur?, choix: ChoixDeConnexion = CHOIX) =
        EtatDuNavigateur.Terminee(SERVEUR, choix, echec)

    @Test
    fun `la demande est sur le disque avant que la page soit rendue`() = runTest {
        val p = Processus(this).demarrer()

        val page = requireNotNull(p.connexion.commencer(SERVEUR, CHOIX))

        val ecrite = requireNotNull(store.demande)
        assertEquals(ecrite.state, page.stateDeLaPage())
        assertEquals(CHOIX, ecrite.choix)
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)
    }

    @Test
    fun `une demande qui ne s'ecrit pas n'ouvre aucune page`() = runTest {
        val p = Processus(this).demarrer()
        store.writeFailure = IOException("disque plein")

        assertNull(p.connexion.commencer(SERVEUR, CHOIX))

        assertEquals(terminee(EchecDuNavigateur.DemandeNonEcrite), p.connexion.etat.value)
    }

    @Test
    fun `une adresse a identifiant ne s'ouvre pas et ne s'ecrit pas`() = runTest {
        val p = Processus(this).demarrer()

        assertNull(p.connexion.commencer("https://nom:secret@musique.test", CHOIX))

        assertNull(store.demande)
        val fin = p.connexion.etat.value as EtatDuNavigateur.Terminee
        assertEquals(EchecDuNavigateur.AdresseImpropre, fin.echec)
    }

    @Test
    fun `sans navigateur, la demande est effacee`() = runTest {
        val p = Processus(this).demarrer()
        p.demander()

        p.connexion.navigateurIntrouvable()

        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.AucunNavigateur), p.connexion.etat.value)
    }

    @Test
    fun `un accord echange le code au serveur de la demande et ouvre la session`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        val verificateur = requireNotNull(store.demande).verificateur

        assertTrue(p.connexion.recevoir(accord(state)))
        assertNull("la demande est retirée avant l'échange", store.demande)
        assertEquals(EtatDuNavigateur.Echange(SERVEUR), p.connexion.etat.value)
        advanceUntilIdle()

        assertEquals(listOf(Triple(SERVEUR, CODE, verificateur)), api.echanges)
        assertEquals(SERVEUR, (p.session.session.value as ServerSession.Connected).serverUrl)
        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
    }

    @Test
    fun `les deux voies menent au meme compte`() = runTest {
        // Une adresse saisie sans schéma, avec un « / » final : la même des deux côtés.
        val adresse = "musique.test/"
        val p = Processus(this).demarrer()
        p.session.connect(adresse, "admin", "secret")
        val parMotDePasse = p.session.designee()
        p.session.disconnect()

        assertTrue(p.connexion.recevoir(accord(p.demander(adresse))))
        advanceUntilIdle()

        val parLeNavigateur = p.session.designee()
        assertEquals(parMotDePasse?.compte, parLeNavigateur?.compte)
        assertEquals("comptée comme une ouverture", 2, parLeNavigateur?.ouvertures)
    }

    @Test
    fun `un retour sans demande en cours est ignore`() = runTest {
        val p = Processus(this).demarrer()

        assertFalse(p.connexion.recevoir(accord("inconnu")))
        advanceUntilIdle()

        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `un state absent ou etranger ne touche pas a la demande, meme avec une erreur`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        val ecrite = store.demande

        listOf(
            accord("etranger"),
            accord(state.dropLast(1)),
            "$REDIRECTION?code=$CODE",
            "$REDIRECTION?error=access_denied&state=etranger",
            "$REDIRECTION?error=access_denied",
        ).forEach { assertFalse(it, p.connexion.recevoir(it)) }
        advanceUntilIdle()

        assertEquals(ecrite, store.demande)
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
        assertTrue("le vrai retour agit encore", p.connexion.recevoir(accord(state)))
    }

    @Test
    fun `une adresse douteuse au bon state ne touche pas a la demande`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()

        listOf(
            "app.waveflow:connexion?code=$CODE&state=$state",
            "$REDIRECTION?code=$CODE&error=access_denied&state=$state",
            "$REDIRECTION?code=&state=$state",
            "$REDIRECTION?state=$state",
        ).forEach { assertFalse(it, p.connexion.recevoir(it)) }

        assertEquals(state, store.demande?.state)
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)
    }

    @Test
    fun `de deux retours simultanes, un seul agit`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        // Le premier attend le disque, au milieu de son retrait.
        val retrait = CompletableDeferred<Unit>()
        store.retraitGate = retrait
        val premier = async { p.connexion.recevoir(accord(state, "premier")) }
        runCurrent()
        val second = async { p.connexion.recevoir(accord(state, "second")) }
        runCurrent()

        retrait.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(true, false), listOf(premier.await(), second.await()))
        assertEquals(listOf("premier"), api.echanges.map { it.second })
    }

    @Test
    fun `un second retour pendant l'echange est ignore tout de suite`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        val reponse = CompletableDeferred<Unit>()
        api.echangeGate = reponse
        assertTrue(p.connexion.recevoir(accord(state)))
        runCurrent()

        // L'échange tient le verrou : attendre derrière lui laisserait une
        // activité invisible par-dessus l'écran jusqu'à trente secondes.
        val second = async { p.connexion.recevoir(accord(state)) }
        runCurrent()
        assertTrue("le second n'attend pas l'échange", second.isCompleted)
        assertFalse(second.await())

        reponse.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, api.echanges.size)
        assertTrue(p.session.session.value is ServerSession.Connected)
    }

    @Test
    fun `un retour apres Annuler est ignore, et l'ecran garde ses choix`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()

        p.connexion.annuler()
        assertNull(store.demande)
        assertFalse(p.connexion.recevoir(accord(state)))
        advanceUntilIdle()

        assertEquals(terminee(echec = null), p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `le retour d'une demande remplacee est ignore`() = runTest {
        val p = Processus(this).demarrer()
        val ancien = p.demander("https://ancien.test")
        val nouveau = p.demander()

        assertFalse(p.connexion.recevoir(accord(ancien)))
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)

        assertTrue(p.connexion.recevoir(accord(nouveau)))
        advanceUntilIdle()
        assertEquals(listOf(SERVEUR), api.echanges.map { it.first })
    }

    @Test
    fun `une demande expiree s'efface sans echange, et se dit`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        maintenant += TRENTE_MINUTES

        assertTrue(p.connexion.recevoir(accord(state)))
        advanceUntilIdle()

        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.Expiree), p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `un refus ou une erreur du navigateur effacent la demande et se distinguent`() = runTest {
        val p = Processus(this).demarrer()

        assertTrue(p.connexion.recevoir("$REDIRECTION?error=access_denied&state=${p.demander()}"))
        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.AnnuleeDansLeNavigateur), p.connexion.etat.value)

        assertTrue(p.connexion.recevoir("$REDIRECTION?error=server_error&state=${p.demander()}"))
        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.NonAboutie), p.connexion.etat.value)
        advanceUntilIdle()
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `l'emetteur ouvert laisse passer l'accord comme le refus`() = runTest {
        val p = Processus(this).demarrer()

        val refus = "$REDIRECTION?error=access_denied&state=${p.demander(choix = ANNONCE)}&iss=$SERVEUR"
        assertTrue(p.connexion.recevoir(refus))
        assertEquals(terminee(EchecDuNavigateur.AnnuleeDansLeNavigateur, ANNONCE), p.connexion.etat.value)

        assertTrue(p.connexion.recevoir("${accord(p.demander(choix = ANNONCE))}&iss=$SERVEUR"))
        advanceUntilIdle()
        assertEquals(listOf(SERVEUR), api.echanges.map { it.first })
        assertTrue(p.session.session.value is ServerSession.Connected)
    }

    @Test
    fun `un emetteur refuse termine la demande avant de lire le code ou l'erreur`() = runTest {
        val p = Processus(this).demarrer()
        val issues = listOf(
            "code=$CODE",
            "error=access_denied",
            "error=server_error",
            // Mal formées : avec un émetteur admis, elles laisseraient la demande.
            "code=",
            "code=$CODE&error=access_denied",
            "autre=x",
        )
        val emetteurs = listOf(
            ANNONCE to "",
            ANNONCE to "&iss=$AUTRE",
            ANNONCE to "&iss=$SERVEUR&iss=$SERVEUR",
            ANNONCE to "&iss=",
            // Rien n'était annoncé : un émetteur présent se vérifie quand même.
            CHOIX to "&iss=$AUTRE",
            CHOIX to "&iss=$SERVEUR&iss=$SERVEUR",
            CHOIX to "&iss=illisible",
        )
        for (issue in issues) {
            for ((choix, iss) in emetteurs) {
                val retour = "$REDIRECTION?$issue&state=${p.demander(choix = choix)}$iss"

                assertTrue(retour, p.connexion.recevoir(retour))
                advanceUntilIdle()

                assertNull(retour, store.demande)
                val fin = terminee(EchecDuNavigateur.EmetteurNonConfirme(SERVEUR), choix)
                assertEquals(retour, fin, p.connexion.etat.value)
                assertFalse("le même retour ne trouve plus rien", p.connexion.recevoir(retour))
            }
        }
        assertTrue("rien n'est parti", api.echanges.isEmpty())
    }

    @Test
    fun `sans le bon state, aucun emetteur ne touche a la demande`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander(choix = ANNONCE)
        val ecrite = store.demande

        listOf("", "&iss=$SERVEUR", "&iss=$AUTRE", "&iss=$AUTRE&iss=$AUTRE", "&iss=").forEach { iss ->
            listOf(accord("etranger"), "$REDIRECTION?code=$CODE", "$REDIRECTION?error=access_denied&state=etranger")
                .forEach { assertFalse(it + iss, p.connexion.recevoir(it + iss)) }
        }
        advanceUntilIdle()

        assertEquals(ecrite, store.demande)
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
        assertTrue("le vrai retour agit encore", p.connexion.recevoir("${accord(state)}&iss=$SERVEUR"))
    }

    @Test
    fun `un code mal forme de l'emetteur ouvert laisse la demande`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander(choix = ANNONCE)

        assertFalse(p.connexion.recevoir("$REDIRECTION?code=&state=$state&iss=$SERVEUR"))

        assertEquals(state, store.demande?.state)
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)
    }

    @Test
    fun `l'annonce suit la demande renouvelee, et survit a la mort du processus`() = runTest {
        val premier = Processus(this).demarrer()
        premier.demander(choix = ANNONCE)
        maintenant += 10 * MINUTE + 1
        val state = requireNotNull(premier.connexion.rouvrir()).stateDeLaPage()

        val p = Processus(this).demarrer()
        assertTrue(p.connexion.recevoir(accord(state)))
        advanceUntilIdle()

        val fin = terminee(EchecDuNavigateur.EmetteurNonConfirme(SERVEUR), ANNONCE)
        assertEquals(fin, p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `un emetteur refuse le reste quand le disque a garde la demande`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander(choix = ANNONCE)
        store.writeFailure = IOException("disque plein")

        assertTrue(p.connexion.recevoir("${accord(state)}&iss=$AUTRE"))
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR, disqueEnPanne = true), p.connexion.etat.value)

        // Le disque revenu, le même retour n'en devient pas acceptable.
        store.writeFailure = null
        assertTrue(p.connexion.recevoir("${accord(state)}&iss=$AUTRE"))
        advanceUntilIdle()

        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.EmetteurNonConfirme(SERVEUR), ANNONCE), p.connexion.etat.value)
        assertTrue(api.echanges.isEmpty())
    }

    @Test
    fun `une demande expiree se dit telle, quel que soit l'emetteur`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander(choix = ANNONCE)
        maintenant += TRENTE_MINUTES

        assertTrue(p.connexion.recevoir("${accord(state)}&iss=$AUTRE"))

        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.Expiree, ANNONCE), p.connexion.etat.value)
    }

    @Test
    fun `la demande survit a la mort du processus, et son retour attend la relecture`() = runTest {
        val state = Processus(this).demarrer().demander()

        val p = Processus(this)
        val retour = async { p.connexion.recevoir(accord(state)) }
        runCurrent()
        assertFalse("rien n'est relu : le retour attend", retour.isCompleted)

        // La session seule ne suffit pas : la demande se relit à part.
        p.session.restore()
        runCurrent()
        assertFalse("la demande n'est pas relue : le retour attend", retour.isCompleted)

        p.connexion.relire()
        advanceUntilIdle()

        assertTrue(retour.await())
        assertTrue(p.session.session.value is ServerSession.Connected)
    }

    @Test
    fun `un echec apres la mort du processus ramene aux memes choix`() = runTest {
        val state = Processus(this).demarrer().demander()
        val p = Processus(this).demarrer()
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)

        assertTrue(p.connexion.recevoir("$REDIRECTION?error=access_denied&state=$state"))

        assertEquals(terminee(EchecDuNavigateur.AnnuleeDansLeNavigateur), p.connexion.etat.value)
    }

    @Test
    fun `une demande expiree pendant que l'application etait morte se dit au retour`() = runTest {
        val state = Processus(this).demarrer().demander()
        maintenant += TRENTE_MINUTES

        val p = Processus(this).demarrer()

        // Effacée dès sa relecture, elle ferait ignorer ce retour (C5).
        assertTrue(p.connexion.recevoir(accord(state)))
        assertEquals(terminee(EchecDuNavigateur.Expiree), p.connexion.etat.value)
    }

    @Test
    fun `une page ne vaut que pour la demande en attente, et tant qu'elle vaut`() = runTest {
        val p = Processus(this).demarrer()
        val ancienne = requireNotNull(p.connexion.commencer(SERVEUR, CHOIX))
        assertTrue(p.connexion.attend(ancienne))

        val nouvelle = requireNotNull(p.connexion.commencer(SERVEUR, CHOIX))
        assertFalse("remplacée", p.connexion.attend(ancienne))
        assertTrue(p.connexion.attend(nouvelle))

        maintenant += 31 * 60_000L
        assertFalse("expirée", p.connexion.attend(nouvelle))
    }

    @Test
    fun `le premier plan efface la demande expiree, et elle seule`() = runTest {
        val p = Processus(this).demarrer()
        p.demander()

        p.connexion.auPremierPlan()
        advanceUntilIdle()
        assertNotNull(store.demande)

        maintenant += TRENTE_MINUTES
        p.connexion.auPremierPlan()
        advanceUntilIdle()
        assertNull(store.demande)
        assertEquals(terminee(EchecDuNavigateur.Expiree), p.connexion.etat.value)
    }

    @Test
    fun `une session ouverte n'est remplacee par aucune des deux voies`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        // L'échange attend le serveur ; un mot de passe part pendant ce temps.
        val reponse = CompletableDeferred<Unit>()
        api.echangeGate = reponse
        assertTrue(p.connexion.recevoir(accord(state)))
        runCurrent()
        val motDePasse = async { runCatching { p.session.connect(SERVEUR, "bruno", "secret") } }
        runCurrent()
        reponse.complete(Unit)
        advanceUntilIdle()

        val refus = motDePasse.await().exceptionOrNull()
        assertTrue(refus.toString(), refus is ServerException.Rejected)
        assertEquals("admin", (p.session.session.value as ServerSession.Connected).username)
        assertNull("le mot de passe n'est même pas parti", api.lastDeviceName)
    }

    @Test
    fun `un echec perime ne remplace pas ce qui a suivi`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        // L'échec se journalise une fois le verrou rendu : une connexion par
        // mot de passe passe à ce moment précis.
        var connectee = false
        val panne = object : IOException("disque plein") {
            override fun printStackTrace(s: PrintStream) {
                if (connectee) return
                connectee = true
                store.writeFailure = null
                runBlocking { p.session.connect(SERVEUR, "admin", "secret") }
            }
        }
        val journal = ShadowLog.stream
        ShadowLog.stream = PrintStream(ByteArrayOutputStream())
        try {
            api.echangeGate = CompletableDeferred()
            assertTrue(p.connexion.recevoir(accord(state)))
            runCurrent()
            store.writeFailure = panne
            requireNotNull(api.echangeGate).complete(Unit)
            advanceUntilIdle()
        } finally {
            ShadowLog.stream = journal
        }

        assertTrue("la connexion est passée", connectee)
        assertTrue(p.session.session.value is ServerSession.Connected)
        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
    }

    @Test
    fun `un mot de passe accepte avant l'echange garde sa session`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        val reponse = CompletableDeferred<Unit>()
        api.loginGate = reponse
        // Le mot de passe attend le serveur, puis le retour arrive.
        val motDePasse = async { p.session.connect(SERVEUR, "bruno", "secret") }
        runCurrent()
        val retour = async { p.connexion.recevoir(accord(state)) }
        runCurrent()
        reponse.complete(Unit)
        advanceUntilIdle()

        motDePasse.await()
        assertFalse("rien ne se ferme", retour.await())
        assertTrue(api.echanges.isEmpty())
        assertEquals("bruno", (p.session.session.value as ServerSession.Connected).username)
        assertNull("l'ouverture efface la demande", store.demande)
        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
    }

    @Test
    fun `un retour qui trouve une session ouverte efface la demande et n'echange rien`() = runTest {
        val state = Processus(this).demarrer().demander()
        val demande = store.demande
        val p = Processus(this)
        store.write(SESSION)
        store.demande = demande
        p.demarrer()

        assertFalse(p.connexion.recevoir(accord(state)))
        advanceUntilIdle()

        assertNull(store.demande)
        assertTrue(api.echanges.isEmpty())
        assertEquals(SESSION, p.session.session.value)
    }

    @Test
    fun `sous une session ouverte, aucune demande ne commence`() = runTest {
        store.write(SESSION)
        val p = Processus(this).demarrer()

        assertNull(p.connexion.commencer(SERVEUR, CHOIX))

        assertNull(store.demande)
        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
    }

    @Test
    fun `un retrait qui echoue n'est pas tenu pour fait`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        store.writeFailure = IOException("disque plein")

        p.connexion.annuler()
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR, disqueEnPanne = true), p.connexion.etat.value)

        assertTrue("le retour est le bon : l'application revient devant", p.connexion.recevoir(accord(state)))
        advanceUntilIdle()
        assertTrue("sans retrait, pas d'échange", api.echanges.isEmpty())
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR, disqueEnPanne = true), p.connexion.etat.value)

        store.writeFailure = null
        p.connexion.annuler()
        assertEquals(terminee(echec = null), p.connexion.etat.value)
    }

    @Test
    fun `rouvrir garde la demande tant qu'il lui reste vingt minutes, puis en fait une autre`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()

        maintenant += 10 * MINUTE
        assertEquals(state, p.connexion.rouvrir()?.stateDeLaPage())

        maintenant += 1
        val autre = requireNotNull(p.connexion.rouvrir()).stateDeLaPage()
        assertNotEquals(state, autre)
        assertEquals(autre, store.demande?.state)
        assertFalse("l'ancienne page ne vaut plus rien", p.connexion.recevoir(accord(state)))
    }

    @Test
    fun `une nouvelle demande qui ne s'ecrit pas laisse attendre l'ancienne`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        maintenant += 10 * MINUTE + 1
        store.writeFailure = IOException("disque plein")

        assertNull(p.connexion.rouvrir())

        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR, disqueEnPanne = true), p.connexion.etat.value)
        store.writeFailure = null
        assertTrue("la première page vaut encore", p.connexion.recevoir(accord(state)))
    }

    @Test
    fun `chaque echec de l'echange devient un etat, une panne du disque comprise`() = runTest {
        val p = Processus(this).demarrer()
        val refus = ServerException.Unauthorized("Échange refusé.", httpCode = 401)
        api.echangeFailure = refus
        assertTrue(p.connexion.recevoir(accord(p.demander())))
        advanceUntilIdle()
        assertEquals(terminee(EchecDuNavigateur.Serveur(refus)), p.connexion.etat.value)

        // Le retrait passe, l'écriture de la session échoue ensuite.
        api.echangeFailure = null
        val reponse = CompletableDeferred<Unit>()
        api.echangeGate = reponse
        assertTrue(p.connexion.recevoir(accord(p.demander())))
        runCurrent()
        store.writeFailure = IOException("disque plein")
        reponse.complete(Unit)
        advanceUntilIdle()
        assertEquals(terminee(EchecDuNavigateur.SessionNonEcrite), p.connexion.etat.value)
        assertEquals(ServerSession.Disconnected, p.session.session.value)
    }

    @Test
    fun `l'echange survit a qui a remis le retour`() = runTest {
        val p = Processus(this).demarrer()
        val state = p.demander()
        val retrait = CompletableDeferred<Unit>()
        store.retraitGate = retrait
        val ecran = launch { p.connexion.recevoir(accord(state)) }
        runCurrent()
        // Annulé au milieu du retrait : la demande effacée, le code serait
        // perdu si l'échange ne partait pas.
        ecran.cancel()

        retrait.complete(Unit)
        advanceUntilIdle()

        assertTrue(p.session.session.value is ServerSession.Connected)
    }

    @Test
    fun `oublier la fin n'efface pas une attente`() = runTest {
        val p = Processus(this).demarrer()
        p.demander()
        p.connexion.oublierLaFin()
        assertEquals(EtatDuNavigateur.EnAttente(SERVEUR), p.connexion.etat.value)

        p.connexion.annuler()
        p.connexion.oublierLaFin()
        assertEquals(EtatDuNavigateur.Aucun, p.connexion.etat.value)
    }

    @Test
    fun `ni code, ni secret, ni jeton ne paraissent au journal`() {
        val server = MockWebServer()
        server.start()
        try {
            ShadowLog.clear()
            val secrets = mutableSetOf(CODE, "wfa_jeton_factice", "wfr_jeton_factice")
            val adresse = server.url("/").toString()
            val jetons = """{"access_token":"wfa_jeton_factice","refresh_token":"wfr_jeton_factice","expires_in":900,"""
            val reponses = listOf(
                MockResponse().setResponseCode(401).setBody("""{"code":"unauthorized","message":"$CODE"}"""),
                MockResponse().setBody(jetons),
                MockResponse().setBody(
                    """$jetons"device_id":"a","user":{"id":"u","username":"admin","role":"admin"}}""",
                ),
            )
            runTest {
                val p = Processus(this, HttpServerApi()).demarrer()
                reponses.forEach { reponse ->
                    server.enqueue(reponse)
                    val state = p.demander(adresse)
                    secrets += state
                    secrets += requireNotNull(store.demande).verificateur
                    assertTrue(p.connexion.recevoir(accord(state)))
                    val _ = p.connexion.etat.first { it !is EtatDuNavigateur.Echange }
                }
                assertTrue(p.session.session.value is ServerSession.Connected)
                server.enqueue(MockResponse().setResponseCode(204))
                p.session.disconnect()

                val state = p.demander(adresse)
                secrets += state
                secrets += requireNotNull(store.demande).verificateur
                secrets += "autre.test"
                assertTrue(p.connexion.recevoir("${accord(state)}&iss=$AUTRE"))
                val fin = p.connexion.etat.value
                assertTrue("$fin", (fin as EtatDuNavigateur.Terminee).echec is EchecDuNavigateur.EmetteurNonConfirme)
                secrets.forEach { assertFalse(it, "$fin".contains(it)) }
            }

            val journal = ShadowLog.getLogs()
                .joinToString("\n") { "${it.msg} ${it.throwable?.stackTraceToString().orEmpty()}" }
            assertTrue("les échecs s'y disent", journal.contains("Échange refusé ou impossible"))
            secrets.forEach { assertFalse(it, journal.contains(it)) }
        } finally {
            server.shutdown()
        }
    }

    private companion object {
        const val SERVEUR = "https://musique.test"
        const val CODE = "code_factice"
        const val MINUTE = 60_000L
        const val TRENTE_MINUTES = 30 * MINUTE
        const val AUTRE = "https://autre.test"
        val CHOIX = ChoixDeConnexion(motDePasse = false, navigateur = true, fournisseur = "Authentik")

        /** Les mêmes choix, d'un serveur qui annonce qu'il nommera son émetteur. */
        val ANNONCE = CHOIX.copy(emetteurAnnonce = true)
        val SESSION = ServerSession.Connected(
            serverUrl = SERVEUR,
            username = "deja",
            accessToken = "wfa_deja",
            refreshToken = "wfr_deja",
            deviceId = "appareil-1",
            accessExpiresAtMs = Long.MAX_VALUE,
        )
    }
}
