package app.waveflow.ui.playlists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.TITRES_MAX
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.remoteSong
import app.waveflow.ui.perso.PersoDeLEntite
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La page d'une playlist du serveur (`docs/playlists-du-serveur.md`, PL14, PL19, PL21). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PlaylistDuServeurScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val actions = ActionsDePlaylist(
        onPlayAt = { _, _ -> },
        onShuffle = {},
        onRenommer = {},
        onSupprimer = {},
        onPartager = {},
        onRetirer = { _, _ -> },
        onDeplacer = { _, _, _ -> },
    )

    @Test
    fun `une playlist vide ne propose pas de lien de partage`() {
        var playlist by mutableStateOf(PlaylistAffichee("p", "Route", pistes = emptyList(), majLeMs = 1L))
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistDuServeurScreen(playlist = playlist, nowPlayingMediaId = null, onBack = {}, actions = actions)
            }
        }
        val partage = { compose.onAllNodesWithContentDescription("Partager le lien").fetchSemanticsNodes().size }
        assertEquals(0, partage())

        playlist = playlist.copy(pistes = listOf(remoteSong(id = "a")))
        compose.waitForIdle()

        assertEquals(1, partage())
    }

    @Test
    fun `la confirmation d'un retrait se ferme avec la playlist partie`() {
        var playlist by mutableStateOf<PlaylistAffichee?>(
            PlaylistAffichee("p", "Route", pistes = listOf(remoteSong(id = "a")), majLeMs = 1L),
        )
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistDuServeurScreen(playlist = playlist, nowPlayingMediaId = null, onBack = {}, actions = actions)
            }
        }
        val retirer = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).onFirst()
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .first { it.label == "Retirer de la playlist" }
        compose.runOnIdle { retirer.action() }
        assertEquals(1, compose.onAllNodesWithText("Annuler").fetchSemanticsNodes().size)

        // La relève l'a retirée : plus rien à confirmer.
        val avant = playlist
        playlist = null
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Annuler").fetchSemanticsNodes().size)

        // Revenue, elle ne rouvre pas la confirmation d'elle-même.
        playlist = avant
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("Annuler").fetchSemanticsNodes().size)
    }

    @Test
    fun `sans compte, une playlist intelligente en echec ne propose pas de reessayer`() {
        var etat by mutableStateOf<EtatIntelligente>(EtatIntelligente.Echec("Aucun serveur n'est connecté.", false))
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistIntelligenteScreen(
                    etat = etat,
                    nowPlayingMediaId = null,
                    onBack = {},
                    onPlayAt = { _, _ -> },
                    onShuffle = {},
                    onReessayer = {},
                )
            }
        }
        val reessayer = { compose.onAllNodesWithText("Réessayer").fetchSemanticsNodes().size }
        assertEquals(0, reessayer())

        etat = EtatIntelligente.Echec("Le serveur est injoignable.")
        compose.waitForIdle()

        assertEquals(1, reessayer())
    }

    @Test
    fun `la feuille de note se ferme avec la session, et ne revient pas a la reconnexion`() {
        var fermee by mutableStateOf(false)
        val perso = PersoDeLEntite(false, 0, {}, {}, compte = "compte")
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PlaylistDuServeurScreen(
                    playlist = PlaylistAffichee("p", "Route", pistes = listOf(remoteSong(id = "a")), majLeMs = 1L),
                    nowPlayingMediaId = null,
                    onBack = {},
                    actions = actions,
                    persoDe = { perso },
                    sessionFermee = fermee,
                )
            }
        }
        compose.onNodeWithContentDescription("Options de Titre a").performClick()
        compose.onNodeWithText("Noter…").performClick()
        val etoiles = {
            compose.onAllNodesWithContentDescription("Noter ", substring = true).fetchSemanticsNodes().size
        }
        assertEquals(5, etoiles())

        fermee = true
        compose.waitForIdle()
        assertEquals(0, etoiles())

        // Reconnectée, la session ne rouvre pas une note ouverte avant.
        fermee = false
        compose.waitForIdle()

        assertEquals(0, etoiles())
    }

    @Test
    fun `une playlist pleine ne recoit plus de titre, et le dit`() {
        val pleine = PlaylistAffichee("p", "Route", List(TITRES_MAX) { remoteSong(id = "a$it") }, majLeMs = 1L)

        assertEquals("Pleine : 10 000 titres au plus", refusDAjout(pleine, "neuf"))
        assertEquals("Déjà dans la playlist", refusDAjout(pleine, "a0"))
        assertNull(refusDAjout(pleine.copy(pistes = pleine.pistes.drop(1)), "neuf"))
    }
}
