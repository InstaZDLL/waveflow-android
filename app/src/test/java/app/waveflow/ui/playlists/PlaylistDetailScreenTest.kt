package app.waveflow.ui.playlists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import app.waveflow.model.Playlist
import app.waveflow.model.Song
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.song
import app.waveflow.testing.texteEntier
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La page d'une playlist de Sonic, telle que l'utilisateur et le lecteur
 * d'écran la voient : ce qu'elle garde de l'ancien écran (réordonner, retirer,
 * renommer, supprimer) et ce qu'elle dit quand elle n'a rien à montrer.
 *
 * `DragStateTest` couvre l'arithmétique du geste ; ici, ce qui n'existe que
 * dans la composition : le geste de la poignée, « Monter » et « Descendre »
 * — actions d'accessibilité pour TalkBack, entrées du menu pour le clavier —, et la restauration de
 * l'ordre affiché quand l'écriture échoue. `NATIVE` pour que le texte se
 * mesure (la police doublée).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// L'écran doit tenir l'en-tête et ses lignes : la `LazyColumn` ne compose que
// les lignes visibles, celles qui manquent sont absentes de l'arbre.
@Config(qualifiers = "w411dp-h2000dp-xhdpi")
class PlaylistDetailScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val playlist = Playlist(id = 1L, name = "Ma playlist")

    private val songs = listOf(
        song(id = 1L, title = "Alpha"),
        song(id = 2L, title = "Bravo"),
        song(id = 3L, title = "Charlie"),
    )

    private fun etat(songs: List<Song> = this.songs) = PlaylistsUiState(
        isLoading = false,
        playlists = listOf(playlist),
        songsByPlaylist = mapOf(playlist.id to songs),
    )

    /** Ordres transmis à `onReorder`, et le rappel de restauration du dernier. */
    private val ordersSent = mutableListOf<List<Song>>()
    private var lastFailureCallback: (() -> Unit)? = null
    private val retires = mutableListOf<Song>()
    private var suppressions = 0
    private var lancee: Pair<List<Song>, Song>? = null
    private var relances = 0

    /** L'état que la page reçoit : le test le change comme Room le ferait. */
    private var state by mutableStateOf(PlaylistsUiState())

    private fun afficher(
        state: PlaylistsUiState = etat(),
        libraryError: String? = null,
        onRetry: (() -> Unit)? = { relances++ },
    ) {
        this.state = state
        compose.setContent { Page(this.state, libraryError, onRetry) }
    }

    /**
     * La page posée en mode clavier, où les boutons et les entrées de menu
     * prennent le focus et répondent à Entrée et aux flèches.
     */
    private fun afficherAuClavier(state: PlaylistsUiState = etat()) {
        this.state = state
        lateinit var modes: InputModeManager
        compose.setContent {
            modes = LocalInputModeManager.current
            Page(this.state)
        }
        compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        // Une touche matérielle sort tout l'appareil du mode tactile, fenêtre
        // du menu comprise ; sous Robolectric, celle-ci y resterait, et ses
        // entrées ne prendraient jamais le focus.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    @Composable
    private fun Page(
        state: PlaylistsUiState,
        libraryError: String? = null,
        onRetry: (() -> Unit)? = { relances++ },
    ) {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            PlaylistDetailScreen(
                state = state,
                playlistId = playlist.id,
                libraryError = libraryError,
                nowPlayingId = null,
                onBack = {},
                onPlay = { file, titre -> lancee = file to titre },
                onShuffle = {},
                onRename = {},
                onDelete = { suppressions++ },
                onRemoveSong = { retires += it },
                onReorder = { order, onFailure ->
                    ordersSent += order
                    lastFailureCallback = onFailure
                },
                songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = null, onOpenArtist = null),
                onRetry = onRetry,
            )
        }
    }

    // --- Réordonner ---------------------------------------------------------

    @Test
    fun `descendre une ligne change l'ordre affiche et transmet le nouvel ordre`() {
        afficher()

        compose.deplacer("Alpha", "Descendre")

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
        assertEquals(listOf(listOf(2L, 1L, 3L)), ordersSent.map { order -> order.map { it.id } })
    }

    @Test
    fun `monter une ligne change l'ordre affiche et transmet le nouvel ordre`() {
        afficher()

        compose.deplacer("Charlie", "Monter")

        assertEquals(listOf("Alpha", "Charlie", "Bravo"), compose.titresAffiches())
        assertEquals(listOf(listOf(1L, 3L, 2L)), ordersSent.map { order -> order.map { it.id } })
    }

    @Test
    fun `les bords de la liste n'offrent que le deplacement possible`() {
        afficher()

        assertEquals(listOf("Descendre"), compose.actionsDe("Alpha"))
        assertEquals(listOf("Monter", "Descendre"), compose.actionsDe("Bravo"))
        assertEquals(listOf("Monter"), compose.actionsDe("Charlie"))
    }

    @Test
    fun `un morceau seul n'offre aucun deplacement`() {
        afficher(etat(songs.take(1)))

        assertEquals(emptyList<String>(), compose.actionsDe("Alpha"))
    }

    @Test
    fun `une ecriture qui echoue ramene l'ordre affiche a celui de la base`() {
        afficher()

        compose.deplacer("Alpha", "Descendre")
        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())

        // Room n'émet rien quand l'écriture échoue : sans ce rappel, l'écran
        // resterait sur un ordre que la base ignore.
        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()

        assertEquals(listOf("Alpha", "Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `deux deplacements de suite s'enchainent depuis l'ordre courant`() {
        afficher()

        compose.deplacer("Alpha", "Descendre")
        compose.deplacer("Alpha", "Descendre")

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), compose.titresAffiches())
        assertEquals(
            listOf(listOf(2L, 1L, 3L), listOf(2L, 3L, 1L)),
            ordersSent.map { order -> order.map { it.id } },
        )
    }

    @Test
    fun `deux descentes avant la recomposition suivante partent chacune du rang courant`() {
        afficher()
        val descendre = compose.ligne("Alpha").config[SemanticsActions.CustomActions].first { it.label == "Descendre" }

        // Deux appels dans la même fenêtre : aucune recomposition entre eux ne
        // rafraîchit le rang que la ligne connaît.
        compose.runOnUiThread {
            val _ = descendre.action()
            val _ = descendre.action()
        }
        compose.waitForIdle()

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), compose.titresAffiches())
        assertEquals(
            listOf(listOf(2L, 1L, 3L), listOf(2L, 3L, 1L)),
            ordersSent.map { order -> order.map { it.id } },
        )
    }

    @Test
    fun `au clavier le menu de la premiere ligne la descend, sans proposer de la monter`() {
        afficherAuClavier()

        compose.ouvrirMenuAuClavier("Alpha")
        compose.onAllNodesWithText("Monter").assertCountEquals(0)
        compose.choisirAuClavier("Descendre")

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
        assertEquals(listOf(listOf(2L, 1L, 3L)), ordersSent.map { order -> order.map { it.id } })
    }

    @Test
    fun `au clavier le menu de la derniere ligne la monte, sans proposer de la descendre`() {
        afficherAuClavier()

        compose.ouvrirMenuAuClavier("Charlie")
        compose.onAllNodesWithText("Descendre").assertCountEquals(0)
        compose.choisirAuClavier("Monter")

        assertEquals(listOf("Alpha", "Charlie", "Bravo"), compose.titresAffiches())
        assertEquals(listOf(listOf(1L, 3L, 2L)), ordersSent.map { order -> order.map { it.id } })
    }

    @Test
    fun `au clavier une ecriture qui echoue ramene l'ordre de la base`() {
        afficherAuClavier()
        compose.ouvrirMenuAuClavier("Bravo")
        compose.choisirAuClavier("Descendre")
        assertEquals(listOf("Alpha", "Charlie", "Bravo"), compose.titresAffiches())

        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()

        assertEquals(listOf("Alpha", "Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `un echec apres la reponse a l'ecriture precedente ramene l'ordre que la base tient alors`() {
        afficher()
        compose.deplacer("Alpha", "Descendre")
        compose.deplacer("Alpha", "Descendre")

        // La première écriture réussit et la base le dit ; puis la seconde
        // échoue. L'ordre d'avant les deux déplacements n'est plus celui de la
        // base.
        compose.runOnUiThread { state = etat(listOf(songs[1], songs[0], songs[2])) }
        compose.waitForIdle()
        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `glisser la poignee d'une ligne d'un rang la deplace et transmet le nouvel ordre`() {
        afficher()

        compose.glisserPoignee("Alpha", rangs = 1.3f)

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
        assertEquals(listOf(listOf(2L, 1L, 3L)), ordersSent.map { order -> order.map { it.id } })
    }

    // Le geste d'une poignée démarre au premier toucher et garde ses rappels
    // tant que la page vit : le premier déplacement se fait donc à la poignée
    // de la ligne qu'on reprend ensuite, après la réponse de la base.

    /** Alpha glissé d'un rang à la poignée, et la base qui le confirme. */
    private fun premiereEcritureALaPoignee() {
        compose.glisserPoignee("Alpha", rangs = 1.3f)
        compose.runOnUiThread { state = etat(listOf(songs[1], songs[0], songs[2])) }
        compose.waitForIdle()
    }

    @Test
    fun `reprise apres une premiere ecriture, la poignee deplace encore la ligne a l'ecran`() {
        afficher()
        premiereEcritureALaPoignee()

        compose.glisserPoignee("Alpha", rangs = -1.3f)

        assertEquals(listOf(1L, 2L, 3L), ordersSent.last().map { it.id })
        // Lâché, le geste laisse à l'écran l'ordre qu'il a fait, sans attendre
        // la base.
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `reprise apres une premiere ecriture, un geste annule ramene l'ordre stocke du moment`() {
        afficher()
        premiereEcritureALaPoignee()

        compose.glisserPoignee("Alpha", rangs = 1.3f, annuler = true)

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `reprise apres une premiere ecriture, un echec d'ecriture ramene l'ordre stocke du moment`() {
        afficher()
        premiereEcritureALaPoignee()
        compose.glisserPoignee("Alpha", rangs = 1.3f)
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), compose.titresAffiches())

        // L'écriture échoue : Room n'émet rien, la page revient d'elle-même à
        // l'ordre stocké.
        compose.runOnUiThread { lastFailureCallback?.invoke() }
        compose.waitForIdle()

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `a la poignee, un echec apres la reponse a l'ecriture precedente ramene l'ordre que la base tient alors`() {
        afficher()
        compose.glisserPoignee("Alpha", rangs = 1.3f)
        compose.glisserPoignee("Alpha", rangs = 1.3f)
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), compose.titresAffiches())

        compose.runOnUiThread { state = etat(listOf(songs[1], songs[0], songs[2])) }
        compose.waitForIdle()
        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `un echec pendant un geste l'abandonne, sans rien ecrire au lacher`() {
        afficher()
        compose.deplacer("Alpha", "Descendre")
        compose.glisserPoignee("Alpha", rangs = 1.3f, lacher = false)

        // L'écriture de l'action échoue, le doigt encore posé : l'ordre affiché
        // revient à celui de la base, et les rangs du geste ne disent plus rien.
        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(listOf(listOf(2L, 1L, 3L)), ordersSent.map { order -> order.map { it.id } })
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `a la poignee, un echec pendant le geste suivant l'abandonne, sans rien ecrire au lacher`() {
        afficher()
        compose.glisserPoignee("Alpha", rangs = 1.3f)
        compose.glisserPoignee("Alpha", rangs = 1.3f, lacher = false)

        compose.runOnUiThread(requireNotNull(lastFailureCallback))
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(listOf(listOf(2L, 1L, 3L)), ordersSent.map { order -> order.map { it.id } })
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `la base qui parle pendant un geste l'abandonne, sans rien ecrire au lacher`() {
        afficher()
        compose.glisserPoignee("Charlie", rangs = -1.3f, lacher = false)

        // Un fichier disparaît, le doigt encore posé : les rangs du geste ne
        // disent plus rien de l'ordre affiché.
        compose.runOnUiThread { state = etat(listOf(songs[1], songs[2])) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(emptyList<List<Song>>(), ordersSent)
        assertEquals(listOf("Bravo", "Charlie"), compose.titresAffiches())
    }

    @Test
    fun `une playlist d'un titre n'a pas de poignee`() {
        afficher(etat(songs.take(1)))
        val sans = compose.largeurLigne("Alpha")

        compose.runOnUiThread { state = etat() }
        compose.waitForIdle()
        // La poignée prend sa place à droite de la ligne de titre.
        assertTrue(compose.largeurLigne("Alpha") < sans)
    }

    // --- Retirer, renommer, supprimer ---------------------------------------

    @Test
    fun `retirer un titre passe par le menu de sa ligne puis une confirmation`() {
        afficher()

        compose.onNodeWithContentDescription("Options de Bravo").performClick()
        compose.onNodeWithText("Retirer de la playlist").performClick()
        assertEquals(emptyList<Song>(), retires)
        compose.onNodeWithText("Retirer").performClick()

        assertEquals(listOf(2L), retires.map { it.id })
    }

    @Test
    fun `annuler la confirmation ne retire rien`() {
        afficher()

        compose.onNodeWithContentDescription("Options de Bravo").performClick()
        compose.onNodeWithText("Retirer de la playlist").performClick()
        compose.onNodeWithText("Annuler").performClick()

        assertEquals(emptyList<Song>(), retires)
    }

    @Test
    fun `le menu de la barre propose de renommer et de supprimer la playlist`() {
        afficher()

        compose.onNodeWithContentDescription("Options de la playlist").performClick()

        // On s'arrête au seuil de la boîte : un champ de saisie dans une
        // boîte de dialogue ne laisse jamais Robolectric au repos, horloge
        // figée ou non (AppNotIdleException). La boîte elle-même, inchangée
        // depuis le lot des playlists, s'éprouve à l'émulateur.
        compose.onNodeWithText("Renommer").assertHasClickAction()
        compose.onNodeWithText("Supprimer").assertHasClickAction()
    }

    @Test
    fun `le menu de la barre supprime la playlist apres confirmation`() {
        afficher()

        compose.onNodeWithContentDescription("Options de la playlist").performClick()
        compose.onNodeWithText("Supprimer").performClick()
        assertEquals(0, suppressions)
        // Le menu fermé, il ne reste que le bouton de la confirmation.
        compose.onAllNodesWithText("Supprimer").onLast().performClick()

        assertEquals(1, suppressions)
    }

    // --- Lire ---------------------------------------------------------------

    @Test
    fun `lire part du premier titre, dans l'ordre affiche`() {
        afficher()
        compose.deplacer("Alpha", "Descendre")

        compose.onNodeWithText("Lire").performClick()

        val (file, titre) = requireNotNull(lancee)
        assertEquals(listOf(2L, 1L, 3L), file.map { it.id })
        assertEquals(2L, titre.id)
    }

    @Test
    fun `le nom de la playlist est le titre de la page, lu une seule fois`() {
        afficher()

        compose.onAllNodes(hasText("Ma playlist") and isHeading()).assertCountEquals(1)
        // Le nom de la barre repliée double celui de l'en-tête : le lecteur
        // d'écran ne le lit pas.
        val lus = compose.onAllNodesWithText("Ma playlist").fetchSemanticsNodes()
            .filterNot { SemanticsProperties.HideFromAccessibility in it.config }
        assertEquals(1, lus.size)
        compose.onNodeWithText("Playlist · 3 titres · 3 min").assertExists()
    }

    // --- Ce que dit la page quand elle n'a rien à montrer --------------------

    @Test
    fun `restauree pendant la lecture des playlists, la page attend au lieu de se dire introuvable`() {
        afficher(PlaylistsUiState(isLoading = true))

        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        compose.onAllNodesWithText("Cette playlist n'existe plus.").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Options de la playlist").assertCountEquals(0)
        compose.onNodeWithContentDescription("Retour").assertExists()
    }

    @Test
    fun `une playlist disparue le dit, sans menu`() {
        afficher(PlaylistsUiState(isLoading = false))

        compose.onNodeWithText("Cette playlist n'existe plus.").assertExists()
        compose.onNode(hasText("Playlist introuvable") and isHeading()).assertExists()
        compose.onAllNodesWithContentDescription("Options de la playlist").assertCountEquals(0)
    }

    @Test
    fun `une playlist vide le dit, sans Lire ni compte, et garde son menu`() {
        afficher(etat(emptyList()))

        compose.onNodeWithText("Rien à écouter ici.").assertExists()
        compose.onAllNodesWithText("Lire").assertCountEquals(0)
        compose.onAllNodesWithText("Playlist · 0 titre · 0 min").assertCountEquals(0)
        compose.onNodeWithContentDescription("Options de la playlist").assertExists()
    }

    @Test
    fun `une bibliotheque illisible le dit et propose de la relire`() {
        afficher(etat(emptyList()), libraryError = "MediaStore muet")

        compose.onNodeWithText("Cette page n'a pas pu être lue.").assertExists()
        compose.onNodeWithText("MediaStore muet").assertExists()
        compose.onAllNodesWithText("Rien à écouter ici.").assertCountEquals(0)
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, relances)
    }

    @Test
    fun `une base de playlists illisible le dit, sans relance`() {
        afficher(PlaylistsUiState(isLoading = false, errorMessage = "Base illisible"), onRetry = null)

        compose.onNodeWithText("Base illisible").assertExists()
        compose.onAllNodesWithText("Réessayer").assertCountEquals(0)
    }

    @Test
    fun `apres la mort du processus, la position dans une longue playlist revient une fois relue`() {
        val longue = (10L..89L).map { song(id = it, title = "Piste $it") }
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var relue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la page s'ouvre avant que les playlists soient relues.
            val recreee = remember { ++compositions } > 1
            Page(if (recreee && !relue) PlaylistsUiState(isLoading = true) else etat(longue))
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToKey(70L)
        compose.onNodeWithText("Piste 70").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        relue = true
        compose.waitForIdle()

        compose.onNodeWithText("Piste 70").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee les deux actions se lisent entieres`() {
        afficher()

        for (libelle in listOf("Lire", "Aléatoire")) {
            assertTrue(
                "« $libelle » coupée",
                compose.onAllNodesWithText(libelle, useUnmergedTree = true)[0].texteEntier(),
            )
        }
    }

    // --- Lecture de l'arbre de sémantique -----------------------------------
    //
    // Les titres et les actions sont relus depuis l'arbre plutôt que par des
    // marqueurs posés dans l'écran : le test s'appuie sur ce que le système
    // d'accessibilité voit réellement, ce qui est justement l'objet du test.

    private val titresConnus get() = songs.map { it.title }.toSet()

    private fun ComposeContentTestRule.titresAffiches(): List<String> =
        onRoot().fetchSemanticsNode().collecter { node ->
            node.textes().filter { it in titresConnus }
        }

    /** La ligne de titre [titre] : le nœud fusionné que TalkBack met au foyer. */
    private fun ComposeContentTestRule.ligne(titre: String): SemanticsNode =
        onRoot().fetchSemanticsNode()
            .collecter { node -> if (titre in node.textes()) listOf(node) else emptyList() }
            .lastOrNull()
            ?: error("ligne « $titre » absente de l'arbre")

    private fun ComposeContentTestRule.actionsDe(titre: String): List<String> =
        ligne(titre).config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .map { it.label }

    private fun ComposeContentTestRule.largeurLigne(titre: String): Float = ligne(titre).boundsInRoot.width

    /** Déclenche l'action nommée [action] portée par la ligne [titre]. */
    private fun ComposeContentTestRule.deplacer(titre: String, action: String) {
        val cible = ligne(titre).config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .firstOrNull { it.label == action }
            ?: error("action « $action » absente de la ligne « $titre »")

        assertTrue("l'action « $action » a échoué", runOnUiThread { cible.action() })
        waitForIdle()
    }

    /** Met le focus sur le bouton de menu de la ligne [titre] et l'ouvre par Entrée. */
    private fun ComposeContentTestRule.ouvrirMenuAuClavier(titre: String) {
        val bouton = onNodeWithContentDescription("Options de $titre")
        bouton.requestFocus()
        bouton.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    /**
     * Descend dans le menu ouvert, flèche après flèche, jusqu'à l'entrée
     * [libelle], puis la choisit par Entrée.
     */
    private fun ComposeContentTestRule.choisirAuClavier(libelle: String) {
        val entree = onNodeWithText(libelle)
        repeat(ENTREES_AU_PLUS) {
            if (entree.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true) {
                entree.performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                return
            }
            entree.performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
        }
        error("l'entrée « $libelle » n'a pas pris le focus après $ENTREES_AU_PLUS flèches")
    }

    /**
     * Saisit la poignée de la ligne [titre] — juste à droite de la ligne de
     * titre, qui s'arrête où elle commence —, la glisse de [rangs] hauteurs
     * de ligne par petits pas, puis la lâche, ou annule le geste — ou la
     * garde en main si [lacher] est faux.
     */
    private fun ComposeContentTestRule.glisserPoignee(
        titre: String,
        rangs: Float,
        annuler: Boolean = false,
        lacher: Boolean = true,
    ) {
        val bornes = ligne(titre).boundsInRoot
        val depart = Offset(bornes.right + POIGNEE_DEMI_PX, bornes.center.y)
        val pas = bornes.height * rangs / PAS_DU_GESTE
        onRoot().performTouchInput {
            down(depart)
            repeat(PAS_DU_GESTE) { moveBy(Offset(0f, pas)) }
            when {
                !lacher -> Unit
                annuler -> cancel()
                else -> up()
            }
        }
        waitForIdle()
    }

    private fun SemanticsNode.textes(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    /** Parcourt l'arbre dans l'ordre d'affichage en concaténant [extraire]. */
    private fun <T> SemanticsNode.collecter(extraire: (SemanticsNode) -> List<T>): List<T> =
        extraire(this) + children.flatMap { it.collecter(extraire) }

    private companion object {
        /** La moitié de la cible de 48 dp de la poignée, à la densité xhdpi (×2). */
        const val POIGNEE_DEMI_PX = 48f

        const val PAS_DU_GESTE = 12

        /** Plus d'entrées qu'aucun menu de ligne n'en a. */
        const val ENTREES_AU_PLUS = 8
    }
}
