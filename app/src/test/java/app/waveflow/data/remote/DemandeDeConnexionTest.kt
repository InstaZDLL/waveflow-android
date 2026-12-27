package app.waveflow.data.remote

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La demande au navigateur et la lecture de son retour
 * (`docs/connexion-navigateur.md`, B3, B4, C1, D2, D3).
 *
 * Robolectric parce que le retour se lit par `android.net.Uri`.
 */
@RunWith(RobolectricTestRunner::class)
class DemandeDeConnexionTest {

    private val choix = ChoixDeConnexion(motDePasse = false, navigateur = true, fournisseur = "Authentik")

    private fun demande(serverUrl: String = "https://musique.test") =
        DemandeDeConnexion.nouvelle(serverUrl, choix, maintenant = 0L)

    @Test
    fun `le defi est celui de l'exemple de la RFC 7636`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            defiDe("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `chaque demande tire deux secrets distincts, de 43 caracteres`() {
        val secrets = List(20) { demande() }.flatMap { listOf(it.verificateur, it.state) }

        assertEquals("aucun ne se répète", secrets.size, secrets.toSet().size)
        secrets.forEach { assertTrue(it, it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
    }

    @Test
    fun `le texte d'une demande tait ses secrets`() {
        val demande = demande()

        assertTrue(demande.toString().contains("https://musique.test"))
        assertFalse(demande.toString().contains(demande.verificateur))
        assertFalse(demande.toString().contains(demande.state))
    }

    @Test
    fun `la page porte les parametres attendus, et jamais le verificateur`() {
        val demande = demande("http://192.168.1.10:4533/musique/")

        val page = pageDeConsentement(demande, "Pixel 8")

        val url = page.toHttpUrl()
        assertEquals("http://192.168.1.10:4533/musique/authorize", page.substringBefore('?'))
        assertEquals(
            mapOf(
                "client_id" to "waveflow-android",
                "redirect_uri" to "app.waveflow:/connexion",
                "code_challenge" to defiDe(demande.verificateur),
                "code_challenge_method" to "S256",
                "state" to demande.state,
                "device_name" to "Pixel 8",
            ),
            url.queryParameterNames.associateWith { url.queryParameter(it) },
        )
        assertFalse(page.contains(demande.verificateur))
    }

    @Test
    fun `une adresse sans schema s'ouvre en HTTPS`() {
        assertTrue(pageDeConsentement(demande("musique.test"), "Pixel").startsWith("https://musique.test/authorize?"))
    }

    @Test
    fun `une adresse a identifiant, requete ou fragment ne va pas au navigateur`() {
        listOf(
            "https://nom:secret@musique.test",
            "https://nom@musique.test",
            "https://musique.test/?a=b",
            "https://musique.test/#ancre",
            "",
            "https://pas une adresse",
        ).forEach { assertFalse(it, ouvrableAuNavigateur(it)) }
        assertTrue(ouvrableAuNavigateur("musique.test:8443/prefixe"))
    }

    @Test
    fun `le nom d'appareil tient dans 120 octets sans caractere casse`() {
        assertEquals("Pixel 8", nomDAppareil(" Pixel 8 "))
        assertEquals("Android", nomDAppareil("   "))
        // « é » pèse deux octets : 119 + 2 dépasserait.
        assertEquals("a".repeat(119), nomDAppareil("a".repeat(119) + "é"))
        assertEquals("🎧".repeat(30), nomDAppareil("🎧".repeat(31)))
    }

    @Test
    fun `l'hote annonce porte le port quand il n'est pas celui par defaut`() {
        assertEquals("musique.test", hoteAnnonce("https://musique.test/prefixe"))
        assertEquals("musique.test", hoteAnnonce("http://musique.test:80"))
        assertEquals("musique.test:8443", hoteAnnonce("musique.test:8443"))
        assertEquals("[::1]:4533", hoteAnnonce("http://[::1]:4533"))
        // Le nom d'un hôte ne se laisse pas imiter par un identifiant ou un « a » cyrillique.
        assertEquals("pirate.test", hoteAnnonce("https://musique.test@pirate.test"))
        assertNotEquals("musique.test", hoteAnnonce("https://musiquе.test"))
        assertTrue(hoteAnnonce("https://musiquе.test").startsWith("xn--"))
    }

    @Test
    fun `une demande vit trente minutes, et rien si l'horloge a recule`() {
        val demande = demande()

        assertFalse(demande.expiree(30 * MINUTE - 1))
        assertTrue(demande.expiree(30 * MINUTE))
        assertTrue(demande.expiree(-1L))
        assertFalse(demande.aRenouveler(10 * MINUTE))
        assertTrue(demande.aRenouveler(10 * MINUTE + 1))
    }

    @Test
    fun `un retour bien forme se lit, ses parametres inconnus ignores`() {
        val accord = lireLeRetour("app.waveflow:/connexion?code=abc&state=xyz&iss=ailleurs")
        assertEquals("xyz", accord?.state)
        assertEquals("abc", (accord?.issue as RetourDuNavigateur.Issue.Code).code)

        val refus = lireLeRetour("app.waveflow:/connexion?error=access_denied&state=xyz")
        assertEquals(RetourDuNavigateur.Issue.Refus, refus?.issue)

        val erreur = lireLeRetour("app.waveflow:/connexion?error=server_error")
        assertEquals(RetourDuNavigateur.Issue.AutreErreur, erreur?.issue)
        assertNull(erreur?.state)
    }

    @Test
    fun `une adresse douteuse n'est pas un retour`() {
        val state = "&state=xyz"
        listOf(
            null,
            "",
            // Opaque : la lecture de ses paramètres lèverait.
            "app.waveflow:connexion?code=abc$state",
            "app.waveflow://connexion?code=abc$state",
            "app.waveflow:/connexion/?code=abc$state",
            "app.waveflow:/connexion2?code=abc$state",
            "app.waveflow:/autre?code=abc$state",
            "https:/connexion?code=abc$state",
            "app.waveflow:/connexion?code=abc$state#fin",
            // Répétés, ensemble, ou absents.
            "app.waveflow:/connexion?code=abc&code=def$state",
            "app.waveflow:/connexion?code=abc$state$state",
            "app.waveflow:/connexion?error=a&error=b$state",
            "app.waveflow:/connexion?code=abc&error=access_denied$state",
            "app.waveflow:/connexion?state=xyz",
            "app.waveflow:/connexion",
            // Un code vide ou trop long.
            "app.waveflow:/connexion?code=$state",
            "app.waveflow:/connexion?code=${"a".repeat(513)}$state",
            // Trop longue, par un paramètre qu'on ignorerait.
            "app.waveflow:/connexion?code=abc$state&x=${"a".repeat(2_048)}",
        ).forEach { assertNull(it, lireLeRetour(it)) }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
