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
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** La relève par le flux d'événements (U14, C2, C4 et C6 de `docs/bibliotheque-unifiee.md`). */
@RunWith(RobolectricTestRunner::class)
internal class FluxDuCatalogueTest : BancDuCatalogue() {

    @Test
    fun `une releve sans changement ne coute que la liste des bibliotheques`() = eprouver {
        copierPuis {}

        assertEquals(listOf("/api/v2/libraries"), releverParLeFlux())
    }

    @Test
    fun `le flux rattrape la copie sur un reseau facture`() = eprouver {
        copierPuis {
            serveur.titres.removeIf { it.id == "b1-t00000" }
            serveur.annoncer("track", "b1-t00000", "delete")
            serveur.titres += TitreServi("neuf", album = "a-b1", artistes = listOf("p-b1"))
            serveur.annoncer("track", "neuf")
        }
        liaisons.value = FACTUREE

        val demandes = releverParLeFlux()

        assertEquals(setOf("b1-t00001", "b1-t00002", "neuf"), copie().titres.map { it.id }.toSet())
        assertEquals(12L, bibliotheque().curseur)
        assertEquals(
            listOf("/api/v2/libraries", "/api/v2/libraries/b1/events?after=10&limit=500", "/api/v2/catalog/lookup"),
            demandes,
        )
    }

    /** Un titre parti puis revenu a pu sortir d'une playlist entre les deux (HO4 de `docs/hors-ligne.md`). */
    @Test
    fun `une piste disparue se note avant le curseur, meme revenue depuis`() = eprouver {
        copierPuis {
            serveur.annoncer("track", "b1-t00000", "delete")
            serveur.annoncer("track", "b1-t00000")
            serveur.annoncer("album", "a-b1", "delete")
            serveur.annoncer("track", "b1-t00001")
        }
        musique.dits.clear()
        val curseurs = mutableListOf<Long?>()
        musique.avant = { curseurs += bibliotheque().curseur }

        releverParLeFlux()

        assertEquals(listOf("disparues [b1-t00000]"), musique.dits.filter { "disparues" in it })
        assertEquals(listOf<Long?>(10), curseurs.distinct())
        assertEquals(14L, bibliotheque().curseur)
    }

    @Test
    fun `une disparition qui ne se note pas retient le curseur, et la page se relit`() = eprouver {
        copierPuis { serveur.annoncer("track", "b1-t00000", "delete") }
        musique.avant = { if (bibliotheque().curseur == 10L && !reparee) throw IOException("base pleine") }

        runCatching { releverParLeFlux() }
        assertEquals(10L, bibliotheque().curseur)

        reparee = true
        releverParLeFlux()
        assertEquals(11L, bibliotheque().curseur)
        assertTrue("disparues [b1-t00000]" in musique.dits)
    }

    private var reparee = false

    /** HO32 de `docs/hors-ligne.md` : ce qui n'est plus dans la liste, avec le nom connu avant elle. */
    @Test
    fun `seule une liste de bibliotheques reussie le dit a la musique gardee`() = eprouver {
        // Ouverte ici, la session garde son compte quand un 403 renouvelle son jeton.
        rouvrir()
        serveur.bibliotheques["b2"] = 1L
        serveur.remplir(1, bibliotheque = "b2")
        copierPuis { serveur.bibliotheques.remove("b2") }
        val noms = dao.bibliotheques(compte()).associate { it.id to it.nom }
        assertEquals(setOf("b1", "b2"), noms.keys)
        musique.dits.clear()

        for (statut in listOf(500, 403, 404)) {
            serveur.avant = { if (it.path == "/api/v2/libraries") MockResponse().setResponseCode(statut) else null }
            releverParLeFlux()
        }
        serveur.avant = {
            MockResponse().takeIf { _ -> it.path == "/api/v2/libraries" }
                ?.setHeader("Content-Type", "application/json")?.setBody("{pas une liste")
        }
        releverParLeFlux()
        assertEquals(emptyList<String>(), musique.dits)

        serveur.avant = { null }
        releverParLeFlux()
        assertEquals("bibliothèques [b1], connues $noms", musique.dits.first())
    }

    @Test
    fun `une page du flux ecrite le reste quand la suivante echoue`() = eprouver {
        copierPuis {
            repeat(600) {
                serveur.titres += TitreServi("neuf$it", album = "a-b1", artistes = listOf("p-b1"))
                serveur.annoncer("track", "neuf$it")
            }
        }
        serveur.avant = { if ("after=510" in it.path!!) MockResponse().setResponseCode(500) else null }
        releverParLeFlux()
        assertEquals(510L, bibliotheque().curseur)
        assertEquals(503, copie().titres.size)

        serveur.avant = { null }
        val demandes = releverParLeFlux()

        assertTrue("/api/v2/libraries/b1/events?after=510&limit=500" in demandes)
        assertEquals(603, copie().titres.size)
    }

    @Test
    fun `un titre devenu la version d'un autre sort de la copie`() = eprouver {
        copierPuis {
            serveur.titres.replaceAll { if (it.id == "b1-t00001") it.copy(versionDe = "b1-t00000") else it }
            serveur.annoncer("track", "b1-t00001")
        }

        releverParLeFlux()

        assertEquals(setOf("b1-t00000", "b1-t00002"), copie().titres.map { it.id }.toSet())
    }

