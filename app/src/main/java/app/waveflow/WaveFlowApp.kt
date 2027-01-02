package app.waveflow

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.work.Configuration
import app.waveflow.data.LibraryStore
import app.waveflow.data.MediaStoreMusicRepository
import app.waveflow.data.MusicRepository
import app.waveflow.data.PlayHistoryRepository
import app.waveflow.data.PlaylistRepository
import app.waveflow.data.PreferencesStore
import app.waveflow.data.RoomPlayHistoryRepository
import app.waveflow.data.RoomPlaylistRepository
import app.waveflow.data.TirageStore
import app.waveflow.data.local.CatalogueDatabase
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.data.lyrics.EmbeddedLyricsReader
import app.waveflow.data.lyrics.LyricsRepository
import app.waveflow.data.lyrics.SidecarLyricsReader
import app.waveflow.data.preferencesStoreOf
import app.waveflow.data.remote.Actualisation
import app.waveflow.data.remote.ArtworkUrls
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.CatalogueDuServeur
import app.waveflow.data.remote.ClientDuCatalogue
import app.waveflow.data.remote.ConnexionParNavigateur
import app.waveflow.data.remote.DataStoreSessionStore
import app.waveflow.data.remote.DonneesPersonnelles
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.data.remote.FichesDuServeur
import app.waveflow.data.remote.FileDesEcritures
import app.waveflow.data.remote.FiltresDesComptes
import app.waveflow.data.remote.HttpCatalogApi
import app.waveflow.data.remote.HttpEcoutesApi
import app.waveflow.data.remote.HttpPlaylistsApi
import app.waveflow.data.remote.HttpPodcastsApi
import app.waveflow.data.remote.HttpServerApi
import app.waveflow.data.remote.HttpSynchroApi
import app.waveflow.data.remote.PlaylistsDuServeur
import app.waveflow.data.remote.PodcastsRepository
import app.waveflow.data.remote.PositionsDesEpisodes
import app.waveflow.data.remote.ReleveDesDonnees
import app.waveflow.data.remote.ReleveDuCatalogue
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.ServerImageAuthInterceptor
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SignetsDesEpisodes
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.data.remote.episodesEnAttente
import app.waveflow.data.tirageStoreOf
import app.waveflow.horsligne.ArrierePlan
import app.waveflow.horsligne.ChargeurDePochettes
import app.waveflow.horsligne.DroitSelonLesCauses
import app.waveflow.horsligne.EtatDesPlaylistsDuTelephone
import app.waveflow.horsligne.MoteurHorsLigne
import app.waveflow.horsligne.PorteurDArrierePlan
import app.waveflow.horsligne.ReveilsParWorkManager
import app.waveflow.model.ServerSession
import app.waveflow.playback.AbLoop
import app.waveflow.playback.Media3PlaybackController
import app.waveflow.playback.PlaybackController
import app.waveflow.playback.PlaybackNotices
import app.waveflow.playback.RemoteMediaCache
import app.waveflow.playback.SignetsDuLecteur
import app.waveflow.playback.SleepTimer
import app.waveflow.playback.SuiviDeLaFile
import app.waveflow.playback.liaisonPourTelecharger
import app.waveflow.playback.liaisonsPourTelecharger
import app.waveflow.playback.liaisonsSuccessives
import app.waveflow.playback.reseauxDuMoment
import app.waveflow.playback.suiviDuReseau
import app.waveflow.ui.permission.hasAudioPermission
import coil.ImageLoader
import coil.ImageLoaderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

/**
 * Point d'entrée de l'application.
 *
 * Pour l'instant l'injection de dépendances est manuelle via [container] :
 * un simple conteneur suffit tant que le graphe reste petit. On migrera vers
 * Hilt quand le nombre de dépendances le justifiera.
 */
