package app.waveflow.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.waveflow.model.Library
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import app.waveflow.suggestion.PisteDeLAppareil
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.testing.SERVEUR_DE_TEST
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.countOf
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * L'accueil de Sonic Editorial selon ce que l'appareil sait : la reprise, ce
 * qui joue (en lecture, en pause, terminé), de quoi commencer sans historique,
 * et le dire quand il n'y a pas de musique. Rien d'inventé dans aucun cas, et
 * la suggestion du jour ne double jamais la carte de lecture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-xhdpi")
class HomeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val morceau = song(1, title = "Cat's Cradle", artist = "Purrple Cat", album = "Morning Coffee", albumId = 7)
    private val voisin = song(2, title = "Second titre", artist = "Purrple Cat", album = "Morning Coffee", albumId = 7)
    private val ailleurs = song(5, title = "Ailleurs", album = "Autre album", albumId = 9)
    private val bibliotheque = Library(isLoading = false, songs = listOf(morceau, voisin, ailleurs))

    private val piste = PlayingTrack(
        mediaId = "1",
        title = "Cat's Cradle",
        artist = "Purrple Cat",
        album = "Morning Coffee",
        artworkUri = null,
        localSongId = 1L,
        source = TrackSource.Local,
    )

    /** Un morceau chargé, seul dans sa file, à 30 s de ses 200 s. */
    private val charge = PlayerUiState(
        track = piste,
        positionMs = 30_000L,
        durationMs = 200_000L,
        queue = listOf(piste),
        queueIndex = 0,
    )

    private val sansHistorique = HomeUiState(isLoading = false, songCount = 3, albumCount = 2)

    private val avecReprise = sansHistorique.copy(resume = morceau, resumeAlbum = bibliotheque.album(7L))

    private val joues = mutableListOf<Pair<List<Song>, Song>>()
    private val melanges = mutableListOf<List<Song>>()
    private val albumsOuverts = mutableListOf<Long>()
    private val onglets = mutableListOf<LibraryTab>()
    private var autres = 0
    private var lecteursOuverts = 0
    private var relances = 0

    private val actions = HomeActions(
        onPlay = { file, titre -> joues += file to titre },
        onShuffle = { melanges += it },
        onOpenAlbum = { albumsOuverts += it },
        onOpenCategory = { onglets += it },
        onAnotherSuggestion = { autres++ },
        onExpandPlayer = { lecteursOuverts++ },
        onPlayRemote = {},
        onRetry = { relances++ },
    )

    private fun afficher(
        state: HomeUiState,
        library: Library = bibliotheque,
        player: PlayerUiState = PlayerUiState(),
        now: () -> LocalDateTime = { LocalDateTime.of(2026, 12, 1, 10, 0) },
        actions: HomeActions = this.actions,
        habillage: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) {
        compose.setContent {
            habillage {
                WaveFlowTheme {
                    HomeScreen(state = state, library = library, player = player, actions = actions, now = now)
                }
            }
        }
    }

    // --- Le salut ---

    @Test
    fun `a cote du dock, le salut porte l'entree des reglages`() {
        var ouverts = 0
        afficher(sansHistorique, actions = actions.copy(onSettings = { ouverts++ }))

        compose.onNodeWithContentDescription("Réglages").performClick()

        assertEquals(1, ouverts)
    }

    @Test
    fun `a cote du rail, le salut ne la porte pas`() {
        afficher(sansHistorique)

        compose.onNodeWithContentDescription("Réglages").assertDoesNotExist()
    }

    @Test
    fun `le salut suit l'heure`() {
        assertEquals("Bonne nuit", greetingFor(4))
        assertEquals("Bonjour", greetingFor(5))
        assertEquals("Bonjour", greetingFor(17))
        assertEquals("Bonsoir", greetingFor(18))
        assertEquals("Bonsoir", greetingFor(22))
        assertEquals("Bonne nuit", greetingFor(23))
    }

    @Test
    fun `la prochaine frontiere du salut est 5 h, 18 h, 23 h ou minuit`() {
        fun le(jour: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, jour, h, m)

        assertEquals(le(25, 5), nextGreetingChange(le(25, 1, 30)))
        assertEquals(le(25, 18), nextGreetingChange(le(25, 5)))
        assertEquals(le(25, 18), nextGreetingChange(le(25, 17, 59)))
        assertEquals(le(25, 23), nextGreetingChange(le(25, 18)))
        assertEquals(le(26, 0), nextGreetingChange(le(25, 23, 30)))
    }

    @Test
    fun `une page restee ouverte change de salut au passage de 18 h`() {
        var maintenant = LocalDateTime.of(2026, 11, 25, 17, 59, 30)
        compose.mainClock.autoAdvance = false
        afficher(avecReprise, now = { maintenant })
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Bonjour.").assertExists()

        // Trente secondes plus tard, sans quitter la page ni la mettre au fond.
        maintenant = LocalDateTime.of(2026, 11, 25, 18, 0)
        compose.mainClock.advanceTimeBy(HALF_MINUTE_MS)

        compose.onNodeWithText("Bonsoir.").assertExists()
    }

    /** Un cycle de vie qu'un test mène à la main, comme une activité qui passe au fond. */
    private class CycleDeVie : LifecycleOwner {
        val registre = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registre
    }

    @Test
    fun `revenir au premier plan relit l'heure du salut`() {
        var heure = 21
        val cycle = CycleDeVie()
        afficher(
            avecReprise,
            now = { LocalDateTime.of(2026, 11, 25, heure, 0) },
            habillage = { contenu -> CompositionLocalProvider(LocalLifecycleOwner provides cycle) { contenu() } },
        )
        compose.onNodeWithText("Bonsoir.").assertExists()

        // L'application passe la nuit au fond, et revient au matin.
        heure = 9
        compose.runOnIdle { cycle.registre.currentState = Lifecycle.State.CREATED }
        compose.runOnIdle { cycle.registre.currentState = Lifecycle.State.RESUMED }

        compose.onNodeWithText("Bonjour.").assertExists()
    }

    @Test
    fun `le salut dit ce que contient l'appareil`() {
        afficher(avecReprise)

        compose.onNodeWithText("3 titres · 2 albums sur l'appareil").assertExists()
    }

    // --- Les états de lecture ---

    @Test
    fun `avec une ecoute l'accueil propose de la reprendre`() {
        afficher(avecReprise)

        compose.onNodeWithText("REPRENDRE").assertExists()
        compose.onAllNodesWithText("Au hasard").assertCountEquals(0)

        // Le disque relance la reprise dans son album ; le reste de la carte l'ouvre.
        compose.onNodeWithContentDescription("Reprendre Cat's Cradle").performClick()
        compose.onNodeWithText("REPRENDRE").performClick()

        assertEquals(listOf(listOf(morceau, voisin) to morceau), joues)
        assertEquals(listOf(7L), albumsOuverts)
    }

    @Test
    fun `la reprise rejoue le morceau sur l'album ou la bibliotheque le range maintenant`() {
        // La bibliothèque a été relue : le morceau est passé dans l'album 9.
        val deplace = morceau.copy(albumId = 9L)
        afficher(avecReprise, library = Library(isLoading = false, songs = listOf(deplace, voisin, ailleurs)))

        compose.onNodeWithContentDescription("Reprendre Cat's Cradle").performClick()

        assertEquals(listOf(listOf(deplace, ailleurs) to deplace), joues)
    }

    @Test
    fun `la reprise montre et ouvre l'album ou la bibliotheque range le morceau maintenant`() {
        // L'état date d'avant le rechargement : il croit encore le morceau dans
        // l'album 7, que la bibliothèque relue range dans l'album 9.
        val deplace = morceau.copy(albumId = 9L, album = "Autre album")
        val relue = Library(isLoading = false, songs = listOf(deplace, voisin, ailleurs))
        afficher(avecReprise.copy(recentlyPlayed = listOf(voisin)), library = relue)

        compose.onNodeWithText("Purrple Cat · Autre album").assertExists()
        compose.onNodeWithText("REPRENDRE").performClick()
        assertEquals(listOf(9L), albumsOuverts)
        // L'album 7, celui de la dernière écoute d'avant, reste dans la rangée :
        // c'est l'album 9 que la carte montre déjà.
        compose.onNodeWithText("Écoutés récemment").assertExists()
        compose.onNodeWithText("Morning Coffee").assertExists()
    }

    @Test
    fun `une reprise que la bibliotheque ne connait plus laisse place a de quoi commencer`() {
        val disparu = Library(isLoading = false, songs = listOf(voisin, ailleurs))
        afficher(avecReprise, library = disparu)

        compose.onAllNodesWithText("REPRENDRE").assertCountEquals(0)
        compose.onNodeWithText("Votre musique est là.").assertExists()
        compose.onNodeWithText("Lancez tout au hasard, ou partez d'une étagère ci-dessous.").assertExists()
    }

    @Test
    fun `en lecture la carte dit ce qui joue et ouvre le lecteur`() {
        // Une reprise existe aussi : ce qui joue passe devant.
        afficher(avecReprise, player = charge.copy(isPlaying = true))

        compose.onNodeWithText("EN ÉCOUTE").assertExists()
        compose.onAllNodesWithText("REPRENDRE").assertCountEquals(0)
        // Le mini-lecteur porte lecture et pause : pas un second disque ici.
        compose.onAllNodes(hasClickLabel("Lire")).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Pause").assertCountEquals(0)

        compose.onNodeWithText("EN ÉCOUTE").performClick()
        assertEquals(1, lecteursOuverts)
    }

    @Test
    fun `en pause la carte le dit`() {
        afficher(avecReprise, player = charge)

        compose.onNodeWithText("EN PAUSE").assertExists()
        compose.onAllNodesWithText("EN ÉCOUTE").assertCountEquals(0)
    }

    @Test
    fun `au bout de la file la carte dit l'ecoute terminee`() {
        afficher(avecReprise, player = charge.copy(positionMs = 200_000L, isEnded = true))

        compose.onNodeWithText("ÉCOUTE TERMINÉE").assertExists()
    }

    @Test
    fun `une pause dans la derniere seconde du dernier morceau reste une pause`() {
        // #122 : la fin vient du lecteur, pas d'une marge sur la position.
        val presqueAuBout = charge.copy(positionMs = 199_500L)

        assertEquals("EN PAUSE", listeningKicker(presqueAuBout))
    }

    @Test
    fun `la fin ne se conclut que sans suite et sans repetition`() {
        val auBout = charge.copy(positionMs = 200_000L, isEnded = true)
        assertEquals("ÉCOUTE TERMINÉE", listeningKicker(auBout))
        // Un morceau suit encore dans la file.
        val suivi = auBout.copy(queue = listOf(piste, piste.copy(mediaId = "2")), queueIndex = 0)
        assertEquals("EN PAUSE", listeningKicker(suivi))
        // La file se répète, ou le titre.
        assertEquals("EN PAUSE", listeningKicker(auBout.copy(repeatMode = RepeatMode.All)))
        assertEquals("EN PAUSE", listeningKicker(auBout.copy(repeatMode = RepeatMode.One)))
        // Le lecteur n'est pas allé au bout.
        assertEquals("EN PAUSE", listeningKicker(auBout.copy(isEnded = false)))
        // Qui se charge pour jouer, il joue.
        assertEquals(
            "EN ÉCOUTE",
            listeningKicker(auBout.copy(isEnded = false, isBuffering = true, playWhenReady = true, showsPlay = false)),
        )
        // Qui se charge en pause (un déplacement), il reste en pause.
        assertEquals("EN PAUSE", listeningKicker(auBout.copy(isEnded = false, isBuffering = true)))
    }

    @Test
    fun `en aleatoire sans ordre de lecture la fin d'une file de plusieurs morceaux ne se conclut pas`() {
        // Sans l'ordre réel (#117), la file ne dit pas ce qui reste, même au
        // dernier rang de la file.
        val auBout = charge.copy(
            positionMs = 200_000L,
            isEnded = true,
            shuffleEnabled = true,
            queue = listOf(piste.copy(mediaId = "2"), piste),
            queueIndex = 1,
        )

        assertEquals("EN PAUSE", listeningKicker(auBout))
    }

    /** Trois morceaux en aléatoire, le courant au rang [rang], tiré dans l'ordre [ordre]. */
    private fun melange(rang: Int, ordre: List<Int>) = charge.copy(
        positionMs = 200_000L,
        isEnded = true,
        shuffleEnabled = true,
        queue = listOf(piste.copy(mediaId = "2"), piste.copy(mediaId = "3"), piste),
        queueIndex = rang,
        playOrder = ordre,
    )

    @Test
    fun `en aleatoire le dernier de l'ordre tire finit la file, meme hors du dernier rang`() {
        assertEquals("ÉCOUTE TERMINÉE", listeningKicker(melange(rang = 0, ordre = listOf(2, 1, 0))))
    }

    @Test
    fun `en aleatoire le dernier rang de la file ne finit rien si l'ordre tire continue`() {
        assertEquals("EN PAUSE", listeningKicker(melange(rang = 2, ordre = listOf(2, 1, 0))))
    }

    @Test
    fun `en aleatoire un ordre qui ne decrit pas la file ne conclut pas a la fin`() {
        // Le rang 1 manque à l'ordre : il ne dit pas ce qui reste.
        assertEquals("EN PAUSE", listeningKicker(melange(rang = 2, ordre = listOf(0, 2))))
    }

    @Test
    fun `en aleatoire un morceau seul dans sa file finit comme sans aleatoire`() {
        val auBout = charge.copy(positionMs = 200_000L, isEnded = true, shuffleEnabled = true)

        assertEquals("ÉCOUTE TERMINÉE", listeningKicker(auBout))
        // La répétition le relancerait encore.
        assertEquals("EN PAUSE", listeningKicker(auBout.copy(repeatMode = RepeatMode.One)))
    }

    @Test
    fun `sans historique l'accueil propose de commencer, sans reprise inventee`() {
        afficher(sansHistorique)

        compose.onAllNodesWithText("REPRENDRE").assertCountEquals(0)
        compose.onNodeWithText("Votre musique est là.").assertExists()
        compose.onNodeWithText("Lancez tout au hasard, ou partez d'une étagère ci-dessous.").assertExists()
        compose.onNodeWithText("Au hasard").performClick()

        assertEquals(listOf(bibliotheque.songs), melanges)
    }

    @Test
    fun `sans musique l'accueil le dit, sans rien proposer a lire`() {
        afficher(HomeUiState(isLoading = false), library = Library(isLoading = false))

        compose.onNodeWithText("Aucun morceau sur l'appareil.", substring = true).assertExists()
        compose.onAllNodesWithText("Au hasard").assertCountEquals(0)
        compose.onAllNodesWithText("Albums").assertCountEquals(0)
    }

    @Test
    fun `une bibliotheque illisible le dit et propose de la relire`() {
        afficher(sansHistorique, library = Library(isLoading = false, errorMessage = "Accès refusé"))

        compose.onNodeWithText("La bibliothèque n'a pas pu être lue.", substring = true).assertExists()
        compose.onAllNodesWithText("Au hasard").assertCountEquals(0)
        compose.onNodeWithText("Réessayer").performClick()

        assertEquals(1, relances)
    }

    // --- La suggestion du jour ---

    private fun bande(song: Song, sorte: SorteDeSuggestion = SorteDeSuggestion.Oubliee) = SuggestionBand(
        piste = PisteDeLAppareil(song),
        kind = sorte,
        kindLabel = if (sorte == SorteDeSuggestion.JamaisEcoutee) "Jamais écouté" else "Vous l'adoriez",
        reason = "4 écoutes · dernière en août",
    )

    /** Une suggestion du serveur (S8), « Lointaine ». */
    private fun bandeDuServeur(
        id: String,
        sorte: SorteDeSuggestion = SorteDeSuggestion.Oubliee,
        dansLHistorique: Boolean = false,
    ) = SuggestionBand(
        piste = PisteDuServeur(SERVEUR_DE_TEST, remoteSong(id, title = "Lointaine")),
        kind = sorte,
        kindLabel = "Vous l'adoriez",
        reason = "4 écoutes · dernière en août",
        dansLHistorique = dansLHistorique,
    )

    @Test
    fun `une suggestion du serveur se joue seule`() {
        // S24 : sans la bibliothèque à sa suite.
        val jouees = mutableListOf<RemoteSong>()
        afficher(
            sansHistorique.copy(suggestion = bandeDuServeur("p")),
            actions = actions.copy(onPlayRemote = { jouees += it }),
        )

        compose.onNodeWithContentDescription("Écouter Lointaine").performClick()

        assertEquals(listOf("p"), jouees.map { it.id })
        assertTrue(joues.isEmpty())
    }

    @Test
    fun `une jamais ecoutee du serveur qu'on a ecoutee depuis se dit ecoutee recemment`() {
        // S24 : l'historique le sait, pas les écoutes récentes de l'appareil.
        val ecoutee = bandeDuServeur("p", SorteDeSuggestion.JamaisEcoutee, dansLHistorique = true)

        assertEquals("Écouté récemment", suggestionLine(ecoutee, recentIds = emptySet()))
        assertEquals(
            "Vous l'adoriez · 4 écoutes · dernière en août",
            suggestionLine(ecoutee.copy(dansLHistorique = false), recentIds = emptySet()),
        )
    }

    @Test
    fun `la carte du morceau charge efface la suggestion du serveur qu'elle montre`() {
        fun chargee(mediaId: String) = PlayerUiState(
            track = PlayingTrack(
                mediaId,
                "Lointaine",
                null,
                null,
                null,
                localSongId = null,
                source = TrackSource.Remote,
            ),
        )

        assertTrue(suggestionShownByCard(bandeDuServeur("p"), chargee("remote:p"), resume = null))
        assertFalse(suggestionShownByCard(bandeDuServeur("p"), chargee("remote:q"), resume = null))
    }

    @Test
    fun `la suggestion dit son morceau et ses deux actions repondent`() {
        afficher(sansHistorique.copy(suggestion = bande(ailleurs)), player = charge)

        compose.onNodeWithText(SUGGESTION_LABEL).assertExists()
        compose.onNodeWithText("Vous l'adoriez · 4 écoutes · dernière en août").assertExists()
        compose.onNodeWithContentDescription("Écouter Ailleurs").performClick()
        compose.onNodeWithContentDescription(ANOTHER_LABEL).performClick()

        // S16 : la piste, puis la bibliothèque à sa suite.
        assertEquals(listOf(bibliotheque.songs to ailleurs), joues)
        assertEquals(1, autres)
    }

    @Test
    fun `le morceau charge n'occupe pas a la fois la carte et la suggestion`() {
        afficher(sansHistorique.copy(suggestion = bande(morceau)), player = charge.copy(isPlaying = true))

        compose.onNodeWithText("EN ÉCOUTE").assertExists()
        compose.onAllNodesWithText(SUGGESTION_LABEL).assertCountEquals(0)
    }

    @Test
    fun `la suggestion ne double pas la carte de reprise`() {
        afficher(avecReprise.copy(suggestion = bande(morceau)))

        compose.onNodeWithText("REPRENDRE").assertExists()
        compose.onAllNodesWithText(SUGGESTION_LABEL).assertCountEquals(0)
    }

    @Test
    fun `une suggestion ecoutee depuis le tirage ne se dit plus jamais ecoutee`() {
        // Le tirage date d'avant l'écoute, que l'historique garde.
        val bande = bande(ailleurs, SorteDeSuggestion.JamaisEcoutee)
        afficher(avecReprise.copy(recentlyPlayed = listOf(ailleurs), suggestion = bande))

        compose.onNodeWithText("Écouté récemment").assertExists()
        compose.onAllNodesWithText("Jamais écouté", substring = true).assertCountEquals(0)
    }

    // --- Les étagères et les rangées ---

    @Test
    fun `une etagere ouvre son onglet, et tout voir ouvre les albums`() {
        afficher(avecReprise.copy(recentlyAdded = bibliotheque.albums))

        compose.onNodeWithText("Artistes").performClick()
        compose.onNodeWithContentDescription("Voir tous les albums").performClick()

        assertEquals(listOf(LibraryTab.Artists, LibraryTab.Albums), onglets)
    }

    @Test
    fun `la reprise a l'ecran garde son album hors des ecoutes`() {
        // Un autre titre du même album, écouté avant : l'album serait dans la rangée.
        afficher(avecReprise.copy(recentlyPlayed = listOf(voisin)))

        compose.onNodeWithText("REPRENDRE").assertExists()
        compose.onAllNodesWithText("Écoutés récemment").assertCountEquals(0)
    }

    @Test
    fun `un morceau charge rend a l'album de la reprise sa place dans les ecoutes`() {
        afficher(avecReprise, player = charge)

        compose.onNodeWithText("Écoutés récemment").assertExists()
    }

    @Test
    fun `une suggestion que la bibliotheque ne connait plus ne s'affiche pas`() {
        val disparu = song(42, title = "Disparu")
        afficher(sansHistorique.copy(suggestion = bande(disparu)))

        compose.onAllNodesWithText(SUGGESTION_LABEL).assertCountEquals(0)
    }

    @Test
    fun `sur une bibliotheque vide la suggestion du serveur se montre et ses deux actions repondent`() {
        // S26 : qui n'écoute que le serveur n'a rien sur l'appareil.
        val jouees = mutableListOf<RemoteSong>()
        afficher(
            sansHistorique.copy(suggestion = bandeDuServeur("p")),
            library = Library(isLoading = false),
            actions = actions.copy(onPlayRemote = { jouees += it }),
        )

        compose.onNodeWithText(SUGGESTION_LABEL).assertExists()
        compose.onNodeWithText("Aucun morceau sur l'appareil.").assertExists()
        compose.onNodeWithContentDescription("Écouter Lointaine").performClick()
        compose.onNodeWithContentDescription(ANOTHER_LABEL).performClick()

        assertEquals(listOf("p"), jouees.map { it.id })
        assertEquals(1, autres)
    }

    @Test
    fun `sur une bibliotheque illisible la suggestion du serveur se montre au-dessus de l'echec`() {
        // S26.
        afficher(
            sansHistorique.copy(suggestion = bandeDuServeur("p")),
            library = Library(isLoading = false, errorMessage = "Accès refusé"),
        )

        compose.onNodeWithText(SUGGESTION_LABEL).assertExists()
        compose.onNodeWithText("La bibliothèque n'a pas pu être lue.").assertExists()
        compose.onNodeWithContentDescription(ANOTHER_LABEL).performClick()

        assertEquals(1, autres)
    }

    @Test
    fun `une bibliotheque illisible qui garde ses morceaux ne montre pas leur suggestion`() {
        // S26 : une relecture en échec garde la dernière liste lue.
        afficher(
            sansHistorique.copy(suggestion = bande(ailleurs)),
            library = bibliotheque.copy(errorMessage = "Accès refusé"),
        )

        compose.onAllNodesWithText(SUGGESTION_LABEL).assertCountEquals(0)
        compose.onNodeWithText("La bibliothèque n'a pas pu être lue.").assertExists()
    }

    @Test
    fun `sur une bibliotheque vide une suggestion de l'appareil ne se montre pas`() {
        // S26 : elle ne se lancerait pas.
        afficher(sansHistorique.copy(suggestion = bande(ailleurs)), library = Library(isLoading = false))

        compose.onAllNodesWithText(SUGGESTION_LABEL).assertCountEquals(0)
        compose.onNodeWithText("Aucun morceau sur l'appareil.").assertExists()
    }

    @Test
    fun `une jamais ecoutee datee dit sa date du tirage en court, celle de l'artiste garde sa raison`() {
        // Le morceau a changé de date depuis le tirage : la raison garde la
        // date retenue au tirage, comme la raison longue du bureau.
        val auTirage = Instant.parse("2026-11-20T12:00:00Z").toEpochMilli()
        val nouveau = ailleurs.copy(addedAtMs = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli())
        fun jamais(ajoutee: Long?) = SuggestionBand(
            piste = PisteDeLAppareil(nouveau),
            kind = SorteDeSuggestion.JamaisEcoutee,
            kindLabel = "Jamais écouté",
            reason = "De Nina Simone, que vous écoutez souvent",
            reasonAddedAtMs = ajoutee,
        )

        assertEquals("ajouté le 20\u00A0nov.", shortReason(jamais(auTirage), ZoneOffset.UTC))
        assertEquals("De Nina Simone, que vous écoutez souvent", shortReason(jamais(null), ZoneOffset.UTC))
    }

    @Test
    fun `une bibliotheque qui se relit fait attendre, sans se dire vide`() {
        // L'état de l'accueil est déjà là ; la bibliothèque, elle, se relit
        // (« Réessayer ») et n'a encore aucun morceau.
        afficher(sansHistorique, library = Library(isLoading = true))

        compose.onNodeWithText("Lecture de la bibliothèque…").assertExists()
        compose.onAllNodesWithText("Aucun morceau sur l'appareil.").assertCountEquals(0)
    }

    @Test
    fun `l'etagere des artistes se lit par son nom et son compte, sans les initiales de l'apercu`() {
        afficher(sansHistorique)

        val lu = compose.onNodeWithText("Artistes").fetchSemanticsNode().config
        assertEquals(
            listOf("Artistes", countOf(bibliotheque.artists.size, "artiste", "artistes")),
            lu[SemanticsProperties.Text].map { it.text },
        )
        assertEquals(null, lu.getOrElseNullable(SemanticsProperties.ContentDescription) { null })
    }

    @Test
    fun `un morceau charge garde sa carte au-dessus d'une bibliotheque vide`() {
        // Un morceau du serveur se joue sans musique sur l'appareil.
        afficher(sansHistorique, library = Library(isLoading = false), player = charge)

        compose.onNodeWithText("EN PAUSE").assertExists()
        compose.onNodeWithText("Aucun morceau sur l'appareil.").assertExists()
    }

    @Test
    fun `un morceau charge garde sa carte au-dessus d'une bibliotheque illisible`() {
        afficher(sansHistorique, library = Library(isLoading = false, errorMessage = "Accès refusé"), player = charge)

        compose.onNodeWithText("EN PAUSE").assertExists()
        compose.onNodeWithText("La bibliothèque n'a pas pu être lue.").assertExists()
    }

    @Test
    fun `la progression de la carte se lit sans se regler`() {
        afficher(avecReprise, player = charge)

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(
                        0.15f,
                        0f..1f,
                    ),
                ),
            )
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
    }

    @Test
    fun `une duree inconnue n'annonce pas de progression`() {
        afficher(avecReprise, player = charge.copy(durationMs = 0L))

        compose.onNodeWithText("EN PAUSE").assertExists()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a police doublee la raison datee tient en entier sur ses trois lignes`() {
        // Mesure réelle du texte (rendu natif), dans une colonne de 195 dp :
        // cette ligne prend juste ses trois lignes. Avec « Il vous attend dans
        // la bibliothèque », ou la raison qui nomme l'artiste, il en faudrait
        // quatre : elles se terminent alors par une ellipse.
        val raison = "ajouté le 28\u00A0nov."
        val bande = bande(ailleurs, SorteDeSuggestion.JamaisEcoutee)
            .copy(
                kindLabel = "Une première écoute",
                reasonAddedAtMs = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli(),
            )
        afficher(
            sansHistorique.copy(suggestion = bande),
            habillage = { contenu ->
                val densite = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(densite.density, fontScale = 2f)) { contenu() }
            },
        )

        val ligne = "Une première écoute · $raison"
        val mises = mutableListOf<TextLayoutResult>()
        val _ = compose.onNodeWithText(ligne, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(mises)
        assertEquals("la ligne est coupée : ${mises.first().lineCount} lignes", false, mises.first().hasVisualOverflow)
    }

    // --- TalkBack et police doublée ---

    @Test
    fun `le lecteur d'ecran trouve les titres et sait ce que fait chaque carte`() {
        afficher(avecReprise.copy(suggestion = bande(ailleurs), recentlyAdded = bibliotheque.albums))

        compose.onNodeWithText("Bonjour.").assert(isHeading())
        compose.onNodeWithText(SUGGESTION_LABEL).assert(isHeading())
        compose.onNodeWithText("Ajouts récents").assert(isHeading())
        compose.onNodeWithText("REPRENDRE").assert(hasClickLabel("Ouvrir l'album"))
        compose.onNodeWithText("Artistes").assert(hasClickAction()).assert(hasRole(Role.Button))
        // Deux disques à l'écran, que TalkBack distingue par ce qu'ils lancent.
        compose.onNodeWithContentDescription("Reprendre Cat's Cradle").assert(hasRole(Role.Button))
        compose.onNodeWithContentDescription("Écouter Ailleurs").assert(hasRole(Role.Button))
        compose.onAllNodesWithContentDescription("Lecture").assertCountEquals(0)
    }

    @Test
    fun `sans historique la pilule se lit au hasard, comme un bouton`() {
        afficher(sansHistorique)

        // Le composant partagé se lit par son texte, que le bouton fusionne.
        compose.onNodeWithText("Au hasard")
            .assert(hasClickAction())
            .assert(hasRole(Role.Button))
    }

    @Test
    fun `a police doublee la pochette de la carte cede la place au titre`() {
        afficher(
            avecReprise,
            player = charge,
            habillage = { contenu ->
                val densite = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(densite.density, fontScale = 2f)) { contenu() }
            },
        )

        // Gouttière 24, marge de la carte 12, pochette 64 et non 96, puis 16.
        compose.onNodeWithText("EN PAUSE", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(116.dp)
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("libellé d'appui « $label »") { node ->
        node.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == label
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}

/** De 17 h 59 min 30 s à 18 h, plus une image pour recomposer. */
private const val HALF_MINUTE_MS = 30_100L
