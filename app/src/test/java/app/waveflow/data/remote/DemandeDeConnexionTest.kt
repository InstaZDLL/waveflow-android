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
 * (`docs/connexion-navigateur.md`, B3, B4, C1, D2, D3, D8).
 *
 * Robolectric parce que le retour se lit par `android.net.Uri`.
 */
@RunWith(RobolectricTestRunner::class)
class DemandeDeConnexionTest {

    private val choix = ChoixDeConnexion(motDePasse = false, navigateur = true, fournisseur = "Authentik")

    private fun demande(serverUrl: String = "https://musique.test", emetteurAnnonce: Boolean = false) =
        DemandeDeConnexion.nouvelle(serverUrl, choix.copy(emetteurAnnonce = emetteurAnnonce), maintenant = 0L)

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
        val accord = lireLeRetour("app.waveflow:/connexion?code=abc&state=xyz&autre=ailleurs")
        assertEquals("xyz", accord?.state)
        assertEquals(emptyList<String>(), accord?.emetteurs)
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
            "app.waveflow:/connexion?code=abc$state$state",
            // Trop longue, par un paramètre qu'on ignorerait.
            "app.waveflow:/connexion?code=abc$state&x=${"a".repeat(2_048)}",
        ).forEach { assertNull(it, lireLeRetour(it)) }
    }

    @Test
    fun `un code ou une erreur mal formes laissent un retour sans issue`() {
        val state = "&state=xyz"
        listOf(
            // Répétés, ensemble, ou absents.
            "app.waveflow:/connexion?code=abc&code=def$state",
            "app.waveflow:/connexion?error=a&error=b$state",
            "app.waveflow:/connexion?code=abc&error=access_denied$state",
            "app.waveflow:/connexion?state=xyz",
            // Un code vide ou trop long.
            "app.waveflow:/connexion?code=$state",
            "app.waveflow:/connexion?code=${"a".repeat(513)}$state",
        ).forEach {
            val retour = requireNotNull(lireLeRetour(it)) { it }
            assertEquals(it, "xyz", retour.state)
            assertNull(it, retour.issue)
        }
        assertNull(lireLeRetour("app.waveflow:/connexion")?.issue)
    }

    @Test
    fun `chaque iss recu est rapporte, et le texte du retour les tait`() {
        val retour = lireLeRetour(
            "app.waveflow:/connexion?code=abc&state=xyz&iss=https%3A%2F%2Fa.test%3A8443&iss=http%3A%2F%2F%5B%3A%3A1%5D",
        )

        assertEquals(listOf("https://a.test:8443", "http://[::1]"), retour?.emetteurs)
        assertFalse(retour.toString(), retour.toString().contains("test"))
    }

    @Test
    fun `un emetteur de l'origine ouverte est admis, quelle que soit son ecriture`() {
        listOf(
            "https://musique.test" to "https://musique.test",
            "musique.test" to "https://musique.test",
            " https://musique.test/ " to "https://musique.test",
            // Le chemin de l'adresse saisie ne compte pas.
            "https://musique.test/prefixe/" to "https://musique.test",
            // Le port par défaut, dit d'un côté ou de l'autre.
            "https://musique.test:443" to "https://musique.test",
            "https://musique.test" to "https://musique.test:443",
            "http://musique.test" to "http://musique.test:80",
            "http://192.168.1.10:4533" to "http://192.168.1.10:4533",
            // La casse.
            "HTTPS://Musique.Test" to "https://musique.test",
            "https://musique.test" to "HTTPS://MUSIQUE.TEST",
            // L'écriture d'une IPv6.
            "http://[FD00:0:0:0:0:0:0:10]:4533" to "http://[fd00::10]:4533",
            // Un nom accentué, que le navigateur donne en `xn--`.
            "https://é.test" to "https://xn--9ca.test",
            "https://xn--9ca.test" to "https://É.test",
        ).forEach { (saisie, iss) ->
            listOf(true, false).forEach { annonce ->
                assertTrue("$saisie, $iss", demande(saisie, annonce).confirmeePar(listOf(iss)))
            }
        }
    }

    @Test
    fun `un emetteur d'une autre origine est refuse, annonce ou non`() {
        listOf(
            "https://musique.test" to "http://musique.test",
            "http://musique.test" to "https://musique.test",
            // Même port, autre schéma.
            "http://musique.test:8443" to "https://musique.test:8443",
            "https://musique.test" to "https://musique.test:8443",
            "https://musique.test:8443" to "https://musique.test",
            "https://musique.test" to "https://autre.test",
            "https://musique.test" to "https://musique.test.autre.test",
            "https://musique.test" to "https://sous.musique.test",
            "http://[fd00::10]:4533" to "http://[fd00::11]:4533",
            "https://é.test" to "https://e.test",
        ).forEach { (saisie, iss) -> assertRefuse(saisie, iss) }
    }

    @Test
    fun `un emetteur qui n'est pas une simple origine est refuse, annonce ou non`() {
        listOf(
            "",
            " ",
            "musique.test",
            "//musique.test",
            "https:musique.test",
            "https:/musique.test",
            "https:///musique.test",
            "https:\\\\musique.test",
            "https://",
            "https://musique.test:",
            "https://musique%2Etest",
            "https://musique.test:port",
            "https://musique.test:99999",
            "ftp://musique.test",
            "https://musique.test/",
            "https://musique.test/prefixe",
            "https://musique.test\\prefixe",
            "https://musique.test?a=b",
            "https://musique.test#ancre",
            "https://nom@musique.test",
            " https://musique.test",
            "https://musique.test\n",
            "https://musique.test https://musique.test",
            "null",
        ).forEach { assertRefuse("https://musique.test", it) }
    }

    @Test
    fun `un emetteur absent n'est refuse que s'il etait annonce`() {
        assertTrue(demande(emetteurAnnonce = false).confirmeePar(emptyList()))
        assertFalse(demande(emetteurAnnonce = true).confirmeePar(emptyList()))
    }

    @Test
    fun `un emetteur repete est refuse, meme a valeurs egales`() {
        val bon = "https://musique.test"
        listOf(listOf(bon, bon), listOf(bon, "https://autre.test"), listOf("https://autre.test", bon)).forEach {
            assertFalse("$it", demande(emetteurAnnonce = true).confirmeePar(it))
            assertFalse("$it", demande(emetteurAnnonce = false).confirmeePar(it))
        }
    }

    private fun assertRefuse(saisie: String, iss: String) = listOf(true, false).forEach { annonce ->
        assertFalse("$saisie, « $iss »", demande(saisie, annonce).confirmeePar(listOf(iss)))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
