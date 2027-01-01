package app.waveflow.ui.server

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.ChoixDeConnexion
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamQuality
import app.waveflow.ui.cache.CacheUiState
import app.waveflow.ui.horsligne.MusiqueDuCompte
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.quality.StreamQualityUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La vue Serveur sans session et le compte, du point de vue de ce qui est
 * affiché et cliquable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-xhdpi")
class ServerScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val connexions = mutableListOf<Triple<String, String, String>>()
    private var deconnexions = 0
    private var vidages = 0
    private var retours = 0
    private val onglets = mutableListOf<LibraryTab>()

    private val session = ServerSession.Connected(
        serverUrl = "https://musique.test",
        username = "admin",
        accessToken = "wfa_1",
        refreshToken = "wfr_1",
        deviceId = "appareil-1",
        accessExpiresAtMs = 0L,
    )

    private val adresses = mutableListOf<String>()
    private val gestes = mutableListOf<String>()

    /** Formulaire de connexion : la vue Serveur tant qu'aucune session n'existe. */
    private fun afficher(state: ServerUiState) = afficher(mutableStateOf(state))

    private fun afficher(state: State<ServerUiState>) {
        compose.setContent {
            ServerSignInScreen(
                state = state.value,
                actions = ActionsDeConnexion(
                    onChercher = { adresses += it },
                    onChangerDAdresse = { gestes += "changer d'adresse" },
                    onConnect = { url, user, password -> connexions += Triple(url, user, password) },
                    onNavigateur = { gestes += "navigateur" },
                    onRouvrir = { gestes += "rouvrir" },
                    onAnnuler = { gestes += "annuler" },
                ),
                onSelectTab = { onglets += it },
            )
        }
    }

    /** L'étape des choix, pour un serveur qui offre le mot de passe et, avec [fournisseur], le navigateur. */
    private fun choix(
        motDePasse: Boolean = true,
        navigateur: Boolean = false,
        fournisseur: String? = null,
        serverUrl: String = "musique.test",
    ) = EtapeDeConnexion.Choix(serverUrl, ChoixDeConnexion(motDePasse, navigateur, fournisseur))

    /** La page du compte : ouverte depuis le catalogue ou les réglages, une fois connecté. */
    private fun afficherCompte(
        session: ServerSession.Connected? = this.session,
        cache: CacheUiState = CacheUiState(usedBytes = 0L),
        quality: StreamQualityUiState = StreamQualityUiState(),
        onChooseQuality: (StreamQuality) -> Unit = {},
        onChooseAutomaticQuality: () -> Unit = {},
        onChooseQualityOn: (StreamNetwork, StreamQuality) -> Unit = { _, _ -> },
        musiqueGardee: MusiqueDuCompte = MusiqueDuCompte.Aucune,
    ) {
        compose.setContent {
            ServerAccountScreen(
                session = session,
                quality = quality,
                cache = cache,
                onBack = { retours++ },
                onDisconnect = { deconnexions++ },
                onChooseQuality = onChooseQuality,
                onChooseAutomaticQuality = onChooseAutomaticQuality,
                onChooseQualityOn = onChooseQualityOn,
                onClearCache = { vidages++ },
                onDismissCacheError = {},
                onDisconnectAndErase = { gestes += "effacer" },
                musiqueGardee = musiqueGardee,
            )
        }
    }

    // Ce qui reste sur le téléphone (HO34 de `docs/hors-ligne.md`)

    @Test
    fun `se deconnecter dit la musique qui reste, et attend l'accord`() {
        afficherCompte(musiqueGardee = MusiqueDuCompte.Gardee(3_200_000_000))

        compose.onNodeWithText("Se déconnecter").performClick()
        compose.onNodeWithText("de musique gardée resteront sur ce téléphone", substring = true).assertIsDisplayed()
        assertEquals(0, deconnexions)
        compose.onAllNodesWithText("Se déconnecter").onLast().performClick()

        assertEquals(1, deconnexions)
    }

    @Test
    fun `un autre compte ouvert ferme les questions du premier`() {
        val ouverte = mutableStateOf(session)
        compose.setContent {
            ServerAccountScreen(
                session = ouverte.value,
                quality = StreamQualityUiState(),
                cache = CacheUiState(usedBytes = 0L),
                onBack = {},
                onDisconnect = { deconnexions++ },
                onChooseQuality = {},
                onChooseAutomaticQuality = {},
                onChooseQualityOn = { _, _ -> },
                onClearCache = {},
                onDismissCacheError = {},
                onDisconnectAndErase = { gestes += "effacer" },
                musiqueGardee = MusiqueDuCompte.Gardee(3_200_000_000),
            )
        }
        for (sortie in listOf("Se déconnecter", "Se déconnecter et effacer ses données")) {
            compose.onNodeWithText(sortie).performClick()
            compose.onNodeWithText("Annuler").assertIsDisplayed()

            // Un jeton renouvelé n'est pas un autre compte.
            ouverte.value = ouverte.value.copy(accessToken = ouverte.value.accessToken + "2")
            compose.onNodeWithText("Annuler").assertIsDisplayed()
            ouverte.value = ouverte.value.copy(username = ouverte.value.username + "2")
            compose.waitForIdle()

            assertEquals(0, compose.onAllNodesWithText("Annuler").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `une taille illisible se dit sans chiffre`() {
        afficherCompte(musiqueGardee = MusiqueDuCompte.Illisible)

        compose.onNodeWithText("Se déconnecter").performClick()

        compose.onNodeWithText("Ce qui est gardé restera sur ce téléphone.", substring = true).assertIsDisplayed()
        assertEquals(0, deconnexions)
    }

    @Test
    fun `effacer ses donnees dit la musique qui part avec`() {
        afficherCompte(musiqueGardee = MusiqueDuCompte.Gardee(3_200_000_000))

        compose.onNodeWithText("Se déconnecter et effacer", substring = true).performClick()

        compose.onNodeWithText("de musique gardée quittent aussi ce téléphone", substring = true).assertIsDisplayed()
        assertTrue(gestes.isEmpty())
    }

    @Test
    fun `choisir une qualite de lecture est transmis`() {
        val choisies = mutableListOf<StreamQuality>()
        afficherCompte(onChooseQuality = { choisies += it })

        compose.onNodeWithText("Haute qualité").performClick()

        assertEquals(listOf(StreamQuality.Haute), choisies)
    }

    @Test
    fun `les profils par reseau ne paraissent que sous la qualite automatique`() {
        var automatique = 0
        afficherCompte(onChooseAutomaticQuality = { automatique++ })

        assertEquals(0, compose.occurrencesDe("Données mobiles"))
        compose.onNodeWithText("Automatique").performClick()

        assertEquals(1, automatique)
    }

    @Test
    fun `sous la qualite automatique chaque reseau choisit son profil`() {
        val choisis = mutableListOf<Pair<StreamNetwork, StreamQuality>>()
        afficherCompte(
            quality = StreamQualityUiState(automatic = true),
            onChooseQualityOn = { reseau, profil -> choisis += reseau to profil },
        )

        // Les profils fixes ne sont plus cochés : c'est le réseau qui choisit.
        compose.onNode(hasText(StreamQuality.Original.summary)).assertIsNotSelected()
        compose.onNodeWithText("Données mobiles").performClick()
        compose.onAllNodesWithText("Haute qualité").onLast().performClick()

        assertEquals(listOf(StreamNetwork.Metered to StreamQuality.Haute), choisis)
    }

    @Test
    fun `chaque ligne de reseau offre une cible tactile de 48 dp`() {
        afficherCompte(quality = StreamQualityUiState(automatic = true))

        StreamNetwork.entries.forEach { reseau ->
            compose.onNodeWithText(reseau.label).assertHeightIsAtLeast(48.dp)
        }
    }

    /**
     * Nombre de nœuds dont un texte contient [text].
     *
     * En sous-chaîne : un jeton glissé au milieu d'une phrase échapperait à une
     * comparaison stricte, et c'est justement ce qu'on cherche à exclure.
     */
    private fun ComposeContentTestRule.occurrencesDe(text: String): Int =
        onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test
    fun `sans session l'ecran demande d'abord l'adresse seule`() {
        afficher(ServerUiState())

        compose.onNodeWithText("Se connecter à un serveur").assertIsDisplayed().assert(isHeading())
        compose.onNodeWithText("Adresse du serveur").performTextInput("musique.test")
        assertEquals(0, compose.occurrencesDe("Mot de passe"))
        assertTrue("rien ne part pendant la frappe", adresses.isEmpty())
        compose.onNodeWithText("Continuer").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("musique.test"), adresses)
    }

    @Test
    fun `terminer l'adresse au clavier continue`() {
        afficher(ServerUiState())

        compose.onNodeWithText("Adresse du serveur").performTextInput("musique.test")
        compose.onNodeWithText("Adresse du serveur").performImeAction()

        assertEquals(listOf("musique.test"), adresses)
    }

    @Test
    fun `pendant la recherche, l'adresse se corrige encore`() {
        afficher(ServerUiState(rechercheEnCours = true))

        compose.onNodeWithText("Recherche du serveur…").assertIsDisplayed()
        assertEquals(0, compose.occurrencesDe("Continuer"))
        compose.onNodeWithText("Adresse du serveur").assertIsEnabled().performTextInput("m")

        assertEquals(listOf("changer d'adresse"), gestes)
    }

    @Test
    fun `chaque reponse du serveur montre ses seules voies`() {
        val etat = mutableStateOf(ServerUiState(etape = choix()))
        afficher(etat)
        assertEquals(1, compose.occurrencesDe("Mot de passe"))
        assertEquals(0, compose.occurrencesDe("navigateur"))

        etat.value = ServerUiState(etape = choix(navigateur = true, fournisseur = "Authentik"))
        assertEquals(1, compose.occurrencesDe("Mot de passe"))
        compose.onNodeWithText("Se connecter avec Authentik").assertHeightIsAtLeast(48.dp)

        etat.value = ServerUiState(etape = choix(navigateur = true))
        compose.onNodeWithText("Se connecter par le navigateur").assertIsDisplayed()

        etat.value = ServerUiState(etape = choix(motDePasse = false, navigateur = true, fournisseur = "Authentik"))
        assertEquals(0, compose.occurrencesDe("Mot de passe"))
        assertEquals(0, boutonsSeConnecter())
        compose.onNodeWithText("Se connecter avec Authentik").performClick()
        assertEquals(listOf("navigateur"), gestes)

        etat.value = ServerUiState(etape = choix(motDePasse = false))
        compose.onNodeWithText("Ce serveur n'accepte pas de connexion depuis cette adresse.").assertIsDisplayed()
        assertEquals(0, compose.occurrencesDe("Se connecter avec"))
    }

    @Test
    fun `l'hote s'annonce avant d'ouvrir le navigateur, port compris`() {
        afficher(ServerUiState(etape = choix(navigateur = true, serverUrl = "https://musique.test:8443/prefixe")))

        compose.onNodeWithText(
            "Votre navigateur s'ouvrira sur musique.test:8443. Vérifiez cette adresse avant d'autoriser.",
        ).assertIsDisplayed()
    }

    @Test
    fun `changer d'adresse reprend celle de l'etape, meme si le champ ne l'a jamais eue`() {
        // Après la mort du processus, l'étape vient de la demande gardée.
        val etat = mutableStateOf(ServerUiState(etape = choix()))
        afficher(etat)

        compose.onNodeWithText("Changer d'adresse").performClick()
        etat.value = ServerUiState()

        assertEquals(listOf("changer d'adresse"), gestes)
        compose.onNodeWithText("Continuer").performClick()
        assertEquals(listOf("musique.test"), adresses)
    }

    @Test
    fun `le mot de passe refuse par le mode du serveur est retire et oublie`() {
        val etat = mutableStateOf(ServerUiState(etape = choix(navigateur = true, fournisseur = "Authentik")))
        afficher(etat)
        compose.onNodeWithText("Mot de passe").performTextInput("secret")

        etat.value = ServerUiState(etape = choix(motDePasse = false, navigateur = true, fournisseur = "Authentik"))
        assertEquals(0, compose.occurrencesDe("Mot de passe"))
        etat.value = ServerUiState(etape = choix(navigateur = true, fournisseur = "Authentik"))

        assertEquals("", texteAffiche(champ = 1))
    }

    @Test
    fun `l'attente du navigateur s'annonce et garde deux issues`() {
        afficher(ServerUiState(etape = EtapeDeConnexion.Attente("https://musique.test")))

        compose.onNodeWithText("En attente du navigateur")
            .assert(isHeading())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("musique.test", substring = true).assertIsDisplayed()
        compose.onNodeWithText("l'adresse publique du serveur", substring = true).assertIsDisplayed()
        assertEquals("l'adresse ne se change pas", 0, compose.occurrencesDe("Adresse du serveur"))
        compose.onNodeWithText("Rouvrir la page").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Annuler").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("rouvrir", "annuler"), gestes)
    }

    @Test
    fun `pendant l'echange, rien ne s'annule`() {
        afficher(ServerUiState(etape = EtapeDeConnexion.Echange))

        compose.onNodeWithText("Connexion…").assertIsDisplayed()
        assertEquals(0, compose.occurrencesDe("Annuler"))
        assertEquals(0, compose.occurrencesDe("Rouvrir"))
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi", fontScale = 2f)
    fun `en paysage et police doublee, tout reste atteignable`() {
        val nom = "Le portail d'identité de la maison Durand"
        afficher(ServerUiState(etape = choix(navigateur = true, fournisseur = nom), errorMessage = "Refusé."))

        listOf("Mot de passe", "Refusé.", "Se connecter", "Se connecter avec $nom", "Changer d'adresse").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `le nom du fournisseur va a la ligne plutot que d'etre coupe`() {
        val nom = "Le portail d'identité de la maison Durand"
        val etat = mutableStateOf(ServerUiState(etape = choix(navigateur = true, fournisseur = nom)))
        afficher(etat)

        // Second bouton après le mot de passe, puis bouton principal.
        listOf(true, false).forEach { motDePasse ->
            etat.value = ServerUiState(etape = choix(motDePasse, navigateur = true, fournisseur = nom))
            val mises = mutableListOf<TextLayoutResult>()
            val _ = compose.onNodeWithText("Se connecter avec $nom", useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(mises)
            val mise = mises.single()
            assertTrue("le nom prend plusieurs lignes", mise.lineCount > 1)
            assertFalse(mise.didOverflowHeight)
            assertFalse(mise.isLineEllipsized(mise.lineCount - 1))
        }
    }

    @Test
    fun `la saisie est transmise telle quelle`() {
        afficher(ServerUiState(etape = choix()))

        compose.onNodeWithText("Identifiant").performTextInput("admin")
        compose.onNodeWithText("Mot de passe").performTextInput("secret")
        compose.onNodeWithText("Se connecter").performClick()

        // Le rognage est du ressort du ViewModel, pas de l'écran.
        assertEquals(listOf(Triple("musique.test", "admin", "secret")), connexions)
    }

    @Test
    fun `l'affichage du mot de passe se demande et se reprend`() {
        // L'arbre de sémantique porte le texte brut dans les deux cas : il ne
        // témoigne que de l'état de la bascule. Le masquage lui-même se lit
        // dans la mise en page du champ, voir le test qui suit.
        afficher(ServerUiState(etape = choix()))
        compose.onNodeWithText("Mot de passe").performTextInput("secret")

        compose.onNodeWithContentDescription("Afficher le mot de passe").performClick()
        compose.onNodeWithContentDescription("Masquer le mot de passe").assertIsDisplayed()

        compose.onNodeWithContentDescription("Masquer le mot de passe").performClick()
        compose.onNodeWithContentDescription("Afficher le mot de passe").assertIsDisplayed()
    }

    @Test
    fun `le mot de passe reste masque tant qu'on ne demande pas a le voir`() {
        // La sémantique porte le texte brut, masqué ou non : ce qui
        // témoigne, c'est le texte que le champ met en page à l'écran.
        afficher(ServerUiState(etape = choix()))
        compose.onNodeWithText("Mot de passe").performTextInput("secret")

        assertEquals("••••••", texteAffiche(champ = 1))

        compose.onNodeWithContentDescription("Afficher le mot de passe").performClick()
        assertEquals("secret", texteAffiche(champ = 1))
    }

    /** Le texte que le [champ]-ième champ de saisie de l'écran a mis en page. */
    private fun texteAffiche(champ: Int): String {
        val noeud = compose.onAllNodes(hasSetTextAction(), useUnmergedTree = true)[champ].fetchSemanticsNode()
        val mises = mutableListOf<TextLayoutResult>()
        val _ = noeud.config[SemanticsActions.GetTextLayoutResult].action?.invoke(mises)
        return mises.single().layoutInput.text.text
    }

    @Test
    fun `terminer depuis le clavier valide le formulaire`() {
        afficher(ServerUiState(etape = choix()))

        compose.onNodeWithText("Identifiant").performTextInput("admin")
        compose.onNodeWithText("Mot de passe").performTextInput("secret")
        compose.onNodeWithText("Mot de passe").performImeAction()

        assertEquals(listOf(Triple("musique.test", "admin", "secret")), connexions)
    }

    @Test
    fun `pendant la connexion, plus de bouton a toucher et les champs sont inactifs`() {
        afficher(ServerUiState(etape = choix(navigateur = true), isConnecting = true))

        compose.onNodeWithText("Connexion…").assertIsDisplayed()
        assertEquals(0, boutonsSeConnecter())
        assertEquals(0, compose.occurrencesDe("Changer d'adresse"))
        assertEquals(0, compose.occurrencesDe("Se connecter par le navigateur"))
        compose.onNodeWithText("Identifiant").assertIsNotEnabled()
        compose.onNodeWithText("Mot de passe").assertIsNotEnabled()
    }

    @Test
    fun `pendant l'ecriture de la demande, plus de bouton a toucher et les champs sont inactifs`() {
        afficher(ServerUiState(etape = choix(navigateur = true), ouvertureEnCours = true))

        compose.onNodeWithText("Ouverture du navigateur…").assertIsDisplayed()
        assertEquals(0, boutonsSeConnecter())
        assertEquals(0, compose.occurrencesDe("Changer d'adresse"))
        assertEquals(0, compose.occurrencesDe("Se connecter par le navigateur"))
        compose.onNodeWithText("Identifiant").assertIsNotEnabled()
        compose.onNodeWithText("Mot de passe").assertIsNotEnabled()
    }

    /** Les nœuds dont le texte est exactement « Se connecter » : le bouton. */
    private fun boutonsSeConnecter(): Int =
        compose.onAllNodesWithText("Se connecter").fetchSemanticsNodes().size

    @Test
    fun `sans session, la vue garde l'en-tete de la bibliotheque, Serveur ouvert`() {
        afficher(ServerUiState())

        compose.onNodeWithText("Bibliothèque").assertIsDisplayed()
        compose.onNodeWithText("Serveur").assertIsSelected()
        compose.onNodeWithText("Albums").performClick()

        assertEquals(listOf(LibraryTab.Albums), onglets)
    }

    @Test
    fun `hors connexion le bouton est actif`() {
        afficher(ServerUiState(etape = choix()))

        compose.onNodeWithText("Se connecter").assertIsEnabled()
    }

    @Test
    fun `le message d'erreur est affiche`() {
        afficher(ServerUiState(errorMessage = "Identifiant ou mot de passe refusé."))

        compose.onNodeWithText("Identifiant ou mot de passe refusé.").assertIsDisplayed()
    }

    @Test
    fun `l'ecran de compte montre l'identifiant et l'adresse`() {
        afficherCompte()

        compose.onNodeWithText("admin").assertIsDisplayed()
        compose.onNodeWithText("https://musique.test").assertIsDisplayed()
        compose.onNodeWithText("Se déconnecter").assertIsDisplayed()
        // Le formulaire ne doit pas cohabiter avec le compte.
        assertEquals(0, compose.occurrencesDe("Adresse du serveur"))
    }

    @Test
    fun `aucun jeton n'est affiche a l'ecran`() {
        // Ils passent par l'état, ils ne doivent pas se retrouver lisibles.
        afficherCompte()

        assertEquals(0, compose.occurrencesDe("wfa_1"))
        assertEquals(0, compose.occurrencesDe("wfr_1"))
    }

    @Test
    fun `le retour du compte revient en arriere`() {
        afficherCompte()

        compose.onNodeWithText("Compte").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retour").performClick()

        assertEquals(1, retours)
    }

    @Test
    fun `sans session, le compte garde son retour et le dit`() {
        // Hors de la barre du haut, la page porte seule son retour : sans
        // session, elle ne doit pas devenir un écran vide.
        afficherCompte(session = null)

        compose.onNodeWithText("Aucune session ouverte.", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Retour").performClick()
        assertEquals(1, retours)
    }

    @Test
    fun `le bouton de deconnexion previent l'appelant`() {
        afficherCompte()

        compose.onNodeWithText("Se déconnecter").performClick()

        assertEquals(1, deconnexions)
        assertTrue(connexions.isEmpty())
    }

    @Test
    fun `tant que la taille n'est pas connue l'ecran le dit`() {
        // Zéro serait un mensonge : le cache peut être plein et la mesure en
        // cours. L'attente s'annonce, et le bouton reste inactif.
        afficherCompte(cache = CacheUiState(usedBytes = null))

        compose.onNodeWithText("Calcul de la place occupée…").assertIsDisplayed()
        compose.onNodeWithText("Vider le cache").assertIsNotEnabled()
    }

    @Test
    fun `un cache vide ne propose pas de le vider`() {
        afficherCompte(cache = CacheUiState(usedBytes = 0L, maxBytes = 1_024L))

        assertEquals(0, compose.occurrencesDe("Calcul de la place occupée"))
        compose.onNodeWithText("Vider le cache").assertIsNotEnabled()
    }

    @Test
    fun `vider le cache demande confirmation avant d'agir`() {
        // Vider coûte du réseau à la prochaine écoute : le geste ne doit pas
        // partir d'un seul appui.
        afficherCompte(cache = CacheUiState(usedBytes = 5_000L, maxBytes = 1_024L * 1_024L))

        compose.onNodeWithText("Vider le cache").performClick()
        assertEquals("le vidage ne doit pas partir tout seul", 0, vidages)

        compose.onNodeWithText("Vider le cache ?").assertIsDisplayed()
        compose.onNodeWithText("Annuler").performClick()
        assertEquals("annuler ne vide rien", 0, vidages)

        compose.onNodeWithText("Vider le cache").performClick()
        compose.onNodeWithText("Vider").performClick()

        assertEquals(1, vidages)
    }
}