class WaveFlowApp : Application(), ImageLoaderFactory, Configuration.Provider, PorteurDArrierePlan {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.restoreServerSession()
        container.demarrerEnvoiDesEcoutes()
        container.demarrerLaSynchro()
        container.demarrerLeHorsLigne(this)
    }

    /**
     * WorkManager ne s'initialise qu'au premier travail à prévoir, et non à
     * chaque démarrage : le manifeste retire son initialiseur.
     */
    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    override val arrierePlan: ArrierePlan get() = container.arrierePlan

    /**
     * Chargeur d'images unique, partagé par les pochettes locales et distantes.
     *
     * Les secondes viennent de `/api/v2/artwork/`, derrière le même jeton que le
     * reste de l'API : Coil ne connaît rien de la session, c'est l'intercepteur
     * qui la lui apporte.
     */
    override fun newImageLoader(): ImageLoader = imageLoaderOf(this, container::pochetteGardee) {
        ServerHttp.imageClient(ServerImageAuthInterceptor(container.serverSessionRepository))
    }
}

/**
 * Le chargeur d'images de l'application, hors de [WaveFlowApp] pour être
 * éprouvé tel quel.
 *
 * Il garde deux défauts de Coil dont dépendent les pochettes du serveur : le
 * cache disque, et le respect des en-têtes `Cache-Control`. Une pochette
 * adressée par son hachage arrive en `max-age=31536000, immutable` et se
 * relit ensuite du disque sans requête ; voir `ArtworkUrls`.
 *
 * @param pochetteGardee voir [ChargeurDePochettes].
 */
internal fun imageLoaderOf(
    context: Context,
    pochetteGardee: (Uri) -> File? = { null },
    client: () -> OkHttpClient,
): ImageLoader =
    ImageLoader.Builder(context)
        .okHttpClient(client)
        .components { add(ChargeurDePochettes(pochetteGardee)) }
        .build()

/** Conteneur d'objets partagés à l'échelle de l'application. */
class AppContainer(app: Application) {

    private val musicRepository: MusicRepository = MediaStoreMusicRepository(app.contentResolver)

    /**
     * Portée de vie du processus : la bibliothèque n'a pas de raison de cesser
     * d'être observée tant que l'application tourne.
     */
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val libraryStore = LibraryStore(musicRepository, applicationScope, accesAccorde = app::hasAudioPermission)

    /**
     * Les choix de l'utilisateur, hors de la session serveur : ils n'ont
     * aucune raison de disparaître quand il se déconnecte.
     */
    val preferencesStore: PreferencesStore = preferencesStoreOf(app)

    // Room n'ouvre réellement le fichier qu'à la première requête, donc rien
    // de coûteux ne se passe ici.
    private val database = WaveFlowDatabase.build(app)

    /** La copie du catalogue du serveur, à part : elle se recrée, l'autre non. */
    private val catalogueDatabase = CatalogueDatabase.build(app)

    val playlistRepository: PlaylistRepository = RoomPlaylistRepository(database.playlistDao())

    val playHistoryRepository: PlayHistoryRepository =
        RoomPlayHistoryRepository(database.playHistoryDao())

    /** Le tirage de la suggestion du jour, qui doit survivre au redémarrage (S9). */
    val tirageStore: TirageStore = tirageStoreOf(app)

    private val appContext = app.applicationContext

    /**
     * Nouvelle instance à chaque appel : un [PlaybackController] tient une
     * liaison vivante avec le service, il doit donc être possédé — et libéré —
     * par le composant qui le demande (voir `PlayerViewModel.onCleared`).
     */
    fun createPlaybackController(): PlaybackController = Media3PlaybackController(appContext)

    /**
     * La minuterie de veille, portée par l'application et non par le service.
     *
     * On la règle depuis l'écran de lecture puis on quitte souvent
     * l'application elle-même : elle doit survivre à l'écran. Le service écoute
     * ses expirations pour mettre en pause ; elle ne connaît pas le lecteur.
     */
    val sleepTimer = SleepTimer(applicationScope, SystemClock::elapsedRealtime)

    /**
     * Les bornes de la boucle A-B, portées par l'application comme la minuterie.
     *
     * On pose une boucle pour repiquer un passage, puis on éteint l'écran et on
     * prend son instrument : elle doit survivre à l'écran. Le service
     * échantillonne la position et rembobine ; elle-même ne connaît pas le
     * lecteur.
     */
    val abLoop = AbLoop()

    /**
     * Ce que le service fait de lui-même pendant la lecture et que l'écran doit
     * dire — aujourd'hui, le repli sur l'original après un transcodage refusé.
     * Partagé comme la minuterie : le service annonce, l'écran affiche.
     */
    val playbackNotices = PlaybackNotices()

