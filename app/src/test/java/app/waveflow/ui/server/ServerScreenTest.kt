package app.waveflow.ui.server

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamQuality
import app.waveflow.ui.cache.CacheUiState
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.quality.StreamQualityUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    /** Formulaire de connexion : la vue Serveur tant qu'aucune session n'existe. */
    private fun afficher(state: ServerUiState) {
        compose.setContent {
            ServerSignInScreen(
                state = state,
                onConnect = { url, user, password -> connexions += Triple(url, user, password) },
                onSelectTab = { onglets += it },
            )
        }
    }

    /** La page du compte : ouverte depuis le catalogue ou les réglages, une fois connecté. */
    private fun afficherCompte(
        session: ServerSession.Connected? = this.session,
        cache: CacheUiState = CacheUiState(usedBytes = 0L),
        quality: StreamQualityUiState = StreamQualityUiState(),
        onChooseQuality: (StreamQuality) -> Unit = {},
        onChooseAutomaticQuality: () -> Unit = {},
        onChooseQualityOn: (StreamNetwork, StreamQuality) -> Unit = { _, _ -> },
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
            )
        }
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
    fun `sans session l'ecran propose le formulaire`() {
        afficher(ServerUiState())

        compose.onNodeWithText("Se connecter à un serveur").assertIsDisplayed()
        compose.onNodeWithText("Se connecter").assertIsDisplayed()
    }

    @Test
    fun `la saisie est transmise telle quelle`() {
        afficher(ServerUiState())

        compose.onNodeWithText("Adresse du serveur").performTextInput("musique.test")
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
        afficher(ServerUiState())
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
        afficher(ServerUiState())
        compose.onNodeWithText("Mot de passe").performTextInput("secret")

        assertEquals("••••••", texteAffiche(champ = 2))

        compose.onNodeWithContentDescription("Afficher le mot de passe").performClick()
        assertEquals("secret", texteAffiche(champ = 2))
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
        afficher(ServerUiState())

        compose.onNodeWithText("Adresse du serveur").performTextInput("musique.test")
        compose.onNodeWithText("Identifiant").performTextInput("admin")
        compose.onNodeWithText("Mot de passe").performTextInput("secret")
        compose.onNodeWithText("Mot de passe").performImeAction()

        assertEquals(listOf(Triple("musique.test", "admin", "secret")), connexions)
    }

    @Test
    fun `pendant la connexion, plus de bouton a toucher et les champs sont inactifs`() {
        afficher(ServerUiState(isConnecting = true))

        compose.onNodeWithText("Connexion…").assertIsDisplayed()
        assertEquals(0, boutonsSeConnecter())
        compose.onNodeWithText("Adresse du serveur").assertIsNotEnabled()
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
        afficher(ServerUiState())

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
