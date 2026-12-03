package app.waveflow.ui.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.TrackSource
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Le mini-lecteur du dock : ce qu'il donne à voir pendant l'attente, et ce que
 * TalkBack en fait.
 *
 * Une piste distante obtient son ticket avant la moindre requête de diffusion,
 * et rien ne l'annonçait : le bouton proposait « Lecture » sur une piste déjà
 * demandée, ce qui invite à retaper plutôt qu'à patienter. Le disque de Sonic
 * dessine l'attente en anneau autour de lui (lot 0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class MiniPlayerTest {

    @get:Rule
    val compose = createComposeRule()

    private val track = PlayingTrack(
        mediaId = "remote:a",
        title = "Résonance",
        artist = "Bruit de Fond",
        album = "Écho",
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Remote,
    )

    private val appels = mutableListOf<String>()

    private val actions = MiniPlayerActions(
        onExpand = { appels += "ouvrir" },
        onTogglePlayPause = { appels += "lecture" },
        onSkipNext = { appels += "suivant" },
        onSkipPrevious = { appels += "précédent" },
    )

    private fun afficher(state: PlayerUiState) {
        compose.setContent { WaveFlowTheme { MiniPlayer(state = state, actions = actions) } }
    }

    @Test
    fun `l'attente se voit`() {
        afficher(PlayerUiState(track = track, isPlaying = false, isBuffering = true))

        compose.onNodeWithContentDescription("Chargement du morceau").assertIsDisplayed()
    }

    @Test
    fun `une lecture en cours montre la pause et non l'attente`() {
        afficher(PlayerUiState(track = track, isPlaying = true, isBuffering = false))

        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        compose.onNodeWithContentDescription("Chargement du morceau").assertDoesNotExist()
    }

    @Test
    fun `une lecture en pause montre le bouton et non l'attente`() {
        afficher(PlayerUiState(track = track, isPlaying = false, isBuffering = false))

        compose.onNodeWithContentDescription("Lecture").assertIsDisplayed()
        compose.onNodeWithContentDescription("Chargement du morceau").assertDoesNotExist()
    }

    @Test
    fun `sans morceau charge, rien ne se compose`() {
        afficher(PlayerUiState())

        compose.onNodeWithContentDescription("Morceau suivant").assertDoesNotExist()
    }

    @Test
    fun `le lecteur d'ecran sait que l'appui ouvre le lecteur`() {
        afficher(PlayerUiState(track = track))

        compose.onNodeWithText("Résonance")
            .assert(
                SemanticsMatcher("libellé d'appui « Ouvrir le lecteur »") { node ->
                    node.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Ouvrir le lecteur"
                },
            )
            .performClick()

        assertEquals(listOf("ouvrir"), appels)
    }

    @Test
    fun `le morceau precedent, que rien ne montre, reste une action de TalkBack`() {
        afficher(PlayerUiState(track = track))

        val noeud = compose.onNodeWithText("Résonance")
        val action = noeud.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Morceau précédent", action.label)
        action.action()

        assertEquals(listOf("précédent"), appels)
    }

    @Test
    fun `le suivant et le disque gardent leurs propres actions`() {
        afficher(PlayerUiState(track = track))

        compose.onNodeWithContentDescription("Morceau suivant").performClick()
        compose.onNodeWithContentDescription("Lecture").performClick()

        assertEquals(listOf("suivant", "lecture"), appels)
    }
}