    /**
     * Cache des pistes distantes, unique pour le processus.
     *
     * Porté ici et non par le service : `SimpleCache` refuse d'ouvrir deux fois
     * le même répertoire, et l'écran des réglages doit pouvoir en lire la taille
     * et le vider pendant que le service tourne. Il vit donc aussi longtemps que
     * le processus, ce qui suffit — le verrou tombe avec lui.
     */
    val remoteMediaCache: RemoteMediaCache by lazy { RemoteMediaCache(appContext) }

    /**
     * Un seul transport pour tous les appels serveur : un pool de connexions
     * partagé, et surtout un seul endroit qui classe les erreurs.
     */
    private val serverHttp = ServerHttp()

    private val serverApi = HttpServerApi(serverHttp)

    private val sessionStore = DataStoreSessionStore(app)

    /**
     * Session serveur, indépendante de la bibliothèque locale : elle n'a besoin
     * ni de la permission audio ni du MediaStore.
     *
     * Le nom d'appareil est celui que le serveur affichera dans la liste des
     * sessions ; `Build.MODEL` est ce que l'utilisateur reconnaîtra.
     */
    val serverSessionRepository = ServerSessionRepository(
        api = serverApi,
        store = sessionStore,
        deviceName = Build.MODEL ?: "Android",
    )

    /**
     * La connexion par le navigateur (`docs/connexion-navigateur.md`). Portée
     * par l'application : l'échange du code ne dépend d'aucun écran (E4).
     */
    val connexionParNavigateur = ConnexionParNavigateur(
        api = serverApi,
        store = sessionStore,
        session = serverSessionRepository,
        appareil = Build.MODEL.orEmpty(),
        portee = applicationScope,
    )

    private val catalogApi = HttpCatalogApi.pourLaLecture(serverHttp)

    val catalogRepository = CatalogRepository(
        api = catalogApi,
        sessionRepository = serverSessionRepository,
        // Par la relève : sous son verrou, pour le compte ouvert seulement, et
        // s'il n'a pas été effacé depuis la requête (D8 bis). Lue à l'appel,
        // une fois le conteneur construit.
        effacement = { compte -> releveDesDonnees.effacement(compte) },
        rangerLesFiches = { compte, effacement, fiches ->
            releveDesDonnees.rangerLesFiches(compte, effacement, fiches)
        },
    )

    /**
     * Les écoutes des pistes du serveur, mises en file puis envoyées
     * (`docs/ecoutes-vers-le-serveur.md`). Portées par l'application : la file
     * se vide aussi quand le service ne joue plus, et elle repart au démarrage.
     */
    val envoiDesEcoutes = EnvoiDesEcoutes(
        file = database.ecoutesEnAttenteDao(),
        api = HttpEcoutesApi(serverHttp),
        session = serverSessionRepository,
        reseau = appContext.suiviDuReseau(),
    )

    private val synchroApi = HttpSynchroApi(serverHttp)

    private val droitDeTelecharger = DroitSelonLesCauses(appContext::liaisonPourTelecharger)

    /**
     * La musique gardée sur le téléphone (`docs/hors-ligne.md`). Les
     * relèves lui disent ce qu'elles apprennent, et l'effacement d'un compte
     * passe par elles.
     */
    val moteurHorsLigne = MoteurHorsLigne(
        context = appContext,
        http = serverHttp,
        session = serverSessionRepository,
        playlists = EtatDesPlaylistsDuTelephone(database.playlistsDuServeurDao(), database.ecrituresEnAttenteDao()),
        droit = droitDeTelecharger,
    )

    /**
     * La relève des données personnelles (`docs/donnees-personnelles.md`, D1 à
     * D13) : portée par l'application, comme l'envoi des écoutes, et sans
     * minuteur (D10).
     */
    val releveDesDonnees = ReleveDesDonnees(
        dao = database.donneesPersoDao(),
        api = synchroApi,
        session = serverSessionRepository,
        effacerLaCopie = catalogueDatabase.catalogueDao()::effacerLeCompte,
        effacerLesReglages = preferencesStore::oublierLeFiltre,
        musique = moteurHorsLigne,
    )

