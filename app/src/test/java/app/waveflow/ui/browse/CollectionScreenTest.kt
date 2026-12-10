package app.waveflow.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.ExperimentalComposeRuntimeApi
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.CompositionObserver
import androidx.compose.runtime.tooling.ObservableComposition
import androidx.compose.runtime.tooling.setObserver
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import app.waveflow.model.Library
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
 * Les pages d'album et d'artiste de Sonic, telles que l'utilisateur et le
 * lecteur d'écran les voient. `NATIVE` pour que le texte se mesure (la police
 * doublée).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CollectionScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val songs = listOf(
        song(id = 1L, title = "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 100L),
        song(id = 2L, title = "Brume", artist = "Invité", artistId = 30L, album = "Mer", albumId = 100L),
        song(id = 3L, title = "Ciel", artist = "Alba", artistId = 20L, album = "Azur", albumId = 300L),
    )
    private val library = Library(isLoading = false, songs = songs)

    private var file: List<Song>? = null
    private var lancee: Song? = null
    private var melangee: List<Song>? = null
    private var retours = 0

    private fun poserAlbum(albumId: Long, library: Library = this.library) {
        compose.setContent { Album(albumId, library) }
    }

    @Composable
    private fun Album(albumId: Long, library: Library, onRetry: () -> Unit = {}) {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            AlbumScreen(
                library = library,
                albumId = albumId,
                nowPlayingId = null,
                onBack = { retours++ },
                onPlay = { queue, song ->
                    file = queue
                    lancee = song
                },
                onShuffle = { melangee = it },
                songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                onRetry = onRetry,
            )
        }
    }

    @Test
    fun `apres la mort du processus, la position dans un long album revient une fois la bibliotheque relue`() {
        val long = Library(
            isLoading = false,
            songs = (10L..89L).map { song(id = it, title = "Piste $it", album = "Long", albumId = 500L) },
        )
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var relue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la page s'ouvre avant que le MediaStore soit relu.
            val recreee = remember { ++compositions } > 1
            Album(500L, if (recreee && !relue) Library(isLoading = true) else long)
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
    fun `restauree sur une bibliotheque illisible, la page garde sa place jusqu'a Reessayer`() {
        val long = Library(
            isLoading = false,
            songs = (10L..89L).map { song(id = it, title = "Piste $it", album = "Long", albumId = 500L) },
        )
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var relue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la page s'ouvre sur une lecture du MediaStore en échec.
            val recreee = remember { ++compositions } > 1
            val etat = if (recreee && !relue) Library(isLoading = false, errorMessage = "Lecture impossible") else long
            Album(500L, etat, onRetry = { relue = true })
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToKey(70L)
        compose.onNodeWithText("Piste 70").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()

        // L'erreur et Réessayer, sans liste : composée sur son seul en-tête et
        // l'erreur, elle aurait pris la position sauvée.
        compose.onNodeWithText("Lecture impossible").assertExists()
        assertTrue(
            "pas de liste sur une erreur",
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                .fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithContentDescription("Retour").assertExists()
        compose.onNodeWithText("Réessayer").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Piste 70").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h400dp-xhdpi", fontScale = 2.0f)
    fun `un long echec, a police doublee sur un ecran bas, laisse Reessayer atteignable`() {
        val message = List(12) { "Le stockage de l'appareil n'a pas répondu à temps." }.joinToString(" ")
        poserAlbum(100L, Library(isLoading = false, errorMessage = message))
        val reessayer = compose.onNode(hasText("Réessayer") and hasClickAction())

        // Sous le message, hors de l'écran : seul un défilement l'y amène.
        reessayer.assertIsNotDisplayed()
        reessayer.performScrollTo()

        reessayer.assertIsDisplayed()
        // La barre, elle, ne défile pas : le retour reste là.
        compose.onNodeWithContentDescription("Retour").assertIsDisplayed()
    }

    @OptIn(ExperimentalComposeRuntimeApi::class)
    @Test
    fun `replier l'en-tete ne recompose rien, la barre suit au dessin`() {
        val long = Library(
            isLoading = false,
            songs = (10L..89L).map { song(id = it, title = "Piste $it", album = "Long", albumId = 500L) },
        )
        // Chaque portée recomposée, dans la page et les compositions qui en
        // descendent.
        var recompositions = 0
        val compteur = object : CompositionObserver {
            override fun onBeginComposition(composition: ObservableComposition) = Unit
            override fun onScopeEnter(scope: RecomposeScope) {
                recompositions++
            }
            override fun onReadInScope(scope: RecomposeScope, value: Any) = Unit
            override fun onScopeExit(scope: RecomposeScope) = Unit
            override fun onEndComposition(composition: ObservableComposition) = Unit
            override fun onScopeInvalidated(scope: RecomposeScope, value: Any?) = Unit
            override fun onScopeDisposed(scope: RecomposeScope) = Unit
        }
        var racine: Composition? = null
        compose.setContent {
            racine = currentComposer.composition
            Album(500L, long)
        }
        // Posé sur la composition racine, l'observateur vaut aussi pour celles
        // qui en descendent : le corps de la page, sa liste, ses lignes.
        val inscription = compose.runOnIdle { racine!!.setObserver(compteur) }
        val liste = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        val titre = compose.onNode(hasText("Long") and isHeading())
        val hautAvant = titre.fetchSemanticsNode().boundsInRoot.top
        val premierPas = recompositions

        // Douze pas de 20 px : l'en-tête se replie en partie, et le fond de la
        // barre change à chaque pas. Lue en composition, cette progression
        // recomposait la page à chaque pas.
        repeat(12) {
            liste.performSemanticsAction(SemanticsActions.ScrollBy) { val _ = it(0f, 20f) }
            compose.waitForIdle()
        }
        inscription?.dispose()

        // La liste a défilé pour de bon : sans défilement, rien ne recomposait
        // non plus, et le test passait sans rien éprouver. Monté des 240 px,
        // l'en-tête reste le premier élément, donc replié en partie.
        assertEquals(hautAvant - 12 * 20f, titre.fetchSemanticsNode().boundsInRoot.top, 0.5f)
        titre.assertIsDisplayed()
        assertEquals(premierPas, recompositions)
    }

    @Test
    fun `pendant l'attente, ni titre vide ni compte a zero`() {
        poserAlbum(100L, Library(isLoading = true))

        compose.onNode(isHeading()).assertDoesNotExist()
        compose.onNodeWithText("Album · 0 titre · 0 min").assertDoesNotExist()
        compose.onNodeWithContentDescription("Retour").assertExists()
    }

    @Test
    fun `bibliotheque illisible, ni titre vide ni compte a zero, mais l'erreur et Reessayer`() {
        poserAlbum(100L, Library(isLoading = false, errorMessage = "Lecture impossible"))

        compose.onNode(isHeading()).assertDoesNotExist()
        compose.onNodeWithText("Album · 0 titre · 0 min").assertDoesNotExist()
        compose.onNodeWithText("Lecture impossible").assertExists()
        compose.onNode(hasText("Réessayer") and hasClickAction()).assertExists()
    }

    @Test
    fun `le nom de l'album est le titre de la page, lu une seule fois`() {
        poserAlbum(100L)

        compose.onNode(hasText("Mer") and isHeading()).assertExists()
        // Le nom de la barre repliée double celui de l'en-tête : le lecteur
        // d'écran ne le lit pas.
        val lus = compose.onAllNodesWithText("Mer").fetchSemanticsNodes()
            .filterNot { SemanticsProperties.HideFromAccessibility in it.config }
        assertEquals(1, lus.size)
    }

    @Test
    fun `lire part de la premiere piste, aleatoire melange l'album`() {
        poserAlbum(100L)

        compose.onNode(hasText("Lire") and hasClickAction()).performClick()
        assertEquals(listOf(1L, 2L), file?.map { it.id })
        assertEquals(1L, lancee?.id)

        compose.onNode(hasText("Aléatoire") and hasClickAction()).performClick()
        assertEquals(listOf(1L, 2L), melangee?.map { it.id })
    }

    @Test
    fun `sur la page d'un album, l'artiste d'une piste ne se dit que s'il differe`() {
        poserAlbum(100L)

        compose.onNodeWithText("Album · 2 titres · 2 min").assertExists()
        // « Alba » est l'artiste de l'album, dit sous son nom ; « Invité » est
        // celui d'une seule piste.
        assertEquals(1, compose.onAllNodesWithText("Alba").fetchSemanticsNodes().size)
        compose.onNodeWithText("Invité").assertExists()
    }

    @Test
    fun `restauree pendant la lecture de la bibliotheque, la page attend`() {
        poserAlbum(100L, Library(isLoading = true))

        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        compose.onNodeWithText("Rien à écouter ici.").assertDoesNotExist()
    }

    @Test
    fun `un album disparu le dit`() {
        poserAlbum(999L)

        compose.onNode(hasText("Album introuvable") and isHeading()).assertExists()
        compose.onNodeWithText("Rien à écouter ici.").assertExists()
        compose.onNode(hasText("Lire") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun `le retour de la page revient en arriere`() {
        poserAlbum(100L)

        compose.onNodeWithContentDescription("Retour").performClick()

        assertEquals(1, retours)
    }

    @Test
    fun `la page d'un artiste montre tous ses titres, chacun avec son album`() {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Light) {
                ArtistScreen(
                    library = library,
                    artistId = 20L,
                    nowPlayingId = 3L,
                    onBack = {},
                    onPlay = { queue, song ->
                        file = queue
                        lancee = song
                    },
                    onShuffle = {},
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onRetry = {},
                )
            }
        }

        compose.onNode(hasText("Alba") and isHeading()).assertExists()
        compose.onNodeWithText("Alba · Mer").assertExists()
        compose.onNode(hasText("Ciel"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Morceau courant"))
        compose.onNodeWithText("Ciel").performClick()
        assertEquals(listOf(1L, 3L), file?.map { it.id })
        assertEquals(3L, lancee?.id)
    }

    @Test
    fun `la page d'un artiste n'a aucun noeud pour les initiales de son disque`() {
        val daftPunk = Library(
            isLoading = false,
            songs = listOf(song(id = 7L, title = "Aerodynamic", artist = "Daft Punk", artistId = 40L, albumId = 400L)),
        )
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ArtistScreen(
                    library = daftPunk,
                    artistId = 40L,
                    nowPlayingId = null,
                    onBack = {},
                    onPlay = { _, _ -> },
                    onShuffle = {},
                    songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                    onRetry = {},
                )
            }
        }

        // Le disque montre « DP » sans pochette ; le lecteur d'écran n'y
        // trouve aucun arrêt, le nom se lit dans le titre de la page.
        compose.onNode(hasText("Daft Punk") and isHeading()).assertExists()
        compose.onAllNodesWithText("DP").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2.0f)
    fun `a police doublee les deux actions se lisent entieres`() {
        poserAlbum(100L)

        for (libelle in listOf("Lire", "Aléatoire")) {
            assertTrue(
                "« $libelle » coupée",
                compose.onAllNodesWithText(libelle, useUnmergedTree = true)[0].texteEntier(),
            )
        }
    }
}
