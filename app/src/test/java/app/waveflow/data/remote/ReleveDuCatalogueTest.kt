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

/** Le relevé complet, et le réseau qui le porte (U14, U15, C5 et C7 de `docs/bibliotheque-unifiee.md`). */
@RunWith(RobolectricTestRunner::class)
internal class ReleveDuCatalogueTest : BancDuCatalogue() {

    @Test
    fun `le premier releve copie les trois listes par pages de 500, sur la tete lue avant`() = eprouver {
        serveur.remplir(501)

        releve.tournee()

        val copie = copie()
        assertEquals(501, copie.titres.size)
        assertEquals("empreinte-b1-t00000", copie.titres.minBy { it.id }.fullHash)
        assertEquals(listOf("a-b1"), copie.albums.map { it.id })
        assertEquals(listOf("p-b1"), copie.artistes.map { it.id })
        assertEquals(10L, bibliotheque().curseur)
        assertEquals(
            listOf(
                "songs?offset=0&limit=500&library_id=b1",
                "songs?offset=500&limit=500&library_id=b1",
                "albums?offset=0&limit=500&library_id=b1",
                "artists?offset=0&limit=500&library_id=b1",
            ),
            pages(),
        )
    }

    @Test
    fun `sur un reseau facture, le releve attend, et part a l'arrivee d'un reseau libre`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE

        releve.tournee()
        assertEquals(listOf("/api/v2/libraries"), serveur.demandes())
        assertTrue(bibliotheque().releveDu)

        liaisons.value = LIBRE
        releve.tournee()
        assertEquals(3, copie().titres.size)
    }

    @Test
    fun `un releve interrompu ne montre rien, et reprend a sa premiere ligne non ecrite`() = eprouver {
        serveur.remplir(1_200)
        serveur.avant = { if ("offset=500" in it.path!!) MockResponse().setResponseCode(500) else null }

        releve.tournee()
        assertEquals(LignesDuCatalogue(), copie())
        assertEquals(PanneDuCatalogue.SERVEUR, releve.memoire.value.panne?.cause)
        serveur.demandes()

        serveur.avant = { null }
        releve.reessayer()
        releve.tournee()

        assertEquals("songs?offset=500&limit=500&library_id=b1", pages().first())
        assertEquals(1_200, copie().titres.size)
        assertNull(releve.memoire.value.panne)
    }

    @Test
    fun `un releve interrompu repart de la premiere ligne si la tete a bouge`() = eprouver {
        serveur.remplir(1_200)
        serveur.avant = { if ("offset=500" in it.path!!) MockResponse().setResponseCode(500) else null }
        releve.tournee()
        serveur.demandes()

        // Le premier titre part : tout ce qui suit a reculé d'une ligne.
        serveur.avant = { null }
        val parti = serveur.titres.removeAt(0)
        serveur.annoncer("track", parti.id, "delete")
        releve.reessayer()
        releve.tournee()

        assertEquals("songs?offset=0&limit=500&library_id=b1", pages().first())
        assertEquals(serveur.titres.map { it.id }.toSet(), copie().titres.map { it.id }.toSet())
    }

    @Test
    fun `un catalogue qui bouge pendant le releve se relit, et rien ne manque`() = eprouver {
        serveur.remplir(1_200)
        var bouge = false
        serveur.avant = {
            if ("offset=500" in it.path!! && !bouge) {
                bouge = true
                // La ligne 500 glisse dans la page déjà lue : seule une relecture la trouve.
                val parti = serveur.titres.removeAt(0)
                serveur.annoncer("track", parti.id, "delete")
            }
            null
        }

        releve.tournee()

        assertTrue(bouge)
        assertEquals(serveur.titres.map { it.id }.toSet(), copie().titres.map { it.id }.toSet())
        assertEquals(11L, bibliotheque().curseur)
    }

    @Test
    fun `apres trois essais decales, le releve attend la prochaine occasion`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("artists" in it.path!!) serveur.annoncer("track", "b1-t00000")
            null
        }

        releve.tournee()
        assertEquals(3, pages().count { it.startsWith("songs") })
        assertEquals(LignesDuCatalogue(), copie())
        assertNull(bibliotheque().brouillon)

        // Un autre réseau n'est pas une occasion ; « Réessayer » en est une.
        serveur.avant = { null }
        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 9)
        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())
        releve.reessayer()
        releve.tournee()
        assertEquals(3, copie().titres.size)
    }

    @Test
    fun `une bibliotheque quittee pendant son releve ne laisse rien`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("artists" in it.path!!) serveur.bibliotheques.clear()
            null
        }

        releve.tournee()

        assertEquals(emptyList<Any>(), dao.bibliotheques(compte()))
        assertEquals(0, lignesEcrites())
    }

    // --- Le réseau (U14, C7) ---

    @Test
    fun `un reseau perdu pendant une page n'est pas une panne, et la page se redemande`() = eprouver {
        serveur.remplir(1_200)
        serveur.avant = {
            if ("offset=500" in it.path!!) {
                liaisons.value = ABSENTE
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            } else {
                null
            }
        }

        releve.tournee()
        assertNull(releve.memoire.value.panne)
        assertEquals(500, bibliotheque().titres.lus)
        serveur.demandes()

        // Sans réseau, rien ne part.
        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())

        serveur.avant = { null }
        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 2)
        releve.tournee()
        assertEquals("songs?offset=500&limit=500&library_id=b1", pages().first())
        assertEquals(1_200, copie().titres.size)
    }

    @Test
    fun `une page sans accord se coupe quand le reseau devient facture`() = eprouver {
        serveur.remplir(500) { bruit(it, 400) }
        serveur.retouche = { requete, reponse ->
            if ("songs" in requete.path!!) {
                val _ = portee.launch(Dispatchers.IO) {
                    delay(200)
                    liaisons.value = FACTUREE
                }
                reponse.throttleBody(8_192, 100, TimeUnit.MILLISECONDS)
            } else {
                reponse
            }
        }

        releve.tournee()

        assertEquals(0, bibliotheque().titres.lus)
        assertEquals(0, lignesEcrites())
        assertNull(releve.memoire.value.panne)
    }

    @Test
    fun `une panne ne se retente pas sur son reseau, mais sur un autre`() = eprouver {
        serveur.remplir(3)
        serveur.avant = { if ("songs" in it.path!!) MockResponse().setResponseCode(503) else null }
        releve.tournee()
        assertTrue(bibliotheque().releveDu)
        serveur.avant = { null }
        serveur.demandes()

        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())

        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 7)
        releve.tournee()
        assertEquals(3, copie().titres.size)
        assertNull(releve.memoire.value.panne)
    }

    @Test
    fun `une panne recue apres un changement de reseau se retente sur le nouveau`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("songs" in it.path!!) {
                liaisons.value = EtatDeLiaison(Liaison.LIBRE, 7)
                MockResponse().setResponseCode(502)
            } else {
                null
            }
        }
        releve.tournee()
        assertEquals(PanneDuCatalogue.SERVEUR, releve.memoire.value.panne?.cause)
        serveur.avant = { null }

        releve.tournee()

        assertEquals(3, copie().titres.size)
    }

    @Test
    fun `la releve de l'ouverture attend le reseau s'il n'y en a pas`() = eprouver {
        copierPuis {
            serveur.titres.removeAt(0)
            serveur.annoncer("track", "b1-t00000", "delete")
        }
        rouvrir()
        liaisons.value = ABSENTE
        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())

        liaisons.value = FACTUREE
        releve.tournee()

        assertEquals(2, copie().titres.size)
    }
}