    /**
     * La relève de la copie du catalogue (`docs/bibliotheque-unifiee.md`, U13
     * à U15) : portée par l'application, comme les autres. Les écrans lui
     * demandent, et lisent [catalogueDuServeur].
     */
    val releveDuCatalogue = ReleveDuCatalogue(
        dao = catalogueDatabase.catalogueDao(),
        client = ClientDuCatalogue(serverHttp),
        session = serverSessionRepository,
        donnees = releveDesDonnees,
        liaisons = appContext.liaisonsSuccessives(),
        maintenant = SystemClock::elapsedRealtime,
    )

    /** La copie du catalogue du compte ouvert, et son état (U13). */
    val catalogueDuServeur = CatalogueDuServeur(
        dao = catalogueDatabase.catalogueDao(),
        session = serverSessionRepository,
        releve = releveDuCatalogue,
        http = serverHttp,
    )

    /** « Tirer pour actualiser » : les deux relèves l'une après l'autre, puis le suivi de la musique gardée. */
    val actualisation = Actualisation(
        donnees = releveDesDonnees,
        catalogue = releveDuCatalogue,
        musique = moteurHorsLigne,
        session = serverSessionRepository,
    )

    /** Le réseau du moment, tel que les écrans de la musique gardée le nomment. */
    internal val reseauxDuMoment = appContext.reseauxDuMoment()

    /** Ce qui fait vivre les téléchargements hors de l'écran (HO20, HO21). */
    val arrierePlan = ArrierePlan(
        context = appContext,
        moteur = moteurHorsLigne,
        droit = droitDeTelecharger,
        reveils = ReveilsParWorkManager(appContext),
        relue = serverSessionRepository.restored,
        liaisons = appContext.liaisonsPourTelecharger(),
        portee = applicationScope,
    )

    /** Les écritures des données personnelles, en file puis remises (D14 à D22). */
    val fileDesEcritures = FileDesEcritures(
        file = database.ecrituresEnAttenteDao(),
        api = synchroApi,
        session = serverSessionRepository,
        reseau = appContext.suiviDuReseau(),
        ouverte = database::fileDEcrituresOuverte,
        apresRemise = releveDesDonnees::reveiller,
    )

    /** Les données personnelles, pour les écrans et le lecteur (D14 à D29). */
    val donneesPersonnelles = DonneesPersonnelles(
        dao = database.donneesPersoDao(),
        file = fileDesEcritures,
        releve = releveDesDonnees,
        session = serverSessionRepository,
    )

    /** Le filtre de source de chaque compte, effacé avec ses données (E4). */
    val filtresDesComptes = FiltresDesComptes(preferencesStore, donneesPersonnelles)

    /**
     * Les positions des épisodes de podcast, en mémoire : celles que rend le
     * serveur et celles que le téléphone écrit (`docs/podcasts.md`, P10).
     */
    private val positionsDesEpisodes = PositionsDesEpisodes(epoqueDe = donneesPersonnelles::epoque)

    /** La file d'écritures d'un compte, dans l'ordre. */
    private val ecrituresDe: suspend (String) -> List<EcritureEnAttenteEntity> =
        { compte -> database.ecrituresEnAttenteDao().observer(compte).first() }

    /** Les podcasts du serveur (`docs/podcasts.md`). */
    val podcastsRepository = PodcastsRepository(
        api = HttpPodcastsApi(serverHttp),
        session = serverSessionRepository,
        positions = positionsDesEpisodes,
        enAttente = { compte -> episodesEnAttente(ecrituresDe(compte)) },
    )

    /**
     * Les signets des pistes longues (D29) et des épisodes de podcast
     * (P8 à P10 de `docs/podcasts.md`), au fil de la lecture.
     */
    val signetsDuLecteur = SignetsDuLecteur(
        magasin = donneesPersonnelles,
        portee = applicationScope,
        magasinDesEpisodes = SignetsDesEpisodes(
            positions = positionsDesEpisodes,
            epoqueDe = donneesPersonnelles::epoque,
            mettreEnFile = donneesPersonnelles::mettreEnFileDepuis,
            ecrituresDe = ecrituresDe,
        ),
    )

    /** Les playlists du serveur, les intelligentes, la file laissée ailleurs et les partages. */
    val playlistsDuServeur = PlaylistsDuServeur(
        dao = database.playlistsDuServeurDao(),
        persoDao = database.donneesPersoDao(),
        donnees = donneesPersonnelles,
        api = HttpPlaylistsApi(serverHttp),
        session = serverSessionRepository,
    )

