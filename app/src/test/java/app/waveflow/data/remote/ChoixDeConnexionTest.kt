package app.waveflow.data.remote

import app.waveflow.testing.FakeServerApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que l'écran propose selon la réponse du serveur (`docs/connexion-navigateur.md`, A2, A3, A5). */
class ChoixDeConnexionTest {

    private suspend fun choix(reponse: Result<MethodesDuServeur>) =
        FakeServerApi().apply { methodes = reponse }.choixDeConnexion("https://musique.test")

    @Test
    fun `le tableau des choix suit la reponse du serveur`() = runTest {
        assertEquals(
            ChoixDeConnexion(motDePasse = true, navigateur = false),
            choix(Result.success(MethodesDuServeur(motDePasse = true, fournisseur = null))),
        )
        assertEquals(
            ChoixDeConnexion(motDePasse = true, navigateur = true, fournisseur = "Authentik"),
            choix(Result.success(MethodesDuServeur(motDePasse = true, fournisseur = "Authentik"))),
        )
        assertEquals(
            ChoixDeConnexion(motDePasse = false, navigateur = true, fournisseur = "Authentik"),
            choix(Result.success(MethodesDuServeur(motDePasse = false, fournisseur = "Authentik"))),
        )
        assertEquals(
            ChoixDeConnexion(motDePasse = false, navigateur = false),
            choix(Result.success(MethodesDuServeur(motDePasse = false, fournisseur = null))),
        )
    }

    @Test
    fun `l'annonce de l'emetteur suit les choix, mot de passe ferme compris`() = runTest {
        val annonce = choix(
            Result.success(MethodesDuServeur(motDePasse = true, fournisseur = "Authentik", emetteurAnnonce = true)),
        )

        assertTrue(annonce.emetteurAnnonce)
        assertTrue(annonce.sansMotDePasse().emetteurAnnonce)
    }

    @Test
    fun `un serveur sans la question n'a que le mot de passe, un refus laisse les deux voies`() = runTest {
        assertEquals(
            ChoixDeConnexion(motDePasse = true, navigateur = false),
            choix(Result.failure(ServerException.Rejected("Inconnu", httpCode = 404))),
        )
        listOf(
            ServerException.Unexpected("Illisible"),
            ServerException.Unauthorized("Non", httpCode = 401),
            ServerException.Unauthorized("Non", httpCode = 403),
            ServerException.Rejected("Trop", httpCode = 429),
            ServerException.Unexpected("Panne", httpCode = 503),
        ).forEach {
            assertEquals(
                it.toString(),
                ChoixDeConnexion(motDePasse = true, navigateur = true),
                choix(Result.failure(it)),
            )
        }
    }

    @Test
    fun `une adresse invalide, injoignable ou redirigee ne donne aucun choix`() = runTest {
        listOf(
            ServerException.Rejected("Adresse du serveur invalide"),
            ServerException.Unreachable("coupure"),
            ServerException.Redirected("Ailleurs", httpCode = 301),
        ).forEach { assertSame(it, runCatching { choix(Result.failure(it)) }.exceptionOrNull()) }
    }

    @Test
    fun `le nom du fournisseur s'affiche en texte simple et borne`() {
        assertEquals("Mon Authentik", nomDuFournisseur("  Mon\n\tAuthentik\u0000 "))
        // Un sens de lecture retourné ferait lire autre chose que ce qui est écrit.
        assertEquals("abc", nomDuFournisseur("a\u202Eb\u200Bc"))
        assertEquals("é".repeat(40), nomDuFournisseur("é".repeat(60)))
        assertEquals("🎧".repeat(40), nomDuFournisseur("🎧".repeat(41)))
        assertEquals("votre fournisseur d'identité", nomDuFournisseur(" \n\u200B"))
    }
}
