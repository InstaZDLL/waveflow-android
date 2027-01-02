package app.waveflow.ui.actualisation

import android.app.Application
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.model.Library
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import app.waveflow.ui.horsligne.ALICE
import app.waveflow.ui.horsligne.ActionsDeLaMusiqueGardee
import app.waveflow.ui.horsligne.CibleGardee
import app.waveflow.ui.horsligne.CollectionGardeeScreen
import app.waveflow.ui.horsligne.Conditions
import app.waveflow.ui.horsligne.MusiqueGardeeScreen
import app.waveflow.ui.horsligne.VueHorsLigne
import app.waveflow.ui.horsligne.geste
import app.waveflow.ui.horsligne.vue
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LibraryActions
import app.waveflow.ui.library.LibraryScreen
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.playlists.ActionsDePlaylist
import app.waveflow.ui.playlists.PlaylistDuServeurScreen
import app.waveflow.ui.playlists.PlaylistsScreen
import app.waveflow.ui.playlists.PlaylistsUiState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** « Tirer pour actualiser » sur les quatre pages qui montrent le serveur, listes vides comprises. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "fr-w411dp-h891dp-xhdpi")
class TirerPourActualiserTest {

    @get:Rule
    val compose = createComposeRule()

    private var gestes = 0
    private var etat by mutableStateOf(EtatDActualisation.REPOS)
    private val octetsEnRoute = mutableStateOf(0L)
    private var possible by mutableStateOf(true)

