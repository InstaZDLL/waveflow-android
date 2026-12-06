package app.waveflow.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.waveflow.data.lyrics.LyricsResult
import app.waveflow.model.Lyrics
import app.waveflow.model.SyncedLine
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.TrackSource
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Les paroles dans le lecteur plein écran (`docs/paroles.md`, P11) : un appui
 * sur la pochette la remplace par les paroles, un autre la ramène ; l'en-tête
 * et le pied restent, et la zone garde une hauteur lisible où qu'elle aille.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class NowPlayingLyricsTest {

    @get:Rule
    val compose = createComposeRule()

    private val piste = PlayingTrack(
        mediaId = "remote:a",
        title = "Résonance",
        artist = "Bruit de Fond",
        album = "Écho",
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Remote,
    )

    /** L'état des paroles comme le ViewModel le tient : la bascule le change. */
    private var paroles by mutableStateOf(LyricsUiState(mediaId = "remote:a"))

    /** Ce que l'écran a dit de la présence de la zone des paroles, dans l'ordre. */
    private val enVue = mutableListOf<Boolean>()

    private fun afficher() {
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = PlayerUiState(track = piste, durationMs = 60_000L, queue = listOf(piste), queueIndex = 0),
                    lyrics = paroles,
                    actions = NowPlayingScreenTest.ACTIONS.copy(
                        onToggleLyrics = {
                            paroles = paroles.copy(
                                shown = !paroles.shown,
                                result = LyricsResult.Found(Lyrics.Synced(listOf(SyncedLine(1_000, "Une ligne")))),
                            )
                        },
                        onLyricsOnScreen = { enVue += it },
                    ),
                )
            }
        }
    }

    @Test
    fun `un appui sur la pochette la remplace par les paroles`() {
        afficher()

        compose.onNodeWithContentDescription("Pochette").performClick()

        compose.onNodeWithText("Une ligne").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pochette").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun `quand les paroles ont leur volet la pochette annonce qu'elle les cache`() {
        paroles = LyricsUiState(shown = true, mediaId = "remote:a")
        afficher()

        // Trois volets : la pochette reste à côté des paroles, et l'appui les masque.
        val appui = compose.onNodeWithContentDescription("Pochette").fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
        assertEquals("Masquer les paroles", appui.label)
    }

    @Test
    fun `revenir a la pochette depuis les paroles passe par la meme bascule`() {
        afficher()
        compose.onNodeWithContentDescription("Pochette").performClick()

        // L'appui hors d'une ligne est éprouvé dans `LyricsPaneTest` ; ici, que
        // la zone des paroles rende la main à la même bascule que la pochette.
        val retour = compose.onNode(porteLAction(RETOUR)).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .single { it.label == RETOUR }
        compose.runOnIdle { retour.action() }

        compose.onNodeWithContentDescription("Pochette").assertIsDisplayed()
        compose.onNodeWithText("Une ligne").assertDoesNotExist()
    }

    private fun porteLAction(libelle: String) = SemanticsMatcher("porte l'action « $libelle »") { noeud ->
        noeud.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == libelle }
    }

    @Test
    fun `l'en-tete et le pied restent avec les paroles`() {
        afficher()
        compose.onNodeWithContentDescription("Pochette").performClick()

        compose.onNodeWithContentDescription("Réduire le lecteur").assertIsDisplayed()
        compose.onNodeWithContentDescription("Plus d'options de lecture").assertIsDisplayed()
        compose.onNodeWithContentDescription("Masquer les paroles").assertIsDisplayed()
        compose.onNodeWithContentDescription("Voir la file — 0 morceau ensuite").assertIsDisplayed()
        assertEquals(true, paroles.shown)
        assertEquals(listOf(true), enVue)
    }

    @Test
    @Config(qualifiers = "w320dp-h420dp-xhdpi", fontScale = 2f)
    fun `les paroles gardent une hauteur lisible quand les details prennent l'ecran`() {
        paroles = LyricsUiState(shown = true, mediaId = null)
        afficher()

        // La zone des paroles elle-même : sans plancher, elle recevait ce que
        // les détails laissaient — ici presque rien.
        val zone = compose.onNodeWithTag(LYRICS_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("${zone.bottom - zone.top}", zone.bottom - zone.top >= LYRICS_MIN - 1.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi", fontScale = 2f)
    fun `les paroles restent cherchees quand leur zone change de place`() {
        var hauteur by mutableStateOf(800.dp)
        paroles = LyricsUiState(shown = true, mediaId = null)
        compose.setContent {
            WaveFlowTheme {
                Box(Modifier.height(hauteur)) {
                    NowPlayingScreen(
                        state = PlayerUiState(
                            track = piste,
                            durationMs = 60_000L,
                            queue = listOf(piste),
                            queueIndex = 0,
                        ),
                        lyrics = paroles,
                        actions = NowPlayingScreenTest.ACTIONS.copy(onLyricsOnScreen = { enVue += it }),
                    )
                }
            }
        }
        compose.waitForIdle()

        // La place se réduit : les paroles passent dans la colonne qui défile.
        hauteur = 380.dp
        compose.waitForIdle()

        // Toujours en vue, pas même un instant hors de vue pendant le déplacement :
        // un retrait passager suffirait à abandonner la recherche.
        assertTrue("$enVue", enVue.isNotEmpty() && enVue.all { it })
    }

    private companion object {
        const val RETOUR = "Revenir à la pochette"
    }
}
