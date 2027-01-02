package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
