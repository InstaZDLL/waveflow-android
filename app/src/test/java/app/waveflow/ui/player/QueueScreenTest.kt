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
import androidx.compose.ui.test.isFocused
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

    private fun piste(id: String, titre: String, occurrence: String? = null) = PlayingTrack(
        mediaId = id,
        title = titre,
        artist = "Bruit de Fond",
        album = "Album",
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Local,
        occurrence = occurrence,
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
    fun `une occurrence deplacee par-dessus une autre du meme titre garde sa cle`() {
        // #137 : la clé est l'identité de l'occurrence. Les deux X se croisent,
        // chacun garde la sienne ; A et B aussi.
        val a = piste("m0", "Alpha", "o1")
        val x1 = piste("m2", "Charlie", "o2")
        val x2 = piste("m2", "Charlie", "o3")
        val b = piste("m3", "Delta", "o4")

        val avant = queueKeys(listOf(a, x1, x2, b))
        val apres = queueKeys(listOf(a, x2, x1, b))

        assertEquals(listOf(avant[0], avant[2], avant[1], avant[3]), apres)
    }

    @Test
    fun `une identite en double ne donne pas deux cles egales`() {
        // Garde : deux lignes de même clé feraient tomber la liste. Aucune file
        // venue de l'enveloppe n'en porte, mais la clé ne doit pas en dépendre.
        val x = piste("m2", "Charlie", "o2")

        val cles = queueKeys(listOf(x, x))

        assertEquals(2, cles.toSet().size)
    }

    @Test
    fun `un menu ouvert sur une occurrence la suit quand l'autre passe par-dessus`() {
        val retraits = mutableListOf<Int>()
        val c1 = piste("m2", "Charlie", "o2")
        val c2 = piste("m2", "Charlie", "o4")
        val doublons = listOf(piste("m0", "Alpha", "o1"), c1, piste("m1", "Bravo", "o3"), c2)
        var etat by mutableStateOf(
            PlayerUiState(track = doublons[0], queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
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
        // Le menu du second Charlie, au rang 3.
        compose.onAllNodesWithText("Charlie")[1].performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").assertExists()

        // Un autre contrôleur passe le premier Charlie par-dessus lui (1 → 3) :
        // le menu suit son occurrence, montée au rang 2.
        val deplacee = listOf(doublons[0], doublons[2], c2, c1)
        etat =
            PlayerUiState(track = doublons[0], queue = deplacee, playOrder = deplacee.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").performClick()
        assertEquals(listOf(2), retraits)
    }

    @Test
    fun `un menu ouvert sur une occurrence a suivre se ferme avec elle et tient quand un doublon arrive devant`() {
        val retraits = mutableListOf<Int>()
        val c1 = piste("m2", "Charlie", "o2")
        val c2 = piste("m2", "Charlie", "o3")
        val alpha = piste("m0", "Alpha", "o1")
        val delta = piste("m3", "Delta", "o4")
        val doublons = listOf(alpha, c1, c2, delta)
        var etat by mutableStateOf(
            PlayerUiState(track = alpha, queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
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

        // Un autre contrôleur retire le premier Charlie, celui du menu : le
        // second passe à son rang, mais le menu ne passe pas à lui.
        val reste = listOf(alpha, c2, delta)
        etat = PlayerUiState(track = alpha, queue = reste, playOrder = reste.indices.toList(), queueIndex = 0)
        compose.waitForIdle()
        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()

        // Le menu du Charlie restant tient quand un nouveau doublon arrive devant lui.
        compose.onNodeWithText("Charlie").performTouchInput { longClick() }
        val c3 = piste("m2", "Charlie", "o5")
        val ajout = listOf(alpha, c3, c2, delta)
        etat = PlayerUiState(track = alpha, queue = ajout, playOrder = ajout.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").performClick()
        assertEquals(listOf(2), retraits)
    }

    @Test
    fun `le menu du morceau en cours se ferme quand son occurrence est retiree au profit d'un doublon`() {
        val retraits = mutableListOf<Int>()
        val a1 = piste("m0", "Alpha", "o1")
        val a2 = piste("m0", "Alpha", "o2")
        val doublons = listOf(a1, a2, piste("m1", "Bravo", "o3"))
        var etat by mutableStateOf(
            PlayerUiState(track = a1, queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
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
        val reste = listOf(a2, doublons[2])
        etat = PlayerUiState(track = a2, queue = reste, playOrder = reste.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()
        assertEquals(emptyList<Int>(), retraits)
    }

    @Test
    fun `le focus suit une occurrence passee par-dessus une autre du meme titre`() {
        // Le lecteur d'écran, comme le clavier, suit la ligne : un nœud gardé
        // par sa clé garde son focus. Le second Charlie monte au-dessus du
        // premier ; le focus monte avec lui.
        val c1 = piste("m2", "Charlie", "o3")
        val c2 = piste("m2", "Charlie", "o5")
        val alpha = piste("m0", "Alpha", "o1")
        val bravo = piste("m1", "Bravo", "o2")
        val delta = piste("m3", "Delta", "o4")
        val avant = listOf(alpha, bravo, c1, delta, c2)
        var etat by mutableStateOf(
            PlayerUiState(track = alpha, queue = avant, playOrder = avant.indices.toList(), queueIndex = 0),
        )
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        lateinit var modes: InputModeManager
        compose.setContent {
            modes = LocalInputModeManager.current
            WaveFlowTheme {
                PlayQueue(state = etat, actions = NowPlayingScreenTest.ACTIONS)
            }
        }
        compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        compose.onAllNodesWithText("Charlie")[1].requestFocus()

        val apres = listOf(alpha, bravo, c2, c1, delta)
        etat = etat.copy(queue = apres, playOrder = apres.indices.toList())
        compose.waitForIdle()

        val enHaut = compose.onAllNodesWithText("Charlie").fetchSemanticsNodes().minBy { it.boundsInRoot.top }
        compose.onNode(isFocused()).assert(SemanticsMatcher("le Charlie du haut") { it.id == enHaut.id })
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
    fun `sans identite un menu ouvert ne passe pas au doublon quand son occurrence est retiree`() {
        // Pendant que le contrôleur masque la file, deux Charlie peuvent n'avoir
        // aucune identité. Retirer le premier ne donne pas sa clé au second : le
        // menu se ferme au lieu de viser l'autre occurrence.
        val retraits = mutableListOf<Int>()
        val alpha = piste("m0", "Alpha", "o1")
        val charlie = piste("m2", "Charlie")
        val delta = piste("m3", "Delta", "o4")
        val doublons = listOf(alpha, charlie, charlie, delta)
        var etat by mutableStateOf(
            PlayerUiState(track = alpha, queue = doublons, playOrder = doublons.indices.toList(), queueIndex = 0),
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

        val reste = listOf(alpha, charlie, delta)
        etat = PlayerUiState(track = alpha, queue = reste, playOrder = reste.indices.toList(), queueIndex = 0)
        compose.waitForIdle()

        compose.onNodeWithText("Retirer de la file").assertDoesNotExist()
        assertEquals(emptyList<Int>(), retraits)
    }

    @Test
    fun `sans identite une ligne de file garde sa cle quand elle change de place`() {
        // Un élément qu'aucune enveloppe n'a reçu n'a pas d'identité : sa clé est
        // son titre et son rang parmi ceux du même titre.
        val a = file[0]
        val b = file[1]
        assertEquals(listOf("m0#0", "m1#0", "m0#1"), queueKeys(listOf(a, b, a)))
        // Déplacé, chaque morceau garde la sienne ; seules les occurrences d'un même
        // morceau se renumérotent dans leur ordre.
        assertEquals(listOf("m1#0", "m0#0"), queueKeys(listOf(b, a)))
    }
}
