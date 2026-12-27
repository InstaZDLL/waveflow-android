package app.waveflow.data.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/**
 * Les fermetures pour effacer du vrai magasin de session
 * (`docs/donnees-personnelles.md`, D8 ter) : elles s'écrivent avec la
 * session, dans le même fichier, et c'est ce qui fait leur sûreté.
 *
 * Robolectric parce que le magasin journalise par `android.util.Log`.
 */
@RunWith(RobolectricTestRunner::class)
class DataStoreSessionStoreTest {

    @get:Rule
    val dossier = TemporaryFolder()

    @Test
    fun `une fermeture pour effacer ferme la session et retient son compte`() = avecLeMagasin { magasin ->
        magasin.write(session("admin"))

        magasin.fermerPourEffacer(ADMIN)

        assertEquals(ServerSession.Disconnected, magasin.read())
        assertEquals(setOf(ADMIN), magasin.fermeesPourEffacer())
    }

    @Test
    fun `une reconnexion au compte annule sa fermeture pour effacer, pas celle d'un autre`() =
        avecLeMagasin { magasin ->
            magasin.fermerPourEffacer(ADMIN)
            magasin.fermerPourEffacer(BRUNO)

            magasin.write(session("admin"))

            assertEquals(setOf(BRUNO), magasin.fermeesPourEffacer())
        }

    @Test
    fun `une fermeture simple ou une autre session gardent les fermetures pour effacer`() =
        avecLeMagasin { magasin ->
            magasin.fermerPourEffacer(ADMIN)

            magasin.write(session("bruno"))
            // Un renouvellement refusé ferme aussi la session de cette façon.
            magasin.write(ServerSession.Disconnected)

            assertEquals(ServerSession.Disconnected, magasin.read())
            assertEquals(setOf(ADMIN), magasin.fermeesPourEffacer())
        }

    @Test
    fun `les fermetures oubliees ne reviennent pas`() = avecLeMagasin { magasin ->
        magasin.fermerPourEffacer(ADMIN)
        magasin.fermerPourEffacer(BRUNO)

        magasin.oublierLesFermetures(setOf(ADMIN))

        assertEquals(setOf(BRUNO), magasin.fermeesPourEffacer())
    }

    @Test
    fun `une demande de connexion se relit entiere, et une nouvelle la remplace`() = avecLeMagasin { magasin ->
        assertNull(magasin.demandeDeConnexion())
        magasin.ecrireLaDemande(demande("https://ancien.test"))
        val nouvelle = demande(URL_DU_SERVEUR)

        magasin.ecrireLaDemande(nouvelle)
        assertEquals(nouvelle, magasin.demandeDeConnexion())

        magasin.retirerLaDemande()
        assertNull(magasin.demandeDeConnexion())
    }

    @Test
    fun `ouvrir une session efface la demande, la fermer n'y touche pas`() = avecLeMagasin { magasin ->
        // C6 de `docs/connexion-navigateur.md`.
        magasin.ecrireLaDemande(demande(URL_DU_SERVEUR))
        magasin.write(ServerSession.Disconnected)
        assertNotNull(magasin.demandeDeConnexion())

        magasin.write(session("admin"))
        assertNull(magasin.demandeDeConnexion())
        assertEquals(session("admin"), magasin.read())
    }

    @Test
    fun `une demande ecrite avant l'annonce de l'emetteur se relit, sans annonce`() = runTest {
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val fichier = dossier.newFolder().resolve("session.preferences_pb")
            val donnees = PreferenceDataStoreFactory.create(scope = portee) { fichier }
            // Le texte exact qu'écrivait le lot 32.
            donnees.edit {
                it[stringPreferencesKey("demande_de_connexion")] =
                    """{"serverUrl":"https://musique.test","verificateur":"v","state":"s","creeeA":12,""" +
                    """"choix":{"motDePasse":false,"navigateur":true,"fournisseur":"Authentik"}}"""
            }

            val attendue = DemandeDeConnexion(
                serverUrl = "https://musique.test",
                verificateur = "v",
                state = "s",
                creeeA = 12L,
                choix = ChoixDeConnexion(
                    motDePasse = false,
                    navigateur = true,
                    fournisseur = "Authentik",
                    emetteurAnnonce = false,
                ),
            )
            assertEquals(attendue, DataStoreSessionStore(donnees).demandeDeConnexion())
        } finally {
            portee.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `une demande d'une autre forme vaut aucune demande, et ne se journalise pas`() = runTest {
        ShadowLog.clear()
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val fichier = dossier.newFolder().resolve("session.preferences_pb")
            val donnees = PreferenceDataStoreFactory.create(scope = portee) { fichier }
            donnees.edit { it[stringPreferencesKey("demande_de_connexion")] = """{"verificateur":"secret_factice"""" }

            assertNull(DataStoreSessionStore(donnees).demandeDeConnexion())

            val journal = ShadowLog.getLogs().joinToString { "${it.msg} ${it.throwable?.stackTraceToString()}" }
            assertTrue(journal, journal.contains("Demande de connexion"))
            assertFalse(journal, journal.contains("secret_factice"))
        } finally {
            portee.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    private fun demande(serverUrl: String) = DemandeDeConnexion.nouvelle(
        serverUrl,
        ChoixDeConnexion(motDePasse = true, navigateur = true, fournisseur = "Authentik", emetteurAnnonce = true),
        maintenant = 12L,
    )

    /** Un magasin sur un fichier neuf, fermé à la fin du test. */
    private fun avecLeMagasin(test: suspend (DataStoreSessionStore) -> Unit) = runTest {
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val fichier = dossier.newFolder().resolve("session.preferences_pb")
            test(DataStoreSessionStore(PreferenceDataStoreFactory.create(scope = portee) { fichier }))
        } finally {
            portee.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    private fun session(utilisateur: String) = ServerSession.Connected(
        serverUrl = URL_DU_SERVEUR,
        username = utilisateur,
        accessToken = "wfa_$utilisateur",
        refreshToken = "wfr_$utilisateur",
        deviceId = "appareil-1",
        accessExpiresAtMs = Long.MAX_VALUE,
    )

    private companion object {
        const val URL_DU_SERVEUR = "https://musique.test"
        val ADMIN = cleDuCompte(URL_DU_SERVEUR, "admin")
        val BRUNO = cleDuCompte(URL_DU_SERVEUR, "bruno")
    }
}
