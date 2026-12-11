package app.waveflow.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Les écritures du lecteur face à l'effacement d'un compte
 * (`docs/donnees-personnelles.md`, D8 bis, D29) : la file est la vraie table
 * Room.
 */
@RunWith(RobolectricTestRunner::class)
class DonneesPersonnellesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var base: WaveFlowDatabase

    @Before
    fun setUp() {
        effacerLaBase()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        base.close()
        effacerLaBase()
    }

    @Test
    fun `un signet d'une lecture commencee avant l'effacement de son compte n'entre pas en file`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        // La piste commence sous admin.
        val epoque = donnees.epoque(COMPTE)

        session.disconnect()
        donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE))
        // Elle joue encore : la pause, puis la fin.
        val pose = donnees.poserSignet(COMPTE, epoque, PISTE, 20 * MINUTE)
        val efface = donnees.effacerSignet(COMPTE, epoque, PISTE)

        assertFalse(pose)
        assertFalse(efface)
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
        // Une lecture commencée après l'effacement écrit de nouveau.
        assertTrue(donnees.poserSignet(COMPTE, donnees.epoque(COMPTE), PISTE, 20 * MINUTE))
    }

    @Test
    fun `une simple deconnexion garde le signet de la piste en cours pour la reconnexion`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        val epoque = donnees.epoque(COMPTE)

        session.disconnect()

        assertTrue(donnees.poserSignet(COMPTE, epoque, PISTE, 20 * MINUTE))
        assertEquals(listOf(COMPTE), base.ecrituresEnAttenteDao().toutes().map { it.compte })
    }

    @Test
    fun `un coeur ou une note d'un compte qui n'est plus ouvert ne s'ecrit ni sous lui ni sous le suivant`() =
        runTest {
            val session = sessionOuverte()
            val donnees = donnees(session)
            // Le toucher part sous admin ; avant qu'il ait le verrou, bruno se connecte.
            session.disconnect()
            session.connect(URL_DU_SERVEUR, "bruno", "secret")

            assertFalse(donnees.basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))
            assertFalse(donnees.noter(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE), 4))
            assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
            // Sous le compte ouvert, le cœur s'écrit.
            assertTrue(donnees.basculerFavori(BRUNO, EntiteDuServeur(SORTE_PISTE, PISTE)))
        }

    @Test
    fun `un effacement reessaye apres la reouverture du compte ne touche pas ses donnees`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        // « Se déconnecter et effacer » : la demande vaut pour la session fermée.
        session.disconnect()
        val demande = donnees.ouvertures(COMPTE)
        // Avant « Réessayer », admin se reconnecte et touche un cœur.
        session.connect(URL_DU_SERVEUR, "admin", "secret")
        assertTrue(donnees.basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))

        assertFalse(donnees.effacerLesDonnees(COMPTE, demande))
        // Puis se déconnecte simplement : la demande reste d'une autre session.
        session.disconnect()
        assertFalse(donnees.effacerLesDonnees(COMPTE, demande))

        assertEquals(listOf(COMPTE), base.ecrituresEnAttenteDao().toutes().map { it.compte })
        // La demande de cette déconnexion-ci efface.
        assertTrue(donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)))
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
    }

    private fun donnees(session: ServerSessionRepository) = DonneesPersonnelles(
        dao = base.donneesPersoDao(),
        ecritures = base.ecrituresEnAttenteDao(),
        file = FileDesEcritures(
            file = base.ecrituresEnAttenteDao(),
            api = HttpSynchroApi(),
            session = session,
            reseau = object : SuiviDuReseau {
                override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
            },
            ouverte = base::fileDEcrituresOuverte,
        ),
        releve = ReleveDesDonnees(base.donneesPersoDao(), HttpSynchroApi(), session),
        session = session,
    )

    private suspend fun sessionOuverte(): ServerSessionRepository = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(
            stored = ServerSession.Connected(
                serverUrl = URL_DU_SERVEUR,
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
        const val URL_DU_SERVEUR = "https://musique.example"
        val COMPTE = cleDuCompte(URL_DU_SERVEUR, "admin")
        val BRUNO = cleDuCompte(URL_DU_SERVEUR, "bruno")
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val MINUTE = 60_000L
    }
}