    /** L'envoi de la file du lecteur au serveur (`docs/playlists-du-serveur.md`, PL24), pour le service. */
    internal fun suiviDeLaFile(player: Player): SuiviDeLaFile = SuiviDeLaFile(
        player = player,
        compteOuvert = envoiDesEcoutes::compteOuvert,
        epoque = donneesPersonnelles::epoque,
        client = Build.MODEL ?: "Android",
        portee = applicationScope,
        envoyer = donneesPersonnelles::mettreEnFileDepuis,
    )

    /** Les fiches des favoris, de l'historique et des signets (D27). */
    val fichesDuServeur = FichesDuServeur(
        dao = database.donneesPersoDao(),
        api = catalogApi,
        session = serverSessionRepository,
        portee = applicationScope,
        effacement = releveDesDonnees::effacement,
        ranger = releveDesDonnees::rangerLesFiches,
    )

    /**
     * Les paroles, pour tous les écrans qui en montrent : un seul cache pour le
     * processus (`docs/paroles.md`, P7). Une piste locale ne passe jamais par le
     * catalogue, une piste du serveur jamais par les fichiers (P1, P5).
     */
    val lyricsRepository: LyricsRepository by lazy {
        val tags = EmbeddedLyricsReader(appContext)
        val voisin = SidecarLyricsReader(app.contentResolver)
        LyricsRepository(
            embedded = tags::read,
            sidecar = voisin::read,
            server = catalogRepository::lyrics,
            gardees = { piste ->
                serverSessionRepository.designee()?.compte?.let { moteurHorsLigne.paroles(it, piste) }
            },
        )
    }

    /**
     * Relit la session persistée, sans bloquer le démarrage. Avant de la
     * publier, elle efface les comptes fermés pour être effacés dont le
     * processus est mort avant l'effacement (`docs/donnees-personnelles.md`,
     * D8 ter). La connexion en attente au navigateur se relit à part : ni
     * l'une ni l'autre ne manque quand sa voisine ne se lit pas.
     */
    fun restoreServerSession() {
        applicationScope.launch {
            serverSessionRepository.restore(reprendre = donneesPersonnelles::reprendreLesEffacements)
        }
        applicationScope.launch { connexionParNavigateur.relire() }
    }

    /** Lance l'envoi des écoutes, pour la vie du processus (N12, N13). */
    fun demarrerEnvoiDesEcoutes() {
        applicationScope.launch { envoiDesEcoutes.tourner() }
    }

    /** Lance les deux relèves et la file d'écritures, pour la vie du processus (D10, D19, U14). */
    fun demarrerLaSynchro() {
        applicationScope.launch { releveDesDonnees.tourner() }
        applicationScope.launch { releveDuCatalogue.tourner() }
        applicationScope.launch { fileDesEcritures.tourner() }
    }

    /** Voir [MoteurHorsLigne.signalerIllisible] ; n'attend pas : la lecture est déjà repassée au serveur. */
    fun signalerCopieIllisible(cle: String, contenu: Boolean) {
        applicationScope.launch { moteurHorsLigne.signalerIllisible(cle, contenu) }
    }

    /** L'adresse de la pochette [empreinte] sous la session ouverte : [pochetteGardee] la sert sans réseau. */
    fun adresseDePochette(empreinte: String): Uri? =
        (serverSessionRepository.session.value as? ServerSession.Connected)
            ?.let { ArtworkUrls(it.serverUrl, serverHttp).forHash(empreinte) }

    /** La pochette que montre [adresse], si le compte ouvert la garde (HO27). Lit le disque. */
    fun pochetteGardee(adresse: Uri): File? {
        val session = serverSessionRepository.session.value as? ServerSession.Connected ?: return null
        val empreinte = ArtworkUrls(session.serverUrl, serverHttp).empreinteDe(adresse) ?: return null
        return moteurHorsLigne.pochette(cleDuCompte(session.serverUrl, session.username), empreinte)
    }

    /** Contrôle la musique gardée, s'il y en a, puis suit les téléchargements (HO11, HO22). */
    fun demarrerLeHorsLigne(application: Application) {
        arrierePlan.suivreLesEcrans(application)
        applicationScope.launch { moteurHorsLigne.tourner() }
        applicationScope.launch { arrierePlan.veiller() }
    }
}
