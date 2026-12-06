package app.waveflow.ui.navigation

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.waveflow.playback.AbLoopState
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import app.waveflow.ui.player.LyricsUiState
import app.waveflow.ui.player.NowPlayingActions
import app.waveflow.ui.player.NowPlayingScreenTest
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Le panneau de lecture des fenêtres étendues : la suite de la file dans
 * l'ordre réel de lecture, « Tout voir » qui ouvre la file entière, et les
 * paroles, qui gardent leur hauteur quand le panneau est bas et ne se
 * cherchent que tant qu'il les montre.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class PlaybackPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val file = listOf("Alpha", "Bravo", "Charlie").mapIndexed { i, titre ->
        PlayingTrack(
            mediaId = "m$i",
            title = titre,
            artist = "Artiste",
            album = "Album",
            artworkUri = null,
            localSongId = i.toLong(),
            source = TrackSource.Local,
        )
    }

    private fun etat(index: Int, ordre: List<Int> = file.indices.toList()) =
        PlayerUiState(track = file[index], queue = file, playOrder = ordre, queueIndex = index, durationMs = 200_000L)

    private fun afficher(
        state: PlayerUiState,
        lyrics: LyricsUiState = LyricsUiState(),
        actions: NowPlayingActions = NowPlayingScreenTest.ACTIONS,
        onOpenQueue: () -> Unit = {},
    ) {
        compose.setContent {
            WaveFlowTheme {
                PlaybackPanel(
                    state = state,
                    actions = actions,
                    lyrics = lyrics,
                    onExpand = {},
                    onOpenQueue = onOpenQueue,
                    onHide = {},
                    modifier = Modifier.width(PLAYBACK_PANEL_WIDTH),
                )
            }
        }
    }

    @Test
    fun `le sillage du panneau dit les bornes de la boucle`() {
        // Sans pastille dans le panneau, le sillage est seul à pouvoir la dire.
        afficher(etat(0).copy(positionMs = 30_000L, abLoop = AbLoopState.Armed("m0", 12_000L, 27_000L)))

        compose.onNodeWithContentDescription("Position dans le morceau").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "0:30 sur 3:20, boucle A-B : de 0:12 à 0:27",
            ),
        )
    }

    @Test
    fun `dans l'ordre de la file le panneau montre la suite`() {
        afficher(etat(index = 1))

        compose.onNodeWithText("À SUIVRE").assertExists()
        compose.onNodeWithText("Charlie").assertExists()
        // Ce qui est déjà passé n'est pas « à suivre ».
        compose.onAllNodesWithText("Alpha").assertCountEquals(0)
    }

    @Test
    fun `en aleatoire le panneau montre la suite que le lecteur a tiree`() {
        var joue = -1
        // Le lecteur a tiré Charlie, Bravo, Alpha : après Bravo, Alpha.
        afficher(
            etat(index = 1, ordre = listOf(2, 1, 0)).copy(shuffleEnabled = true),
            actions = NowPlayingScreenTest.ACTIONS.copy(onPlayQueueItem = { joue = it }),
        )

        // Charlie, qui précède le morceau courant dans cet ordre, n'est plus à suivre…
        compose.onAllNodesWithText("Charlie").assertCountEquals(0)
        // … Alpha, le premier de la liste, l'est, et un appui le lance à sa vraie place.
        compose.onNodeWithText("Alpha").performClick()
        assertEquals(0, joue)
    }

    @Test
    fun `au bout de la file en repetition d'un titre le panneau ne dit pas sa fin`() {
        afficher(etat(index = 2).copy(repeatMode = RepeatMode.One))

        compose.onNodeWithText("Ce titre se répète ensuite.").assertExists()
        compose.onAllNodesWithText("Fin de la file.").assertCountEquals(0)
    }

    @Test
    fun `tout voir ouvre la file entiere`() {
        var ouvertures = 0
        afficher(etat(index = 0), onOpenQueue = { ouvertures++ })

        compose.onNodeWithText("Tout voir").performClick()

        assertEquals(1, ouvertures)
    }

    @Test
    fun `les paroles du panneau se signalent tant qu'il les montre`() {
        val signaux = mutableListOf<Boolean>()
        var paroles by mutableStateOf(LyricsUiState(shown = true, mediaId = null))
        compose.setContent {
            WaveFlowTheme {
                PlaybackPanel(
                    state = etat(index = 0),
                    actions = NowPlayingScreenTest.ACTIONS.copy(onLyricsOnScreen = { signaux += it }),
                    lyrics = paroles,
                    onExpand = {},
                    onOpenQueue = {},
                    onHide = {},
                    modifier = Modifier.width(PLAYBACK_PANEL_WIDTH),
                )
            }
        }
        compose.waitForIdle()
        assertEquals(listOf(true), signaux)

        // « À suivre » reprend la place : les paroles quittent l'écran.
        paroles = paroles.copy(shown = false)
        compose.waitForIdle()
        assertEquals(listOf(true, false), signaux)
    }

    @Test
    @Config(qualifiers = "w1280dp-h480dp-xhdpi", fontScale = 2f)
    fun `dans un panneau bas les commandes defilent sans ecraser les paroles`() {
        afficher(etat(index = 1), lyrics = LyricsUiState(shown = true, mediaId = null))

        val paroles = compose.onNode(
            SemanticsMatcher("les paroles") { noeud ->
                noeud.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any {
                    it.label == "Revenir à la pochette"
                }
            },
        ).getUnclippedBoundsInRoot()
        assertTrue("$paroles", paroles.bottom - paroles.top >= PANEL_LYRICS_MIN)
        // Ce qui ne tient plus au-dessus des paroles s'atteint en défilant.
        val repetition = compose.onNodeWithContentDescription("Répétition").performScrollTo().getUnclippedBoundsInRoot()
        assertTrue("$repetition", repetition.bottom - repetition.top > 0.dp)
    }

    @Test
    fun `dans une fenetre basse la pochette du panneau cede la hauteur aux commandes`() {
        assertEquals(360.dp, panelCoverSide(width = 360.dp, height = 900.dp))
        assertEquals(220.dp, panelCoverSide(width = 360.dp, height = 600.dp))
        assertEquals(96.dp, panelCoverSide(width = 360.dp, height = 300.dp))
    }
}
