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

/** « Relever maintenant » : estimation, accord et plafond (U14, Q8 à Q14 de `docs/bibliotheque-unifiee.md`). */
@RunWith(RobolectricTestRunner::class)
internal class AccordDuCatalogueTest : BancDuCatalogue() {

    @Test
    fun `l'estimation compte les titres et pese les lignes, sans rien relever`() = eprouver {
        serveur.remplir(2_000) { bruit(it, 2_000) }
        val demande = estimer()

        assertEquals(2_000L, demande.titres)
        // Une ligne de titre pèse environ 1 500 octets une fois compressée ; l'album et l'artiste, presque rien.
        assertTrue("volume ${demande.volume}", demande.volume!! in 2_500_000L..5_000_000L)
        assertEquals(maxOf(5_000_000L, (demande.volume * 3 + 1) / 2), demande.plafond)
        assertEquals(0L, demande.dejaRecu)
        assertEquals(
            listOf(
                "/api/v2/libraries",
                "/api/v2/libraries/b1/folders",
                "/api/v2/songs?offset=0&limit=20",
                "/api/v2/albums?offset=0&limit=20",
                "/api/v2/artists?offset=0&limit=20",
            ),
            serveur.demandes(),
        )
        assertEquals(0, lignesEcrites())
    }

    @Test
    fun `un accord releve sur le forfait, et ne sert qu'une fois`() = eprouver {
        serveur.remplir(700)
        val demande = estimer()

        assertTrue(releve.accepter(demande))
        assertFalse(releve.accepter(demande))
        releve.tournee()

        assertEquals(700, copie().titres.size)
        assertNull(releve.memoire.value.accord)
        // Un relevé d'après attend de nouveau : l'accord ne se garde pas.
        dao.garder(bibliotheque().copy(perimee = true))
        serveur.demandes()
        releve.tournee()
        assertEquals(emptyList<String>(), serveur.demandes())
    }

    @Test
    fun `un refus laisse le releve attendre`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        serveur.demandes()

        releve.refuser(demande)
        releve.tournee()

