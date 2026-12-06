package app.waveflow.prototype

import android.net.Uri
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Timeline
import app.waveflow.data.lyrics.LyricsResult
import app.waveflow.model.Lyrics
import app.waveflow.model.SearchResults
import app.waveflow.model.Song
import app.waveflow.model.SyncedLine
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.ui.home.SuggestionBand
import app.waveflow.ui.player.LyricsUiState
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La troisième version de Pocket : l'ordre réel de lecture, la file, les
 * paroles, les états de l'accueil, la pochette de secours et la recherche.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PocketV3Test {

    @get:Rule
    val compose = createComposeRule()

    // --- L'ordre de lecture -------------------------------------------------

    @Test
    fun `l'ordre de lecture suit le tirage de l'aleatoire`() {
        val tirage = OrdreTire(intArrayOf(3, 0, 4, 1, 2))

        assertEquals(listOf(3, 0, 4, 1, 2), playOrderOf(tirage, shuffle = true))
        assertEquals(listOf(0, 1, 2, 3, 4), playOrderOf(tirage, shuffle = false))
        assertEquals(emptyList<Int>(), playOrderOf(Timeline.EMPTY, shuffle = true))
    }

    // --- La tablette ---------------------------------------------------------

    @Test
    fun `le panneau masque reste possible, et le rail peut le rouvrir`() {
        assertEquals(true to true, playbackPanel(1280.dp, 800.dp, hasTrack = true, hidden = false))
        assertEquals(true to false, playbackPanel(1280.dp, 800.dp, hasTrack = true, hidden = true))
        assertEquals(false to false, playbackPanel(1280.dp, 800.dp, hasTrack = false, hidden = false))
        assertEquals(false to false, playbackPanel(800.dp, 1280.dp, hasTrack = true, hidden = false))
    }

    @Test
    fun `le lecteur qui se retire tard ne cache pas les paroles du panneau`() {
        val signaux = mutableListOf<Boolean>()
        val vues = LyricsVisibility { signaux += it }

        vues.set(LyricsVisibility.LECTEUR, true)
        // Le lecteur se referme : le panneau se montre avant que le lecteur,
        // à la fin de son animation, ne se retire.
        vues.set(LyricsVisibility.PANNEAU, true)
        vues.set(LyricsVisibility.LECTEUR, false)
        assertEquals(listOf(true), signaux)

        vues.set(LyricsVisibility.PANNEAU, false)
        assertEquals(listOf(true, false), signaux)
    }

    // --- Les corrections finales -----------------------------------------------

    @Test
    fun `le libelle du lecteur dit l'etat reel`() {
        val piste = file[0]
        val seul = PlayerUiState(track = piste, queue = listOf(piste), queueIndex = 0, durationMs = 200_000L)

        assertEquals("EN LECTURE", playbackLabel(seul.copy(isPlaying = true), null))
        assertEquals("EN PAUSE", playbackLabel(seul.copy(positionMs = 30_000L), null))
        assertEquals("TERMINÉ", playbackLabel(seul.copy(positionMs = 200_000L, isEnded = true), null))
        // Mis en pause dans sa dernière seconde, le lecteur n'est pas au bout.
        assertEquals("EN PAUSE", playbackLabel(seul.copy(positionMs = 199_500L), null))
    }

    @Test
    fun `en aleatoire sans tirage valide la fin ne se conclut pas`() {
        // Le dernier de la file, joué jusqu'au bout, en aléatoire.
        val bout = PlayerUiState(
            track = file[2],
            queue = file.take(3),
            queueIndex = 2,
            shuffleEnabled = true,
            positionMs = 200_000L,
            durationMs = 200_000L,
            isEnded = true,
        )

        // Sans tirage, ou avec un tirage qui ne décrit plus la file : en pause.
        assertEquals("EN PAUSE", playbackLabel(bout, null))
        assertEquals("EN PAUSE", playbackLabel(bout, listOf(2, 0)))
        // Le tirage dit qu'il reste deux morceaux après lui : en pause aussi.
        assertEquals("EN PAUSE", playbackLabel(bout, listOf(2, 0, 1)))
        // Le tirage le met en dernier : terminé.
        assertEquals("TERMINÉ", playbackLabel(bout, listOf(0, 1, 2)))
        // Dans l'ordre de la file, la fin se conclut sans tirage.
        assertEquals("TERMINÉ", playbackLabel(bout.copy(shuffleEnabled = false), null))
    }

    @Test
    fun `un tirage qui sort de la file cede a l'ordre de la file`() {
        val etat = PlayerUiState(track = file[0], queue = file.take(2), queueIndex = 0)

        assertEquals(null, validPlayOrder(etat, listOf(0, 5)))
        assertEquals(QueueSections(emptyList(), 0, listOf(1)), queueSections(etat, listOf(0, 5)))
        // Un tirage valide passe tel quel.
        assertEquals(QueueSections(listOf(1), 0, emptyList()), queueSections(etat, listOf(1, 0)))
    }

    @Test
    fun `la fin de la file dit ce qui vient selon la repetition`() {
        assertEquals("Fin de la file.", queueEndNote(RepeatMode.Off))
        assertEquals("La file reprend ensuite au début.", queueEndNote(RepeatMode.All))
        assertEquals("Ce titre se répète ensuite.", queueEndNote(RepeatMode.One))
    }

    @Test
    fun `au bout de la file en repetition d'un titre la file ne dit pas sa fin`() {
        compose.setContent {
            WaveFlowTheme {
                PocketTheme(dark = true) {
                    PocketQueue(
                        state = PlayerUiState(
                            track = file[0],
                            queue = file.take(1),
                            queueIndex = 0,
                            repeatMode = RepeatMode.One,
                        ),
                        order = null,
                        actions = PocketNowPlayingTest.ACTIONS,
                    )
                }
            }
        }

        compose.onNodeWithText("Ce titre se répète ensuite.").assertExists()
        compose.onAllNodesWithText("Fin de la file.").assertCountEquals(0)
    }

    @Test
    fun `un titre seul en repetition de la file est son propre suivant`() {
        val seul = PlayerUiState(track = file[0], queue = file.take(1), queueIndex = 0)

        assertEquals(0, nextUp(seul.copy(repeatMode = RepeatMode.All), queueSections(seul, null)))
        // La répétition d'un titre ne nomme toujours pas de suivant, ni la file sans répétition.
        assertEquals(null, nextUp(seul.copy(repeatMode = RepeatMode.One), queueSections(seul, null)))
        assertEquals(null, nextUp(seul, queueSections(seul, null)))
        // Une file vide n'a rien à suivre.
        val vide = PlayerUiState(repeatMode = RepeatMode.All)
        assertEquals(null, nextUp(vide, queueSections(vide, null)))
    }

    @Test
    fun `le temps restant n'est jamais moins zero`() {
        assertEquals("−1:07", remainingTimeLabel(durationMs = 127_000L, positionMs = 60_000L))
        assertEquals("0:00", remainingTimeLabel(durationMs = 200_000L, positionMs = 199_400L))
        assertEquals("0:00", remainingTimeLabel(durationMs = 200_000L, positionMs = 200_000L))
    }

    @Test
    fun `la ligne tout juste chantee reste plus lisible que les anciennes`() {
        val voisine = lyricLineAlpha(index = 3, sung = 4, browsing = false)
        val ancienne = lyricLineAlpha(index = 1, sung = 4, browsing = false)
        assertTrue(voisine > ancienne)
        // La suivante reste la plus lisible après la chantée.
        assertTrue(lyricLineAlpha(index = 5, sung = 4, browsing = false) > voisine)
    }

    // --- La file ------------------------------------------------------------

    @Test
    fun `tenue au bord de la liste la ligne glissee la fait defiler, et part en un seul deplacement`() {
        val longue = List(30) { i ->
            PlayingTrack(
                mediaId = "l$i",
                title = "T%02d".format(i),
                artist = "Artiste",
                album = "Album",
                artworkUri = null,
                localSongId = i.toLong(),
                source = TrackSource.Local,
            )
        }
        val deplacements = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            WaveFlowTheme {
                PocketTheme(dark = true) {
                    PocketQueue(
                        state = PlayerUiState(track = longue[0], queue = longue, queueIndex = 0),
                        order = null,
                        actions = PocketNowPlayingTest.ACTIONS.copy(onMoveQueueItem = { de, vers ->
                            deplacements +=
                                de to vers
                        }),
                        modifier = Modifier.height(QUEUE_TEST_HEIGHT),
                    )
                }
            }
        }

        val ligne = compose.onNodeWithText("T02")
        val bas = QUEUE_TEST_HEIGHT.value * compose.density.density
        ligne.performTouchInput {
            down(Offset(width - 24.dp.toPx(), height / 2f))
            // Jusqu'au pied de la liste, par petits pas, comme un doigt.
            val pas = (bas - visibleSize.height) / 40f
            repeat(40) { moveBy(Offset(0f, pas)) }
        }
        // Le doigt reste au bord : la liste défile d'elle-même, jusqu'au bout.
        compose.mainClock.advanceTimeBy(6_000L)
        ligne.performTouchInput { up() }
        compose.waitForIdle()

        assertEquals("$deplacements", 1, deplacements.size)
        val (de, vers) = deplacements.single()
        assertEquals(2, de)
        // Bien au-delà des quelques lignes visibles au départ.
        assertTrue("$vers", vers >= 12)
    }

    @Test
    fun `une ligne de file garde sa cle quand elle change de place`() {
        val a = file[0]
        val b = file[1]
        assertEquals(listOf("m0#0", "m1#0", "m0#1"), queueKeys(listOf(a, b, a)))
        // Déplacé, chaque morceau garde la sienne ; seules les occurrences d'un même
        // morceau se renumérotent dans leur ordre.
        assertEquals(listOf("m1#0", "m0#0"), queueKeys(listOf(b, a)))
    }

    @Test
    fun `la suggestion chargee dit le meme etat que la carte`() {
        val bande = SuggestionBand(morceau(7L), SorteDeSuggestion.JamaisEcoutee, "Jamais écouté", null)
        val piste = file[0].copy(localSongId = 7L)
        val base = PlayerUiState(track = piste, queue = listOf(piste), queueIndex = 0, durationMs = 200_000L)
        for (etat in listOf(
            base.copy(isBuffering = true),
            base.copy(positionMs = 200_000L, isEnded = true),
            base.copy(positionMs = 5_000L),
        )) {
            assertEquals(
                listeningKicker(etat, null),
                suggestionLine(bande, etat, emptySet())?.uppercase(java.util.Locale.FRENCH),
            )
        }
    }

    @Test
    fun `une ligne glissee prend sa nouvelle place`() {
        assertEquals(listOf(2, 0, 1), listOf(0, 1, 2).moved(2, 0))
        assertEquals(listOf(1, 2, 0), listOf(0, 1, 2).moved(0, 5))
    }

    @Test
    fun `a suivre dit ce que l'aleatoire et la repetition changent`() {
        assertEquals("3 morceaux", upcomingNote(PlayerUiState(), 3))
        assertEquals("1 morceau · ordre aléatoire", upcomingNote(PlayerUiState(shuffleEnabled = true), 1))
        assertEquals("0 morceau · ce titre se répète", upcomingNote(PlayerUiState(repeatMode = RepeatMode.One), 0))
        assertEquals("2 morceaux · puis la file reprend", upcomingNote(PlayerUiState(repeatMode = RepeatMode.All), 2))
    }

    @Test
    fun `la file separe precedents, en cours et a suivre`() {
        afficherFile(PlayerUiState(track = file[2], queue = file, queueIndex = 2))

        compose.onNodeWithText("PRÉCÉDENTS · 2").assertExists()
        compose.onNodeWithText("EN COURS").assertExists()
        compose.onNodeWithText("À SUIVRE").assertExists()
        // Précédents : repliés, ils ne s'affichent qu'à la demande.
        compose.onAllNodesWithText("Alpha").assertCountEquals(0)
        compose.onNodeWithText("PRÉCÉDENTS · 2").performClick()
        compose.onNodeWithText("Alpha").assertExists()
    }

    @Test
    fun `hors aleatoire une ligne a suivre se deplace par une action accessible`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficherFile(
            PlayerUiState(track = file[0], queue = file, queueIndex = 0),
            onMove = { de, vers -> deplacements += de to vers },
        )

        // La première ligne à suivre (Bravo, rang 1) descend d'un cran.
        val noeud = compose.onAllNodes(actionNommee("Descendre"))[0]
        val action = noeud.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Descendre" }
        compose.runOnIdle { action.action() }

        assertEquals(listOf(1 to 2), deplacements)
    }

    @Test
    fun `en aleatoire la file ne se reorganise pas`() {
        afficherFile(PlayerUiState(track = file[0], queue = file, queueIndex = 0, shuffleEnabled = true))

        compose.onAllNodes(actionNommee("Descendre")).assertCountEquals(0)
        compose.onAllNodes(actionNommee("Monter")).assertCountEquals(0)
        // Retirer reste possible.
        assertTrue(compose.onAllNodes(actionNommee("Retirer de la file")).fetchSemanticsNodes().isNotEmpty())
    }

    // --- Les paroles --------------------------------------------------------

    @Test
    fun `la ligne chantee est pleine, les passees plus effacees que les suivantes`() {
        assertEquals(1f, lyricLineAlpha(index = 4, sung = 4, browsing = false), 0f)
        val passee = lyricLineAlpha(index = 3, sung = 4, browsing = false)
        val suivante = lyricLineAlpha(index = 5, sung = 4, browsing = false)
        assertTrue(passee < suivante)
        assertTrue(lyricLineAlpha(index = 9, sung = 4, browsing = false) < suivante)
        // Avant la première ligne, toutes sont à venir.
        assertTrue(lyricLineAlpha(index = 0, sung = -1, browsing = false) > passee)
    }

    @Test
    fun `le debut de la ligne suivante est celui que les paroles attendent`() {
        val lignes = listOf(SyncedLine(0L, "a"), SyncedLine(10_000L, "b"), SyncedLine(20_000L, "c"))

        assertEquals(10_000L, nextLineStartMs(lignes, 4_000L))
        // Pile au début d'une ligne : c'est la suivante qu'on attend.
        assertEquals(20_000L, nextLineStartMs(lignes, 10_000L))
        assertEquals(null, nextLineStartMs(lignes, 25_000L))
    }

    @Test
    fun `l'avancement du sillage est la position sur la duree, bornee`() {
        assertEquals(0.5f, playbackProgress(50_000L, 100_000L), 0f)
        assertEquals(1f, playbackProgress(120_000L, 100_000L), 0f)
        assertEquals(0f, playbackProgress(5_000L, 0L), 0f)
    }

    @Test
    fun `les paroles synchronisees montrent la ligne chantee`() {
        val lignes =
            listOf(SyncedLine(0L, "Première"), SyncedLine(10_000L, "Deuxième"), SyncedLine(20_000L, "Troisième"))
        afficherParoles(
            LyricsUiState(shown = true, mediaId = "m", result = LyricsResult.Found(Lyrics.Synced(lignes))),
            12_000L,
        )

        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assertExists()
            .fetchSemanticsNode()
            .let { assertEquals("Deuxième", it.config[SemanticsProperties.Text].joinToString()) }
    }

    @Test
    fun `sans paroles l'ecran dit ou les poser, sans action inventee`() {
        afficherParoles(LyricsUiState(shown = true, mediaId = "m", result = LyricsResult.None), 0L)

        compose.onNodeWithText("Pas de paroles pour ce morceau.").assertExists()
        compose.onNodeWithText(missingLyricsDetail(TrackSource.Local)).assertExists()
        compose.onNodeWithText("Revenir à la pochette").assertExists()
        compose.onAllNodesWithText("Importer", substring = true).assertCountEquals(0)
    }

    // --- L'accueil ----------------------------------------------------------

    @Test
    fun `la carte de lecture dit l'etat reel`() {
        val piste = file[0]
        val seul = PlayerUiState(track = piste, queue = listOf(piste), queueIndex = 0, durationMs = 200_000L)

        assertEquals("EN ÉCOUTE", listeningKicker(seul.copy(isPlaying = true), null))
        assertEquals("EN PAUSE", listeningKicker(seul.copy(positionMs = 30_000L), null))
        assertEquals("ÉCOUTE TERMINÉE", listeningKicker(seul.copy(positionMs = 200_000L, isEnded = true), null))
        // Mis en pause dans sa dernière seconde, le lecteur n'est pas au bout.
        assertEquals("EN PAUSE", listeningKicker(seul.copy(positionMs = 199_500L), null))
        // Au bout, mais la file reboucle : en pause, pas terminée.
        assertEquals(
            "EN PAUSE",
            listeningKicker(seul.copy(positionMs = 200_000L, isEnded = true, repeatMode = RepeatMode.All), null),
        )
    }

    @Test
    fun `une file videe n'est pas une ecoute terminee`() {
        // Retirer le dernier morceau laisse le lecteur à l'arrêt, comme une
        // fin : la règle de l'app ne conclut pas sur une file vide.
        val piste = file[0]
        val vide = PlayerUiState(durationMs = 200_000L, positionMs = 200_000L, isEnded = true)

        assertEquals("EN PAUSE", listeningKicker(vide, null))
        assertEquals(
            "ÉCOUTE TERMINÉE",
            listeningKicker(vide.copy(track = piste, queue = listOf(piste), queueIndex = 0), null),
        )
    }

    @Test
    fun `une suggestion ecoutee ne se dit plus jamais ecoutee`() {
        val bande = SuggestionBand(morceau(7L), SorteDeSuggestion.JamaisEcoutee, "Jamais écouté", null)

        assertEquals("Écouté récemment", suggestionLine(bande, PlayerUiState(), recentIds = setOf(7L)))
        assertEquals("Jamais écouté", suggestionLine(bande, PlayerUiState(), recentIds = emptySet()))
        val chargee = PlayerUiState(track = file[0].copy(localSongId = 7L))
        assertEquals("En pause", suggestionLine(bande, chargee, recentIds = emptySet()))
        assertEquals("En écoute", suggestionLine(bande, chargee.copy(isPlaying = true), recentIds = emptySet()))
    }

    // --- La pochette de secours et les comptes --------------------------------

    @Test
    fun `l'onde de la pochette de secours reste dans la pochette`() {
        val bornes = android.graphics.RectF()
        fallbackWavePath(200f, 200f).asAndroidPath().computeBounds(bornes, true)

        assertTrue(bornes.left >= 0f && bornes.right <= 200f)
        assertTrue(bornes.top >= 0f && bornes.bottom <= 200f)
        assertFalse(bornes.isEmpty)
    }

    @Test
    fun `les comptes suivent le pluriel francais`() {
        assertEquals("0 morceau", countOf(0, "morceau", "morceaux"))
        assertEquals("1 morceau", countOf(1, "morceau", "morceaux"))
        assertEquals("2 morceaux", countOf(2, "morceau", "morceaux"))
    }

    // --- La recherche -------------------------------------------------------

    @Test
    fun `la recherche dit quoi chercher, puis ce qu'elle a trouve`() {
        var etat by mutableStateOf(PocketSearchState())
        compose.setContent {
            WaveFlowTheme {
                PocketTheme(dark = true) {
                    PocketSearch(search = etat, player = PlayerUiState(), actions = BIBLIOTHEQUE)
                }
            }
        }
        compose.onNodeWithText("Cherchez un titre, un album ou un artiste.").assertExists()

        etat = PocketSearchState(query = "zzz")
        compose.onNodeWithText("Aucun résultat pour « zzz ».").assertExists()

        etat = PocketSearchState(query = "cat", results = SearchResults(songs = listOf(morceau(1L))))
        compose.onNodeWithText("Titres · 1").assertExists()
        compose.onNodeWithText("Cat's Cradle").assertExists()
    }

    // --- Outils ---------------------------------------------------------------

    private val file = listOf("Alpha", "Bravo", "Charlie", "Delta").mapIndexed { i, titre ->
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

    private fun afficherFile(state: PlayerUiState, onMove: (Int, Int) -> Unit = { _, _ -> }) {
        compose.setContent {
            WaveFlowTheme {
                PocketTheme(dark = true) {
                    PocketQueue(
                        state = state,
                        order = null,
                        actions = PocketNowPlayingTest.ACTIONS.copy(onMoveQueueItem = onMove),
                    )
                }
            }
        }
    }

    private fun afficherParoles(lyrics: LyricsUiState, positionMs: Long) {
        compose.setContent {
            WaveFlowTheme {
                PocketTheme(dark = true) {
                    PocketLyrics(
                        state = lyrics,
                        trackKey = "m",
                        source = TrackSource.Local,
                        positionMs = positionMs,
                        playing = false,
                        playbackSpeed = 1f,
                        onSeek = {},
                        onHide = {},
                        onRetry = {},
                    )
                }
            }
        }
    }

    private fun actionNommee(label: String) = SemanticsMatcher("action « $label »") { noeud ->
        noeud.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == label } == true
    }

    private fun morceau(id: Long) = Song(
        id = id,
        uri = Uri.parse("content://media/$id"),
        title = "Cat's Cradle",
        artist = "Purrple Cat",
        artistId = 2L,
        album = "Morning Coffee",
        albumId = 7L,
        durationMs = 187_000L,
        artworkUri = null,
    )

    /** Un tirage aléatoire fixé : l'ordre de lecture que le lecteur aurait tiré. */
    private class OrdreTire(private val ordre: IntArray) : Timeline() {
        override fun getWindowCount() = ordre.size
        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long) = window
        override fun getPeriodCount() = ordre.size
        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean) = period
        override fun getIndexOfPeriod(uid: Any) = C.INDEX_UNSET
        override fun getUidOfPeriod(periodIndex: Int): Any = periodIndex
        override fun getFirstWindowIndex(shuffleModeEnabled: Boolean) = if (shuffleModeEnabled) ordre.first() else 0
        override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int {
            val suite = if (shuffleModeEnabled) ordre.toList() else ordre.indices.toList()
            val ici = suite.indexOf(windowIndex)
            return if (ici + 1 < suite.size) suite[ici + 1] else C.INDEX_UNSET
        }
    }

    private companion object {
        val BIBLIOTHEQUE = LibraryActions(
            onPlay = { _, _ -> },
            onOpenAlbum = {},
            onOpenArtist = {},
            onOpenPlaylist = {},
            rowMenu = { emptyList() },
        )
    }
}

private val QUEUE_TEST_HEIGHT = 400.dp
