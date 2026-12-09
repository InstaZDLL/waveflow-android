package app.waveflow.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * La clé d'un compte ([cleDuCompte]) : un même serveur, quelle que soit la
 * façon de l'écrire, donne la même clé ; deux serveurs distincts, deux clés.
 */
class CleDuCompteTest {

    @Test
    fun `les ecritures d'un meme serveur donnent la meme cle`() {
        val cle = cleDuCompte("https://musique.test", "alice")

        listOf(
            "https://musique.test/",
            " https://musique.test// ",
            "musique.test",
            "HTTPS://Musique.Test",
            "https://musique.test:443",
            "https://musique.test/#fragment",
        ).forEach { adresse ->
            assertEquals(adresse, cle, cleDuCompte(adresse, "alice"))
        }
        assertEquals(
            cleDuCompte("https://musique.test/waveflow", "alice"),
            cleDuCompte("https://musique.test/waveflow/", "alice"),
        )
    }

    @Test
    fun `deux serveurs distincts restent deux comptes`() {
        val cle = cleDuCompte("https://musique.test", "alice")

        listOf(
            "http://musique.test",
            "https://musique.test:8443",
            "https://musique.test/waveflow",
            "https://autre.test",
        ).forEach { adresse ->
            assertNotEquals(adresse, cle, cleDuCompte(adresse, "alice"))
        }
        assertNotEquals(cle, cleDuCompte("https://musique.test", "bruno"))
    }

    @Test
    fun `une cle relue garde son compte, et une cle d'aujourd'hui revient telle quelle`() {
        // Écrite avant la normalisation de l'adresse.
        assertEquals(cleDuCompte("https://musique.test", "alice"), cleDuCompteRelue("https://musique.test/#alice"))

        // Un « # » dans le nom d'utilisateur ne déplace pas la coupure.
        listOf(
            cleDuCompte("https://musique.test", "alice"),
            cleDuCompte("https://musique.test/waveflow", "al#ice"),
            "https://musique.example",
        ).forEach { cle ->
            assertEquals(cle, cle, cleDuCompteRelue(cle))
        }
    }
}