        assertNull(releve.memoire.value.demande)
        assertFalse(releve.accepter(demande))
        assertEquals(emptyList<String>(), serveur.demandes())
    }

    @Test
    fun `une reponse a la demande d'une session fermee ne donne rien`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        rouvrir()

        assertFalse(releve.accepter(demande))
        assertNull(releve.memoire.value.accord)
    }

    @Test
    fun `un accord ne sert pas a la session rouverte pendant une page au jeton refuse`() = eprouver {
        serveur.remplir(3)
        assertTrue(releve.accepter(estimer()))
        serveur.demandes()
        serveur.avant = {
            if ("songs" in it.path!!) {
                serveur.avant = { null }
                runBlocking { rouvrir() }
                MockResponse().setResponseCode(401)
            } else {
                null
            }
        }

        releve.tournee()

        assertEquals(1, pages().size)
        assertNull(releve.memoire.value.panne)
    }

    @Test
    fun `au plafond, le releve s'arrete entre deux pages et redemande sur ce qui reste`() = eprouver {
        // Les vingt lignes de l'échantillon sont légères ; les autres, trente fois plus lourdes.
        serveur.remplir(900) { if (it < 20) bruit(it, 300) else bruit(it, 12_000) }
        val demande = estimer()
        assertEquals(5_000_000L, demande.plafond)
        serveur.demandes()

        assertTrue(releve.accepter(demande))
        releve.tournee()

        val nouvelle = releve.memoire.value.demande
        assertNotNull(nouvelle)
        assertNull(releve.memoire.value.accord)
        assertTrue("reçu ${nouvelle!!.dejaRecu}", nouvelle.dejaRecu >= demande.plafond)
        // Le dépassement tient à une ligne : la plus lourde pèse moins de 13 Ko.
        assertTrue("reçu ${nouvelle.dejaRecu}", nouvelle.dejaRecu < demande.plafond + 13_000)
        assertEquals(LignesDuCatalogue(), copie())
        val lus = bibliotheque().titres.lus
        assertTrue("lus $lus", lus in 400..899)

        // La demande remplacée ne vaut plus rien : seule la nouvelle dit ce qui reste.
        assertFalse(releve.accepter(demande))
        assertTrue(releve.accepter(nouvelle))
        serveur.demandes()
        releve.tournee()
        assertTrue(pages().first().startsWith("songs?offset=$lus&"))
        assertEquals(900, copie().titres.size)
    }

    @Test
    fun `au plafond, tout reste a lire si la tete a bouge entre-temps`() = eprouver {
        serveur.remplir(900) { if (it < 20) bruit(it, 300) else bruit(it, 12_000) }
        val demande = estimer()
        var pages = 0
        serveur.avant = {
            if ("songs" in it.path!! && ++pages == 2) serveur.annoncer("track", "b1-t00000")
            null
        }
        assertTrue(releve.accepter(demande))

        releve.tournee()

        assertTrue(bibliotheque().titres.lus > 0)
        assertEquals(demande.volume, releve.memoire.value.demande!!.volume)
    }

    @Test
    fun `au plafond, une bibliotheque quittee ne se redemande pas`() = eprouver {
        serveur.remplir(900) { if (it < 20) bruit(it, 300) else bruit(it, 12_000) }
        val demande = estimer()
        var pages = 0
        serveur.avant = {
            if ("songs" in it.path!!) pages++
            if (it.path == "/api/v2/libraries" && pages > 0) serveur.bibliotheques.clear()
            null
        }
        assertTrue(releve.accepter(demande))

        releve.tournee()

        assertTrue(pages > 0)
        assertNull(releve.memoire.value.demande)
        assertNull(releve.memoire.value.accord)
    }

    @Test
    fun `le transfert compte est celui que le serveur a envoye, compresse`() = eprouver {
        serveur.remplir(900) { if (it < 20) bruit(it, 300) else bruit(it, 12_000) }
        val demande = estimer()
        serveur.demandes()
        assertTrue(releve.accepter(demande))

        releve.tournee()

        val envoyes = synchronized(serveur.envois) { serveur.envois.sumOf { it.octets } }
        assertEquals(envoyes, releve.memoire.value.demande!!.dejaRecu)
    }

    @Test
    fun `un releve sous accord reprend apres une panne, dans le meme plafond`() = eprouver {
        serveur.remplir(900) { bruit(it, 3_000) }
        val demande = estimer()
        assertTrue(releve.accepter(demande))
        serveur.avant =
            { if ("offset=0" !in it.path!! && "songs" in it.path!!) MockResponse().setResponseCode(502) else null }
        releve.tournee()
        val accord = releve.memoire.value.accord
        assertNotNull(accord)
        val recus = accord!!.transfert.factures
        assertTrue(recus > 0)

        serveur.avant = { null }
        releve.reessayer()
        releve.tournee()

        assertEquals(900, copie().titres.size)
        assertTrue(accord.transfert.factures > recus)
    }

    @Test
    fun `trois essais decales terminent l'accord`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        assertTrue(releve.accepter(demande))
        serveur.avant = {
            if ("artists" in it.path!!) serveur.annoncer("track", "b1-t00000")
            null
        }

        releve.tournee()

        assertNull(releve.memoire.value.accord)
        assertEquals(LignesDuCatalogue(), copie())
    }

    @Test
    fun `des echantillons trop lourds laissent le nombre de titres, sans volume`() = eprouver {
        serveur.remplir(30) { bruit(it, 100_000) }

        val demande = estimer()

        assertEquals(30L, demande.titres)
        assertNull(demande.volume)
        assertEquals(5_000_000L, demande.plafond)
        // Sans poids connu, la première page est d'une ligne (Q13).
        serveur.demandes()
        assertTrue(releve.accepter(demande))
        releve.tournee()
        assertEquals("songs?offset=0&limit=1&library_id=b1", pages().first())
        assertEquals(30, copie().titres.size)
    }

    @Test
    fun `un arbre de dossiers trop lourd ouvre une demande sans rien d'autre que le plafond`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("folders" in it.path!!) {
                FauxServeurDuCatalogue.json(
                    """{"folders":[],"unfiled_track_count":3,"lest":"${bruit(1, 3_000_000)}"}""",
                )
            } else {
                null
            }
        }

        val demande = estimer()

        assertNull(demande.titres)
        assertNull(demande.volume)
        assertEquals(5_000_000L, demande.plafond)
        assertFalse(serveur.demandes().any { "songs" in it })
    }

    @Test
    fun `une reponse en erreur trop lourde ouvre la demande, comme une reponse ordinaire`() = eprouver {
        serveur.remplir(3)
        serveur.avant = {
            if ("folders" in it.path!!) {
                FauxServeurDuCatalogue.json("\"${bruit(1, 3_000_000)}\"").setResponseCode(500)
            } else {
                null
            }
        }

        val demande = estimer()

        assertNull(demande.titres)
        assertEquals(5_000_000L, demande.plafond)
        assertNull(releve.memoire.value.panne)
    }

    @Test
    fun `une estimation en panne ne s'ouvre pas, et Reessayer la relance`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        releve.tournee()
        serveur.avant = { if ("albums" in it.path!!) MockResponse().setResponseCode(500) else null }
        releve.releverMaintenant()
        releve.tournee()
        assertNull(releve.memoire.value.demande)
        assertEquals(PanneDuCatalogue.SERVEUR, releve.memoire.value.panne?.cause)

        // D'elle-même, elle ne repart pas, même sur un autre réseau (C7).
        serveur.avant = { null }
        liaisons.value = EtatDeLiaison(Liaison.FACTUREE, 8)
        releve.tournee()
        assertNull(releve.memoire.value.demande)

        releve.reessayer()
        releve.tournee()
        assertEquals(3L, releve.memoire.value.demande?.titres)
    }

    @Test
    fun `une bibliotheque relevee entre-temps sort de la demande, et l'accord finit avec l'autre`() = eprouver {
        serveur.bibliotheques["b2"] = 1
        serveur.remplir(3)
        serveur.remplir(2, "b2")
        val demande = estimer()
        assertEquals(5L, demande.titres)
        // Un réseau libre passe : la première s'y relève, la seconde y échoue.
        serveur.avant = {
            if ("library_id=b2" in it.path!!) MockResponse().setResponseCode(500) else null
        }
        liaisons.value = LIBRE
        releve.tournee()
        serveur.avant = { null }

        val reduite = releve.memoire.value.demande!!
        assertEquals(2L, reduite.titres)
        assertFalse(releve.accepter(demande))
        liaisons.value = FACTUREE
        assertTrue(releve.accepter(reduite))
        releve.tournee()
        assertEquals(5, copie().titres.size)
        assertNull(releve.memoire.value.accord)
    }

    @Test
    fun `une demande se retire des que son dernier releve aboutit sur un reseau libre`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        liaisons.value = LIBRE

        releve.tournee()

        assertEquals(3, copie().titres.size)
        assertNull(releve.memoire.value.demande)
        assertFalse(releve.accepter(demande))
    }

    @Test
    fun `un appui pendant le releve qui remplace l'estimation n'est pas perdu`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        releve.tournee()
        serveur.avant = { MockResponse().setResponseCode(500) }
        releve.releverMaintenant()
        releve.tournee()
        // Reprise sur un réseau libre, qui se perd en pleine page ; l'utilisateur appuie alors.
        serveur.avant = {
            if ("songs" in it.path!!) {
                liaisons.value = FACTUREE
                releve.releverMaintenant()
            }
            null
        }
        liaisons.value = LIBRE
        releve.reessayer()
        releve.tournee()
        assertNull(releve.memoire.value.demande)
        serveur.avant = { null }

        releve.tournee()

        assertEquals(3L, releve.memoire.value.demande?.titres)
    }

    @Test
    fun `une estimation reprise suit le reseau du moment, pas celui du depart`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        serveur.avant = { MockResponse().setResponseCode(500) }
        releve.releverMaintenant()
        releve.tournee()
        // Reprise sur un réseau libre, qui devient facturé pendant la relève par le flux.
        serveur.avant = {
            liaisons.value = FACTUREE
            null
        }
        liaisons.value = LIBRE
        releve.reessayer()

        releve.tournee()

        assertEquals(3L, releve.memoire.value.demande?.titres)
    }

    @Test
    fun `une estimation reprise sans plus de reseau le dit`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        serveur.avant = { MockResponse().setResponseCode(500) }
        releve.releverMaintenant()
        releve.tournee()
        liaisons.value = LIBRE
        releve.reessayer()
        // Le réseau se perd pendant la relève par le flux, qui aboutit tout de même.
        serveur.avant = {
            liaisons.value = ABSENTE
            null
        }

        releve.tournee()

        assertEquals(true, releve.memoire.value.panne?.estimation)
    }

    @Test
    fun `une demande sans reponse se retire si le compte quitte sa bibliotheque`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        serveur.bibliotheques.clear()

        releve.reessayer()
        releve.tournee()

        assertNull(releve.memoire.value.demande)
        assertFalse(releve.accepter(demande))
    }

    @Test
    fun `une demande sans reponse suit ce qu'un reseau libre a lu entre-temps`() = eprouver {
        serveur.remplir(1_000) { bruit(it, 6_000) }
        val demande = estimer()
        serveur.avant = { if ("offset=500" in it.path!!) MockResponse().setResponseCode(500) else null }
        liaisons.value = LIBRE
        releve.tournee()
        assertEquals(500, bibliotheque().titres.lus)
        liaisons.value = FACTUREE
        serveur.demandes()

        releve.tournee()

        val reste = releve.memoire.value.demande!!
        assertTrue("${demande.volume} puis ${reste.volume}", reste.volume!! < demande.volume!! * 6 / 10)
        assertEquals(emptyList<String>(), serveur.demandes())
        // Rien n'a bougé depuis : c'est toujours elle, et elle se répond.
        releve.tournee()
        assertSame(reste, releve.memoire.value.demande)
        // La tête bouge : tout est à relire, et l'ancienne demande ne vaut plus.
        serveur.annoncer("track", "b1-t00000")
        releve.reessayer()
        releve.tournee()
        assertEquals(demande.volume, releve.memoire.value.demande?.volume)
        assertFalse(releve.accepter(reste))
    }

    @Test
    fun `un accord sur une bibliotheque deja relevee ne sert pas a un releve d'apres`() = eprouver {
        serveur.remplir(3)
        val demande = estimer()
        // Le relevé aboutit sur un réseau libre à l'instant où l'accord se donne.
        dao.garder(bibliotheque().copy(copie = 1, curseur = 10))
        assertTrue(releve.accepter(demande))
        serveur.elague["b1"] = 11
        serveur.annoncer("track", "b1-t00000")
        serveur.demandes()

        releve.reessayer()
        releve.tournee()

        assertTrue(bibliotheque().perimee)
        assertNull(releve.memoire.value.accord)
        assertEquals(emptyList<String>(), pages())
    }

    @Test
    fun `l'estimation ne compte pas les lignes deja ecrites, si la tete n'a pas bouge`() = eprouver {
        serveur.remplir(1_000) { bruit(it, 6_000) }
        serveur.avant = { if ("offset=500" in it.path!!) MockResponse().setResponseCode(500) else null }
        releve.tournee()
        assertEquals(500, bibliotheque().titres.lus)
        serveur.avant = { null }

        val reste = estimer()
        releve.refuser(reste)
        serveur.annoncer("track", "b1-t00000")
        val tout = estimer()

        assertTrue("${reste.volume} puis ${tout.volume}", reste.volume!! < tout.volume!! * 6 / 10)
    }
}
