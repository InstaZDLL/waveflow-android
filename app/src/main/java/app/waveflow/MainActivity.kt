package app.waveflow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.model.AppPreferences
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.ServerSession
import app.waveflow.model.Song
import app.waveflow.model.ThemeChoice
import app.waveflow.playback.voiceRequestOf
import app.waveflow.ui.actualisation.ActualisationViewModel
import app.waveflow.ui.actualisation.EffetsDActualisation
import app.waveflow.ui.actualisation.TirerPourActualiser
import app.waveflow.ui.browse.AlbumScreen
import app.waveflow.ui.browse.ArtistScreen
import app.waveflow.ui.cache.CacheViewModel
import app.waveflow.ui.formatDuration
import app.waveflow.ui.home.HomeActions
import app.waveflow.ui.home.HomeScreen
import app.waveflow.ui.home.HomeViewModel
import app.waveflow.ui.horsligne.AvecLaMusiqueGardee
import app.waveflow.ui.horsligne.CibleGardee
import app.waveflow.ui.horsligne.CollectionGardeeScreen
import app.waveflow.ui.horsligne.EffetsHorsLigne
import app.waveflow.ui.horsligne.HorsLigneViewModel
import app.waveflow.ui.horsligne.MusiqueGardee
import app.waveflow.ui.horsligne.OuvrirDepuisLesMenus
import app.waveflow.ui.horsligne.albumGarde
import app.waveflow.ui.horsligne.avecLesFichesGardees
import app.waveflow.ui.horsligne.ligneDesReglages
import app.waveflow.ui.horsligne.musiqueDuCompte
import app.waveflow.ui.library.LibraryActions
import app.waveflow.ui.library.LibraryScreen
import app.waveflow.ui.library.LibraryViewModel
import app.waveflow.ui.library.filtreApplique
import app.waveflow.ui.library.navigatingSongMenu
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.navigation.PlaybackPanel
import app.waveflow.ui.navigation.Routes
import app.waveflow.ui.navigation.WaveFlowShell
import app.waveflow.ui.navigation.currentShellLayout
import app.waveflow.ui.navigation.openTabAsState
import app.waveflow.ui.navigation.rememberTabNavController
import app.waveflow.ui.navigation.selectLibraryTab
import app.waveflow.ui.navigation.selectLibraryTabRoot
import app.waveflow.ui.navigation.selectTab
import app.waveflow.ui.navigation.showsTopBar
import app.waveflow.ui.navigation.topBarTitle
import app.waveflow.ui.permission.AudioPermissionGate
import app.waveflow.ui.permission.hasAudioPermission
import app.waveflow.ui.perso.DonneesPersoViewModel
import app.waveflow.ui.perso.FavorisActions
import app.waveflow.ui.perso.FavorisScreen
import app.waveflow.ui.perso.NotationDePiste
import app.waveflow.ui.perso.PersoDe
import app.waveflow.ui.perso.menuDePiste
import app.waveflow.ui.perso.persoDe
import app.waveflow.ui.perso.persoDeLaPiste
import app.waveflow.ui.perso.rememberNotationDePiste
import app.waveflow.ui.player.LyricsVisibility
import app.waveflow.ui.player.MiniPlayerActions
import app.waveflow.ui.player.NowPlayingActions
import app.waveflow.ui.player.NowPlayingScreen
import app.waveflow.ui.player.PlayerViewModel
import app.waveflow.ui.player.QueueSheet
import app.waveflow.ui.playlists.ActionsDePlaylist
import app.waveflow.ui.playlists.ActionsDuServeur
import app.waveflow.ui.playlists.AddToPlaylistSheet
import app.waveflow.ui.playlists.EffetsDuServeur
import app.waveflow.ui.playlists.EtatIntelligente
import app.waveflow.ui.playlists.FeuilleDAjoutAuServeur
import app.waveflow.ui.playlists.PlaylistDetailScreen
import app.waveflow.ui.playlists.PlaylistDuServeurScreen
import app.waveflow.ui.playlists.PlaylistIntelligenteScreen
import app.waveflow.ui.playlists.PlaylistsDuServeurViewModel
import app.waveflow.ui.playlists.PlaylistsScreen
import app.waveflow.ui.playlists.PlaylistsViewModel
import app.waveflow.ui.playlists.avecLeServeur
import app.waveflow.ui.playlists.sectionDuServeur
import app.waveflow.ui.podcasts.PodcastChannelScreen
import app.waveflow.ui.podcasts.PodcastsViewModel
import app.waveflow.ui.podcasts.podcastActions
import app.waveflow.ui.quality.StreamQualityViewModel
import app.waveflow.ui.search.ActionsDuServeurCherche
import app.waveflow.ui.search.SearchScreen
import app.waveflow.ui.search.SearchViewModel
import app.waveflow.ui.search.vueDeLaRecherche
import app.waveflow.ui.server.ActionsDeConnexion
import app.waveflow.ui.server.ServerAccountScreen
import app.waveflow.ui.server.ServerSignInScreen
import app.waveflow.ui.server.ServerViewModel
import app.waveflow.ui.server.SessionStatus
import app.waveflow.ui.server.catalog.CatalogActions
import app.waveflow.ui.server.catalog.CatalogViewModel
import app.waveflow.ui.server.catalog.RemoteAlbumScreen
import app.waveflow.ui.server.catalog.RemoteArtistScreen
import app.waveflow.ui.server.catalog.ServerCatalogScreen
import app.waveflow.ui.server.openServerFromSettings
import app.waveflow.ui.server.ouvrirDansLeNavigateur
import app.waveflow.ui.settings.SettingsScreen
import app.waveflow.ui.settings.SettingsViewModel
import app.waveflow.ui.theme.SystemBarsFollowTheme
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll

class MainActivity : ComponentActivity() {

    /**
     * Le même que celui de l'écran : `viewModel()` le retrouve dans le magasin
     * de l'activité sous la même clé. Il ne sert ici qu'à relayer une demande
     * vocale.
     */
    private val playerViewModel: PlayerViewModel by viewModels { PlayerViewModel.Factory }

