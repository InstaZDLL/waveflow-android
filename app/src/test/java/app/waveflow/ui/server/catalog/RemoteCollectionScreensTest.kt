package app.waveflow.ui.server.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteArtistDetail
import app.waveflow.model.RemoteSong
import app.waveflow.model.ThemeChoice
import app.waveflow.playback.mediaId
import app.waveflow.testing.remoteSong
import app.waveflow.ui.perso.PersoDeLEntite
import app.waveflow.ui.server.SessionStatus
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

/**
 * Les pages d'album et d'artiste du serveur, posées sur la page de collection
 * du lot 5 : ce qu'elles montrent, ce qu'elles lancent, et ce qu'elles font
 * d'un détail qui n'est pas le leur.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class RemoteCollectionScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val songs = listOf(
        remoteSong(id = "a", title = "Première Lueur", artist = "Aurore", trackNumber = 1),
        remoteSong(id = "b", title = "Ciel Bas", artist = "Invité", trackNumber = 2),
    )

    private fun album(id: String, title: String) = RemoteAlbum(
        id = id,
        title = title,
        artist = "Aurore",
        artistId = "artiste-1",
        year = 2024,
        artworkUri = null,
    )

    private val nuit = RemoteAlbumDetail(album = album("album-1", "Nuit Blanche"), songs = songs)

    private var file: List<RemoteSong>? = null
    private var lancee: RemoteSong? = null
    private var melangee: List<RemoteSong>? = null
    private var demandes = 0
    private var retours = 0
    private val ouverts = mutableListOf<String>()

    @Composable
    private fun Album(
        albumId: String,
        state: AlbumDetailState,
        nowPlaying: String? = null,
        session: SessionStatus = SessionStatus.Connected,
        garde: RemoteAlbumDetail? = null,
        onLoad: () -> Unit = {},
    ) {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            RemoteAlbumScreen(
                albumId = albumId,
                state = state,
                session = session,
                nowPlayingMediaId = nowPlaying,
                onBack = { retours++ },
                onPlay = { queue, song ->
                    file = queue
                    lancee = song
                },
                onShuffle = { melangee = it },
                onLoad = {
                    demandes++
                    onLoad()
                },
                garde = garde,
            )
        }
    }

    private fun poserAlbum(
        albumId: String,
        state: AlbumDetailState,
        nowPlaying: String? = null,
        session: SessionStatus = SessionStatus.Connected,
    ) {
        compose.setContent { Album(albumId, state, nowPlaying, session) }
    }

    private fun poserArtiste(
        artistId: String,
        state: ArtistDetailState,
        session: SessionStatus = SessionStatus.Connected,
    ) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                RemoteArtistScreen(
                    artistId = artistId,
                    state = state,
                    session = session,
                    onBack = { retours++ },
                    onOpenAlbum = { ouverts += it.id },
                    onLoad = { demandes++ },
                )
            }
        }
    }

    private fun present(texte: String): Boolean =
        compose.onAllNodes(hasText(texte)).fetchSemanticsNodes().isNotEmpty()

    /** Un texte qui paraît, même au milieu d'un autre : un message vit dans une phrase. */
    private fun contient(texte: String): Boolean =
        compose.onAllNodes(hasText(texte, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `l'album dit son nom en titre, sa ligne, et ses pistes`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", value = nuit))

        compose.onNode(hasText("Nuit Blanche") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("Album · 2 titres · 2 min").assertIsDisplayed()
        compose.onNodeWithText("Première Lueur").assertIsDisplayed()
        // L'artiste d'une piste ne se dit que s'il n'est pas celui de l'album.
        compose.onNodeWithText("Invité").assertIsDisplayed()
        assertEquals(1, compose.onAllNodes(hasText("Aurore")).fetchSemanticsNodes().size)
    }

    @Test
    fun `lire part de la premiere piste, aleatoire melange l'album, une piste lance l'album a elle`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", value = nuit))

        compose.onNodeWithText("Lire").performClick()
        assertEquals(songs, file)
        assertEquals(songs[0], lancee)

        compose.onNodeWithText("Aléatoire").performClick()
        assertEquals(songs, melangee)

        compose.onNodeWithText("Ciel Bas").performClick()
        assertEquals(songs, file)
        assertEquals(songs[1], lancee)
    }

    @Test
    fun `la piste en lecture prend l'accent`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", value = nuit), nowPlaying = songs[1].mediaId)

        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Morceau courant"))
            .assert(hasText("Ciel Bas"))
    }

    @Test
    fun `un album garde se montre et se joue quand le serveur ne repond pas`() {
        compose.setContent {
            Album("album-1", AlbumDetailState("album-1", errorMessage = "Serveur injoignable."), garde = nuit)
        }

        assertFalse(contient("Serveur injoignable."))
        val avant = demandes
        compose.onNodeWithText("Recharger depuis le serveur").performClick()
        assertEquals(avant + 1, demandes)
        compose.onNodeWithText("Ciel Bas").performClick()

        assertEquals(songs, file)
        assertEquals("b", lancee?.id)
    }

    @Test
    fun `un album garde se montre encore quand le serveur n'en a plus aucun titre`() {
        val vide = nuit.copy(songs = emptyList())
        compose.setContent { Album("album-1", AlbumDetailState("album-1", value = vide), garde = nuit) }

        compose.onNodeWithText("Ciel Bas").assertIsDisplayed()
    }

    @Test
    fun `un album vide ne propose ni Lire ni Aleatoire, et le dit`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", value = nuit.copy(songs = emptyList())))

        assertTrue(!present("Lire") && !present("Aléatoire"))
        compose.onNodeWithText("Rien à écouter ici.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `le partage d'un album attend ses titres`() {
        var etat by mutableStateOf(AlbumDetailState(id = "album-1", isLoading = true))
        var garde by mutableStateOf<RemoteAlbumDetail?>(null)
        val perso = PersoDeLEntite(false, 0, {}, {}, compte = "compte", onPartager = {})
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                RemoteAlbumScreen(
                    albumId = "album-1",
                    state = etat,
                    session = SessionStatus.Connected,
                    nowPlayingMediaId = null,
                    onBack = {},
                    onPlay = { _, _ -> },
                    onShuffle = {},
                    onLoad = {},
                    persoDe = { perso },
                    garde = garde,
                )
            }
        }
        val partage = { compose.onAllNodesWithContentDescription("Partager le lien").fetchSemanticsNodes().size }
        assertEquals(0, partage())

        etat = AlbumDetailState(id = "album-1", value = nuit.copy(songs = emptyList()))
        compose.waitForIdle()
        assertEquals(0, partage())

        // La copie du téléphone se montre, mais le lien se fait des titres du serveur.
        garde = nuit
        etat = AlbumDetailState(id = "album-1", errorMessage = "Serveur injoignable.")
        compose.waitForIdle()
        compose.onNodeWithText("Ciel Bas").assertIsDisplayed()
        assertEquals(0, partage())

        etat = AlbumDetailState(id = "album-1", value = nuit)
        compose.waitForIdle()
        assertEquals(1, partage())
    }

    @Test
    fun `pendant le chargement, ni titre ni commande, mais l'attente et le retour`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", isLoading = true))

        compose.onNodeWithText("Chargement de l'album…", substring = true).assertIsDisplayed()
        assertTrue(!present("Lire"))
        compose.onNodeWithContentDescription("Retour").performClick()
        assertEquals(1, retours)
    }

    @Test
    fun `l'album d'une autre page ne s'affiche pas sur celle-ci`() {
        // Le ViewModel ne tient qu'un détail d'album : revenir sur A après
        // avoir ouvert B montrait B sous la route de A, et Lire lançait B.
        val autre = RemoteAlbumDetail(album = album("album-2", "Autre Disque"), songs = listOf(remoteSong(id = "z")))
        poserAlbum("album-1", AlbumDetailState(id = "album-2", value = autre))

        assertTrue("l'album B ne doit pas paraître sous la route de A", !present("Autre Disque"))
        compose.onNodeWithText("Chargement de l'album…", substring = true).assertIsDisplayed()
    }

    @Test
    fun `un echec le dit, et Reessayer redemande l'album`() {
        poserAlbum("album-1", AlbumDetailState(id = "album-1", errorMessage = "Serveur injoignable."))

        compose.onNodeWithText("Serveur injoignable.", substring = true).assertIsDisplayed()
        val avant = demandes
        compose.onNodeWithText("Réessayer").performClick()

        assertEquals(avant + 1, demandes)
    }

    @Test
    fun `restauree pendant la relecture de la session, la page attend sans perdre sa place, puis demande l'album`() {
        val long = nuit.copy(songs = (1..60).map { remoteSong(id = "p$it", title = "Piste $it") })
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var relue by mutableStateOf(false)
        var charge by mutableStateOf(false)
        restauration.setContent {
            // Recréée après la mort du processus, la page naît pendant que la
            // session se relit en fond, sur un ViewModel neuf qui ne tient rien.
            val recreee = remember { ++compositions } > 1
            val session = if (recreee && !relue) SessionStatus.Restoring else SessionStatus.Connected
            val etat = if (recreee && !charge) AlbumDetailState() else AlbumDetailState(id = "album-1", value = long)
            // Le serveur répond aussitôt à la demande.
            Album("album-1", etat, session = session, onLoad = { if (recreee) charge = true })
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToKey("p40")
        compose.onNodeWithText("Piste 40").assertIsDisplayed()
        val avant = demandes

        restauration.emulateSavedInstanceStateRestore()

        // Ni « Session fermée », ni liste composée sur la seule erreur : celle-ci
        // aurait pris la position sauvée avant que l'album revienne.
        assertTrue("pendant la relecture, la session n'est pas fermée", !contient("Reconnectez-vous"))
        compose.onNodeWithText("Chargement de l'album…", substring = true).assertExists()
        assertTrue(
            "pas de liste pendant la relecture",
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                .fetchSemanticsNodes().isEmpty(),
        )
        assertEquals("rien à demander sans jeton", avant, demandes)

        relue = true
        compose.waitForIdle()

        assertEquals("la relecture aboutie, l'album est demandé", avant + 1, demandes)
        compose.onNodeWithText("Piste 40").assertIsDisplayed()
    }

    @Test
    fun `restauree, une premiere reponse en echec garde la place de la page jusqu'a Reessayer`() {
        val long = nuit.copy(songs = (1..60).map { remoteSong(id = "p$it", title = "Piste $it") })
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var appels by mutableStateOf(0)
        restauration.setContent {
            // Recréée, la page demande son détail d'elle-même ; le serveur ne
            // répond pas à cette première demande, puis répond à Réessayer.
            val recreee = remember { ++compositions } > 1
            val etat = when {
                !recreee -> AlbumDetailState(id = "album-1", value = long)
                appels < 2 -> AlbumDetailState(id = "album-1", errorMessage = "Serveur injoignable.")
                else -> AlbumDetailState(id = "album-1", value = long)
            }
            Album("album-1", etat, onLoad = { if (recreee) appels++ })
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToKey("p40")
        compose.onNodeWithText("Piste 40").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()

        // L'erreur et Réessayer, sans liste : composée sur son seul en-tête et
        // l'erreur, elle aurait pris la position sauvée.
        compose.onNodeWithText("Serveur injoignable.", substring = true).assertExists()
        assertTrue(
            "pas de liste sur une erreur",
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                .fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithContentDescription("Retour").assertExists()
        compose.onNodeWithText("Réessayer").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Piste 40").assertIsDisplayed()
    }

    @Test
    fun `une relecture qui aboutit sans session dit la session fermee, sans rien demander`() {
        var session by mutableStateOf(SessionStatus.Restoring)
        compose.setContent { Album("album-1", AlbumDetailState(), session = session) }

        compose.onNodeWithText("Chargement de l'album…", substring = true).assertIsDisplayed()
        assertTrue(!contient("Reconnectez-vous"))

        session = SessionStatus.Closed
        compose.waitForIdle()

        compose.onNodeWithText("Reconnectez-vous depuis la vue Serveur", substring = true).assertIsDisplayed()
        assertTrue(!present("Chargement de l'album…"))
        assertEquals(0, demandes)
    }

    @Test
    fun `la page d'un artiste attend la relecture de la session, puis demande l'artiste`() {
        var session by mutableStateOf(SessionStatus.Restoring)
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                RemoteArtistScreen(
                    artistId = "artiste-1",
                    state = ArtistDetailState(),
                    session = session,
                    onBack = {},
                    onOpenAlbum = {},
                    onLoad = { demandes++ },
                )
            }
        }

        compose.onNodeWithText("Chargement de l'artiste…", substring = true).assertIsDisplayed()
        assertTrue(!contient("Reconnectez-vous"))
        assertEquals(0, demandes)

        session = SessionStatus.Connected
        compose.waitForIdle()

        assertEquals(1, demandes)
    }

    @Test
    fun `apres la mort du processus, la position dans un long album revient une fois l'album recharge`() {
        val long = nuit.copy(songs = (1..60).map { remoteSong(id = "p$it", title = "Piste $it") })
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var recharge by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la page s'ouvre avant que le détail ne revienne du serveur.
            val recreee = remember { ++compositions } > 1
            val etat = if (recreee && !recharge) {
                AlbumDetailState(id = "album-1", isLoading = true)
            } else {
                AlbumDetailState(id = "album-1", value = long)
            }
            Album("album-1", etat)
        }

        compose.onNode(hasText("Piste 1")).assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToKey("p40")
        compose.onNodeWithText("Piste 40").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Chargement de l'album…", substring = true).assertExists()
        recharge = true
        compose.waitForIdle()

        compose.onNodeWithText("Piste 40").assertIsDisplayed()
    }

    @Test
    fun `la page d'un artiste montre son nom, ses albums en tuiles, et ouvre celui qu'on touche`() {
        val detail = RemoteArtistDetail(
            artist = RemoteArtist(id = "artiste-1", name = "Aurore", albumCount = 3, artworkUri = null),
            albums = listOf(album("x", "Matin"), album("y", "Midi"), album("z", "Soir")),
        )
        poserArtiste("artiste-1", ArtistDetailState(id = "artiste-1", value = detail))

        compose.onNode(hasText("Aurore") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("Artiste · 3 albums").assertIsDisplayed()
        // Le serveur rend des albums, pas des pistes : rien à lancer d'ici.
        assertTrue(!present("Lire"))

        compose.onNodeWithText("Soir").performClick()
        assertEquals(listOf("z"), ouverts)
    }

    @Test
    fun `un album ferme par un changement de serveur le dit, sans Reessayer`() {
        // Réessayer demanderait au nouveau serveur un identifiant de l'ancien.
        poserAlbum("album-1", AlbumDetailState(id = "album-1", errorMessage = OTHER_SERVER))

        compose.onNodeWithText("venait d'un autre serveur", substring = true).assertIsDisplayed()
        assertTrue("aucun Réessayer sur la page d'un autre serveur", !present("Réessayer"))
        compose.onNodeWithContentDescription("Retour").assertIsDisplayed()
    }

    @Test
    fun `un album restaure sans session le dit, au lieu d'attendre pour toujours`() {
        // Après la mort du processus sans session, la page ne demande jamais
        // le détail, et le ViewModel neuf n'a l'identifiant d'aucune page.
        poserAlbum("album-1", AlbumDetailState(errorMessage = SESSION_CLOSED), session = SessionStatus.Closed)

        compose.onNodeWithText("Reconnectez-vous depuis la vue Serveur", substring = true).assertIsDisplayed()
        assertTrue(!present("Chargement de l'album…"))
        compose.onNodeWithContentDescription("Retour").assertIsDisplayed()
    }

    @Test
    fun `un artiste restaure sans session le dit, au lieu d'attendre pour toujours`() {
        poserArtiste("artiste-1", ArtistDetailState(errorMessage = SESSION_CLOSED), session = SessionStatus.Closed)

        compose.onNodeWithText("Reconnectez-vous depuis la vue Serveur", substring = true).assertIsDisplayed()
        assertTrue(!present("Chargement de l'artiste…"))
        compose.onNodeWithContentDescription("Retour").assertIsDisplayed()
    }

    @Test
    fun `la premiere rangee de tuiles ne touche pas l'en-tete de l'artiste`() {
        val detail = RemoteArtistDetail(
            artist = RemoteArtist(id = "artiste-1", name = "Aurore", albumCount = 1, artworkUri = null),
            albums = listOf(album("x", "Matin")),
        )
        poserArtiste("artiste-1", ArtistDetailState(id = "artiste-1", value = detail))

        val ligne = compose.onNodeWithText("Artiste · 1 album").getUnclippedBoundsInRoot()
        // La tuile fusionne ses textes en un seul nœud : son haut est celui de sa pochette.
        val tuile = compose.onNodeWithText("Matin").getUnclippedBoundsInRoot()
        val ecart = tuile.top - ligne.bottom
        assertTrue("écart de $ecart sous l'en-tête", ecart >= 20.dp)
    }

    @Test
    fun `l'artiste d'une autre page ne s'affiche pas sur celle-ci`() {
        val autre = RemoteArtistDetail(
            artist = RemoteArtist(id = "artiste-2", name = "Crépuscule", albumCount = 1, artworkUri = null),
            albums = listOf(album("x", "Matin")),
        )
        poserArtiste("artiste-1", ArtistDetailState(id = "artiste-2", value = autre))

        assertTrue(!present("Crépuscule"))
        compose.onNodeWithText("Chargement de l'artiste…", substring = true).assertIsDisplayed()
    }
}
