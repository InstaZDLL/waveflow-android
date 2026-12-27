package app.waveflow.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.CatalogueDao
import app.waveflow.data.local.CatalogueDatabase
import app.waveflow.data.local.LignesDuCatalogue
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.AlbumServi
import app.waveflow.testing.ArtisteServi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FauxServeurDuCatalogue
import app.waveflow.testing.TitreServi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Ce qui arrive pendant une relève, sa boucle et ses journaux (U14, D6, C1). */
@RunWith(RobolectricTestRunner::class)
internal class CoursesDuCatalogueTest : BancDuCatalogue() {

    @Test
    fun `un compte efface pendant une page ne recoit plus rien`() = eprouver {
        serveur.remplir(1_200)
        serveur.avant = {
            if ("offset=500" in it.path!!) runBlocking { donnees.effacerLeCompte(compte()) }
            null
        }

        releve.tournee()

        assertEquals(emptyList<Any>(), dao.bibliotheques(compte()))
        assertEquals(0, lignesEcrites())
        assertEquals(1, pages().count { "offset=500" in it })
    }

    @Test
    fun `un changement de compte arrete le releve de l'ancien a sa page`() = eprouver {
        serveur.remplir(1_600)
        serveur.avant = {
            if ("offset=500" in it.path!!) {
                runBlocking {
                    session.disconnect()
                    session.connect(serveur.adresse, "autre", "x")
                }
            }
            null
        }

        releve.tournee()

        assertFalse(pages().any { "offset=1000" in it })
        assertEquals(cleDuCompte(serveur.adresse, "autre"), releve.memoire.value.session?.compte)
    }

    @Test
    fun `deux tournees lancees ensemble ne se croisent pas`() = eprouver {
        serveur.remplir(1_200)
        // Le relevé est dû et connu : chaque tournée a une raison de le faire.
        liaisons.value = FACTUREE
        releve.tournee()
        serveur.demandes()
        liaisons.value = LIBRE
        serveur.retouche = { _, reponse -> reponse.setBodyDelay(20, TimeUnit.MILLISECONDS) }

        List(3) { async(Dispatchers.IO) { releve.tournee() } }.awaitAll()

        assertEquals(1_200, copie().titres.size)
        assertEquals(1, pages().count { it.startsWith("songs?offset=0&") })
    }

    @Test
    fun `la boucle releve d'elle-meme a l'ouverture, puis au retour du reseau`() = eprouver {
        serveur.remplir(3)
        liaisons.value = ABSENTE
        val boucle = launch(Dispatchers.Default) { releve.tourner() }
        delay(100)
        assertEquals(emptyList<String>(), serveur.demandes())

        liaisons.value = LIBRE

        withTimeout(10_000) { while (copie().titres.size != 3) delay(20) }
        boucle.cancel()
    }

    @Test
    fun `l'ouverture de la Bibliotheque ne releve qu'apres quinze minutes`() = eprouver {
        copierPuis {}
        heure = 15 * 60_000L
        releve.bibliothequeOuverte()
        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())

        heure += 1
        releve.bibliothequeOuverte()
        releve.tournee()
        assertEquals(listOf("/api/v2/libraries"), serveur.demandes())
    }

    @Test
    fun `les journaux ne nomment ni le serveur, ni le jeton, ni l'utilisateur`() = eprouver {
        ShadowLog.clear()
        serveur.remplir(3)
        serveur.avant = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) }
        releve.tournee()
        serveur.avant = { FauxServeurDuCatalogue.json("""[{"id":"secret-lu"}]""") }
        releve.reessayer()
        releve.tournee()
        serveur.web.shutdown()
        releve.reessayer()
        releve.tournee()

        val journaux = ShadowLog.getLogs().filter { it.tag == "ReleveDuCatalogue" }
        assertEquals(3, journaux.size)
        journaux.forEach { ligne ->
            assertNull(ligne.throwable)
            listOf(serveur.web.hostName, "${serveur.web.port}", JETON, COMPTE, "secret-lu").forEach {
                assertFalse("« ${ligne.msg} » porte $it", it in ligne.msg)
            }
        }
    }

    @Test
    fun `un second appui pendant l'estimation n'en lance pas une deuxieme`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("folders" in it.path!!) releve.releverMaintenant()
            null
        }
        val demande = estimer()
        serveur.demandes()

        releve.tournee()

        assertSame(demande, releve.memoire.value.demande)
        assertEquals(emptyList<String>(), serveur.demandes())
    }
}
