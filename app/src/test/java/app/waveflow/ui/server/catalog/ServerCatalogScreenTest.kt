package app.waveflow.ui.server.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.waveflow.model.PodcastsDuServeur
import app.waveflow.model.RadioStation
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.podcasts.PodcastActions
import app.waveflow.ui.podcasts.VueDesPodcasts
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
 * le compte, les radios, et ce que dit une lecture qui échoue. Les podcasts ont
 * leurs tests (`PodcastsScreenTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h800dp-xhdpi")
class ServerCatalogScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var comptes = 0
    private val onglets = mutableListOf<LibraryTab>()
    private val radiosJouees = mutableListOf<String>()
    private var lecturesDesRadios = 0
    private var lecturesDesPodcasts = 0

    private val actions = CatalogActions(
        onSelectTab = { onglets += it },
        onOpenAccount = { comptes++ },
        onPlayRadio = { radiosJouees += it.id },
        onLoadRadios = { lecturesDesRadios++ },
    )

    private fun station(i: Int) =
        RadioStation(id = "st-$i", name = "Station $i", streamUrl = "http://flux.test/$i", artworkUri = null)

    private fun lues(nombre: Int) = RadiosState(stations = (1..nombre).map(::station), lues = true)

    @Composable
    private fun Vue(
        radios: RadiosState,
        actions: CatalogActions = this.actions,
        podcasts: VueDesPodcasts = VueDesPodcasts(),
    ) {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            ServerCatalogScreen(
                radios = radios,
                nowPlayingMediaId = null,
                actions = actions,
                podcasts = podcasts,
                podcastActions = PodcastActions(onOuvrirLaVue = { lecturesDesPodcasts++ }),
            )
        }
    }

    private fun afficher(radios: RadiosState) = compose.setContent { Vue(radios) }

    /** La grille, et non le sélecteur, qui défile aussi mais en largeur. */
    private val grille = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun present(texte: String): Boolean =
        compose.onAllNodes(hasText(texte)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `la vue garde l'en-tete de la bibliotheque, Serveur ouvert, et en sort par une pastille`() {
        afficher(lues(4))

        compose.onNodeWithText("Bibliothèque").assertIsDisplayed()
        compose.onNodeWithText("Serveur").assertIsSelected()
        compose.onNodeWithText("Titres").performClick()

        assertEquals(listOf(LibraryTab.Songs), onglets)
    }

    @Test
    fun `le compte s'ouvre depuis la vue`() {
        afficher(lues(4))

        compose.onNodeWithContentDescription("Compte du serveur").performClick()

        assertEquals(1, comptes)
    }

    @Test
    fun `la vue ne montre que radios et podcasts, sans champ ni catalogue`() {
        afficher(lues(4))

        assertTrue("les radios d'abord", present("Station 1"))
        compose.onNodeWithContentDescription("Radios du serveur").assertIsSelected()
        compose.onNodeWithContentDescription("Podcasts du serveur").assertIsNotSelected()
        compose.onNodeWithContentDescription("Albums du serveur").assertDoesNotExist()
        compose.onNodeWithContentDescription("Artistes du serveur").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun `apres la mort du processus, la grille retrouve sa position une fois les radios revenues`() {
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var revenue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la vue s'ouvre pendant que les radios se relisent.
            val recreee = remember { ++compositions } > 1
            Vue(if (recreee && !revenue) RadiosState() else lues(40))
        }
        // L'en-tête et le choix des vues précèdent les lignes : l'élément 21
        // est la station 20, en haut de l'écran.
        compose.onNode(grille).performScrollToIndex(21)
        compose.onNodeWithText("Station 20").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Chargement des radios…", substring = true).assertExists()
        revenue = true
        compose.waitForIdle()

        compose.onNodeWithText("Station 20").assertIsDisplayed()
        assertTrue("la grille est revenue en haut", !present("Bibliothèque"))
    }

    @Test
    fun `apres la mort du processus, l'echec de la lecture ne coute pas la position`() {
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var revenue by mutableStateOf(false)
        restauration.setContent {
            // Recréée, la vue s'ouvre sur l'échec de la lecture, et Réessayer
            // la ramène.
            val recreee = remember { ++compositions } > 1
            Vue(
                if (recreee && !revenue) RadiosState(errorMessage = "Serveur injoignable.") else lues(40),
                // L'ouverture de la vue lit aussi : seul le second appel, celui
                // de Réessayer, ramène la liste.
                actions.copy(onLoadRadios = { if (recreee && ++lecturesDesRadios > 1) revenue = true }),
            )
        }
        compose.onNode(grille).performScrollToIndex(21)
        compose.onNodeWithText("Station 20").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Les radios n'ont pas pu être lues.", substring = true).assertExists()
        compose.onNodeWithText("Réessayer").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Station 20").assertIsDisplayed()
        assertTrue("la grille est revenue en haut", !present("Bibliothèque"))
    }

    // --- La vue ouverte, gardée avec la route ---

    @Test
    fun `apres la mort du processus, les podcasts restent ouverts`() {
        val restauration = StateRestorationTester(compose)
        restauration.setContent { Vue(lues(4)) }
        compose.onNodeWithContentDescription("Podcasts du serveur").performClick()

        restauration.emulateSavedInstanceStateRestore()

        compose.onNodeWithContentDescription("Podcasts du serveur").assertIsSelected()
        assertTrue(!present("Station 1"))
    }

    @Test
    fun `apres la mort du processus, les podcasts retrouvent leur position une fois relus`() {
        val lus = VueDesPodcasts(
            apercu = PodcastsDuServeur(active = true, gestion = false, abonnements = listOf(podcastChannel())),
            derniersParus = (1..40).map { podcastEpisode(id = "ep-$it", title = "Récit $it") },
        )
        val restauration = StateRestorationTester(compose)
        var compositions = 0
        var revenus by mutableStateOf(false)
        restauration.setContent {
            val recreee = remember { ++compositions } > 1
            Vue(lues(4), podcasts = if (recreee && !revenus) VueDesPodcasts() else lus)
        }
        compose.onNodeWithContentDescription("Podcasts du serveur").performClick()
        compose.onNode(grille).performScrollToIndex(22)
        compose.onNodeWithText("Récit 20").assertIsDisplayed()

        restauration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Chargement des podcasts…", substring = true).assertExists()
        revenus = true
        compose.waitForIdle()

        compose.onNodeWithText("Récit 20").assertIsDisplayed()
        assertTrue("la grille est revenue en haut", !present("Bibliothèque"))
    }

    // --- Les radios (docs/radios.md, D1 à D3) ---

    @Test
    fun `chaque ouverture de la vue relit les radios, et toucher une station la joue`() {
        afficher(lues(2))
        compose.waitForIdle()
        assertEquals("lues à l'ouverture", 1, lecturesDesRadios)
        assertEquals("les podcasts attendent leur vue", 0, lecturesDesPodcasts)

        compose.onNodeWithContentDescription("Podcasts du serveur").performClick()
        compose.waitForIdle()
        assertEquals(1, lecturesDesPodcasts)
        compose.onNodeWithContentDescription("Radios du serveur").performClick()
        compose.waitForIdle()
        assertEquals("relues au retour", 2, lecturesDesRadios)

        compose.onNodeWithText("Station 2").performClick()
        assertEquals(listOf("st-2"), radiosJouees)
    }

    @Test
    fun `des radios jamais lues se disent en chargement, et non absentes`() {
        // La vue s'ouvre avant la réponse : « aucune radio » mentirait.
        afficher(RadiosState())

        compose.onNodeWithText("Chargement des radios…").assertIsDisplayed()
        assertTrue(!present("Ce compte n'a aucune radio."))
    }

    @Test
    fun `une liste de radios lue et vide le dit`() {
        afficher(RadiosState(lues = true))

        compose.onNodeWithText("Ce compte n'a aucune radio.").assertIsDisplayed()
    }

    @Test
    fun `une relecture qui echoue garde les stations et le dit dessous`() {
        afficher(lues(3).copy(errorMessage = "Serveur injoignable."))

        assertTrue(present("Station 1"))
        compose.onNodeWithText("La liste n'a pas pu être relue.").assertIsDisplayed()
        compose.waitForIdle()
        val avant = lecturesDesRadios
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(avant + 1, lecturesDesRadios)
    }
}
