package app.waveflow.ui.server.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.remoteSong
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La vue Serveur de la bibliothèque, connectée : l'en-tête de la bibliothèque,
 * le champ, les albums et les artistes page par page, et ce que dit une page
 * qui échoue.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h800dp-xhdpi")
class ServerCatalogScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var pagesAlbums = 0
    private var reprisesAlbums = 0
    private var pagesArtistes = 0
    private var comptes = 0
    private val ouverts = mutableListOf<String>()
    private val artistesOuverts = mutableListOf<String>()
    private val joues = mutableListOf<RemoteSong>()
    private val onglets = mutableListOf<LibraryTab>()
    private val requetes = mutableListOf<String>()
    private val radiosJouees = mutableListOf<String>()
    private var lecturesDesRadios = 0

    private val actions = CatalogActions(
        onSelectTab = { onglets += it },
        onOpenAccount = { comptes++ },
        onSearchQueryChange = { requetes += it },
        onPlaySong = { joues += it },
        onOpenAlbum = { ouverts += it.id },
        onOpenArtist = { artistesOuverts += it.id },
        onLoadMoreAlbums = { pagesAlbums++ },
        onLoadMoreArtists = { pagesArtistes++ },
        onRetryAlbums = { reprisesAlbums++ },
        onRetryArtists = {},
        onPlayRadio = { radiosJouees += it.id },
        onLoadRadios = { lecturesDesRadios++ },
    )

    private fun album(i: Int) = RemoteAlbum(
        id = "album-$i",
        title = "Album $i",
        artist = "Artiste $i",
        artistId = null,
        year = null,
        artworkUri = null,
    )

    private fun afficher(
        albums: PagedList<RemoteAlbum>,
        artists: PagedList<RemoteArtist> = PagedList(),
        search: RemoteSearchState = RemoteSearchState(),
        radios: PagedList<RadioStation> = PagedList(),
        enLecture: String? = null,
    ) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = albums,
                    artists = artists,
                    radios = radios,
                    search = search,
                    nowPlayingMediaId = enLecture,
                    actions = actions,
                )
            }
        }
    }

    /** La grille, et non le sélecteur, qui défile aussi mais en largeur. */
    private val grille = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun present(texte: String): Boolean =
        compose.onAllNodes(hasText(texte)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `la vue garde l'en-tete de la bibliotheque, Serveur ouvert, et en sort par une pastille`() {
        afficher(PagedList(items = (1..4).map(::album)))

        compose.onNodeWithText("Bibliothèque").assertIsDisplayed()
        compose.onNodeWithText("Serveur").assertIsSelected()
        compose.onNodeWithText("Titres").performClick()

        assertEquals(listOf(LibraryTab.Songs), onglets)
    }

    @Test
    fun `la grille demande la page suivante en approchant de sa fin`() {
        afficher(PagedList(items = (1..40).map(::album)))

        // Le haut de la grille est loin de la fin : rien ne part.
        assertEquals(0, pagesAlbums)

        compose.onNode(grille).performScrollToKey("album-album-40")
        compose.waitForIdle()

        assertTrue("la page suivante n'a pas été demandée", pagesAlbums >= 1)
    }

    @Test
    fun `revenir sur une vue arretee pres de sa fin redemande sa suite`() {
        // Chaque vue a sa grille, qui garde ses dernières mesures quand on la
        // quitte : au retour, rien de ce que lit la pagination n'avait changé,
        // et la suite des albums n'était plus demandée.
        val artistes = (1..4).map { RemoteArtist(id = "ar-$it", name = "Voix $it", albumCount = 1, artworkUri = null) }
        afficher(PagedList(items = (1..4).map(::album)), artists = PagedList(items = artistes))
        compose.waitForIdle()
        val albumsAvant = pagesAlbums

        compose.onNodeWithContentDescription("Artistes du serveur").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Albums du serveur").performClick()
        compose.waitForIdle()

        assertEquals("le retour sur les albums doit redemander leur suite", albumsAvant + 1, pagesAlbums)
    }

    @Test
    fun `toucher une tuile ouvre son album`() {
        afficher(PagedList(items = (1..4).map(::album)))

        compose.onNodeWithText("Album 3").performClick()

        assertEquals(listOf("album-3"), ouverts)
    }

    @Test
    fun `l'echec d'une page suivante se dit au pied, et Reessayer ne redemande qu'elle`() {
        // Repartir de la première page effaçait les albums lus et ramenait la
        // grille en haut : le pied doit redemander la seule page manquante.
        afficher(PagedList(items = (1..6).map(::album), errorMessage = "Serveur injoignable."))
        val avant = pagesAlbums

        compose.onNode(grille).performScrollToKey("pied")
        compose.onNodeWithText("La suite n'a pas pu être lue.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Album 1").assertExists()
        compose.onNodeWithText("Réessayer").performClick()

        assertEquals("la page manquante doit être redemandée", avant + 1, pagesAlbums)
        assertEquals("rien ne doit repartir de zéro", 0, reprisesAlbums)
    }

    @Test
    fun `l'echec de la premiere page le dit, et Reessayer repart de zero`() {
        afficher(PagedList(errorMessage = "Session expirée. Reconnectez-vous."))

        compose.onNodeWithText("Le catalogue n'a pas pu être lu.", substring = true).assertIsDisplayed()
        // L'échec tient dans l'écran : la pagination le prendrait pour une fin
        // de liste et redemanderait la page, sans fin sur un serveur qui refuse.
        assertEquals("rien ne doit redemander la première page", 0, pagesAlbums)
        compose.onNodeWithText("Réessayer").performClick()

        assertEquals(1, reprisesAlbums)
    }

    @Test
    fun `un serveur sans album le dit`() {
        afficher(PagedList(endReached = true))

        compose.onNodeWithText("Ce serveur n'a aucun album.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `les artistes s'ouvrent par leur pastille, en lignes, et se paginent a part`() {
        val artistes = (1..3).map { RemoteArtist(id = "ar-$it", name = "Voix $it", albumCount = it, artworkUri = null) }
        afficher(PagedList(items = (1..4).map(::album)), artists = PagedList(items = artistes))

        compose.onNodeWithContentDescription("Artistes du serveur").performClick()
        compose.onNodeWithText("Voix 2").assertIsDisplayed()
        compose.onNodeWithText("2 albums").assertIsDisplayed()
        assertTrue("les albums ne doivent plus paraître", !present("Album 1"))

        compose.onNodeWithText("Voix 3").performClick()
        assertEquals(listOf("ar-3"), artistesOuverts)
    }

    @Test
    fun `le compte s'ouvre depuis la vue`() {
        afficher(PagedList(items = (1..4).map(::album)))

        compose.onNodeWithContentDescription("Compte du serveur").performClick()

        assertEquals(1, comptes)
    }

    @Test
    fun `taper la premiere lettre garde le champ et son clavier`() {
        // La liste laisse la place aux résultats dès la première lettre : si
        // le champ changeait de conteneur, il perdrait le focus, et le clavier
        // se refermerait à chaque recherche.
        var recherche by mutableStateOf(RemoteSearchState())
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = PagedList(items = (1..30).map(::album)),
                    artists = PagedList(),
                    radios = PagedList(),
                    search = recherche,
                    nowPlayingMediaId = null,
                    actions = CatalogActions(
                        onSelectTab = {},
                        onOpenAccount = {},
                        onSearchQueryChange = { recherche = recherche.copy(query = it) },
                        onPlaySong = {},
                        onOpenAlbum = {},
                        onOpenArtist = {},
                        onLoadMoreAlbums = {},
                        onLoadMoreArtists = {},
                        onRetryAlbums = {},
                        onRetryArtists = {},
                        onPlayRadio = {},
                        onLoadRadios = {},
                    ),
                )
            }
        }

        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("é")
        compose.waitForIdle()

        assertEquals("é", recherche.query)
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun `les resultats d'une recherche se groupent, et un titre se lit seul`() {
        val chanson = remoteSong(id = "s1", title = "Écho")
        afficher(
            PagedList(items = (1..4).map(::album)),
            search = RemoteSearchState(
                query = "écho",
                results = RemoteSearchResults(songs = listOf(chanson), albums = listOf(album(9))),
            ),
        )

        compose.onNodeWithText("Titres · 1").assertIsDisplayed()
        compose.onNodeWithText("Albums · 1").assertIsDisplayed()
        assertTrue("la liste des albums cède la place aux résultats", !present("Album 1"))

        compose.onNodeWithText("Écho").performClick()
        assertEquals(listOf(chanson), joues)
    }

    @Test
    fun `une autre requete se lit depuis ses premiers resultats`() {
        val chansons = (1..40).map { remoteSong(id = "s$it", title = "Chanson $it") }
        var recherche by mutableStateOf(
            RemoteSearchState(query = "beatles", results = RemoteSearchResults(songs = chansons)),
        )
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = PagedList(),
                    artists = PagedList(),
                    radios = PagedList(),
                    search = recherche,
                    nowPlayingMediaId = null,
                    actions = actions,
                )
            }
        }
        compose.onNode(grille).performScrollToKey("titre-s40")
        assertTrue(!present("Bibliothèque"))

        recherche = RemoteSearchState(query = "queen", results = RemoteSearchResults(songs = chansons.take(30)))
        compose.waitForIdle()

        compose.onNodeWithText("Bibliothèque").assertIsDisplayed()
        compose.onNodeWithText("Chanson 1").assertIsDisplayed()
    }

    @Test
    fun `une recherche sans resultat le dit`() {
        afficher(PagedList(items = (1..4).map(::album)), search = RemoteSearchState(query = "zzz"))

        compose.onNodeWithText("Aucun résultat sur le serveur pour « zzz ».", substring = true).assertIsDisplayed()
    }

    @Test
    fun `apres la mort du processus, la grille retrouve sa position une fois la premiere page revenue`() {
        val chargee = PagedList(items = (1..40).map(::album))
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var revenue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la vue s'ouvre pendant que la première page se recharge.
            val recreee = remember { ++compositions } > 1
            val albums = if (recreee && !revenue) PagedList(isLoading = true) else chargee
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = albums,
                    artists = PagedList(),
                    radios = PagedList(),
                    search = RemoteSearchState(),
                    nowPlayingMediaId = null,
                    actions = actions,
                )
            }
        }
        // L'en-tête, le champ et le choix des vues précèdent les tuiles :
        // l'élément 30 est l'album 28, en haut de l'écran.
        compose.onNode(grille).performScrollToIndex(30)
        compose.onNodeWithText("Album 28").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Chargement des albums…", substring = true).assertExists()
        revenue = true
        compose.waitForIdle()

        compose.onNodeWithText("Album 28").assertIsDisplayed()
        assertTrue("la grille est revenue en haut", !present("Bibliothèque"))
    }

    @Test
    fun `apres la mort du processus, l'echec de la premiere page ne coute pas la position`() {
        val chargee = PagedList(items = (1..40).map(::album))
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var revenue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la vue s'ouvre sur l'échec de sa première page, et
            // Réessayer la ramène.
            val recreee = remember { ++compositions } > 1
            val albums = if (recreee && !revenue) PagedList(errorMessage = "Serveur injoignable.") else chargee
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = albums,
                    artists = PagedList(),
                    radios = PagedList(),
                    search = RemoteSearchState(),
                    nowPlayingMediaId = null,
                    actions = actions.copy(onRetryAlbums = { revenue = true }),
                )
            }
        }
        compose.onNode(grille).performScrollToIndex(30)
        compose.onNodeWithText("Album 28").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Le catalogue n'a pas pu être lu.", substring = true).assertExists()
        compose.onNodeWithText("Réessayer").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Album 28").assertIsDisplayed()
        assertTrue("la grille est revenue en haut", !present("Bibliothèque"))
    }

    // --- Les radios (docs/radios.md, D1 à D3) ---

    private fun station(i: Int) =
        RadioStation(id = "st-$i", name = "Station $i", streamUrl = "http://flux.test/$i", artworkUri = null)

    @Test
    fun `la pastille Radios relit les radios, et toucher une station la joue`() {
        afficher(
            PagedList(items = (1..4).map(::album)),
            radios = PagedList(items = (1..2).map(::station), endReached = true),
        )
        assertEquals("rien avant la vue", 0, lecturesDesRadios)

        compose.onNodeWithContentDescription("Radios du serveur").performClick()
        compose.waitForIdle()
        assertEquals("relues à l'ouverture de la vue", 1, lecturesDesRadios)

        compose.onNodeWithText("Station 2").performClick()
        assertEquals(listOf("st-2"), radiosJouees)
    }

    @Test
    fun `des radios jamais lues se disent en chargement, et non absentes`() {
        // La vue s'ouvre avant la réponse : « aucune radio » mentirait.
        afficher(PagedList(items = (1..4).map(::album)), radios = PagedList())

        compose.onNodeWithContentDescription("Radios du serveur").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Chargement des radios…").assertIsDisplayed()
        assertTrue(!present("Ce compte n'a aucune radio."))
    }

    @Test
    fun `une liste de radios lue et vide le dit`() {
        afficher(PagedList(items = (1..4).map(::album)), radios = PagedList(endReached = true))

        compose.onNodeWithContentDescription("Radios du serveur").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Ce compte n'a aucune radio.").assertIsDisplayed()
    }
}