    @Test
    fun `un album vide sort sans annonce, et revient avec son titre, annonce seul`() = eprouver {
        val dernier = TitreServi("seul", album = "a9", artistes = listOf("p9"), contributeurs = listOf("compositeur"))
        serveur.titres += dernier
        serveur.albums += AlbumServi("a9", artiste = "p9")
        serveur.artistes += listOf(ArtisteServi("p9"), ArtisteServi("compositeur"))
        copierPuis {
            serveur.titres.remove(dernier)
            serveur.annoncer("track", "seul", "delete")
        }
        releverParLeFlux()
        assertEquals(listOf("a-b1"), copie().albums.map { it.id })
        assertEquals(listOf("p-b1"), copie().artistes.map { it.id })

        serveur.titres += dernier
        serveur.annoncer("track", "seul")
        releverParLeFlux()

        val copie = copie()
        assertEquals("a9", copie.titres.single { it.id == "seul" }.albumId)
        assertEquals(setOf("a-b1", "a9"), copie.albums.map { it.id }.toSet())
        assertEquals(setOf("p-b1", "p9", "compositeur"), copie.artistes.map { it.id }.toSet())
    }

    @Test
    fun `un titre dont l'album reste introuvable s'ecrit sans album`() = eprouver {
        copierPuis {
            serveur.titres += TitreServi("orphelin", album = "inconnu", artistes = listOf("p-b1"))
            serveur.annoncer("track", "orphelin")
        }

        releverParLeFlux()

        assertNull(copie().titres.single { it.id == "orphelin" }.albumId)
    }

    @Test
    fun `une fiche que personne n'a demandee ne s'ecrit pas, et n'en fait pas relire d'autres`() = eprouver {
        copierPuis { serveur.annoncer("artist", "p-b1") }
        var relectures = 0
        // Chaque réponse ajoute un album qui cite un artiste nouveau ; dix au
        // plus, pour que le test tombe au lieu de tourner sans fin.
        serveur.avant = {
            if ("catalog/lookup" !in it.path!!) {
                null
            } else {
                val rang = ++relectures
                val intrus = """{"id":"intrus$rang","library_id":"b1","title":"Intrus","artist_id":"inconnu$rang"}"""
                FauxServeurDuCatalogue.json(
                    """
                    {
                      "tracks": [{"id":"intrus","library_id":"b1","title":"Intrus","duration_ms":1}],
                      "albums": [${if (rang <= 10) intrus else ""}],
                      "artists": [{"id":"p-b1","library_id":"b1","name":"Relu"}]
                    }
                    """,
                )
            }
        }

        releverParLeFlux()

        assertEquals(1, relectures)
        assertEquals("Relu", copie().artistes.single().nom)
        assertEquals(3, copie().titres.size)
        assertEquals(11L, bibliotheque().curseur)
    }

    @Test
    fun `apres un 409, la copie reste et attend un reseau libre`() = eprouver {
        copierPuis {
            serveur.titres.removeAt(0)
            serveur.annoncer("track", "b1-t00000", "delete")
            serveur.elague["b1"] = 11
        }
        liaisons.value = FACTUREE

        releverParLeFlux()
        assertEquals(3, copie().titres.size)
        assertTrue(bibliotheque().perimee)
        // Le flux ne se redemande plus : il ne peut plus rien rattraper.
        assertEquals(listOf("/api/v2/libraries"), releverParLeFlux())

        liaisons.value = LIBRE
        releve.tournee()
        assertEquals(2, copie().titres.size)
        assertFalse(bibliotheque().perimee)
        assertEquals(11L, bibliotheque().curseur)
    }

    @Test
    fun `une tete derriere le curseur vaut un 409`() = eprouver {
        copierPuis { serveur.bibliotheques["b1"] = 4 }
        liaisons.value = FACTUREE

        releverParLeFlux()

        assertTrue(bibliotheque().perimee)
        assertEquals(3, copie().titres.size)
    }

    @Test
    fun `un flux qui n'avance pas est une panne, et la releve s'arrete`() = eprouver {
        copierPuis { serveur.annoncer("track", "b1-t00000") }
        serveur.avant = {
            if ("events" in it.path!!) {
                FauxServeurDuCatalogue.json("""{"events":[],"next_cursor":10,"has_more":true,"purged_through":0}""")
            } else {
                null
            }
        }

        val demandes = withTimeout(10_000) { releverParLeFlux() }

        assertEquals(1, demandes.count { "events" in it })
        assertEquals(PanneDuCatalogue.SERVEUR, releve.memoire.value.panne?.cause)
        assertEquals(10L, bibliotheque().curseur)
    }

    @Test
    fun `une bibliotheque rejointe attend son reseau sans arreter le flux des autres`() = eprouver {
        copierPuis {
            serveur.bibliotheques["b2"] = 1
            serveur.remplir(2, "b2")
            serveur.titres += TitreServi("neuf", album = "a-b1", artistes = listOf("p-b1"))
            serveur.annoncer("track", "neuf")
        }
        liaisons.value = FACTUREE

        releverParLeFlux()
        assertEquals(4, copie().titres.size)
        assertNull(bibliotheque("b2").copie)

        liaisons.value = LIBRE
        releve.tournee()
        assertEquals(6, copie().titres.size)
    }
}
