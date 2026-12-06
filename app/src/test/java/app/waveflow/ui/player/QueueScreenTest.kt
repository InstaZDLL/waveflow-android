package app.waveflow.ui.player

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * La file en trois parties — précédents repliés, en cours, à suivre —, dans
 * l'ordre réel de lecture : ce qu'elle dit du morceau en cours, ce qu'elle
 * annonce de la suite, et comment on la réorganise, au doigt (un seul
 * \`moveMediaItem\`, au lâcher) ou au lecteur d'écran.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class QueueScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val file = listOf("Alpha", "Bravo", "Charlie", "Delta").mapIndexed { i, titre -> piste("m$i", titre) }

    private fun piste(id: String, titre: String) = PlayingTrack(
        mediaId = id,
        title = titre,
        artist = "Bruit de Fond",
        album = "Album",
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Local,
    )

    private fun afficher(
        state: PlayerUiState,
        actions: NowPlayingActions = NowPlayingScreenTest.ACTIONS,
        modifier: Modifier = Modifier,
    ) {
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(state = state, actions = actions, modifier = modifier)
            }
        }
    }

    private fun etatAnnonce(valeur: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, valeur)

    private fun actionNommee(label: String) = SemanticsMatcher("action « $label »") { noeud ->
        noeud.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == label } == true
    }

    @Test
    fun `le morceau en cours s'annonce comme tel`() {
        afficher(
            PlayerUiState(
                track = file[1],
                queue = file,
                playOrder = file.indices.toList(),
                queueIndex = 1,
                isPlaying = true,
            ),
        )

        compose.onNodeWithText("Bravo").assert(etatAnnonce("En lecture"))
    }

    @Test
    fun `le morceau en cours dit le chargement et la fin, pas une pause`() {
        val etat = PlayerUiState(track = file[3], queue = file, playOrder = file.indices.toList(), queueIndex = 3)

        assertEquals(
            "En lecture",
            currentRowStatus(etat.copy(isBuffering = true, playWhenReady = true, showsPlay = false)),
        )
        // Un déplacement en pause charge sans rien jouer.
        assertEquals("En pause", currentRowStatus(etat.copy(isBuffering = true)))
        assertEquals("Écoute terminée", currentRowStatus(etat.copy(isEnded = true)))
        assertEquals("En pause", currentRowStatus(etat))
    }

    @Test
    fun `un menu ouvert sur un morceau precedent le suit quand la file change`() {
        val retraits = mutableListOf<Int>()
        var etat by mutableStateOf(
            PlayerUiState(track = file[3], queue = file, playOrder = file.indices.toList(), queueIndex = 3),
        )
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = {
                        retraits += it
                    }),
                )
            }
        }
        compose.onNodeWithText("PRÉCÉDENTS · 3").performClick()
        compose.onNodeWithText("Bravo").performTouchInput { longClick() }

        // Un autre contrôleur retire Alpha : Bravo passe au rang 0, et Charlie
        // prend le rang 1 où était Bravo.
        val reste = file.drop(1)
        etat = PlayerUiState(track = file[3], queue = reste, playOrder = reste.indices.toList(), queueIndex = 2)
        compose.waitForIdle()
        compose.onNodeWithText("Retirer de la file").performClick()

        assertEquals(listOf(0), retraits)
    }

    @Test
    fun `seul dans sa file le morceau en cours s'en retire par une action accessible`() {
        val retraits = mutableListOf<Int>()
        val seul = file.take(1)
        afficher(
            PlayerUiState(track = seul[0], queue = seul, playOrder = listOf(0), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = { retraits += it }),
        )

        val ligne = compose.onNodeWithText("Alpha").fetchSemanticsNode()
        val actions = ligne.config[SemanticsActions.CustomActions]
        // Il se retire, mais ne se déplace pas : seul « À suivre » se réordonne.
        assertEquals(listOf("Retirer de la file"), actions.map { it.label })
        compose.runOnIdle { actions.single().action() }

        assertEquals(listOf(0), retraits)
    }

    @Test
    fun `un appui long sur le morceau en cours ouvre le menu qui le retire`() {
        val retraits = mutableListOf<Int>()
        afficher(
            PlayerUiState(track = file[1], queue = file, playOrder = file.indices.toList(), queueIndex = 1),
            NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = { retraits += it }),
        )

        compose.onNodeWithText("Bravo").performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").performClick()

        assertEquals(listOf(1), retraits)
    }

    @Test
    fun `le menu du morceau en cours se ferme quand le suivant commence`() {
        val retraits = mutableListOf<Int>()
        var etat by mutableStateOf(
            PlayerUiState(track = file[1], queue = file, playOrder = file.indices.toList(), queueIndex = 1),
        )
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = {
                        retraits += it
                    }),
                )
            }
        }
        compose.onNodeWithText("Bravo").performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").assertExists()

        // Bravo finit, Charlie commence : le menu ouvert pour Bravo ne retirerait
        // plus que Charlie.
        etat = etat.copy(track = file[2], queueIndex = 2)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()
        assertEquals(emptyList<Int>(), retraits)
    }

    /**
     * La file posée en mode clavier, où une ligne peut prendre le focus. L'appareil
     * quitte le mode tactile, comme à la première touche : le menu, une fenêtre à
     * part, s'ouvre alors lui aussi au clavier.
     */
    private fun afficherAuClavier(state: PlayerUiState, actions: NowPlayingActions) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        lateinit var modes: InputModeManager
        compose.setContent {
            modes = LocalInputModeManager.current
            WaveFlowTheme {
                PlayQueue(state = state, actions = actions)
            }
        }
        compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
    }

    @Test
    fun `au clavier la touche menu ouvre le menu d'une ligne a suivre, qui la retire`() {
        val retraits = mutableListOf<Int>()
        afficherAuClavier(
            PlayerUiState(track = file[0], queue = file, playOrder = file.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = { retraits += it }),
        )

        compose.onNodeWithText("Charlie").requestFocus()
        compose.onNodeWithText("Charlie").performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithText("Retirer de la file").performClick()

        assertEquals(listOf(2), retraits)
    }

    @Test
    fun `au clavier maj+f10 ouvre le menu du morceau en cours, qui le retire`() {
        val retraits = mutableListOf<Int>()
        afficherAuClavier(
            PlayerUiState(track = file[1], queue = file, playOrder = file.indices.toList(), queueIndex = 1),
            NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = { retraits += it }),
        )

        compose.onNodeWithText("Bravo").requestFocus()
        compose.onNodeWithText("Bravo").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        compose.onNodeWithText("Retirer de la file").performClick()

        assertEquals(listOf(1), retraits)
    }

    @Test
    fun `les cles d'un titre changent quand son nombre d'occurrences change, pas celles des autres`() {
        val (a, x, b) = Triple(file[0], file[2], file[3])
        val suivi = QueueKeyTracker()

        val avant = suivi.keysOf(listOf(a, x, x, b))
        assertEquals(listOf("m0#0", "m2#0", "m2#1", "m3#0"), avant)
        // Un X part : on ne sait pas lequel, aucun ne garde une clé d'avant.
        val apres = suivi.keysOf(listOf(a, x, b))
        assertEquals("m0#0", apres[0])
        assertEquals("m3#0", apres[2])
        assertTrue("$apres", apres[1] !in avant)
        // Une file égale (une timeline relue) garde ses clés.
        assertEquals(apres, suivi.keysOf(listOf(a, x, b).toList()))
    }

    @Test
    fun `un menu ouvert sur une occurrence a suivre se ferme quand un doublon est retire`() {
        val retraits = mutableListOf<Int>()
        val doublons = listOf(file[0], file[2], file[2], file[3])
        var etat by mutableStateOf(
            PlayerUiState(track = file[0], queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
        )
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = {
                        retraits += it
                    }),
                )
            }
        }
        compose.onAllNodesWithText("Charlie")[0].performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").assertExists()

        // Un autre contrôleur retire le premier Charlie : le second prendrait sa
        // clé, et le menu ouvert le retirerait.
        val reste = listOf(file[0], file[2], file[3])
        etat = PlayerUiState(track = file[0], queue = reste, playOrder = reste.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()
        assertEquals(emptyList<Int>(), retraits)
    }

    @Test
    fun `le menu du morceau en cours se ferme quand son occurrence est retiree au profit d'un doublon`() {
        val retraits = mutableListOf<Int>()
        val doublons = listOf(file[0], file[0], file[1])
        var etat by mutableStateOf(
            PlayerUiState(track = file[0], queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
        )
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(onRemoveQueueItem = {
                        retraits += it
                    }),
                )
            }
        }
        // La ligne en cours vient avant « À suivre ».
        compose.onAllNodesWithText("Alpha")[0].performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").assertExists()

        // Un autre contrôleur retire l'Alpha qui joue : le second commence, au même rang.
        val reste = listOf(file[0], file[1])
        etat = PlayerUiState(track = file[0], queue = reste, playOrder = reste.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()
        assertEquals(emptyList<Int>(), retraits)
    }

    @Test
    fun `au clavier le menu d'une ligne a suivre la descend puis la monte`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficherAuClavier(
            PlayerUiState(track = file[0], queue = file, playOrder = file.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )

        compose.onNodeWithText("Charlie").requestFocus()
        compose.onNodeWithText("Charlie").performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithText("Descendre").requestFocus()
        compose.onNodeWithText("Descendre").performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithText("Descendre").assertDoesNotExist()

        compose.onNodeWithText("Charlie").requestFocus()
        compose.onNodeWithText("Charlie").performKeyInput { pressKey(Key.Menu) }
        compose.onNodeWithText("Monter").requestFocus()
        compose.onNodeWithText("Monter").performKeyInput { pressKey(Key.Enter) }

        assertEquals(listOf(2 to 3, 2 to 1), deplacements)
    }

    @Test
    fun `au clavier la premiere ligne a suivre ne monte pas`() {
        afficherAuClavier(
            PlayerUiState(track = file[0], queue = file, playOrder = file.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS,
        )

        compose.onNodeWithText("Bravo").requestFocus()
        compose.onNodeWithText("Bravo").performKeyInput { pressKey(Key.Menu) }

        compose.onNodeWithText("Descendre").assertExists()
        compose.onNodeWithText("Monter").assertDoesNotExist()
    }

    @Test
    fun `l'appui long ouvre le meme menu, qui monte une ligne a suivre`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = file[0], queue = file, playOrder = file.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )

        compose.onNodeWithText("Charlie").performTouchInput { longClick() }
        compose.onNodeWithText("Descendre").assertExists()
        compose.onNodeWithText("Monter").performClick()

        assertEquals(listOf(2 to 1), deplacements)
    }

    @Test
    fun `en aleatoire le menu ne monte ni ne descend`() {
        afficher(
            PlayerUiState(
                track = file[0],
                queue = file,
                playOrder = listOf(0, 2, 1, 3),
                queueIndex = 0,
                shuffleEnabled = true,
            ),
        )

        compose.onNodeWithText("Charlie").performTouchInput { longClick() }

        compose.onNodeWithText("Lire maintenant").assertExists()
        compose.onNodeWithText("Monter").assertDoesNotExist()
        compose.onNodeWithText("Descendre").assertDoesNotExist()
    }

    @Test
    fun `les autres lignes n'annoncent aucun etat`() {
        // Sans cette réserve, toutes les lignes se diraient en lecture et
        // l'annonce ne distinguerait plus rien.
        afficher(PlayerUiState(track = file[1], queue = file, playOrder = file.indices.toList(), queueIndex = 1))

        compose.onNodeWithText("Charlie")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.onNodeWithText("Delta")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `la file separe precedents, en cours et a suivre`() {
        afficher(PlayerUiState(track = file[2], queue = file, playOrder = file.indices.toList(), queueIndex = 2))

        compose.onNodeWithText("PRÉCÉDENTS · 2").assertExists()
        // L'en-tête compte toute la file, puis ce qui reste à suivre.
        compose.onNodeWithText("4 titres · 1 à suivre").assertExists()
        compose.onNodeWithText("EN COURS").assertExists()
        compose.onNodeWithText("À SUIVRE").assertExists()
        // Précédents : repliés, ils ne s'affichent qu'à la demande.
        compose.onAllNodesWithText("Alpha").assertCountEquals(0)
        compose.onNodeWithText("PRÉCÉDENTS · 2").performClick()
        compose.onNodeWithText("Alpha").assertExists()
    }

    @Test
    fun `au bout de la file en repetition d'un titre la file ne dit pas sa fin`() {
        afficher(
            PlayerUiState(
                track = file[0],
                queue = file.take(1),
                playOrder = listOf(0),
                queueIndex = 0,
                repeatMode = RepeatMode.One,
            ),
        )

        compose.onNodeWithText("Ce titre se répète ensuite.").assertExists()
        compose.onAllNodesWithText("Fin de la file.").assertCountEquals(0)
    }

    @Test
    fun `hors aleatoire une ligne a suivre se deplace par une action accessible`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = file[0], queue = file, playOrder = file.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )

        // La première ligne à suivre (Bravo, rang 1) descend d'un cran.
        val noeud = compose.onAllNodes(actionNommee("Descendre"))[0]
        val action = noeud.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Descendre" }
        compose.runOnIdle { action.action() }

        assertEquals(listOf(1 to 2), deplacements)
    }

    @Test
    fun `en aleatoire la file ne se reorganise pas`() {
        afficher(
            PlayerUiState(
                track = file[0],
                queue = file,
                playOrder = file.indices.toList(),
                queueIndex = 0,
                shuffleEnabled = true,
            ),
        )

        compose.onAllNodes(actionNommee("Descendre")).assertCountEquals(0)
        compose.onAllNodes(actionNommee("Monter")).assertCountEquals(0)
        // Retirer reste possible.
        assertTrue(compose.onAllNodes(actionNommee("Retirer de la file")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `tenue au bord de la liste la ligne glissee la fait defiler, et part en un seul deplacement`() {
        val longue = List(30) { i -> piste("l$i", "T%02d".format(i)) }
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = longue[0], queue = longue, playOrder = longue.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
            Modifier.height(HAUTEUR),
        )

        val ligne = compose.onNodeWithText("T02")
        val bas = HAUTEUR.value * compose.density.density
        ligne.performTouchInput {
            // La poignée, au bout de la ligne.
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
    fun `tenue en tete de la liste, la ligne la fait defiler et reste sous le doigt`() {
        val longue = List(30) { i -> piste("l$i", "T%02d".format(i)) }
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = longue[0], queue = longue, playOrder = longue.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
            Modifier.height(HAUTEUR),
        )
        // Titre, en cours, « À suivre », puis T01 au rang 3 : T10, le 12e, en
        // tête de ce qu'on voit — au bord, où la liste défile d'elle-même.
        compose.onNodeWithTag("file-d-attente").performScrollToIndex(12)
        compose.waitForIdle()
        val depart = compose.onNodeWithText("T10").getUnclippedBoundsInRoot()
        val course = (-24).dp
        var seuil = 0f
        compose.onNodeWithText("T10").performTouchInput {
            seuil = viewConfiguration.touchSlop.toDp().value
            down(Offset(width - 24.dp.toPx(), height / 2f))
        }
        repeat(8) {
            compose.onNodeWithText("T10").performTouchInput { moveBy(Offset(0f, (course / 8).toPx())) }
            compose.waitForIdle()
        }
        // Les lignes d'au-dessus passent sous elle jusqu'au haut de la file ;
        // chaque échange déplace la première ligne visible, que la liste ne
        // doit pas suivre. Le geste ne part qu'au-delà du seuil de toucher : la
        // ligne garde ce retard sur le doigt, déduit ici.
        val tenue = compose.onNodeWithText("T10").getUnclippedBoundsInRoot()
        val ecart = (tenue.top - depart.top - course).value - seuil
        compose.onNodeWithText("T10").performTouchInput { up() }
        compose.waitForIdle()

        assertTrue("écart au doigt : $ecart dp", abs(ecart) < 8f)
        assertEquals(listOf(10 to 1), deplacements)
    }

    @Test
    fun `une ligne glissee part a la place de la ligne qu'elle rejoint`() {
        // Le deuxième morceau joue : la suite commence au rang 2, et la place
        // dans « À suivre » n'est pas le rang dans la file.
        val file8 = List(8) { i -> piste("c$i", "T%02d".format(i)) }
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = file8[1], queue = file8, playOrder = file8.indices.toList(), queueIndex = 1),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        val depart = compose.onNodeWithText("T02").getUnclippedBoundsInRoot()
        val cible = compose.onNodeWithText("T04").getUnclippedBoundsInRoot()
        val course =
            with(compose.density) { ((cible.top + cible.bottom) / 2 - (depart.top + depart.bottom) / 2).toPx() }

        val ligne = compose.onNodeWithText("T02")
        ligne.performTouchInput { down(Offset(width - 24.dp.toPx(), height / 2f)) }
        // Pas à pas, une image entre deux : la ligne en main échange sa place
        // sur la mise en page de l'image précédente, comme sous un doigt.
        repeat(20) {
            ligne.performTouchInput { moveBy(Offset(0f, course / 20f)) }
            compose.waitForIdle()
        }
        ligne.performTouchInput { up() }
        compose.waitForIdle()

        // T02 (rang 2) prend la place de T04 : le rang 4 de la file.
        assertEquals(listOf(2 to 4), deplacements)
    }

    @Test
    fun `une ligne passee par-dessus une autre occurrence d'elle-meme garde son rang`() {
        // Deux fois le même titre : le déplacement ne change pas la file, et le
        // lecteur n'en publie pas de nouvelle.
        val x = piste("x", "Xénon")
        val dupliquee = listOf(file[0], x, x, file[3])
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = file[0], queue = dupliquee, playOrder = dupliquee.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        val lignes = compose.onAllNodesWithText("Xénon")
        val depart = lignes[0].getUnclippedBoundsInRoot()
        val cible = lignes[1].getUnclippedBoundsInRoot()
        val course = with(compose.density) { (cible.top - depart.top).toPx() }
        lignes[0].performTouchInput { down(Offset(width - 24.dp.toPx(), height / 2f)) }
        repeat(10) {
            compose.onAllNodesWithText("Xénon")[0].performTouchInput { moveBy(Offset(0f, course / 10f)) }
            compose.waitForIdle()
        }
        compose.onAllNodesWithText("Xénon")[0].performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(1 to 2), deplacements)

        // La première ligne affichée est de nouveau le rang 1 : la descendre
        // l'échange avec l'autre occurrence, sans glisser Delta entre les deux.
        val noeud = compose.onAllNodes(actionNommee("Descendre"))[0]
        val action = noeud.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Descendre" }
        compose.runOnIdle { action.action() }

        assertEquals(listOf(1 to 2, 1 to 2), deplacements)
    }

    /** Glisse la ligne [titre] par sa poignée jusqu'au centre de la ligne [vers], pas à pas, comme un doigt. */
    private fun glisser(titre: String, vers: String) {
        val depart = compose.onNodeWithText(titre).getUnclippedBoundsInRoot()
        val cible = compose.onNodeWithText(vers).getUnclippedBoundsInRoot()
        val course =
            with(compose.density) { ((cible.top + cible.bottom) / 2 - (depart.top + depart.bottom) / 2).toPx() }
        compose.onNodeWithText(titre).performTouchInput { down(Offset(width - 24.dp.toPx(), height / 2f)) }
        repeat(20) {
            compose.onNodeWithText(titre).performTouchInput { moveBy(Offset(0f, course / 20f)) }
            compose.waitForIdle()
        }
        compose.onNodeWithText(titre).performTouchInput { up() }
        compose.waitForIdle()
    }

    /** L'ordre des lignes [titres] à l'écran, de haut en bas. */
    private fun ordreAffiche(vararg titres: String): List<String> =
        titres.sortedBy { compose.onNodeWithText(it).getUnclippedBoundsInRoot().top.value }

    private val suite = listOf("Courant", "Aube", "Brise", "Ciel").mapIndexed { i, titre -> piste("s$i", titre) }

    @Test
    fun `tant que le deplacement glisse attend sa file, aucune ligne ne monte ni ne descend`() {
        // Prélude déjà joué, Courant en cours ; Brise glissée au-dessus d'Aube.
        // Le lecteur n'a pas encore publié la file déplacée : ses rangs ne
        // disent plus l'écran, et « Monter » sur Aube l'enverrait au rang 1,
        // avant le morceau en cours.
        val file4 = listOf(piste("p", "Prélude")) + suite.take(3)
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = file4[1], queue = file4, playOrder = file4.indices.toList(), queueIndex = 1),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )

        glisser("Brise", "Aube")
        assertEquals(listOf(3 to 2), deplacements)
        assertEquals(listOf("Brise", "Aube"), ordreAffiche("Aube", "Brise"))

        compose.onAllNodes(actionNommee("Monter")).assertCountEquals(0)
        compose.onAllNodes(actionNommee("Descendre")).assertCountEquals(0)
        compose.onNodeWithText("Aube").performTouchInput { longClick() }
        compose.onNodeWithText("Lire maintenant").assertExists()
        compose.onNodeWithText("Monter").assertDoesNotExist()
    }

    @Test
    fun `un second glissement attend que la file du premier soit publiee`() {
        var etat by mutableStateOf(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
        )
        val deplacements = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers ->
                        deplacements +=
                            de to vers
                    }),
                )
            }
        }

        // Aube descend en bas : la file publiée est encore Aube, Brise, Ciel.
        glisser("Aube", "Ciel")
        assertEquals(listOf(1 to 3), deplacements)
        assertEquals(listOf("Brise", "Ciel", "Aube"), ordreAffiche("Aube", "Brise", "Ciel"))

        // Ciel remonte sur Brise avant la publication : calculé sur l'ancienne
        // file, ce geste enverrait (3, 1) et remonterait Aube. Il ne prend pas.
        glisser("Ciel", "Brise")
        assertEquals(listOf(1 to 3), deplacements)
        assertEquals(listOf("Brise", "Ciel", "Aube"), ordreAffiche("Aube", "Brise", "Ciel"))

        // La file déplacée publiée, le même geste part, sur ses rangs.
        val deplacee = listOf(suite[0], suite[2], suite[3], suite[1])
        etat = etat.copy(queue = deplacee, playOrder = deplacee.indices.toList())
        compose.waitForIdle()
        glisser("Ciel", "Brise")
        assertEquals(listOf(1 to 3, 2 to 1), deplacements)
    }

    @Test
    fun `un deplacement que le lecteur ignore n'immobilise pas la file`() {
        // Un contrôleur déconnecté (service tué) ignore le déplacement : aucune
        // file ne vient.
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        glisser("Aube", "Ciel")
        assertEquals(listOf(1 to 3), deplacements)

        compose.mainClock.advanceTimeBy(2_500L)
        compose.waitForIdle()

        // L'écran revient à la file, et la file se réordonne de nouveau.
        assertEquals(listOf("Aube", "Brise", "Ciel"), ordreAffiche("Aube", "Brise", "Ciel"))
        glisser("Ciel", "Brise")
        assertEquals(listOf(1 to 3, 3 to 2), deplacements)
    }

    @Test
    fun `une seconde poignee prise pendant qu'une ligne est tenue ne glisse rien`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        val depart = compose.onNodeWithText("Ciel").getUnclippedBoundsInRoot()
        val cible = compose.onNodeWithText("Brise").getUnclippedBoundsInRoot()
        val course =
            with(compose.density) { ((cible.top + cible.bottom) / 2 - (depart.top + depart.bottom) / 2).toPx() }

        // Un doigt prend Aube et la tient sans lui faire changer de place.
        compose.onNodeWithText("Aube").performTouchInput {
            down(0, Offset(width - 24.dp.toPx(), height / 2f))
            moveBy(0, Offset(0f, viewConfiguration.touchSlop + 4f))
        }
        compose.waitForIdle()
        // Un second doigt glisse Ciel sur Brise : la ligne tenue reste la seule.
        compose.onNodeWithText("Ciel").performTouchInput { down(1, Offset(width - 24.dp.toPx(), height / 2f)) }
        repeat(20) {
            compose.onNodeWithText("Ciel").performTouchInput { moveBy(1, Offset(0f, course / 20f)) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("Ciel").performTouchInput { up(1) }
        compose.onNodeWithText("Aube").performTouchInput { up(0) }
        compose.waitForIdle()

        assertEquals(emptyList<Pair<Int, Int>>(), deplacements)
        assertEquals(listOf("Aube", "Brise", "Ciel"), ordreAffiche("Aube", "Brise", "Ciel"))
    }

    @Test
    fun `un geste refuse puis annule n'efface pas l'ordre qui attend sa file`() {
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        glisser("Aube", "Ciel")

        // Brise est prise pendant l'attente (refusée), puis le geste s'annule.
        compose.onNodeWithText("Brise").performTouchInput {
            down(Offset(width - 24.dp.toPx(), height / 2f))
            moveBy(Offset(0f, viewConfiguration.touchSlop + 4f))
            cancel()
        }
        compose.waitForIdle()

        assertEquals(listOf(1 to 3), deplacements)
        assertEquals(listOf("Brise", "Ciel", "Aube"), ordreAffiche("Aube", "Brise", "Ciel"))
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
    fun `une ligne glissee prend sa nouvelle place`() {
        assertEquals(listOf(2, 0, 1), listOf(0, 1, 2).moved(2, 0))
        assertEquals(listOf(1, 2, 0), listOf(0, 1, 2).moved(0, 5))
    }

    private companion object {
        val HAUTEUR = 400.dp
    }
}