    private fun poser(page: @Composable BoxScope.() -> Unit) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                TirerPourActualiser(etat, { gestes += 1 }.takeIf { possible }, content = page)
            }
        }
    }

    /** Un doigt qui descend au milieu de la page, puis se lève. */
    private fun tirer() {
        compose.onRoot().performTouchInput {
            swipe(center, center.copy(y = bottom - 1f), durationMillis = 400)
        }
        compose.waitForIdle()
    }

    private fun bibliotheque(library: Library) = poser {
        LibraryScreen(
            etat = EtatDeLaBibliotheque(listes = ListesMelees(library)),
            tab = LibraryTab.Songs,
            nowPlayingMediaId = null,
            actions = LibraryActions(
                onSelectTab = {},
                onPlay = { _, _ -> },
                onOpenAlbum = {},
                onOpenArtist = {},
                songMenu = SongMenu(onAddToPlaylist = {}, onOpenAlbum = {}, onOpenArtist = {}),
                onRetry = {},
            ),
        )
    }

    private fun playlists(state: PlaylistsUiState) = poser {
        PlaylistsScreen(state = state, onSelectTab = {}, onPlaylistClick = {}, onCreatePlaylist = {})
    }

    private fun playlist(playlist: PlaylistAffichee?) = poser {
        PlaylistDuServeurScreen(
            playlist = playlist,
            nowPlayingMediaId = null,
            onBack = {},
            actions = ActionsDePlaylist({ _, _ -> }, {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }),
        )
    }

    private fun musiqueGardee(vue: VueHorsLigne) = poser {
        MusiqueGardeeScreen(
            vue = vue,
            conditions = Conditions(),
            poids = null,
            octetsEnRoute = octetsEnRoute,
            pochette = { null },
            nowPlayingMediaId = null,
            actions = ActionsDeLaMusiqueGardee({}, {}, { _, _ -> }, { _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {}, {}),
        )
    }

    private fun verifierLeGeste() {
        tirer()
        assertEquals(1, gestes)
    }

    @Test
    fun `la bibliotheque se tire`() {
        bibliotheque(Library(isLoading = false, songs = (1L..60L).map { song(id = it, title = "Titre $it") }))
        verifierLeGeste()
    }

    @Test
    fun `la bibliotheque vide se tire`() {
        bibliotheque(Library(isLoading = false))
        verifierLeGeste()
    }

    @Test
    fun `la bibliotheque qui se lit encore se tire`() {
        bibliotheque(Library(isLoading = true))
        verifierLeGeste()
    }

    @Test
    fun `les playlists, meme sans aucune, se tirent`() {
        playlists(PlaylistsUiState(isLoading = false))
        verifierLeGeste()
    }

    @Test
    fun `les playlists se tirent pendant que l'appareil se lit`() {
        playlists(PlaylistsUiState())
        verifierLeGeste()
    }

    @Test
    fun `une playlist du serveur se tire, vide comme pleine`() {
        var montree by mutableStateOf(PlaylistAffichee("p", "Route", listOf(remoteSong(id = "a")), majLeMs = 1L))
        poser {
            PlaylistDuServeurScreen(
                playlist = montree,
                nowPlayingMediaId = null,
                onBack = {},
                actions = ActionsDePlaylist({ _, _ -> }, {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }),
            )
        }
        verifierLeGeste()

        montree = montree.copy(pistes = emptyList())
        compose.waitForIdle()
        tirer()
        assertEquals(2, gestes)
    }

    @Test
    fun `une playlist partie du serveur se tire encore`() {
        playlist(null)
        verifierLeGeste()
    }

    @Test
    fun `la musique gardee, meme vide, se tire`() {
        musiqueGardee(VueHorsLigne(ALICE, EtatHorsLigne.Pret(emptyList(), emptyList())))
        verifierLeGeste()
    }

    @Test
    fun `defiler vers le bas de la liste n'actualise pas, ni en revenir`() {
        bibliotheque(Library(isLoading = false, songs = (1L..200L).map { song(id = it, title = "Titre $it") }))
        repeat(3) { compose.onRoot().performTouchInput { swipeUp() } }

        tirer()

        assertEquals(0, gestes)
    }

    @Test
    fun `pendant une actualisation, tirer encore n'en demande pas d'autre`() {
        playlists(PlaylistsUiState(isLoading = false))
        etat = EtatDActualisation.EN_COURS
        compose.waitForIdle()

        repeat(3) { tirer() }

        assertEquals(0, gestes)
    }

    @Test
    fun `sans rien a relire, ni geste, ni action, ni annonce`() {
        possible = false
        etat = EtatDActualisation.EN_COURS
        playlists(PlaylistsUiState(isLoading = false))

        tirer()

        assertEquals(0, gestes)
        compose.onNode(hasText("Bibliothèque") and isHeading())
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
        assertEquals(0, compose.onAllNodesWithContentDescription(EN_COURS).fetchSemanticsNodes().size)
    }

    /** L'action que TalkBack propose sur le titre de la page. */
    private fun actualiserParLeTitre(titre: String) {
        val action = compose.onNode(hasText(titre) and isHeading()).assertIsDisplayed()
            .fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Actualiser" }
        compose.runOnIdle { action.action() }
        assertEquals(1, gestes)
    }

    @Test
    fun `le titre de la bibliotheque porte l'action Actualiser`() {
        bibliotheque(Library(isLoading = false))
        actualiserParLeTitre("Bibliothèque")
    }

    @Test
    fun `le titre des playlists porte l'action Actualiser`() {
        playlists(PlaylistsUiState(isLoading = false))
        actualiserParLeTitre("Bibliothèque")
    }

    @Test
    fun `le titre de la musique gardee porte l'action Actualiser`() {
        musiqueGardee(VueHorsLigne(ALICE, EtatHorsLigne.Pret(emptyList(), emptyList())))
        actualiserParLeTitre("Musique gardée")
    }

    @Test
    fun `une playlist partie porte l'action Actualiser sur son avis`() {
        playlist(null)

        val action = compose.onNodeWithText("plus là", substring = true).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == "Actualiser" }
        compose.runOnIdle { action.action() }

        assertEquals(1, gestes)
    }

    @Test
    fun `une playlist partie mais gardee porte l'action Actualiser sur son titre`() {
        poser {
            CollectionGardeeScreen(
                cible = CibleGardee(SorteDeGeste.PLAYLIST, "p1"),
                vue = vue(listOf(geste(SorteDeGeste.PLAYLIST, "p1", "Route"))),
                pochette = { null },
                nowPlayingMediaId = null,
                onBack = {},
                onPlayAt = { _, _ -> },
                onShuffle = {},
            )
        }
        actualiserParLeTitre("Route")
    }

    @Test
    fun `le menu d'une playlist du serveur propose Actualiser`() {
        playlist(PlaylistAffichee("p", "Route", listOf(remoteSong(id = "a")), majLeMs = 1L))

        compose.onNodeWithContentDescription("Options de la playlist").performClick()
        compose.onNodeWithText("Actualiser").performClick()

        assertEquals(1, gestes)
        assertEquals(0, compose.onAllNodesWithText("Renommer").fetchSemanticsNodes().size)
    }

    @Test
    fun `le lecteur d'ecran entend le debut et la fin`() {
        val polie = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        playlists(PlaylistsUiState(isLoading = false))

        etat = EtatDActualisation.EN_COURS
        compose.waitForIdle()
        val debut = compose.onNodeWithContentDescription("Actualisation en cours").assert(polie).fetchSemanticsNode().id

        etat = EtatDActualisation.FAITE
        compose.waitForIdle()
        // Le même nœud change de texte : c'est ce changement qui s'annonce.
        assertEquals(debut, compose.onNodeWithContentDescription("Actualisé").assert(polie).fetchSemanticsNode().id)

        compose.mainClock.advanceTimeBy(6_000)
        assertEquals(0, compose.onAllNodesWithContentDescription("Actualisé").fetchSemanticsNodes().size)
    }

    @Test
    fun `une actualisation finie avant l'ouverture de la page ne s'y annonce pas`() {
        etat = EtatDActualisation.FAITE
        playlists(PlaylistsUiState(isLoading = false))

        assertEquals(0, compose.onAllNodesWithContentDescription("Actualisé").fetchSemanticsNodes().size)
    }
}
