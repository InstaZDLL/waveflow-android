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
import androidx.compose.ui.test.click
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
 * Le glissement d'une ligne à suivre : le défilement au bord, la place où
 * elle part, et l'ordre qu'un déplacement lâché attend jusqu'à la
 * publication de la file — un seul `moveMediaItem` au lâcher, aucun second
 * geste ni « Monter » sur des rangs que le lecteur n'a pas encore déplacés.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class QueueDragTest {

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

    private fun actionNommee(label: String) = SemanticsMatcher("action « $label »") { noeud ->
        noeud.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == label } == true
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
    fun `portee d'un bord a l'autre en une image, la ligne fait defiler la liste vers l'autre bord`() {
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
            down(Offset(width - 24.dp.toPx(), height / 2f))
            val pas = (bas - visibleSize.height) / 40f
            repeat(40) { moveBy(Offset(0f, pas)) }
        }
        // Au bord du bas, la liste défile jusqu'au bout, puis s'arrête : le
        // doigt y reste.
        compose.mainClock.advanceTimeBy(6_000L)
        // D'un seul mouvement, le doigt porte la ligne au bord du haut : aucune
        // image ne la voit loin des bords. La liste repart, vers le haut.
        val haut = with(compose.density) { ligne.getUnclippedBoundsInRoot().top.toPx() }
        ligne.performTouchInput { moveBy(Offset(0f, 8.dp.toPx() - haut)) }
        compose.mainClock.advanceTimeBy(6_000L)
        ligne.performTouchInput { up() }
        compose.waitForIdle()

        assertEquals("$deplacements", 1, deplacements.size)
        val (de, vers) = deplacements.single()
        assertEquals(2, de)
        // Revenue en tête de la file, pas restée là où la liste s'était arrêtée.
        assertTrue("$vers", vers <= 3)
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
        // Prélude précède Courant, en cours ; Brise glissée au-dessus d'Aube.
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
    fun `tant que le deplacement glisse attend sa file, une ligne ne se lit ni ne se retire`() {
        // Le contrôleur a peut-être déjà déplacé Brise : le rang 1 d'Aube dans
        // la file publiée y désignerait Brise.
        var etat by mutableStateOf(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
        )
        val deplacements = mutableListOf<Pair<Int, Int>>()
        val lus = mutableListOf<Int>()
        val retraits = mutableListOf<Int>()
        compose.setContent {
            WaveFlowTheme {
                PlayQueue(
                    state = etat,
                    actions = NowPlayingScreenTest.ACTIONS.copy(
                        onMoveQueueItem = { de, vers -> deplacements += de to vers },
                        onPlayQueueItem = { lus += it },
                        onRemoveQueueItem = { retraits += it },
                    ),
                )
            }
        }
        glisser("Brise", "Aube")
        // Le déplacement est parti : Brise (rang 2) prend le rang 1.
        assertEquals(listOf(2 to 1), deplacements)

        lireEtRetirer("Aube")
        assertEquals(emptyList<Int>(), lus)
        assertEquals(emptyList<Int>(), retraits)

        // La file déplacée publiée, Aube est au rang 2 : Lire et Retirer
        // reviennent, sur ce rang.
        val deplacee = listOf(suite[0], suite[2], suite[1], suite[3])
        etat = etat.copy(queue = deplacee, playOrder = deplacee.indices.toList())
        compose.waitForIdle()
        lireEtRetirer("Aube")
        assertEquals(listOf(2), lus)
        assertEquals(listOf(2), retraits)
    }

    /** Un appui sur la ligne [titre], puis « Retirer de la file » dans son menu. */
    private fun lireEtRetirer(titre: String) {
        compose.onNodeWithText(titre).performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText(titre).performTouchInput { longClick() }
        compose.onNodeWithText("Retirer de la file").performTouchInput { click() }
        compose.waitForIdle()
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
    fun `un geste interrompu par l'aleatoire ne bloque pas les poignees`() {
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
        // Aube est tenue, sans changer de place.
        compose.onNodeWithText("Aube").performTouchInput {
            down(Offset(width - 24.dp.toPx(), height / 2f))
            moveBy(Offset(0f, viewConfiguration.touchSlop + 4f))
        }
        compose.waitForIdle()

        // L'aléatoire s'allume sur un tirage qui garde l'ordre de la file : les
        // poignées partent en plein geste, et la file publiée ne change pas.
        etat = etat.copy(shuffleEnabled = true)
        compose.waitForIdle()
        compose.onNodeWithText("Aube").performTouchInput { up() }
        etat = etat.copy(shuffleEnabled = false)
        compose.waitForIdle()

        // Les poignées revenues répondent : rien n'est resté tenu.
        glisser("Ciel", "Brise")
        assertEquals(listOf(3 to 2), deplacements)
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
    fun `deux mouvements dans la meme image menent la ligne ou le doigt l'a portee`() {
        // Courant joue, Aube, Brise et Ciel suivent. Un premier mouvement
        // porte le centre d'Aube sur Brise : elles échangent leurs places. Le
        // second arrive avant que la liste ne soit remesurée — un défilement
        // au bord, un événement de plus dans l'image — et porte le doigt sur
        // Ciel. Lu sur la mise en page d'avant l'échange, il ramenait Aube
        // en tête, et le lâcher n'envoyait rien.
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        val aube = compose.onNodeWithText("Aube").getUnclippedBoundsInRoot()
        val brise = compose.onNodeWithText("Brise").getUnclippedBoundsInRoot()
        val ligne = with(compose.density) { (brise.top - aube.top).toPx() }

        val poignee = compose.onNodeWithText("Aube")
        poignee.performTouchInput {
            down(Offset(width - 24.dp.toPx(), height / 2f))
            // Le seuil du geste franchi, la ligne est en main.
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
        }
        compose.waitForIdle()
        poignee.performTouchInput {
            moveBy(Offset(0f, ligne * 0.75f))
            moveBy(Offset(0f, ligne * 1.6f))
        }
        compose.waitForIdle()
        poignee.performTouchInput { up() }
        compose.waitForIdle()

        // Aube (rang 1) part derrière Ciel : le rang 3 de la file.
        assertEquals(listOf(1 to 3), deplacements)
    }

    @Test
    fun `un lacher avant la mesure attend que la ligne ait pris sa place`() {
        // Comme ci-dessus, mais le doigt se lève avant que la liste ne soit
        // remesurée : le second mouvement n'a pas encore échangé sa place.
        // Envoyé tout de suite, le déplacement s'arrêtait à Brise.
        val deplacements = mutableListOf<Pair<Int, Int>>()
        afficher(
            PlayerUiState(track = suite[0], queue = suite, playOrder = suite.indices.toList(), queueIndex = 0),
            NowPlayingScreenTest.ACTIONS.copy(onMoveQueueItem = { de, vers -> deplacements += de to vers }),
        )
        val aube = compose.onNodeWithText("Aube").getUnclippedBoundsInRoot()
        val brise = compose.onNodeWithText("Brise").getUnclippedBoundsInRoot()
        val ligne = with(compose.density) { (brise.top - aube.top).toPx() }

        val poignee = compose.onNodeWithText("Aube")
        poignee.performTouchInput {
            down(Offset(width - 24.dp.toPx(), height / 2f))
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
        }
        compose.waitForIdle()
        // Dans un même bloc : aucune mesure entre les mouvements et le lâcher.
        poignee.performTouchInput {
            moveBy(Offset(0f, ligne * 0.75f))
            moveBy(Offset(0f, ligne * 1.6f))
            up()
        }
        // Rien n'est parti : la ligne attend sa mesure.
        assertEquals(emptyList<Pair<Int, Int>>(), deplacements)
        compose.waitForIdle()

        assertEquals(listOf(1 to 3), deplacements)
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
