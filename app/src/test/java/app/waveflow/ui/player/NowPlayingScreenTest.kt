package app.waveflow.ui.player

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.waveflow.playback.AbLoopState
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.TrackSource
import app.waveflow.ui.perso.PersoDeLEntite
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Le lecteur plein écran : la pochette s'adapte à la hauteur qui reste, et les
 * pastilles d'état ne paraissent que quand un réglage s'écarte de l'ordinaire.
 *
 * Le lecteur est en pause : la pochette y recule à 92 %, d'où des tailles
 * mesurées avec cette marge.
 */
@RunWith(RobolectricTestRunner::class)
class NowPlayingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun afficher(state: PlayerUiState = ETAT) {
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(state = state, lyrics = LyricsUiState(), actions = ACTIONS)
            }
        }
    }

    private fun largeurPochette() =
        compose.onNodeWithContentDescription("Pochette").getUnclippedBoundsInRoot().let { it.right - it.left }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `sur un Pixel 8 la pochette prend la largeur`() {
        afficher()

        // 411 dp moins deux gouttières de 24 : 363, à 92 % en pause.
        assertTrue("${largeurPochette()}", largeurPochette() > 320.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `sur un petit telephone a police doublee la pochette reste en grand`() {
        afficher()

        // Android grossit les grands textes moins que les petits : le titre
        // ne double pas, et il reste plus de 200 dp à la pochette.
        assertTrue("${largeurPochette()}", largeurPochette() > COMPACT_COVER)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi", fontScale = 2f)
    fun `sur un ecran bas a police doublee la pochette passe en vignette`() {
        afficher()

        assertTrue("${largeurPochette()}", largeurPochette() <= COMPACT_COVER)
        // Les commandes restent : la disposition compacte ne les sacrifie pas.
        compose.onAllNodesWithContentDescription("Lecture").assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un chargement qui va jouer propose la pause`() {
        // La rangée de transport est aussi celle du panneau de la tablette.
        afficher(ETAT.copy(isBuffering = true, playWhenReady = true, showsPlay = false))

        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Lecture").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `a vitesse normale aucune pastille d'etat`() {
        afficher()

        compose.onAllNodesWithContentDescription("Vitesse de lecture", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Minuterie de veille active").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `une vitesse et une minuterie actives se disent entre les durees`() {
        afficher(ETAT.copy(playbackSpeed = 1.5f, sleepTimerActive = true))

        compose.onAllNodesWithContentDescription("Vitesse de lecture", substring = true).assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Minuterie de veille active").assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `une radio dit en direct a la place du sillage, sous son nom le titre annonce, sans vitesse ni paroles`() {
        // D17 de docs/radios.md. La vitesse choisie reste dans les réglages :
        // la pastille n'a pas cours pendant le direct, joué à ×1.
        afficher(RADIO.copy(titreDiffuse = "Groupe - Morceau", playbackSpeed = 1.5f, sleepTimerActive = true))

        compose.onNodeWithText("EN DIRECT").assertIsDisplayed()
        compose.onNodeWithText("Groupe - Morceau").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Vitesse de lecture", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Afficher les paroles").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Minuterie de veille active").assertCountEquals(1)
        compose.onNodeWithContentDescription("Morceau suivant").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Morceau précédent").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `une radio n'offre ni coeur ni note, meme si l'appelant les passe`() {
        // D9 de docs/radios.md : une radio n'est pas une entité du serveur.
        val perso = PersoDeLEntite(favori = false, note = 0, onBasculerFavori = {}, onNoter = {}, compte = "compte")
        var etat by mutableStateOf(ETAT)
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(state = etat, lyrics = LyricsUiState(), actions = ACTIONS, perso = perso)
            }
        }
        // Le témoin : sur une piste, le cœur et « Noter… » se montrent.
        compose.onNodeWithContentDescription("Ajouter aux favoris").assertIsDisplayed()
        compose.onNodeWithContentDescription("Plus d'options de lecture").performClick()
        compose.onNodeWithText("Noter…").assertIsDisplayed()

        etat = RADIO
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("Ajouter aux favoris").assertCountEquals(0)
        compose.onAllNodes(hasText("Noter…")).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `une radio qui attend son flux le dit`() {
        // D15 : pendant que Media3 rouvre une liaison coupée.
        afficher(RADIO.copy(isBuffering = true, playWhenReady = true, showsPlay = false))

        compose.onNodeWithText("EN ATTENTE DU FLUX").assertIsDisplayed()
        compose.onAllNodes(hasText("EN DIRECT")).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `la pochette d'une radio n'offre ni appui ni action d'accessibilite`() {
        // D17 : TalkBack ne propose pas ce que la pochette d'un direct ne fait pas.
        afficher(RADIO)

        compose.onNodeWithContentDescription("Pochette")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `une station lancee d'ailleurs ferme la feuille de vitesse, pas celle de la minuterie`() {
        // D12 : un autre contrôleur lance la radio pendant que la feuille est
        // ouverte. Un choix y changerait la vitesse du morceau d'après.
        var etat by mutableStateOf(ETAT)
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(state = etat, lyrics = LyricsUiState(), actions = ACTIONS)
            }
        }
        compose.onNodeWithContentDescription("Plus d'options de lecture").performClick()
        compose.onNodeWithText("Vitesse").performClick()
        compose.onNodeWithText("Vitesse de lecture").assertIsDisplayed()

        etat = RADIO
        compose.waitForIdle()

        compose.onAllNodes(hasText("Vitesse de lecture")).assertCountEquals(0)

        etat = ETAT
        compose.onNodeWithContentDescription("Plus d'options de lecture").performClick()
        compose.onNodeWithText("Minuterie de veille").performClick()
        compose.onAllNodes(hasText("Minuterie de veille")).assertCountEquals(1)

        etat = RADIO
        compose.waitForIdle()

        compose.onAllNodes(hasText("Minuterie de veille")).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    // Le texte ne prend sa vraie largeur qu'en rendu natif (voir `TexteEntier`).
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `en grande police, l'attente du flux ne rogne pas la pastille de veille`() {
        afficher(RADIO.copy(isBuffering = true, playWhenReady = true, showsPlay = false, sleepTimerActive = true))

        val pastille = compose.onNodeWithContentDescription("Minuterie de veille active").getUnclippedBoundsInRoot()
        assertTrue("$pastille", pastille.right - pastille.left >= CIBLE_TACTILE)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun `sur une tablette en paysage le volet des details reste a 480 dp`() {
        afficher()

        // Le volet, lui, reçoit sa part de la largeur : plus de 600 dp ici.
        val sillage = compose.onNodeWithContentDescription("Position dans le morceau").getUnclippedBoundsInRoot()
        assertTrue("$sillage", sillage.right - sillage.left <= 480.dp)
    }

    @Test
    @Config(qualifiers = "w560dp-h320dp-xhdpi")
    fun `dans un volet etroit les cinq commandes restent atteignables`() {
        var repetitions = 0
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = ETAT,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onCycleRepeat = { repetitions++ }),
                )
            }
        }

        for (commande in COMMANDES) {
            val noeud = compose.onNodeWithContentDescription(commande).performScrollTo()
            val bornes = noeud.getUnclippedBoundsInRoot()
            assertTrue("$commande : $bornes", bornes.right - bornes.left >= 40.dp)
        }
        compose.onNodeWithContentDescription("Répétition").performScrollTo().performClick()
        assertEquals(1, repetitions)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un glissement ne passe pas au second passage du meme titre, mais survit a un tic`() {
        val sauts = mutableListOf<Long>()
        // Le même titre deux fois de suite dans la file.
        var etat by mutableStateOf(ETAT.copy(queue = listOf(PISTE, PISTE), queueIndex = 0))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = etat,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onSeek = {
                        sauts +=
                            it
                    }),
                )
            }
        }
        val sillage = compose.onNodeWithContentDescription("Position dans le morceau")

        // Un tic de position pendant le geste : il aboutit.
        sillage.performTouchInput {
            down(Offset(width * 0.2f, height / 2f))
            moveTo(Offset(width * 0.5f, height / 2f))
        }
        etat = etat.copy(positionMs = 30_500L)
        compose.waitForIdle()
        sillage.performTouchInput { up() }
        assertEquals("$sauts", 1, sauts.size)

        // Le second passage commence pendant le geste : il s'annule.
        sillage.performTouchInput {
            down(Offset(width * 0.2f, height / 2f))
            moveTo(Offset(width * 0.5f, height / 2f))
        }
        etat = etat.copy(queueIndex = 1, positionMs = 0L)
        compose.waitForIdle()
        sillage.performTouchInput { up() }
        assertEquals("$sauts", 1, sauts.size)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un balayage de la pochette ne saute pas le second passage du meme titre`() {
        var suivants = 0
        var etat by mutableStateOf(ETAT.copy(queue = listOf(PISTE, PISTE), queueIndex = 0))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = etat,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onSkipNext = {
                        suivants++
                    }),
                )
            }
        }
        val pochette = compose.onNodeWithContentDescription("Pochette")

        // Un tic pendant le balayage : il aboutit.
        balayerAGauche(pochette) { etat = etat.copy(positionMs = 30_500L) }
        assertEquals(1, suivants)
        // Le second passage arrive sous le doigt : le balayage s'annule.
        balayerAGauche(pochette) { etat = etat.copy(queueIndex = 1, positionMs = 0L) }
        assertEquals(1, suivants)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un balayage interrompu par le passage suivant ne laisse pas la pochette decalee`() {
        var etat by mutableStateOf(ETAT.copy(queue = listOf(PISTE, PISTE), queueIndex = 0))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(state = etat, lyrics = LyricsUiState(), actions = ACTIONS)
            }
        }
        val pochette = compose.onNodeWithContentDescription("Pochette")
        val auRepos = pochette.getUnclippedBoundsInRoot().left

        // Le second passage arrive sous le doigt : le geste est relancé sans
        // fin ni annulation, et la pochette doit revenir à sa place.
        balayerAGauche(pochette) { etat = etat.copy(queueIndex = 1, positionMs = 0L) }

        assertEquals(auRepos.value, pochette.getUnclippedBoundsInRoot().left.value, 0.5f)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un glissement s'annule quand l'occurrence qui joue est retiree au profit d'un doublon`() {
        val sauts = mutableListOf<Long>()
        val doublons = listOf(PISTE.copy(occurrence = "o1"), PISTE.copy(occurrence = "o2"))
        var etat by mutableStateOf(ETAT.copy(queue = doublons, queueIndex = 0))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = etat,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onSeek = {
                        sauts += it
                    }),
                )
            }
        }
        val sillage = compose.onNodeWithContentDescription("Position dans le morceau")

        sillage.performTouchInput {
            down(Offset(width * 0.2f, height / 2f))
            moveTo(Offset(width * 0.5f, height / 2f))
        }
        // Un autre contrôleur retire l'occurrence qui joue : la seconde commence,
        // au même rang, et prendrait la clé de la première.
        etat = etat.copy(queue = listOf(doublons[1]), queueIndex = 0, positionMs = 0L)
        compose.waitForIdle()
        sillage.performTouchInput { up() }

        assertEquals("$sauts", 0, sauts.size)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `un balayage s'annule quand l'occurrence qui joue est retiree au profit d'un doublon`() {
        var suivants = 0
        val doublons = listOf(PISTE.copy(occurrence = "o1"), PISTE.copy(occurrence = "o2"))
        var etat by mutableStateOf(ETAT.copy(queue = doublons, queueIndex = 0))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = etat,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onSkipNext = { suivants++ }),
                )
            }
        }

        balayerAGauche(compose.onNodeWithContentDescription("Pochette")) {
            etat = etat.copy(queue = listOf(doublons[1]), queueIndex = 0, positionMs = 0L)
        }

        assertEquals(0, suivants)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `la pastille de la boucle dit ses bornes au lecteur d'ecran`() {
        var etat by mutableStateOf(ETAT.copy(abLoop = AbLoopState.Started(PISTE.mediaId, 12_000L)))
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(state = etat, lyrics = LyricsUiState(), actions = ACTIONS)
            }
        }

        compose.onNodeWithContentDescription("Boucle A-B : A à 0:12, B à poser").assertExists()
        etat = etat.copy(abLoop = AbLoopState.Armed(PISTE.mediaId, 12_000L, 27_000L))
        compose.onNodeWithContentDescription("Boucle A-B : de 0:12 à 0:27").assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `la feuille lecture dit les bornes de la boucle qu'elle efface`() {
        afficher(ETAT.copy(abLoop = AbLoopState.Armed(PISTE.mediaId, 12_000L, 27_000L)))

        compose.onNodeWithContentDescription("Plus d'options de lecture").performClick()

        compose.onNodeWithText("Boucle A-B")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "de 0:12 à 0:27"))
    }

    @Test
    @Config(qualifiers = "w640dp-h240dp-xhdpi", fontScale = 2f)
    fun `dans une fenetre basse a police doublee la feuille lecture defile jusqu'a la boucle`() {
        var marques = 0
        compose.setContent {
            WaveFlowTheme {
                NowPlayingScreen(
                    state = ETAT,
                    lyrics = LyricsUiState(),
                    actions = ACTIONS.copy(onMarkAbLoop = {
                        marques++
                    }),
                )
            }
        }

        compose.onNodeWithContentDescription("Plus d'options de lecture").performClick()
        compose.onNodeWithText("Boucle A-B").performScrollTo().assertIsDisplayed().performClick()

        assertEquals(1, marques)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun `en paysage la barre du haut s'ecarte de l'encoche`() {
        lateinit var vue: View
        compose.setContent {
            vue = LocalView.current
            WaveFlowTheme {
                NowPlayingScreen(state = ETAT, lyrics = LyricsUiState(), actions = ACTIONS)
            }
        }
        // Une encoche à gauche, de 60 dp (120 px en xhdpi), hors des barres du système.
        compose.runOnIdle {
            val encoche = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(120, 0, 0, 0))
                .build()
            ViewCompat.dispatchApplyWindowInsets(vue, encoche)
        }
        compose.waitForIdle()

        val reduire = compose.onNodeWithContentDescription("Réduire le lecteur").getUnclippedBoundsInRoot()
        assertTrue("$reduire", reduire.left >= 60.dp)
    }

    /** Un balayage vers la gauche, avec [pendant] entre le départ et le lâcher. */
    private fun balayerAGauche(noeud: SemanticsNodeInteraction, pendant: () -> Unit) {
        noeud.performTouchInput {
            down(Offset(width * 0.9f, height / 2f))
            repeat(10) { moveBy(Offset(-width * 0.08f, 0f)) }
        }
        pendant()
        compose.waitForIdle()
        noeud.performTouchInput { up() }
        compose.waitForIdle()
    }

    companion object {
        /** La cible tactile minimale d'une commande. */
        val CIBLE_TACTILE = 48.dp

        val COMMANDES = listOf("Lecture aléatoire", "Morceau précédent", "Lecture", "Morceau suivant", "Répétition")

        val PISTE = PlayingTrack(
            mediaId = "local:1",
            title = "Un titre assez long pour tenir sur deux lignes au moins",
            artist = "Artiste",
            album = "Album",
            artworkUri = null,
            localSongId = 1L,
            source = TrackSource.Local,
        )

        val ETAT = PlayerUiState(
            track = PISTE,
            isPlaying = false,
            positionMs = 30_000L,
            durationMs = 200_000L,
            queue = listOf(PISTE),
            queueIndex = 0,
        )

        val STATION = PlayingTrack(
            mediaId = "radio:1",
            title = "Station Une",
            artist = "Station Une",
            album = null,
            artworkUri = null,
            localSongId = null,
            source = TrackSource.Radio,
        )

        val RADIO = PlayerUiState(
            track = STATION,
            isPlaying = true,
            playWhenReady = true,
            queue = listOf(STATION),
            queueIndex = 0,
        )

        val ACTIONS = NowPlayingActions(
            onCollapse = {},
            onTogglePlayPause = {},
            onSkipNext = {},
            onSkipPrevious = {},
            onSeek = {},
            onToggleShuffle = {},
            onCycleRepeat = {},
            onPlayQueueItem = {},
            onMoveQueueItem = { _, _ -> },
            onRemoveQueueItem = {},
            onStartSleepTimer = {},
            onCancelSleepTimer = {},
            onSleepTimerRemainingMs = { null },
            onSetPlaybackSpeed = {},
            onMarkAbLoop = {},
            onToggleLyrics = {},
            onRetryLyrics = {},
            onLyricsOnScreen = {},
        )
    }
}