    /** Le même que celui que compose [WaveFlowRoot], comme le lecteur : il attend le retour du navigateur. */
    private val serverViewModel: ServerViewModel by viewModels { ServerViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Une activité recréée (rotation, retour d'un processus tué) garde
        // l'intention qui l'a lancée : la demande vocale a déjà été relayée.
        // Rouverte depuis les récents, elle la reçoit aussi, marquée cette
        // fois : `voiceRequestOf` l'écarte.
        if (savedInstanceState == null) relayer(intent)
        enableEdgeToEdge()
        setContent {
            // Au-dessus du thème, et non dans un écran : le choix habille toute
            // l'application, pas la page où on le fait.
            val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
            val preferences by settingsViewModel.preferences.collectAsStateWithLifecycle()

            WaveFlowTheme(theme = preferences.theme) {
                // L'appel d'`onCreate` suit le système ; les icônes des barres
                // suivent ensuite le thème choisi (#109).
                SystemBarsFollowTheme()
                AvecLaMusiqueGardee {
                    WaveFlowRoot(
                        preferences = preferences,
                        onThemeChange = settingsViewModel::setTheme,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Le retour au premier plan relève les données personnelles (D10 de
        // `docs/donnees-personnelles.md`) : pas de minuteur, ni de socket.
        val container = (application as WaveFlowApp).container
        container.releveDesDonnees.reveiller()
        // Une connexion laissée en attente au navigateur a pu expirer
        // (C5 de `docs/connexion-navigateur.md`).
        container.connexionParNavigateur.auPremierPlan()
    }

    override fun onResume() {
        super.onResume()
        // Une demande vocale attend la liaison au service (R10 de
        // `docs/recherche-vocale.md`). Seuls les écrans gardés par la
        // permission audio la lancent ; Réglages ou Serveur n'en sont pas. La
        // liaison suit donc la permission, quel que soit l'écran : au premier
        // plan, au retour des paramètres système, après une recréation.
        // Le service a pu lire la bibliothèque avant l'accord : elle se relit de
        // même, que l'écran soit gardé ou non. `load` et `connect` sont idempotents.
        if (hasAudioPermission()) {
            (application as WaveFlowApp).container.libraryStore.load()
            playerViewModel.connect()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        relayer(intent)
    }

    private fun relayer(intent: Intent?) {
        relayVoiceSearch(intent)
        if (demandeLeServeur(intent)) serverViewModel.revenuDuNavigateur()
    }

    /**
     * « Joue Nevermind » dit à l'Assistant du téléphone : l'intention
     * `MEDIA_PLAY_FROM_SEARCH` est transmise au service, qui la résout comme
     * celle d'Android Auto (R10 de `docs/recherche-vocale.md`).
     *
     * La demande part quand l'activité lie le service, à sa reprise
     * ([onResume]) si la permission audio est accordée. Sans elle, la demande
     * attend, sauf si une lecture du serveur a déjà lié le service : la recherche
     * ne lit que la bibliothèque de l'appareil (R1), et ne trouverait rien.
     */
    private fun relayVoiceSearch(intent: Intent?) {
        voiceRequestOf(intent)?.let(playerViewModel::playFromSearch)
    }
}

/**
 * Ouvre dans le navigateur les pages de connexion, et mène au retour à la vue
 * Serveur, où que l'on ait été, le lecteur plein écran et les feuilles compris
 * (D6 de `docs/connexion-navigateur.md`).
 */
@Composable
private fun AllerRetourAuNavigateur(
    serverViewModel: ServerViewModel,
    navController: NavHostController,
    onRetour: () -> Unit,
) {
    val auRetour by rememberUpdatedState(onRetour)
    LaunchedEffect(serverViewModel, navController) {
        serverViewModel.retours.collect {
            // À froid, la pile ne naît qu'avec le `NavHost`, après cet effet.
            val _ = navController.currentBackStackEntryFlow.first()
            auRetour()
            navController.selectLibraryTabRoot(LibraryTab.Server)
        }
    }

    val context = LocalContext.current
    val cycleDeVie = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(serverViewModel, context, cycleDeVie) {
        cycleDeVie.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            serverViewModel.pageAOuvrir.filterNotNull().collect {
                serverViewModel.ouvrirLaPage { page -> ouvrirDansLeNavigateur(context, page) }
            }
        }
    }
}

/**
 * Albums, Artistes ou Titres : l'appareil et la copie du compte ouvert
 * (`docs/bibliotheque-unifiee.md`, U1 à U18).
 *
 * Sans la permission audio, un compte ouvert garde la copie du serveur, sous
 * l'invite ; sans compte, la porte entière (U6).
 */
@Composable
private fun BibliothequeUnifiee(
    tab: LibraryTab,
    libraryViewModel: LibraryViewModel,
    playerViewModel: PlayerViewModel,
    nowPlayingMediaId: String?,
    navController: NavHostController,
    persoDesEntites: PersoDe,
    actualisation: ActualisationViewModel,
    onAddToPlaylist: (Song) -> Unit,
    garde: @Composable (
        sansPermission: @Composable (invite: @Composable () -> Unit) -> Unit,
        content: @Composable () -> Unit,
    ) -> Unit,
) {
    // À l'ouverture de la vue, et au retour de l'application sur elle.
    LifecycleStartEffect(libraryViewModel) {
        libraryViewModel.bibliothequeOuverte()
        onStopOrDispose { }
    }
    val publie by libraryViewModel.etat.collectAsStateWithLifecycle()
    // Lue pour se recomposer dès qu'elle change, avant l'état suivant (U7).
    // Course non éprouvée ici ; aMontrer l'est.
    val session by libraryViewModel.session.collectAsStateWithLifecycle()
    val sessionFermee = session !is ServerSession.Connected
    val etat = libraryViewModel.aMontrer(publie)
    val notation = rememberNotationDePiste()
    val actions = actionsDeLaBibliotheque(
        libraryViewModel,
        playerViewModel,
        navController,
        persoDesEntites,
        onAddToPlaylist,
        notation,
    )

    val ecran: @Composable (invite: (@Composable () -> Unit)?) -> Unit = { invite ->
        // Le téléphone se suit déjà tout seul : sous son filtre, tirer n'apprendrait rien.
        val montreLeServeur = filtreApplique(etat, sansPermission = invite != null) != FiltreDeSource.Appareil
        TirerPourActualiser(actualisation, possible = montreLeServeur) {
            LibraryScreen(
                etat = etat,
                tab = tab,
                nowPlayingMediaId = nowPlayingMediaId,
                inviteDeLAppareil = invite,
                actions = actions,
            )
        }
    }
    garde({ invite -> if (sessionFermee) invite() else ecran(invite) }) { ecran(null) }
    notation.Feuille(persoDesEntites, sessionFermee = sessionFermee)
}

/** Ce que font les lignes de la Bibliothèque et de la Recherche : la page et la file de leur source (U17, U18). */
@Suppress("LongParameterList") // Ce que touche une ligne, de l'une ou l'autre source.
private fun actionsDeLaBibliotheque(
    libraryViewModel: LibraryViewModel,
    playerViewModel: PlayerViewModel,
    navController: NavHostController,
    persoDesEntites: PersoDe,
    onAddToPlaylist: (Song) -> Unit,
    notation: NotationDePiste,
) = LibraryActions(
    onSelectTab = navController::selectLibraryTab,
    onPlay = playerViewModel::playFrom,
    onOpenAlbum = { navController.navigate(Routes.albumDetail(it.id)) },
    onOpenArtist = { navController.navigate(Routes.artistDetail(it.id)) },
    songMenu = navigatingSongMenu(navController, onAddToPlaylist),
    onRetry = libraryViewModel::retry,
    onPlayRemote = playerViewModel::playRemoteFrom,
    onOpenRemoteAlbum = { navController.navigate(Routes.serverAlbumDetail(it.id)) },
    onOpenRemoteArtist = { navController.navigate(Routes.serverArtistDetail(it.id)) },
    menuDuServeur = { song ->
        menuDePiste(persoDesEntites(EntiteDuServeur(SORTE_PISTE, song.id))) { compte ->
            notation.ouvrir(compte, song.id, song.title)
        }
    },
    onFiltrer = libraryViewModel::filtrer,
    onReleverMaintenant = libraryViewModel::releverMaintenant,
    onReessayerLeCatalogue = libraryViewModel::reessayerLeCatalogue,
    onAccepter = libraryViewModel::accepter,
    onRefuser = libraryViewModel::refuser,
)

/**
 * La Recherche, dans ce que montre la Bibliothèque et sous le même filtre
 * (`docs/bibliotheque-unifiee.md`, U19 à U21). Sans la permission audio, un
 * compte ouvert cherche sur le serveur, sous l'invite (U6).
 */
@Composable
private fun RechercheUnifiee(
    searchViewModel: SearchViewModel,
    libraryViewModel: LibraryViewModel,
    playerViewModel: PlayerViewModel,
    nowPlayingMediaId: String?,
    navController: NavHostController,
    persoDesEntites: PersoDe,
    onAddToPlaylist: (Song) -> Unit,
    garde: @Composable (
        sansPermission: @Composable (invite: @Composable () -> Unit) -> Unit,
        content: @Composable () -> Unit,
    ) -> Unit,
) {
    LifecycleStartEffect(libraryViewModel, searchViewModel) {
        libraryViewModel.rechercheOuverte()
        searchViewModel.ecranOuvert(true)
        onStopOrDispose { searchViewModel.ecranOuvert(false) }
    }
    val requete by searchViewModel.query.collectAsStateWithLifecycle()
    val trouvaille by searchViewModel.trouvaille.collectAsStateWithLifecycle()
    val reponse by searchViewModel.reponse.collectAsStateWithLifecycle()
    val publie by libraryViewModel.etat.collectAsStateWithLifecycle()
    // Lue pour se recomposer dès qu'elle change, comme dans la Bibliothèque (U7).
    // Course non éprouvée ici ; aMontrer l'est.
    val session by libraryViewModel.session.collectAsStateWithLifecycle()
    val sessionFermee = session !is ServerSession.Connected
    val etat = libraryViewModel.aMontrer(publie)
    val notation = rememberNotationDePiste()
    val actions = actionsDeLaBibliotheque(
        libraryViewModel,
        playerViewModel,
        navController,
        persoDesEntites,
        onAddToPlaylist,
        notation,
    )

    val ecran: @Composable (invite: (@Composable () -> Unit)?) -> Unit = { invite ->
        val sansPermission = invite != null
        LaunchedEffect(sansPermission) { searchViewModel.accesALAppareil(accorde = !sansPermission) }
        SearchScreen(
            query = requete,
            vue = remember(requete, etat, trouvaille, reponse, sansPermission) {
                vueDeLaRecherche(requete, etat, trouvaille, reponse, sansPermission)
            },
            nowPlayingMediaId = nowPlayingMediaId,
            onQueryChange = searchViewModel::onQueryChange,
            actions = actions,
            serveur = ActionsDuServeurCherche(
                onChercher = searchViewModel::chercherSurLeServeur,
                onSuite = searchViewModel::suiteDuServeur,
            ),
            inviteDeLAppareil = invite,
        )
    }
    garde({ invite -> if (sessionFermee) invite() else ecran(invite) }) { ecran(null) }
    notation.Feuille(persoDesEntites, sessionFermee = sessionFermee)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WaveFlowRoot(
    preferences: AppPreferences,
    onThemeChange: (ThemeChoice) -> Unit,
) {
    val libraryViewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory)
    val playerViewModel: PlayerViewModel = viewModel(factory = PlayerViewModel.Factory)
    val playlistsViewModel: PlaylistsViewModel = viewModel(factory = PlaylistsViewModel.Factory)
    val searchViewModel: SearchViewModel =
        viewModel(factory = SearchViewModel.factory(libraryViewModel.etat))
    val serverViewModel: ServerViewModel = viewModel(factory = ServerViewModel.Factory)
    val catalogViewModel: CatalogViewModel = viewModel(factory = CatalogViewModel.Factory)
    val podcastsViewModel: PodcastsViewModel = viewModel(factory = PodcastsViewModel.Factory)
    val cacheViewModel: CacheViewModel = viewModel(factory = CacheViewModel.Factory)
    val qualityViewModel: StreamQualityViewModel = viewModel(factory = StreamQualityViewModel.Factory)
    // La même instance que celle qui habille le thème : demandée ici, au-dessus
    // du NavHost, elle est rangée chez l'activité comme l'autre.
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
    val persoViewModel: DonneesPersoViewModel = viewModel(factory = DonneesPersoViewModel.Factory)
    val serveurViewModel: PlaylistsDuServeurViewModel = viewModel(factory = PlaylistsDuServeurViewModel.Factory)
    val horsLigneViewModel: HorsLigneViewModel = viewModel(factory = HorsLigneViewModel.Factory)
    val actualisation: ActualisationViewModel = viewModel(factory = ActualisationViewModel.Factory)

    val library by libraryViewModel.library.collectAsStateWithLifecycle()
    val playerState by playerViewModel.state.collectAsStateWithLifecycle()
    val playlistsState by playlistsViewModel.state.collectAsStateWithLifecycle()
    val serverState by serverViewModel.state.collectAsStateWithLifecycle()
    val cacheState by cacheViewModel.state.collectAsStateWithLifecycle()
    // Le favori et la note de toute entité du serveur que montre un écran
    // (`docs/donnees-personnelles.md`, D23 à D25) ; rien sans session.
    val vuePerso by persoViewModel.vue.collectAsStateWithLifecycle()
    // Les playlists du serveur (`docs/playlists-du-serveur.md`) : leur section,
    // et l'ajout et le partage depuis le menu de toute piste du serveur.
    val etatDuServeur by serveurViewModel.etat.collectAsStateWithLifecycle()
    var pisteAAjouterAuServeur by remember { mutableStateOf<Pair<String, String>?>(null) }
    val persoDesEntites: PersoDe = { entite ->
        persoDe(vuePerso, entite, persoViewModel::basculerFavori, persoViewModel::noter)?.avecLeServeur(
            entite,
            onAjouter = { compte, trackId -> pisteAAjouterAuServeur = compte to trackId },
            onPartager = { compte, partagee ->
                if (partagee.sorte == SORTE_PISTE) {
                    serveurViewModel.partager(compte, listOf(partagee.id), null)
                } else {
                    catalogViewModel.albumDetail.value.value?.takeIf { it.album.id == partagee.id }?.let {
                        serveurViewModel.partager(compte, it.songs.map { piste -> piste.id }, it.album.title)
                    }
                }
            },
        )
    }
    // Les états du catalogue sont collectés dans leurs destinations, et non
    // ici : chargés à la racine, chaque page reçue recomposerait le Scaffold,
    // le NavHost et tous les écrans.

    val navController = rememberTabNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // L'onglet allumé suit la pile, pas la route : un album ouvert depuis
    // l'accueil vit dans la pile de l'accueil.
    val openTab by navController.openTabAsState()

    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var songToAdd by remember { mutableStateOf<Song?>(null) }

    val nowPlayingId = playerState.track?.localSongId
    val hasTrack = playerState.track != null

    // Les écritures de playlist qui échouent se signalent une fois, sans
    // remplacer le contenu de l'écran.
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        playlistsViewModel.errors.collect { snackbarHostState.showSnackbar(it) }
    }
    EffetsDuServeur(serveurViewModel, snackbarHostState)
    EffetsHorsLigne(horsLigneViewModel, snackbarHostState)
    EffetsDActualisation(actualisation, snackbarHostState)

    // Une lecture qui échoue ne se voit nulle part ailleurs : le lecteur garde
    // la piste affichée, à l'arrêt, sans rien dire de plus.
    LaunchedEffect(Unit) {
        playerViewModel.errors.collect { snackbarHostState.showSnackbar(it) }
    }

    // Une piste longue reprise à son signet le dit, et propose le début
    // (`docs/donnees-personnelles.md`, D29). Le retour au début, et
    // l'effacement du signet, ne valent que si la même piste joue encore.
    LaunchedEffect(Unit) {
        persoViewModel.reprises.collect { reprise ->
            val choix = snackbarHostState.showSnackbar(
                message = "Repris à ${formatDuration(reprise.positionMs)}",
                actionLabel = "Depuis le début",
                duration = SnackbarDuration.Long,
            )
            if (choix == SnackbarResult.ActionPerformed) {
                persoViewModel.depuisLeDebut(reprise, playerViewModel::revenirAuDebut)
            }
        }
    }

    // Une déconnexion qui ne s'enregistre pas le dit aussi : la page du
    // compte s'est fermée, et rien n'est effacé (D8 bis).
    LaunchedEffect(Unit) {
        serverViewModel.deconnexionsRatees.collect { ratee ->
            val choix = snackbarHostState.showSnackbar(
                message = ratee.message,
                actionLabel = "Réessayer",
                duration = SnackbarDuration.Long,
            )
            if (choix == SnackbarResult.ActionPerformed) ratee.reessayer()
        }
    }

    // Un signet ou des données qui ne s'effacent pas le disent, d'où qu'on
    // vienne, et se réessaient sans rouvrir la session (D8 bis, D29).
    LaunchedEffect(Unit) {
        persoViewModel.echecs.collect { echec ->
            val choix = snackbarHostState.showSnackbar(
                message = echec.message,
                actionLabel = "Réessayer",
                duration = SnackbarDuration.Long,
            )
            if (choix == SnackbarResult.ActionPerformed) persoViewModel.reessayer(echec)
        }
    }

    // Le compte de la piste en cours est celui de son début (N3), que tient le
    // service : ses actions personnelles ne s'offrent que sous lui (D24).
    val mediaIdEnCours = playerState.track?.mediaId
    val lectureEnCours by persoViewModel.lecture.collectAsStateWithLifecycle()

    // Si la file se vide, il n'y a plus rien à afficher en plein écran.
    LaunchedEffect(hasTrack) {
        if (!hasTrack) playerExpanded = false
    }

    BackHandler(enabled = playerExpanded) { playerExpanded = false }

    // Le panneau de lecture se masque ; le choix survit à une rotation et à la
    // mort du processus.
    var panelHidden by rememberSaveable { mutableStateOf(false) }
    // Sans la permission audio, la porte remplace l'accueil : son salut, et
    // l'entrée des réglages qu'il porte à côté du dock, ne sont pas composés.
    // La barre du haut la reprend alors. Lu d'emblée sur la permission, pour
    // qu'aucune barre ne passe au démarrage ; vrai dès que l'accueil se compose.
    val context = LocalContext.current
    var homeShown by remember { mutableStateOf(context.hasAudioPermission()) }
    val shell = currentShellLayout(hasTrack = hasTrack, panelHidden = panelHidden)
    // Les réglages s'ouvrent d'où qu'on vienne, mais pas deux fois de suite.
    val openSettings: () -> Unit = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } }
    // Les paroles se lisent dans le lecteur plein écran et dans le panneau de
    // lecture ; elles ne se cherchent que tant que l'un d'eux les montre (P6
    // de `docs/paroles.md`).
    val lyricsState by playerViewModel.lyrics.collectAsStateWithLifecycle()
    val lyricsVisibility = remember(playerViewModel) { LyricsVisibility(playerViewModel::lyricsOnScreen) }
    // La file entière, ouverte depuis le panneau de lecture.
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    AllerRetourAuNavigateur(
        serverViewModel,
        navController,
        // Tout ce qui se pose par-dessus les destinations.
        onRetour = {
            playerExpanded = false
            queueOpen = false
            songToAdd = null
            pisteAAjouterAuServeur = null
        },
    )
    val nowPlayingActions = NowPlayingActions(
        onCollapse = { playerExpanded = false },
        onTogglePlayPause = playerViewModel::togglePlayPause,
        onSkipNext = playerViewModel::skipNext,
        onSkipPrevious = playerViewModel::skipPrevious,
        onSeek = playerViewModel::seekTo,
        onToggleShuffle = playerViewModel::toggleShuffle,
        onCycleRepeat = playerViewModel::cycleRepeatMode,
        onPlayQueueItem = playerViewModel::playQueueItem,
        onMoveQueueItem = playerViewModel::moveQueueItem,
        onRemoveQueueItem = playerViewModel::removeQueueItem,
        onStartSleepTimer = playerViewModel::startSleepTimer,
        onCancelSleepTimer = playerViewModel::cancelSleepTimer,
        onSleepTimerRemainingMs = playerViewModel::sleepTimerRemainingMs,
        onSetPlaybackSpeed = playerViewModel::setPlaybackSpeed,
        onMarkAbLoop = playerViewModel::markAbLoop,
        onToggleLyrics = playerViewModel::toggleLyrics,
        onRetryLyrics = playerViewModel::retryLyrics,
        onLyricsOnScreen = { lyricsVisibility.set(LyricsVisibility.NOW_PLAYING, it) },
    )
    val playerActions = MiniPlayerActions(
        onExpand = { playerExpanded = true },
        onTogglePlayPause = playerViewModel::togglePlayPause,
        onSkipNext = playerViewModel::skipNext,
        onSkipPrevious = playerViewModel::skipPrevious,
    )
    val panelActions = nowPlayingActions.copy(onLyricsOnScreen = { lyricsVisibility.set(LyricsVisibility.PANEL, it) })

    Box(modifier = Modifier.fillMaxSize()) {
        WaveFlowShell(
            layout = shell,
            selectedTab = openTab?.destination,
            onSelectTab = navController::selectTab,
            onOpenSettings = openSettings,
            onShowPanel = { panelHidden = false },
            player = playerState,
            playerActions = playerActions,
            // Inutile de composer le mini-lecteur ou le panneau sous le lecteur
            // plein écran, qui les recouvre entièrement.
            showPlayback = !playerExpanded,
            panel = { largeur ->
                PlaybackPanel(
                    state = playerState,
                    actions = panelActions,
                    lyrics = lyricsState,
                    onExpand = playerActions.onExpand,
                    onOpenQueue = { queueOpen = true },
                    onHide = { panelHidden = true },
                    modifier = largeur,
                )
            },
        ) { pageInsets ->
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                // La page s'arrête au-dessus du dock : la Snackbar aussi.
                // Sous le lecteur plein écran, elle passe au-dessus de lui.
                contentWindowInsets = pageInsets,
                snackbarHost = { if (!playerExpanded) SnackbarHost(snackbarHostState) },
                topBar = barreDuHaut@{
                    // Une page de Sonic porte son titre, son sélecteur, son champ et
                    // son retour : la barre ne s'y dessine pas. L'accueil non plus :
                    // son salut porte les réglages, sauf quand la porte de la
                    // permission le remplace.
                    val accueilSansSalut = currentRoute == Routes.HOME && !shell.rail && !homeShown
                    if (!showsTopBar(currentRoute) && !accueilSansSalut) return@barreDuHaut
                    TopAppBar(
                        windowInsets = pageInsets,
                        title = { Text(topBarTitle(currentRoute)) },
                        actions = {
                            // Les réglages s'ouvrent d'où qu'on vienne : ils
                            // gouvernent l'application, ils n'appartiennent pas
                            // à une section. Le compte du serveur s'y trouve
                            // désormais, plutôt que dans l'en-tête d'un onglet.
                            // À côté du rail, c'est lui qui les porte.
                            if (!shell.rail) {
                                IconButton(onClick = openSettings) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = "Réglages",
                                    )
                                }
                            }
                        },
                    )
                },
            ) { innerPadding ->
                /**
                 * Porte de permission audio, posée autour du seul contenu qui lit
                 * la bibliothèque de l'appareil.
                 *
                 * Elle enveloppe chaque écran concerné plutôt que le `NavHost` :
                 * l'onglet Serveur n'a besoin d'aucune permission, et sortir le
                 * `NavHost` de la porte le recomposerait dans un autre sous-arbre,
                 * lui faisant perdre sa pile de navigation.
                 *
                 * Sans modificateur : les marges du `Scaffold` sont déjà posées sur
                 * le `NavHost` qui l'englobe, les redonner ici les doublerait sur
                 * le message de refus.
                 */
                // Sans la permission, `sansPermission` montre l'invite, seule ou à
                // côté de ce qui ne lit pas l'appareil (`docs/playlists-du-serveur.md`, PL1).
                val garde: @Composable (
                    sansPermission: @Composable (invite: @Composable () -> Unit) -> Unit,
                    content: @Composable () -> Unit,
                ) -> Unit = { sansPermission, content ->
                    AudioPermissionGate(sansPermission = sansPermission) {
                        // Ne démarre le scan et la connexion au service qu'une fois
                        // la permission acquise. Les deux appels sont idempotents,
                        // ce qui permet de les relancer à chaque écran gardé.
                        LaunchedEffect(Unit) {
                            libraryViewModel.onAudioAccessGranted()
                            playerViewModel.connect()
                        }
                        content()
                    }
                }
                val gated: @Composable (@Composable () -> Unit) -> Unit = { content -> garde({ it() }, content) }

                val ouvrirLeGarde: (CibleGardee) -> Unit = {
                    navController.navigate(Routes.keptDetail(it.sorte, it.id)) { launchSingleTop = true }
                }
                OuvrirDepuisLesMenus(ouvrirLeGarde)
                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    composable(Routes.HOME) {
                        gated {
                            SideEffect { homeShown = true }
                            val homeViewModel: HomeViewModel =
                                viewModel(factory = HomeViewModel.Factory)
                            val homeState by homeViewModel.state.collectAsStateWithLifecycle()

                            HomeScreen(
                                state = homeState,
                                library = library,
                                player = playerState,
                                actions = HomeActions(
                                    onPlay = playerViewModel::playFrom,
                                    onShuffle = playerViewModel::playShuffled,
                                    onOpenAlbum = { navController.navigate(Routes.albumDetail(it)) },
                                    onOpenCategory = navController::selectLibraryTab,
                                    onAnotherSuggestion = homeViewModel::anotherSuggestion,
                                    onExpandPlayer = { playerExpanded = true },
                                    onPlayRemote = { playerViewModel.playRemoteFrom(listOf(it), it) },
                                    onRetry = libraryViewModel::retry,
                                    // Le rail porte les réglages ; avec le dock, le salut.
                                    onSettings = openSettings.takeUnless { shell.rail },
                                ),
                                // Nul tant qu'il n'est pas lu, ou si la lecture a
                                // échoué : pas un « 0 playlist » inventé.
                                playlistCount = playlistsState.playlists.size
                                    .takeUnless { playlistsState.isLoading || playlistsState.errorMessage != null },
                            )
                        }
                    }

                    composable(Routes.SEARCH) {
                        RechercheUnifiee(
                            searchViewModel = searchViewModel,
                            libraryViewModel = libraryViewModel,
                            playerViewModel = playerViewModel,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            navController = navController,
                            persoDesEntites = persoDesEntites,
                            onAddToPlaylist = { songToAdd = it },
                            garde = garde,
                        )
                    }

                    // Les trois vues de la bibliothèque qu'a remplacées Sonic :
                    // un même écran, la vue donnée par la route. Les playlists
                    // (lot 6) et le serveur (lot 7) ont le leur.
                    for (tab in listOf(LibraryTab.Songs, LibraryTab.Albums, LibraryTab.Artists)) {
                        composable(tab.route) {
                            BibliothequeUnifiee(
                                tab = tab,
                                libraryViewModel = libraryViewModel,
                                playerViewModel = playerViewModel,
                                nowPlayingMediaId = playerState.track?.mediaId,
                                navController = navController,
                                persoDesEntites = persoDesEntites,
                                actualisation = actualisation,
                                onAddToPlaylist = { songToAdd = it },
                                garde = garde,
                            )
                        }
                    }

                    composable(
                        route = Routes.ALBUM_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_ALBUM_ID) { type = NavType.LongType }),
                    ) { entry ->
                        val albumId = entry.arguments?.getLong(Routes.ARG_ALBUM_ID) ?: return@composable

                        gated {
                            AlbumScreen(
                                library = library,
                                albumId = albumId,
                                nowPlayingId = nowPlayingId,
                                onBack = { navController.popBackStack() },
                                onPlay = playerViewModel::playFrom,
                                onShuffle = playerViewModel::playShuffled,
                                songMenu = navigatingSongMenu(navController) { songToAdd = it },
                                onRetry = libraryViewModel::retry,
                            )
                        }
                    }

                    composable(
                        route = Routes.ARTIST_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_ARTIST_ID) { type = NavType.LongType }),
                    ) { entry ->
                        val artistId = entry.arguments?.getLong(Routes.ARG_ARTIST_ID) ?: return@composable

                        gated {
                            ArtistScreen(
                                library = library,
                                artistId = artistId,
                                nowPlayingId = nowPlayingId,
                                onBack = { navController.popBackStack() },
                                onPlay = playerViewModel::playFrom,
                                onShuffle = playerViewModel::playShuffled,
                                songMenu = navigatingSongMenu(navController) { songToAdd = it },
                                onRetry = libraryViewModel::retry,
                            )
                        }
                    }

                    composable(Routes.SERVER) {
                        // Connecté, la vue montre radios et podcasts ; le compte
                        // s'ouvre depuis elle, ou depuis les réglages.
                        val connected = serverState.connected
                        if (connected == null) {
                            ServerSignInScreen(
                                state = serverState,
                                actions = ActionsDeConnexion(
                                    onChercher = serverViewModel::chercher,
                                    onChangerDAdresse = serverViewModel::changerDAdresse,
                                    onConnect = serverViewModel::connect,
                                    onNavigateur = serverViewModel::ouvrirLeNavigateur,
                                    onRouvrir = serverViewModel::rouvrir,
                                    onAnnuler = serverViewModel::annuler,
                                ),
                                onSelectTab = navController::selectLibraryTab,
                            )
                        } else {
                            val radios by catalogViewModel.radios
                                .collectAsStateWithLifecycle()
                            val podcasts by podcastsViewModel.vue.collectAsStateWithLifecycle()

                            ServerCatalogScreen(
                                radios = radios,
                                nowPlayingMediaId = playerState.track?.mediaId,
                                actions = CatalogActions(
                                    onSelectTab = navController::selectLibraryTab,
                                    onOpenAccount = {
                                        navController.navigate(Routes.SERVER_ACCOUNT) { launchSingleTop = true }
                                    },
                                    onPlayRadio = playerViewModel::playRadio,
                                    onLoadRadios = catalogViewModel::loadRadios,
                                ),
                                podcasts = podcasts,
                                podcastActions = podcastActions(podcastsViewModel, playerViewModel::playEpisode) {
                                    navController.navigate(
                                        Routes.serverPodcastDetail(it.id, podcastsViewModel.serveurOuvert),
                                    )
                                },
                            )
                        }
                    }

                    composable(Routes.SETTINGS) {
                        val vueHorsLigne by horsLigneViewModel.vue.collectAsStateWithLifecycle()
                        val poids by horsLigneViewModel.poids.collectAsStateWithLifecycle()
                        SettingsScreen(
                            preferences = preferences,
                            isServerConnected = serverState.isConnected,
                            serverSummary = serverState.connected?.serverUrl,
                            appVersion = BuildConfig.VERSION_NAME,
                            onThemeChange = onThemeChange,
                            onSonChange = settingsViewModel::regler,
                            onBack = { navController.popBackStack() },
                            // Connecté, la ligne mène au compte ; sinon à la
                            // vue Serveur de la bibliothèque, qui permet de s'y
                            // connecter. Une seule ligne pour les deux : c'est
                            // le même sujet. Le détail selon la session :
                            // [openServerFromSettings].
                            onOpenServer = { navController.openServerFromSettings(serverState.sessionStatus) },
                            musiqueGardee = ligneDesReglages(vueHorsLigne, poids) {
                                navController.navigate(Routes.KEPT_MUSIC) { launchSingleTop = true }
                            },
                        )
                    }

                    composable(Routes.SERVER_ACCOUNT) {
                        val qualityState by qualityViewModel.state.collectAsStateWithLifecycle()
                        val vueHorsLigne by horsLigneViewModel.vue.collectAsStateWithLifecycle()
                        val poids by horsLigneViewModel.poids.collectAsStateWithLifecycle()

                        // La taille bouge à chaque piste lue : elle se relève
                        // à l'ouverture, pas une fois pour toutes.
                        LaunchedEffect(Unit) {
                            cacheViewModel.refresh()
                        }

                        // Sans session, la page garde son retour : elle n'a
                        // plus de barre du haut pour le porter.
                        ServerAccountScreen(
                            session = serverState.connected,
                            quality = qualityState,
                            cache = cacheState,
                            onBack = { navController.popBackStack() },
                            onDisconnect = {
                                serverViewModel.disconnect()
                                navController.popBackStack()
                            },
                            onChooseQuality = qualityViewModel::choose,
                            onChooseAutomaticQuality = qualityViewModel::chooseAutomatic,
                            onChooseQualityOn = qualityViewModel::chooseOn,
                            onClearCache = cacheViewModel::clear,
                            onDismissCacheError = cacheViewModel::dismissError,
                            musiqueGardee = musiqueDuCompte(vueHorsLigne, poids),
                            // D8 bis : l'effacement vise la session que la
                            // déconnexion a fermée, désignée à la demande.
                            onDisconnectAndErase = serverState.connected?.let {
                                {
                                    serverViewModel.disconnect(
                                        pourEffacer = true,
                                        ensuite = persoViewModel::effacerLesDonnees,
                                    )
                                    navController.popBackStack()
                                }
                            },
                        )
                    }

                    composable(
                        route = Routes.SERVER_ALBUM_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_ALBUM_ID) { type = NavType.StringType }),
                    ) { entry ->
                        val albumId = entry.arguments?.getString(Routes.ARG_ALBUM_ID)
                            ?: return@composable
                        val detail by catalogViewModel.albumDetail.collectAsStateWithLifecycle()
                        val vueHorsLigne by horsLigneViewModel.vue.collectAsStateWithLifecycle()
                        val sansNom = stringResource(R.string.hl_titre_inconnu)
                        val garde = remember(vueHorsLigne, albumId) {
                            vueHorsLigne.albumGarde(albumId, sansNom, horsLigneViewModel.pochette)
                        }

                        // La page demande l'album d'elle-même dès qu'il y a
                        // une session : après la mort du processus, celle-ci
                        // peut se relire après l'ouverture de la page.
                        RemoteAlbumScreen(
                            albumId = albumId,
                            state = detail,
                            session = serverState.sessionStatus,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            onBack = { navController.popBackStack() },
                            // La file de lecture est l'album affiché, comme
                            // pour un album local.
                            onPlay = playerViewModel::playRemoteFrom,
                            onShuffle = playerViewModel::playRemoteShuffled,
                            onLoad = { catalogViewModel.openAlbum(albumId) },
                            persoDe = persoDesEntites,
                            garde = garde,
                        )
                    }

                    composable(
                        route = Routes.SERVER_ARTIST_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_ARTIST_ID) { type = NavType.StringType }),
                    ) { entry ->
                        val artistId = entry.arguments?.getString(Routes.ARG_ARTIST_ID)
                            ?: return@composable
                        val detail by catalogViewModel.artistDetail.collectAsStateWithLifecycle()

                        RemoteArtistScreen(
                            artistId = artistId,
                            state = detail,
                            session = serverState.sessionStatus,
                            onBack = { navController.popBackStack() },
                            onOpenAlbum = { navController.navigate(Routes.serverAlbumDetail(it.id)) },
                            onLoad = { catalogViewModel.openArtist(artistId) },
                            persoDe = persoDesEntites,
                        )
                    }

                    composable(
                        route = Routes.SERVER_PODCAST_DETAIL,
                        arguments = listOf(
                            navArgument(Routes.ARG_CHANNEL_ID) { type = NavType.StringType },
                            navArgument(Routes.ARG_SERVEUR) {
                                type = NavType.StringType
                                nullable = true
                            },
                        ),
                    ) { entry ->
                        val channelId = entry.arguments?.getString(Routes.ARG_CHANNEL_ID)
                            ?: return@composable
                        val serveur = entry.arguments?.getString(Routes.ARG_SERVEUR)
                        val page by podcastsViewModel.page.collectAsStateWithLifecycle()
                        val vue by podcastsViewModel.vue.collectAsStateWithLifecycle()
                        PodcastChannelScreen(
                            channelId = channelId,
                            page = page,
                            session = serverState.sessionStatus,
                            gestion = vue.gestion,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            actions = podcastActions(
                                podcastsViewModel,
                                playerViewModel::playEpisode,
                                depuisLaPage = true,
                            ) {
                            },
                            onBack = { navController.popBackStack() },
                            onLoad = { podcastsViewModel.ouvrirAbonnement(channelId, serveur) },
                            onSuivre = podcastsViewModel::suivreLesTelechargements,
                            onSeDesabonner = podcastsViewModel::seDesabonner,
                        )
                    }

                    composable(Routes.FAVORITES) {
                        val fichesConnues by persoViewModel.fichesConnues.collectAsStateWithLifecycle()
                        val fichesEnPanne by persoViewModel.fichesEnPanne.collectAsStateWithLifecycle()
                        val etatPerso by persoViewModel.etat.collectAsStateWithLifecycle()
                        FavorisScreen(
                            etat = etatPerso,
                            fiches = fichesConnues,
                            fichesEnPanne = fichesEnPanne,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            actions = FavorisActions(
                                onSelectTab = navController::selectLibraryTab,
                                onPlay = playerViewModel::playRemoteFrom,
                                onOpenAlbum = { navController.navigate(Routes.serverAlbumDetail(it)) },
                                onOpenArtist = { navController.navigate(Routes.serverArtistDetail(it)) },
                                onDemanderFiche = persoViewModel::demanderFiche,
                                onOuvrir = persoViewModel::relever,
                            ),
                            persoDe = persoDesEntites,
                        )
                    }

                    composable(Routes.PLAYLISTS) {
                        // La file laissée ailleurs et les intelligentes se relisent à chaque
                        // ouverture (`docs/playlists-du-serveur.md`, PL17, PL22).
                        val compteDuServeur = etatDuServeur.compte
                        LaunchedEffect(compteDuServeur) { val _ = compteDuServeur?.let(serveurViewModel::ouvrir) }
                        val ecran: @Composable (invite: (@Composable () -> Unit)?) -> Unit = { invite ->
                            PlaylistsScreen(
                                inviteDeLAppareil = invite,
                                state = playlistsState,
                                onSelectTab = navController::selectLibraryTab,
                                onPlaylistClick = { navController.navigate(Routes.playlistDetail(it.id)) },
                                onCreatePlaylist = playlistsViewModel::create,
                                sectionDuServeur = { gouttiere ->
                                    sectionDuServeur(
                                        etatDuServeur,
                                        gouttiere,
                                        ActionsDuServeur(
                                            onReprendreLaFile = playerViewModel::reprendreLaFile,
                                            onOuvrirPlaylist = {
                                                navController.navigate(Routes.serverPlaylistDetail(it.id))
                                            },
                                            onOuvrirIntelligente = {
                                                navController.navigate(Routes.smartPlaylistDetail(it.id))
                                            },
                                            onCreer = { nom ->
                                                compteDuServeur?.let { serveurViewModel.creer(it, nom) }
                                            },
                                        ),
                                    )
                                },
                            )
                        }
                        // Sans la permission, un compte ouvert garde sa section : l'invite
                        // ne prend que la place des playlists de l'appareil (PL1). Sans
                        // compte, la porte entière, comme les autres vues.
                        TirerPourActualiser(actualisation, ensuite = { serveurViewModel.ouvrir(it).joinAll() }) {
                            garde(
                                { invite -> if (compteDuServeur != null) ecran(invite) else invite() },
                            ) { ecran(null) }
                        }
                    }

                    composable(
                        route = Routes.SERVER_PLAYLIST_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_PLAYLIST_SERVEUR) { type = NavType.StringType }),
                    ) { entry ->
                        val id = entry.arguments?.getString(Routes.ARG_PLAYLIST_SERVEUR) ?: return@composable
                        val compte = etatDuServeur.compte
                        val vueHorsLigne by horsLigneViewModel.vue.collectAsStateWithLifecycle()
                        val projetee = etatDuServeur.playlists.firstOrNull { it.id == id && !it.enAttente }
                        TirerPourActualiser(actualisation) {
                            if (projetee == null && vueHorsLigne.geste(SorteDeGeste.PLAYLIST, id) != null) {
                                // Partie du serveur, ou illisible ici : reste ce que garde le téléphone.
                                CollectionGardeeScreen(
                                    cible = CibleGardee(SorteDeGeste.PLAYLIST, id),
                                    vue = vueHorsLigne,
                                    pochette = horsLigneViewModel.pochette,
                                    nowPlayingMediaId = playerState.track?.mediaId,
                                    onBack = { navController.popBackStack() },
                                    onPlayAt = playerViewModel::playRemoteAt,
                                    onShuffle = playerViewModel::playRemoteShuffled,
                                    persoDe = persoDesEntites,
                                )
                                return@TirerPourActualiser
                            }
                            val sansNom = stringResource(R.string.hl_titre_inconnu)
                            PlaylistDuServeurScreen(
                                playlist = remember(projetee, vueHorsLigne) {
                                    projetee?.avecLesFichesGardees(vueHorsLigne, sansNom, horsLigneViewModel.pochette)
                                },
                                nowPlayingMediaId = playerState.track?.mediaId,
                                onBack = { navController.popBackStack() },
                                actions = ActionsDePlaylist(
                                    onPlayAt = playerViewModel::playRemoteAt,
                                    onShuffle = playerViewModel::playRemoteShuffled,
                                    onRenommer = { nom -> compte?.let { serveurViewModel.renommer(it, id, nom) } },
                                    onSupprimer = {
                                        compte?.let { serveurViewModel.supprimer(it, id) }
                                        navController.popBackStack()
                                    },
                                    onPartager = {
                                        val playlist = etatDuServeur.playlists.firstOrNull { it.id == id }
                                        if (compte != null && playlist != null) {
                                            val titres = playlist.pistes.map { it.id }
                                            serveurViewModel.partager(compte, titres, playlist.nom)
                                        }
                                    },
                                    onRetirer = { position, trackId ->
                                        compte?.let { serveurViewModel.retirer(it, id, position, trackId) }
                                    },
                                    onDeplacer = { depuis, vers, trackId ->
                                        compte?.let { serveurViewModel.deplacer(it, id, depuis, vers, trackId) }
                                    },
                                ),
                                persoDe = persoDesEntites,
                                sessionFermee = serverState.sessionStatus == SessionStatus.Closed,
                            )
                        }
                    }

                    composable(
                        route = Routes.SMART_PLAYLIST_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_PLAYLIST_SERVEUR) { type = NavType.StringType }),
                    ) { entry ->
                        val id = entry.arguments?.getString(Routes.ARG_PLAYLIST_SERVEUR) ?: return@composable
                        val compte = etatDuServeur.compte
                        val intelligente by remember(id) { serveurViewModel.intelligenteDe(id) }
                            .collectAsStateWithLifecycle(EtatIntelligente.Chargement)
                        LaunchedEffect(id, compte) { compte?.let { serveurViewModel.ouvrirIntelligente(it, id) } }
                        PlaylistIntelligenteScreen(
                            etat = intelligente,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            onBack = { navController.popBackStack() },
                            onPlayAt = playerViewModel::playRemoteAt,
                            onShuffle = playerViewModel::playRemoteShuffled,
                            onReessayer = { compte?.let { serveurViewModel.ouvrirIntelligente(it, id) } },
                            persoDe = persoDesEntites,
                            sessionFermee = serverState.sessionStatus == SessionStatus.Closed,
                        )
                    }

                    composable(
                        route = Routes.PLAYLIST_DETAIL,
                        arguments = listOf(navArgument(Routes.ARG_PLAYLIST_ID) { type = NavType.LongType }),
                    ) { entry ->
                        val playlistId = entry.arguments?.getLong(Routes.ARG_PLAYLIST_ID) ?: return@composable

                        gated {
                            PlaylistDetailScreen(
                                state = playlistsState,
                                playlistId = playlistId,
                                libraryError = library.errorMessage,
                                nowPlayingId = nowPlayingId,
                                onBack = { navController.popBackStack() },
                                onPlay = playerViewModel::playFrom,
                                onShuffle = playerViewModel::playShuffled,
                                onRename = { playlistsViewModel.rename(playlistId, it) },
                                onDelete = {
                                    playlistsViewModel.delete(playlistId)
                                    navController.popBackStack()
                                },
                                onRemoveSong = { playlistsViewModel.removeSong(playlistId, it) },
                                onReorder = { order, onFailure ->
                                    playlistsViewModel.reorder(playlistId, order, onFailure)
                                },
                                songMenu = navigatingSongMenu(navController) { songToAdd = it },
                                // Seule la bibliothèque se relit : un échec des
                                // playlists n'a pas de relance.
                                onRetry = libraryViewModel::retry.takeIf { playlistsState.errorMessage == null },
                            )
                        }
                    }

                    composable(Routes.KEPT_MUSIC) {
                        TirerPourActualiser(actualisation) {
                            MusiqueGardee(
                                viewModel = horsLigneViewModel,
                                nowPlayingMediaId = playerState.track?.mediaId,
                                onBack = { navController.popBackStack() },
                                onOuvrir = ouvrirLeGarde,
                                onLire = playerViewModel::playRemoteAt,
                            )
                        }
                    }

                    composable(
                        route = Routes.KEPT_DETAIL,
                        arguments = listOf(
                            navArgument(Routes.ARG_SORTE_GARDEE) { type = NavType.StringType },
                            navArgument(Routes.ARG_CIBLE_GARDEE) { type = NavType.StringType },
                        ),
                    ) { entry ->
                        val sorte = entry.arguments?.getString(Routes.ARG_SORTE_GARDEE)
                            ?.let { nom -> SorteDeGeste.entries.firstOrNull { it.name == nom } } ?: return@composable
                        val id = entry.arguments?.getString(Routes.ARG_CIBLE_GARDEE) ?: return@composable
                        val vue by horsLigneViewModel.vue.collectAsStateWithLifecycle()
                        CollectionGardeeScreen(
                            cible = CibleGardee(sorte, id),
                            vue = vue,
                            pochette = horsLigneViewModel.pochette,
                            nowPlayingMediaId = playerState.track?.mediaId,
                            onBack = { navController.popBackStack() },
                            onPlayAt = playerViewModel::playRemoteAt,
                            onShuffle = playerViewModel::playRemoteShuffled,
                            persoDe = persoDesEntites,
                        )
                    }
                }
            }
        }

        // Le lecteur plein écran est posé par-dessus la coquille (et donc
        // par-dessus le dock, le rail et le panneau), comme une feuille qui
        // remonte.
        AnimatedVisibility(
            visible = playerExpanded,
            enter = slideInVertically(animationSpec = WaveFlowTheme.motion.shape()) { it },
            exit = slideOutVertically(animationSpec = WaveFlowTheme.motion.shape()) { it },
            modifier = Modifier.fillMaxSize(),
        ) {
            NowPlayingScreen(
                state = playerState,
                lyrics = lyricsState,
                actions = nowPlayingActions,
                perso = persoDeLaPiste(mediaIdEnCours, lectureEnCours, vuePerso, persoDesEntites),
            )
        }

        // Le lecteur plein écran couvre la page et son hôte des avis : un avis
        // (« Repris à… », une erreur) se pose alors sur lui, au-dessus de la
        // barre de navigation du système.
        if (playerExpanded) {
            SnackbarHost(
                snackbarHostState,
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            )
        }
    }

    if (queueOpen) {
        if (hasTrack) {
            QueueSheet(state = playerState, actions = nowPlayingActions, onDismiss = { queueOpen = false })
        } else {
            // Rien à montrer (file vidée, processus relancé sans lecture) : la
            // demande retombe, au lieu de rouvrir la feuille au morceau suivant.
            LaunchedEffect(Unit) { queueOpen = false }
        }
    }

    songToAdd?.let { song ->
        AddToPlaylistSheet(
            song = song,
            playlists = playlistsState.playlists,
            songCountOf = { playlistsState.songs(it.id).size },
            onAddTo = { playlistsViewModel.addSong(it.id, song) },
            onCreateAndAdd = { name -> playlistsViewModel.createWith(name, song) },
            onDismiss = { songToAdd = null },
        )
    }

    pisteAAjouterAuServeur?.let { (compte, trackId) ->
        // Sous un autre compte, ou sans session, la feuille se ferme : ses
        // playlists ne sont plus celles du compte qui l'a ouverte.
        if (etatDuServeur.compte != compte) {
            LaunchedEffect(Unit) { pisteAAjouterAuServeur = null }
        } else {
            FeuilleDAjoutAuServeur(
                trackId = trackId,
                playlists = etatDuServeur.playlists,
                onAjouter = { serveurViewModel.ajouter(compte, it.id, trackId) },
                onCreerAvec = { nom -> serveurViewModel.creer(compte, nom, listOf(trackId)) },
                onDismiss = { pisteAAjouterAuServeur = null },
            )
        }
    }
}
