package app.waveflow.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
 *
 * Les gestes sont ceux du prototype : un balayage vers le haut ouvre le
 * lecteur, un balayage horizontal change de morceau, au-delà de 48 dp.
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
    fun `un chargement qui va jouer propose la pause, et le dit`() {
        // Le son n'est pas encore là, mais la lecture est demandée : le bouton
        // la retire, et TalkBack l'annonce ainsi.
        afficher(
            PlayerUiState(track = track, isBuffering = true, playWhenReady = true, showsPlay = false),
        )

        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
            .assert(
                SemanticsMatcher("l'action se dit « Mettre en pause »") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Mettre en pause"
                },
            )
    }

    @Test
    fun `une lecture en cours montre la pause et non l'attente`() {
        afficher(PlayerUiState(track = track, isPlaying = true, playWhenReady = true, showsPlay = false))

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

    /**
     * Pose le doigt au centre du mini-lecteur et le déplace de [dx], [dy] en
     * dix pas, sans le lever. Un `detectDragGestures` ne compte qu'au-delà de
     * la marge du toucher (quelques dp) : la distance comptée est un peu plus
     * courte que le geste.
     */
    private fun poserEtGlisser(dx: Dp, dy: Dp) {
        compose.onNodeWithTag(MINI).performTouchInput {
            down(center)
            repeat(PAS) { moveBy(Offset(dx.toPx() / PAS, dy.toPx() / PAS)) }
        }
    }

    private fun lever() {
        compose.onNodeWithTag(MINI).performTouchInput { up() }
    }

    private fun glisser(dx: Dp, dy: Dp) {
        poserEtGlisser(dx, dy)
        lever()
    }

    private fun afficherPourLesGestes() {
        compose.setContent {
            WaveFlowTheme {
                MiniPlayer(state = PlayerUiState(track = track), actions = actions, modifier = Modifier.testTag(MINI))
            }
        }
    }

    @Test
    fun `glisser vers le haut ouvre le lecteur`() {
        afficherPourLesGestes()

        glisser(dx = 0.dp, dy = -GESTE)

        assertEquals(listOf("ouvrir"), appels)
    }

    @Test
    fun `glisser vers la gauche passe au morceau suivant`() {
        afficherPourLesGestes()

        glisser(dx = -GESTE, dy = 0.dp)

        assertEquals(listOf("suivant"), appels)
    }

    @Test
    fun `glisser vers la droite revient au morceau precedent`() {
        afficherPourLesGestes()

        glisser(dx = GESTE, dy = 0.dp)

        assertEquals(listOf("précédent"), appels)
    }

    @Test
    fun `un glissement plus court que le seuil ne fait rien`() {
        afficherPourLesGestes()

        // 40 dp de geste, moins que les 48 du seuil : ni ouvrir, ni changer de
        // morceau, ni l'appui, que le glissement a annulé.
        glisser(dx = 0.dp, dy = (-40).dp)
        glisser(dx = (-40).dp, dy = 0.dp)

        assertEquals(emptyList<String>(), appels)
    }

    @Test
    fun `un geste commence sur un morceau ne finit pas dans le suivant`() {
        var etat by mutableStateOf(PlayerUiState(track = track, queueIndex = 0))
        compose.setContent {
            WaveFlowTheme { MiniPlayer(state = etat, actions = actions, modifier = Modifier.testTag(MINI)) }
        }

        poserEtGlisser(dx = -GESTE, dy = 0.dp)
        // Le morceau change sous le doigt (la fin du précédent, une commande
        // depuis la notification) : le geste en cours appartenait à l'autre.
        etat = PlayerUiState(track = track.copy(mediaId = "remote:b", title = "Écume"), queueIndex = 1)
        compose.waitForIdle()
        lever()

        assertEquals(emptyList<String>(), appels)
    }

    @Test
    fun `un balayage ne saute pas le second passage du meme titre, mais survit a un tic`() {
        // Le même titre deux fois de suite dans la file.
        var etat by mutableStateOf(PlayerUiState(track = track, queue = listOf(track, track), queueIndex = 0))
        compose.setContent {
            WaveFlowTheme { MiniPlayer(state = etat, actions = actions, modifier = Modifier.testTag(MINI)) }
        }

        // Un tic de position pendant le geste : il aboutit.
        poserEtGlisser(dx = -GESTE, dy = 0.dp)
        etat = etat.copy(positionMs = 30_500L)
        compose.waitForIdle()
        lever()
        assertEquals(listOf("suivant"), appels)

        // Le second passage arrive sous le doigt : le balayage s'annule.
        poserEtGlisser(dx = -GESTE, dy = 0.dp)
        etat = etat.copy(queueIndex = 1, positionMs = 0L)
        compose.waitForIdle()
        lever()
        assertEquals(listOf("suivant"), appels)
    }

    @Test
    fun `le suivant et le disque gardent leurs propres actions`() {
        afficher(PlayerUiState(track = track))

        compose.onNodeWithContentDescription("Morceau suivant").performClick()
        compose.onNodeWithContentDescription("Lecture").performClick()

        assertEquals(listOf("suivant", "lecture"), appels)
    }

    private companion object {
        const val MINI = "mini-lecteur"
        const val PAS = 10

        /** Un geste franc, bien au-delà du seuil de 48 dp. */
        val GESTE = 120.dp
    }
}
