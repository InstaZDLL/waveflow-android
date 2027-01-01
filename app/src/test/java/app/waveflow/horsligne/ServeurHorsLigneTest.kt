package app.waveflow.horsligne

import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.remote.ServerHttp
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * Le compte, vérifié à chaque demande (HO30 de `docs/hors-ligne.md`). Le moteur
 * arrête déjà les pistes d'un autre compte ; cette vérification-ci vaut pour
 * le téléchargement qui ouvrait sa source à cet instant.
 */
@RunWith(RobolectricTestRunner::class)
internal class ServeurHorsLigneTest : BancHorsLigne() {

    @Test
    fun `une piste d'un autre compte ne demande rien au serveur`() {
        serveur.poser("t1")
        val source = ServeurHorsLigne(ServerHttp(), session)
        val piste = PisteGardeeEntity(compte = compte, pisteId = "t1", rendu = "raw", empreinte = "h-t1")
        faire { source.adresse(piste) {} }
        changerDeCompte("bob")
        serveur.appels.clear()

        assertEquals(RaisonDEchec.COMPTE, refus { source.adresse(piste) {} })

        assertEquals(emptyList<String>(), serveur.appels)
    }

    @Test
    fun `un compte change pendant un refus ne sert pas au second essai`() {
        serveur.poser("t1")
        val source = ServeurHorsLigne(ServerHttp(), session)
        serveur.avant = {
            serveur.avant = { null }
            changerDeCompteSurCeFil("bob")
            MockResponse().setResponseCode(401)
        }

        assertEquals(RaisonDEchec.COMPTE, refus { source.versions(compte, listOf("t1")) })

        assertEquals(1, serveur.appels.size)
    }

    @Test
    fun `un jeton perime qui ne s'enregistre pas est une panne du stockage`() {
        serveur.poser("t1")
        val source = ServeurHorsLigne(ServerHttp(), session)
        serveur.avant = {
            magasinDeSession.writeFailure = IOException("plein")
            MockResponse().setResponseCode(401)
        }

        val raison = faire {
            try {
                source.versions(compte, listOf("t1"))
                null
            } catch (panne: PanneDeTelechargement) {
                panne.raison
            }
        }

        assertEquals(RaisonDEchec.STOCKAGE, raison)
    }

    private fun refus(demande: suspend () -> Unit): RaisonDEchec? = faire {
        try {
            demande()
            null
        } catch (refus: RefusDeTelechargement) {
            refus.raison
        }
    }
}
