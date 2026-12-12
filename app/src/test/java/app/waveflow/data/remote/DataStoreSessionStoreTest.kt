package app.waveflow.data.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
