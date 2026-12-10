package app.waveflow.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * L'adresse que l'écran de connexion propose après une redirection
 * ([ServerHttp.adresseHttps]).
 *
 * Sur la règle seule : un serveur de test ne peut pas écouter sur le port 80,
 * et c'est justement le passage de 80 à 443 qu'il faut éprouver. Le chemin par
 * le vrai client est couvert dans [HttpServerApiTest].
 */
class AdresseHttpsTest {

    /**
     * L'URL de départ est construite comme le client construit ses appels :
     * l'adresse saisie lue par [ServerHttp.parseBase], le chemin d'API ajouté
     * à la suite. Sa requête, s'il y en a une, part avec.
     */
    private fun adresse(serverUrl: String, location: String?): String? = ServerHttp.adresseHttps(
        serverUrl = serverUrl,
        depart = ServerHttp.parseBase(serverUrl).newBuilder().addPathSegments(LOGIN).build(),
        location = location,
    )

    @Test
    fun `le passage du port 80 au port 443 propose l'adresse sans port`() {
        assertEquals(
            "https://musique.test",
            adresse("http://musique.test", "https://musique.test/$LOGIN"),
        )
    }

    @Test
    fun `un port saisi qui reste le meme est garde`() {
        assertEquals(
            "https://musique.test:4533",
            adresse("http://musique.test:4533", "https://musique.test:4533/$LOGIN"),
        )
    }

    @Test
    fun `un port choisi par le relais ne se propose pas`() {
        assertNull(adresse("http://musique.test:4533", "https://musique.test:9999/$LOGIN"))
    }

    @Test
    fun `un passage en HTTPS vers un autre hote ne se propose pas`() {
        // Même passage de 80 à 443 : seul l'hôte diffère. L'hôte saisi n'est
        // pas joignable en HTTPS pour autant.
        assertNull(adresse("http://musique.test", "https://relais.test/$LOGIN"))
    }

    @Test
    fun `l'identifiant et le mot de passe d'une adresse saisie ne s'affichent pas`() {
        assertEquals(
            "https://musique.test",
            adresse("http://alice:motdepasse@musique.test", "https://musique.test/$LOGIN"),
        )
    }

    @Test
    fun `le slash final d'une requete saisie est garde`() {
        // La requête saisie part telle quelle avec chaque appel. Le « / »
        // final appartient à la requête, pas au chemin : le retirer
        // proposerait une adresse dont les appels partiraient avec une autre
        // requête. Le fragment, lui, ne part jamais, et ne se propose pas.
        assertEquals(
            "https://musique.test/?route=a/",
            adresse("http://musique.test/?route=a/#x", "https://musique.test/$LOGIN?route=a/"),
        )
    }

    @Test
    fun `une redirection qui ne passe pas en HTTPS ne propose rien`() {
        assertNull(adresse("http://musique.test", "http://musique.test/$LOGIN"))
    }

    @Test
    fun `une adresse deja en HTTPS ne se propose pas a nouveau`() {
        assertNull(adresse("https://musique.test", "https://musique.test/$LOGIN"))
    }

    private companion object {
        const val LOGIN = "api/v2/auth/login"
    }
}
