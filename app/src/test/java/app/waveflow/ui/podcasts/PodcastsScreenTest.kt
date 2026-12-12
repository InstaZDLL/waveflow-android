package app.waveflow.ui.podcasts

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import app.waveflow.ui.navigation.Routes
import app.waveflow.ui.server.SessionStatus
import app.waveflow.ui.server.catalog.CatalogActions
import app.waveflow.ui.server.catalog.PagedList
import app.waveflow.ui.server.catalog.RemoteSearchState
import app.waveflow.ui.server.catalog.ServerCatalogScreen
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La vue des podcasts dans l'écran Serveur, et la page d'un abonnement
 * (`docs/podcasts.md`, P1, P3, P4 et P11), à la largeur d'un petit téléphone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class PodcastsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var ouvertures = 0
    private val joues = mutableListOf<String>()
    private val telecharges = mutableListOf<String>()
    private val abonnementsOuverts = mutableListOf<String>()
    private val demandes = mutableListOf<String>()
    private val desabonnements = mutableListOf<String>()

    private val actions = PodcastActions(
        onOuvrirLaVue = { ouvertures++ },
        onOuvrirAbonnement = { abonnementsOuverts += it.id },
        onJouer = { joues += it.id },
        onTelecharger = { telecharges += it.id },
        onSAbonner = { demandes += it },
    )

    private val catalogue = CatalogActions(
        onSelectTab = {},
        onOpenAccount = {},
        onSearchQueryChange = {},
        onPlaySong = {},
        onOpenAlbum = {},
        onOpenArtist = {},
        onLoadMoreAlbums = {},
        onLoadMoreArtists = {},
        onRetryAlbums = {},
        onRetryArtists = {},
        onPlayRadio = {},
        onLoadRadios = {},
    )

    private fun vue(
        gestion: Boolean = false,
        active: Boolean = true,
        episodes: List<PodcastEpisode> = listOf(
            podcastEpisode(id = "pret", title = "Un récit"),
            podcastEpisode(id = "absent", title = "Pas encore là", etat = EtatDEpisode.Absent),
        ),
        demande: DemandeDAbonnement = DemandeDAbonnement.Aucune,
    ) = VueDesPodcasts(
        apercu = PodcastsDuServeur(
            active = active,
            gestion = gestion,
            abonnements = if (active) listOf(podcastChannel(episodes = 12)) else emptyList(),
        ),
        derniersParus = episodes,
        demande = demande,
    )

    private fun afficher(podcasts: VueDesPodcasts) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                ServerCatalogScreen(
                    albums = PagedList(),
                    artists = PagedList(),
                    radios = PagedList(),
                    search = RemoteSearchState(),
                    nowPlayingMediaId = null,
                    actions = catalogue,
                    podcasts = podcasts,
                    podcastActions = actions,
                )
            }
        }
        compose.onNodeWithContentDescription("Podcasts du serveur").performClick()
        compose.waitForIdle()
    }

    /** Le bouton [texte] de la boîte de dialogue ouverte. */
    private fun dansLeDialogue(texte: String) = hasText(texte) and hasClickAction() and hasAnyAncestor(isDialog())

    private fun present(texte: String) = compose.onAllNodes(hasText(texte)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `la vue des podcasts se relit a son ouverture et montre ses deux sections`() {
        afficher(vue())

        assertEquals("relus à l'ouverture de la vue", 1, ouvertures)
        compose.onNodeWithContentDescription("Compte du serveur").assertIsDisplayed()
        compose.onNodeWithText("Derniers épisodes").assertIsDisplayed()
        compose.onNodeWithText("Abonnements").assertIsDisplayed()
        compose.onNodeWithText("12 épisodes").assertIsDisplayed()
    }

    @Test
    fun `un episode sur le serveur se joue, un autre dit son etat sans se jouer`() {
        afficher(vue())

        compose.onNodeWithText("Un récit").performClick()
        compose.onNodeWithText("Pas encore là").performClick()

        assertEquals(listOf("pret"), joues)
        assertTrue(present("Les Pieds sur terre · Pas encore sur le serveur"))
    }

    @Test
    fun `toucher un abonnement ouvre sa page`() {
        afficher(vue())

        compose.onNodeWithText("12 épisodes").performClick()

        assertEquals(listOf("abonnement-1"), abonnementsOuverts)
    }

    @Test
    fun `sans gestion, aucune action de gestion`() {
        afficher(vue(gestion = false))

        assertTrue(!present("S'abonner"))
        assertTrue(!present("Actualiser"))
        compose.onNodeWithContentDescription("Options de Pas encore là").assertDoesNotExist()
    }

    @Test
    fun `qui gere telecharge un episode absent depuis son menu`() {
        afficher(vue(gestion = true))

        compose.onNodeWithContentDescription("Options de Un récit").assertDoesNotExist()
        compose.onNodeWithContentDescription("Options de Pas encore là").performClick()
        compose.onNodeWithText("Télécharger sur le serveur").performClick()

        assertEquals(listOf("absent"), telecharges)
    }

    @Test
    fun `qui gere voit S'abonner et Actualiser`() {
        afficher(vue(gestion = true))

        // On s'arrête au seuil du formulaire : un champ de saisie dans une
        // boîte de dialogue ne laisse jamais Robolectric au repos
        // (AppNotIdleException, voir PlaylistsScreenTest).
        compose.onNodeWithText("S'abonner").assertHasClickAction()
        compose.onNodeWithText("Actualiser").assertHasClickAction()
        assertTrue(demandes.isEmpty())
    }

    @Test
    fun `S'abonner et Actualiser repondent chacune sur 48 dp`() {
        afficher(vue(gestion = true))

        compose.onNodeWithText("S'abonner").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Actualiser").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `une fonction eteinte sans abonnement le dit`() {
        afficher(vue(active = false, episodes = emptyList()))

        compose.onNodeWithText("Les podcasts ne sont pas activés sur ce serveur.").assertIsDisplayed()
    }

    @Test
    fun `une fonction eteinte dont la relecture echoue le dit, avec Reessayer`() {
        afficher(vue(active = false, episodes = emptyList()).copy(erreur = "Serveur injoignable."))

        compose.onNodeWithText("Les podcasts ne sont pas activés sur ce serveur.").assertIsDisplayed()
        compose.onNodeWithText("Les podcasts n'ont pas pu être relus.").assertIsDisplayed()
        val avant = ouvertures
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(avant + 1, ouvertures)
    }

    @Test
    fun `des podcasts jamais lus se disent en chargement`() {
        afficher(VueDesPodcasts())

        compose.onNodeWithText("Chargement des podcasts…").assertIsDisplayed()
        assertTrue(!present("Ce serveur n'a aucun abonnement."))
    }

    // --- La page d'un abonnement ------------------------------------------------

    private val suivis = mutableListOf<String>()

    private var chargements = 0

    @Test
    fun `la route d'une page garde le serveur d'ou vient l'abonnement`() {
        var lus: Pair<String?, String?>? = null
        compose.setContent {
            val navigation = rememberNavController()
            NavHost(navigation, startDestination = "depart") {
                composable("depart") {
                    LaunchedEffect(Unit) {
                        navigation.navigate(Routes.serverPodcastDetail("abonnement-1", "https://musique.test/"))
                    }
                }
                composable(
                    Routes.SERVER_PODCAST_DETAIL,
                    arguments = listOf(
                        navArgument(Routes.ARG_CHANNEL_ID) { type = NavType.StringType },
                        navArgument(Routes.ARG_SERVEUR) {
                            type = NavType.StringType
                            nullable = true
                        },
                    ),
                ) { entry ->
                    lus = entry.arguments?.getString(Routes.ARG_CHANNEL_ID) to
                        entry.arguments?.getString(Routes.ARG_SERVEUR)
                }
            }
        }
        compose.waitForIdle()

        assertEquals("abonnement-1" to "https://musique.test/", lus)
    }

    private fun page(gestion: Boolean, etat: EtatDEpisode = EtatDEpisode.Pret, apercuIllisible: String? = null) {
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                PodcastChannelScreen(
                    channelId = "abonnement-1",
                    page = PageDAbonnement(
                        id = "abonnement-1",
                        detail = PodcastChannelDetail(
                            podcastChannel(episodes = 1),
                            listOf(podcastEpisode(title = "Un récit", etat = etat)),
                        ),
                        apercuIllisible = apercuIllisible,
                    ),
                    session = SessionStatus.Connected,
                    gestion = gestion,
                    nowPlayingMediaId = null,
                    actions = actions,
                    onBack = {},
                    onLoad = { chargements++ },
                    onSuivre = { suivis += it },
                    onSeDesabonner = { desabonnements += it },
                )
            }
        }
    }

    @Test
    fun `une page dont l'apercu ne se lit pas le dit, avec Reessayer`() {
        page(gestion = false, apercuIllisible = "Serveur injoignable.")
        compose.waitForIdle()

        compose.onNodeWithText("Les actions de gestion n'ont pas pu être lues.").assertIsDisplayed()
        val avant = chargements
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(avant + 1, chargements)
    }

    @Test
    fun `la page d'un abonnement liste ses episodes, qui se jouent`() {
        page(gestion = false)

        compose.onNodeWithText("Un récit").performClick()

        assertEquals(listOf("episode-1"), joues)
        compose.onNodeWithContentDescription("Options de l'abonnement").assertDoesNotExist()
    }

    @Test
    fun `un episode qui se telecharge fait suivre la page, les autres non`() {
        page(gestion = false, etat = EtatDEpisode.EnTelechargement)
        compose.waitForIdle()

        assertEquals("P13 : le suivi part avec la page", listOf("abonnement-1"), suivis)
    }

    @Test
    fun `sans telechargement, la page ne se fait pas suivre`() {
        page(gestion = false)
        compose.waitForIdle()

        assertTrue(suivis.isEmpty())
    }

    @Test
    fun `se desabonner demande confirmation`() {
        page(gestion = true)

        compose.onNodeWithContentDescription("Options de l'abonnement").performClick()
        compose.onNodeWithText("Se désabonner").performClick()
        assertTrue("rien avant la confirmation", desabonnements.isEmpty())
        compose.onNode(dansLeDialogue("Se désabonner")).performClick()

        assertEquals(listOf("abonnement-1"), desabonnements)
    }
}
