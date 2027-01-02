package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Les passages que deux comptes demandent pendant qu'un autre se fait (HO3 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class PassagesDuSuiviTest : BancHorsLigne() {

    /** La playlist d'alice, et t3 que bob garde et que le serveur n'a plus. Alice est ouverte. */
    private fun garderSousDeuxComptes() {
        garderLaPlaylist("t1", "t2")
        serveur.poser("t3")
        changerDeCompte("bob")
        garder("t3", sorte = SorteDeGeste.PISTE, cible = "t3", compte = autreCompte)
        attendre("t3 gardée") { pistes(autreCompte).single().etatLu == EtatDePiste.GARDEE }
        serveur.fichiers.remove("t3")
        changerDeCompte("alice")
    }

    /** Fait [demandes] depuis la première relecture d'alice, que la réponse attend. */
    private fun pendantLePassage(demandes: () -> Unit) {
        val faites = AtomicBoolean()
        serveur.avant = {
            if (it.path!!.endsWith("/catalog/lookup") && faites.compareAndSet(false, true)) demandes()
            null
        }
        releverLeCatalogue(tete = 2)
    }

    private fun attendreLePassageDeBob() =
        attendre("le passage de bob, avec ses têtes") { pistes(autreCompte).single().introuvable }

    @Test
    fun `un journal tardif ne prend pas la place du catalogue d'un autre compte`() {
        garderSousDeuxComptes()

        pendantLePassage {
            changerDeCompteSurCeFil("bob")
            moteur.catalogueReleve(autreCompte, mapOf("b1" to 1L))
            moteur.journalReleve(compte)
        }

        attendreLePassageDeBob()
    }

    @Test
    fun `un journal tardif garde les tetes de son compte`() {
        garderLaPlaylist("t1", "t2")
        val avant = moteur.passages.value

        pendantLePassage {
            moteur.catalogueReleve(compte, mapOf("b1" to 3L))
            moteur.journalReleve(compte)
        }

        attendre("les deux passages") { moteur.passages.value >= avant + 2 }
        assertEquals("Le second relit le catalogue", 2, serveur.appels.count { it.startsWith("lookup") })
    }

    @Test
    fun `attendre le suivi, c'est attendre aussi le passage demande entre-temps`() {
        garderLaPlaylist("t1", "t2")
        val portee = CoroutineScope(Dispatchers.Unconfined)
        val relectures = AtomicInteger()
        val finiTropTot = AtomicReference<Boolean>()
        lateinit var attente: Deferred<Boolean>
        serveur.avant = {
            when (if (it.path!!.endsWith("/catalog/lookup")) relectures.incrementAndGet() else 0) {
                1 -> {
                    attente = portee.async { moteur.suiviFini() }
                    moteur.catalogueReleve(compte, mapOf("b1" to 3L))
                }
                2 -> finiTropTot.set(attente.isCompleted)
            }
            null
        }

        releverLeCatalogue(tete = 2)

        attendre("la fin du second passage") { relectures.get() == 2 && attente.isCompleted }
        assertEquals("Le premier passage a répondu pour le second", false, finiTropTot.get())
    }

    @Test
    fun `une musique gardee illisible n'a pas suivi, rien de garde n'a rien a suivre`() {
        demarrer()
        moteur.journalReleve(compte)
        assertTrue("Rien de gardé", faire { moteur.suiviFini() })

        garderLaPlaylist("t1")
        // La base revient vide, et refuse qu'on la reconstruise.
        redemarrer {
            sur(baseDesFiches) {
                execSQL("DELETE FROM gestes")
                execSQL("DELETE FROM pistes_gardees")
                execSQL("DELETE FROM marques")
                execSQL("CREATE TRIGGER panne BEFORE INSERT ON pistes_gardees BEGIN SELECT RAISE(ABORT, 'coupé'); END")
            }
        }
        attendre("la base refusée") { moteur.inaccessible }
        moteur.journalReleve(compte)

        assertFalse("Illisible", faire { moteur.suiviFini() })
    }

    @Test
    fun `un passage en panne n'emporte pas celui du compte suivant`() {
        garderSousDeuxComptes()
        val relectures = AtomicInteger()
        serveur.avant = {
            when (if (it.path!!.endsWith("/catalog/lookup")) relectures.incrementAndGet() else 0) {
                1 -> {
                    moteur.catalogueReleve(compte, mapOf("b1" to 3L))
                    moteur.catalogueReleve(autreCompte, mapOf("b1" to 1L))
                    null
                }
                // Le second passage d'alice, avant celui de bob : sa panne arrive une fois bob ouvert.
                2 -> {
                    changerDeCompteSurCeFil("bob")
                    MockResponse().setResponseCode(503)
                }
                else -> null
            }
        }

        releverLeCatalogue(tete = 2)

        attendreLePassageDeBob()
        assertEquals("Alice deux fois, puis bob", 3, relectures.get())
        assertTrue("La panne d'un compte fermé ne se dit pas à un autre", faire { moteur.suiviFini() })
        assertTrue(pistes().none { it.introuvable })
    }

    @Test
    fun `un passage a refaire se refait, meme si un autre compte attend`() {
        garderSousDeuxComptes()
        recevoirLeJournal("p1", listOf("t2"))
        val avant = moteur.passages.value

        pendantLePassage {
            runBlocking { moteur.noterLesListes(compte, listOf("p1" to listOf("t1", "t2"))) }
            moteur.catalogueReleve(autreCompte, mapOf("b1" to 1L))
        }

        attendre("alice, bob, puis alice de nouveau") { moteur.passages.value >= avant + 3 }
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }
}
