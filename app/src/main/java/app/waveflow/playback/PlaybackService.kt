package app.waveflow.playback

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import app.waveflow.WaveFlowApp
import app.waveflow.data.PlayHistoryRepository
import app.waveflow.data.PreferencesStore
import app.waveflow.data.remote.EnvoiDesEcoutes
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.data.remote.compteHache
import app.waveflow.model.Library
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamRendering
import app.waveflow.playback.audio.ChaineAudio
import app.waveflow.ui.permission.hasAudioPermission
import coil.imageLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Service de lecture porté par Media3.
 *
 * Un [MediaLibraryService] héberge un [ExoPlayer] + une [MediaLibrarySession] :
 * Android en tire automatiquement la notification média, les contrôles de
 * l'écran de verrouillage et la lecture en arrière-plan. L'UI se connecte via un
 * `MediaController` (voir [PlaybackController]) — elle ne parle jamais
 * directement à l'ExoPlayer.
 *
 * C'est un [MediaLibraryService] et non un simple `MediaSessionService` parce
 * qu'Android Auto ne se contente pas de commander la lecture : il veut parcourir
 * la bibliothèque. Cette différence tient à l'arbre exposé par [BrowseTree] ;
 * pour l'application, rien ne change — un `MediaLibrarySession` est une
 * `MediaSession`.
 */
class PlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null

    /**
     * Portée des chargements de pochette : ils n'ont plus de destinataire une
     * fois la session détruite.
     */
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var suiviDesSignets: SuiviDesSignets? = null
    private var suiviDeLaFile: SuiviDeLaFile? = null
    private var copiesTenues: CopiesTenues? = null

    /**
     * Ce que l'arbre de navigation donne à voir, tenu à jour en continu.
     *
     * `@Volatile` parce qu'il est écrit par la coroutine qui observe et lu par
     * le fil d'où l'hôte pose ses questions. L'instantané est remplacé d'un
     * bloc, jamais modifié en place : un lecteur voit donc toujours un état
     * cohérent, fût-il d'un instant plus tôt.
     */
    @Volatile
    private var browseSnapshot = BrowseSnapshot()

    /**
     * Ce que la session répond aux hôtes qui parcourent la bibliothèque.
     *
     * Tenu ici, et non construit au vol dans le constructeur de la session,
     * parce qu'il faut pouvoir lui redemander de prévenir ses abonnés à chaque
     * fois que [browseSnapshot] change.
     */
    private val browseCallback = BrowseCallback(
        BrowseTree { browseSnapshot },
        ::renduDemande,
        ::bibliothequeLue,
        lectureEnCours = { (application as WaveFlowApp).container.signetsDuLecteur.lecture.value?.numero },
        radios = RadiosDuServeur(
            compteOuvert = ::compteOuvert,
            lire = { (application as WaveFlowApp).container.catalogRepository.radioStationsDuCompte() },
            portee = artworkScope,
        ),
        resoudreLaListe = ::resoudreLaListe,
        copies = { copiesDuLecteur.aLEntree() },
        copiesAPresent = { copiesDuLecteur.aPresent() },
    )

    /** Les copies gardées du compte ouvert (HO25 de `docs/hors-ligne.md`). */
    private val copiesDuLecteur by lazy {
        val container = (application as WaveFlowApp).container
        CopiesDuLecteur(
            sessionRelue = container.serverSessionRepository.restored,
            sessions = container.serverSessionRepository.session,
            compteOuvert = { container.serverSessionRepository.designee()?.compte },
            copiesDe = container.moteurHorsLigne::copies,
            portee = artworkScope,
        )
    }

    /** La clé du compte ouvert, `null` sans compte : la section des radios en dépend (D19). */
    private fun compteOuvert(): String? =
        (application as WaveFlowApp).container.serverSessionRepository.session.value.compte()

    /**
     * La station [item] rendue jouable : sa liste lue, si son adresse en est
     * une (D18 de `docs/radios.md`), hors du fil de la session. Le futur se
     * termine toujours, même si le service est détruit avant la réponse.
     *
     * Au plus [LISTES_EN_MEME_TEMPS] listes se lisent à la fois, les autres
     * attendent leur tour : une file de centaines de stations, qu'un contrôleur
     * quelconque peut poser, n'occupe pas les fils d'entrée-sortie de toute
     * l'application, chaque lecture pouvant durer plusieurs dizaines de secondes.
     *
     * Le futur annulé — sa demande en a remplacé une autre — annule la lecture :
     * si elle attend encore son tour, elle ne le prend pas.
     */
    private fun resoudreLaListe(item: MediaItem): ListenableFuture<MediaItem> {
        if (!estUneListe(item.localConfiguration?.uri)) return Futures.immediateFuture(item)
        val futur = SettableFuture.create<MediaItem>()
        val lecture = artworkScope.launch(lectureDesListes) { futur.set(item.depuisSaListe(fluxDesRadios())) }
        lecture.invokeOnCompletion { cause -> if (cause != null) futur.setException(cause) }
        futur.addListener({ if (futur.isCancelled) lecture.cancel() }, MoreExecutors.directExecutor())
        return futur
    }

    /**
     * `Unit` quand une phrase peut se chercher dans [browseSnapshot] : voir
     * [seCherche]. Une demande vocale l'attend (R11 de `docs/recherche-vocale.md`).
     */
    private val bibliothequeLisible = MutableStateFlow<Unit?>(null)

    /**
     * Le rendu de la qualité choisie sur le réseau du moment, `null` tant que le
     * réglage n'a pas été lu.
     *
     * `null` et non le défaut : le défaut est une valeur qu'on pourrait poser
     * par erreur sur une file. Voir [renduDemande].
     */
    private val rendu = MutableStateFlow<StreamRendering?>(null)

    /**
     * Le ReplayGain et l'égaliseur de la sortie audio, que [observeAudioSettings]
     * tient à jour. Lisible des tests, qui n'ont pas d'autre moyen de voir ce
     * que les traitements recevront : Robolectric ne décode pas l'audio.
     */
    internal var chaineAudio: ChaineAudio? = null
        private set

    override fun onCreate() {
        super.onCreate()

        // Les pistes distantes portent un marqueur `waveflow://` que rien ne sait
        // ouvrir : un résolveur l'échange contre une URL de diffusion au moment
        // où le lecteur en a besoin, et le cache s'intercale avant lui pour
        // qu'une piste déjà lue ne redemande ni ticket ni octets.
        val container = (application as WaveFlowApp).container
        val dataSourceFactory = container.remoteMediaCache.dataSourceFactory(
            RemoteStreamResolver(
                container.catalogRepository,
                sansReseau = {
                    val ouverte = container.serverSessionRepository.session.value as? ServerSession.Connected
                    aucunReseauVers(ouverte?.serverUrl)
                },
            ),
            copies = { container.moteurHorsLigne.cache },
            compteOuvert = { container.serverSessionRepository.designee()?.compte?.let(::compteHache) },
        )

        // Tout ce qui suit parle à l'enveloppe, jamais à l'ExoPlayer : dans un
        // morceau transcodé relancé à 2:13, lui compte depuis zéro, et la
        // notification, la voiture, l'historique ou la boucle A-B s'y
        // tromperaient. Voir `docs/deplacement-dans-un-transcodage.md`, R1.
        val lecture = assemblerLaLecture(
            context = this,
            dataSourceFactory = dataSourceFactory,
            liaisonNonFacturee = ::surLiaisonNonFacturee,
            annoncerRepli = { container.playbackNotices.announce(PlaybackNotice.OriginalAfterRefusal) },
            horsLigne = RessourcesHorsLigne(
                copies = { copiesDuLecteur.aPresent() },
                rendu = { rendu.value ?: StreamRendering.ORIGINAL },
                entiereEnCache = container.remoteMediaCache::estEntiere,
                signalerIllisible = container::signalerCopieIllisible,
                annoncerLesSauts = { container.playbackNotices.announce(PlaybackNotice.TitresSautes(it)) },
            ),
        )
        val player: Player = lecture.lecteur

        // Sans ce chargeur, Media3 irait chercher les pochettes avec son propre
        // client HTTP, qui ne porte pas le jeton de session : `/api/v2/artwork/`
        // lui répondait 401 et la notification restait sans vignette.
        // `CacheBitmapLoader` reprend ce que Media3 fait par défaut — il évite
        // de recharger la même image à chaque rafraîchissement.
        val bitmapLoader = CacheBitmapLoader(CoilBitmapLoader(this, imageLoader, artworkScope))

        mediaSession = MediaLibrarySession.Builder(this, player, browseCallback)
            .setBitmapLoader(bitmapLoader)
            .build()

        ecouterLesPistes(container.playHistoryRepository, container.envoiDesEcoutes, player)
        // Les signets des pistes longues du serveur, sous le compte de la piste
        // (`docs/donnees-personnelles.md`, D29).
        suiviDesSignets = SuiviDesSignets(player, container.signetsDuLecteur, container.envoiDesEcoutes::compteOuvert)
            .also(player::addListener)
        // La file part vers le serveur au fil de la lecture (PL24).
        suiviDeLaFile = container.suiviDeLaFile(player).also(player::addListener)
        copiesTenues = CopiesTenues(player, container.moteurHorsLigne::tenir).also(player::addListener)
        tenirLaFileAuCompte(container.serverSessionRepository, player)
        observeSleepTimer(container.sleepTimer, player)
        observePlaybackSpeed(container.preferencesStore, player)
        observeStreamQuality(container.preferencesStore, lecture.pistesAVenir)
        observerLesCopies(lecture.pistesAVenir)
        chaineAudio = lecture.chaineAudio
        observeAudioSettings(container.preferencesStore, lecture.chaineAudio)
        observeAbLoop(container.abLoop, player)

        // Après la session, et pas avant : la première valeur du flux arrive
        // sans délai, et elle a des abonnés à prévenir.
        observeLibrary(container)
    }

    /**
     * Tient [rendu] à jour tant que le service vit, et fait suivre le réseau aux
     * pistes à venir sous la qualité automatique. Voir [suivreLaQualite].
     *
     * Observé plutôt que lu à la demande, pour la même raison que la vitesse :
     * le service joue aussi quand aucun écran n'est ouvert.
     */
    private fun observeStreamQuality(preferences: PreferencesStore, pistesAVenir: PistesAVenir) {
        artworkScope.launch {
            suivreLaQualite(preferences.preferences, reseauxSuccessifs(), rendu, pistesAVenir::reecrire)
        }
    }

    /** À la déconnexion, les pistes du serveur sortent de la file (HO35). Voir [FileDuCompte]. */
    private fun tenirLaFileAuCompte(sessions: ServerSessionRepository, player: Player) {
        val file = FileDuCompte(
            lecteur = player,
            compteOuvert = { sessions.designee()?.compte?.let(::compteHache) },
            quitterLeCompte = { suiviDeLaFile?.oublierLeCompte() },
        ).also(player::addListener)
        artworkScope.launch {
            val _ = sessions.restored.first { it }
            sessions.session.map { sessions.designee() }.distinctUntilChanged().collect { file.sessionChangee() }
        }
    }

    /** Fait suivre aux pistes à venir les copies qui finissent d'arriver ou qui partent (HO25). */
    private fun observerLesCopies(pistesAVenir: PistesAVenir) {
        artworkScope.launch { copiesDuLecteur.tourner() }
        artworkScope.launch {
            copiesDuLecteur.copies.filterNotNull().collect { copies ->
                // Sans rendu connu, aucune file n'a encore pu se poser.
                rendu.value?.let { pistesAVenir.marquer(copies, it) }
            }
        }
    }

    /**
     * Le rendu à poser sur une file, dès que le réglage est connu.
     *
     * Immédiat en régime établi. Au démarrage à froid — le service lancé par
     * Android Auto ou une reprise de lecture —, la file peut arriver avant la
     * première lecture du fichier de préférences : on attend alors la valeur.
     * Elle arrive toujours, le magasin rendant ses défauts plutôt que
     * d'échouer ; et si le service est détruit avant, le futur se termine quand
     * même. Voir [firstValueAsFuture].
     */
    private fun renduDemande(): ListenableFuture<StreamRendering> = rendu.firstValueAsFuture(artworkScope)

    /**
     * Lue, en échec, ou lue sans la permission qui manque encore : rien de plus
     * ne viendra. Une relecture se cherche dans les morceaux d'avant (non
     * éprouvé) ; sans eux, elle s'attend, comme celle que lance l'accord donné
     * après coup.
     */
    private fun Library.seCherche(acces: Boolean) =
        !isLoading || songs.isNotEmpty() || (sansAcces && !acces)

    /**
     * Met [bibliothequeLisible] à jour, à chaque instantané et à chaque phrase.
     * L'accès a pu être donné pendant la dernière lecture, ou depuis, sans que
     * rien l'annonce : ce qui a été lu sans lui se relit ici, sans quoi une
     * phrase attendrait une relecture que personne ne lance.
     */
    private fun jugerLaBibliotheque() {
        val library = browseSnapshot.library
        // Lu une seule fois : accordé entre deux lectures, il ferait attendre sans rien relire (non éprouvé).
        val acces = hasAudioPermission()
        if (library.sansAcces && acces) (application as WaveFlowApp).container.libraryStore.load()
        bibliothequeLisible.value = Unit.takeIf { library.seCherche(acces) }
    }

    /** Voir [bibliothequeLisible]. */
    private fun bibliothequeLue(): ListenableFuture<Unit> {
        jugerLaBibliotheque()
        return bibliothequeLisible.firstValueAsFuture(artworkScope)
    }

    /**
     * Met la lecture en pause quand la minuterie de veille arrive à échéance.
     *
     * Une pause et non un arrêt : on se rendort rarement pour de bon, et
     * reprendre là où l'on s'est endormi vaut mieux que de retrouver une file
     * vide. La minuterie ignore tout du lecteur — c'est le service, qui le
     * tient, qui fait le geste.
     *
     * L'abonnement vit dans [artworkScope], donc tombe avec le service. Une
     * minuterie qui expirerait après lui n'aurait de toute façon plus rien à
     * mettre en pause.
     */
    private fun observeSleepTimer(timer: SleepTimer, player: Player) {
        artworkScope.launch {
            timer.expirations.collect { player.pause() }
        }
    }

    /**
     * Applique la vitesse de lecture choisie, et la réapplique quand elle change.
     *
     * Observée ici plutôt que posée par l'écran de lecture : le service joue
     * aussi quand aucun écran n'est ouvert — en voiture, depuis la notification
     * — et une vitesse qui n'existerait qu'une fois le lecteur affiché
     * retomberait à ×1 précisément dans ces cas-là. Le flux rend sa valeur
     * courante dès l'abonnement, si bien que la lecture démarre à la bonne
     * vitesse sans que personne ait à la redemander.
     *
     * `distinctUntilChanged` sur la seule vitesse : le flux porte toutes les
     * préférences, et changer de thème n'a pas à traverser jusqu'au lecteur.
     *
     * Une radio se joue à ×1, quel que soit le réglage, qui reprend sur la
     * piste suivante (D12 de `docs/radios.md`) : un direct accéléré se viderait
     * et rechargerait sans fin. Ce qu'un contrôleur demanderait pendant la
     * radio, l'enveloppe le ramène à ×1 ([TranscodeSeekingPlayer]).
     */
    private fun observePlaybackSpeed(preferences: PreferencesStore, player: Player) {
        val radio = MutableStateFlow(player.currentMediaItem?.estUneRadio == true)
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    radio.value = mediaItem?.estUneRadio == true
                }
            },
        )
        artworkScope.launch {
            // Le couple, et non la vitesse qui en sort : à l'entrée en radio,
            // ×1 se pose même si la préférence vaut déjà ×1. Un contrôleur a pu
            // régler la piste d'avant à une autre vitesse sans toucher la
            // préférence, et le direct la garderait.
            combine(preferences.preferences.map { it.playbackSpeed }, radio, ::Pair)
                .distinctUntilChanged()
                .collect { (vitesse, enDirect) ->
                    player.setPlaybackSpeed(if (enDirect) VITESSE_DU_DIRECT else vitesse)
                }
        }
    }

    /**
     * Pose le ReplayGain et l'égaliseur choisis sur la chaîne audio, et les y
     * repose quand ils changent.
     *
     * Observés ici pour la même raison que la vitesse : le service joue aussi
     * écran fermé. Les traitements relisent la chaîne à chaque tampon : un
     * réglage s'entend sans attendre la piste suivante (A4 de
     * `docs/audio-avance.md`).
     */
    private fun observeAudioSettings(preferences: PreferencesStore, chaine: ChaineAudio) {
        artworkScope.launch {
            preferences.preferences
                .map { it.replayGain }
                .distinctUntilChanged()
                .collect { chaine.replayGain = it }
        }
        artworkScope.launch {
            preferences.preferences
                .map { it.equalizer }
                .distinctUntilChanged()
                .collect { chaine.egaliseur = it }
        }
    }

    /**
     * Fait tourner la lecture entre les deux bornes, et efface celles-ci quand
     * on change de piste.
     *
     * Le rembobinage vit ici et non dans l'interface : Media3 n'ayant pas de
     * « répéter entre deux points », il faut échantillonner la position, ce que
     * seul le porteur du lecteur peut faire — et qu'il doit faire écran éteint.
     *
     * Voir [AbLoopRunner] pour le pas d'échantillonnage, et pourquoi la position
     * lui est passée plutôt que prise sur le lecteur.
     */
    private fun observeAbLoop(loop: AbLoop, player: Player) {
        // Le lecteur ne publie pas son état, il le notifie : on le tient donc
        // ici, pour le passer au surveillant sous la même forme que le reste —
        // reçu, et non pris sur le `Player`.
        val enLecture = MutableStateFlow(player.isPlaying)

        AbLoopRunner(
            scope = artworkScope,
            loop = loop,
            isPlaying = enLecture,
            positionMs = { player.currentPosition },
            seekTo = player::seekTo,
        ).start()

        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // A et B désignent des instants d'un morceau donné : passer
                    // au suivant les vide de leur sens.
                    loop.clearIfOtherTrack(mediaItem?.mediaId)
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    // Échantillonner une position à l'arrêt réveillerait le
                    // service sans fin pour constater qu'elle n'a pas bougé.
                    enLecture.value = isPlaying
                }
            },
        )
    }

    /**
     * Note ce qu'on écoute, mais pas ce qu'on saute.
     *
     * Compté ici et non dans l'application : le service joue aussi quand aucun
     * écran n'est ouvert — en voiture, depuis la notification — et un historique
     * qui manquerait ces écoutes-là décrirait mal ce qu'on écoute vraiment.
     *
     * La position est celle de l'enveloppe, logique : une relance tue d'un
     * morceau transcodé ne la fait pas sauter (R1, R5). Voir [listeningListener]
     * pour ce qui distingue une écoute d'un survol.
     *
     * La même écoute part au serveur si c'est une de ses pistes, à la même
     * date : l'instant est lu une fois, pour les deux
     * (`docs/ecoutes-vers-le-serveur.md`, N1). Elle ne part qu'au compte ouvert
     * quand la piste a commencé, sous lequel son flux a été ouvert (N3) : une
     * déconnexion n'arrête pas la lecture, et le compte ouvert ensuite n'a pas
     * fait cette écoute.
     *
     * La piste du serveur qui commence à jouer lui est aussi signalée « en
     * cours d'écoute », au mieux et sous le même compte (N14 à N18) : un
     * second écouteur lui dit quand le lecteur se met à jouer.
     */
    private fun ecouterLesPistes(
        history: PlayHistoryRepository,
        envoi: EnvoiDesEcoutes,
        player: Player,
    ) {
        var compteDeLaPiste: String? = null
        val enCours = SignalEnCours(scope = artworkScope, signaler = envoi::signalerEnCours)
        player.addListener(
            listeningListener(
                player = player,
                scope = artworkScope,
                thresholdMs = DELAI_ECOUTE_MS,
                onListened = { mediaId ->
                    noterLEcoute(history, envoi, mediaId, ecouteeLeMs = System.currentTimeMillis(), compteDeLaPiste)
                },
                onTrackChanged = { mediaId ->
                    compteDeLaPiste = envoi.compteOuvert()
                    enCours.pisteCommencee(mediaId, compteDeLaPiste, enLecture = player.isPlaying)
                },
            ),
        )
        player.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = enCours.lectureChangee(isPlaying)
            },
        )
    }

    /**
     * Tient [browseSnapshot] à jour tant que le service vit.
     *
     * `load()` est demandé ici parce que le service peut démarrer sans que
     * l'application ait été ouverte — Android Auto s'y connecte directement. Si
     * la permission audio manque, la bibliothèque est vide et l'arbre l'est
     * aussi : c'est le seul comportement honnête, l'hôte n'ayant aucun moyen de
     * la demander. Une fois l'accès accordé, elle se relit ([jugerLaBibliotheque]).
     */
    private fun observeLibrary(container: app.waveflow.AppContainer) {
        container.libraryStore.load()

        artworkScope.launch {
            combine(
                container.libraryStore.library,
                container.playlistRepository.observePlaylists(),
                container.playlistRepository.observeEntries(),
                // La section des radios suit le compte ouvert (D19, D22).
                container.serverSessionRepository.session.map { it.compte() }.distinctUntilChanged(),
            ) { library, playlists, entries, compte ->
                BrowseSnapshot(library, playlists, entries, compte)
            }.collect { snapshot ->
                browseSnapshot = snapshot
                jugerLaBibliotheque()
                // L'instantané seul ne suffit pas : un navigateur déjà connecté
                // ne redemande rien de lui-même, il attend qu'on lui dise que
                // ce qu'il affiche a changé.
                mediaSession?.let(browseCallback::notifySubscribers)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    // Si l'app est balayée depuis les récents alors que rien ne joue, on arrête
    // le service pour ne pas laisser une notification fantôme.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        // Avant de relâcher le lecteur : la piste en cours garde sa position.
        suiviDesSignets?.arreter()
        suiviDeLaFile?.arreter()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        copiesTenues?.lacher()
        artworkScope.cancel()
        // Le cache n'est pas relâché ici : il appartient au conteneur, qui le
        // partage avec l'écran des réglages. Son verrou tombe avec le processus,
        // et le service peut redémarrer sur la même instance.
        super.onDestroy()
    }

    private companion object {
        /**
         * Vingt secondes : assez pour distinguer une écoute d'un survol, assez
         * peu pour qu'une piste courte compte quand même.
         */
        const val DELAI_ECOUTE_MS = 20_000L

        /** Voir [resoudreLaListe]. */
        const val LISTES_EN_MEME_TEMPS = 2

        /** Les fils d'entrée-sortie que la lecture des listes peut prendre, à elle toute (D18). */
        val lectureDesListes = Dispatchers.IO.limitedParallelism(LISTES_EN_MEME_TEMPS)
    }
}

/** La clé du compte de cette session, `null` sans session ouverte. */
private fun ServerSession.compte(): String? = (this as? ServerSession.Connected)?.let {
    cleDuCompte(it.serverUrl, it.username)
}

/**
 * Note l'écoute de [mediaId] dans l'historique, puis dans la file d'envoi au
 * serveur si c'est une de ses pistes, à la même date (N1, N5 de
 * `docs/ecoutes-vers-le-serveur.md`).
 *
 * L'écoute est préparée avant l'historique : son compte est celui de la
 * session à cet instant (N3), même si elle change pendant l'écriture. Elle
 * n'entre pas en file si ce compte n'est plus [compteDeLaPiste].
 *
 * Les deux écritures vont au bout ensemble, même si la portée qui les lance
 * tombe entre elles : le service annule la sienne à sa destruction, et une
 * écoute gardée dans l'historique serait sinon perdue pour le serveur. Rien
 * ne peut attendre sans fin : `preparer` n'attend que la relecture de la
 * session, qui finit toujours.
 */
internal suspend fun noterLEcoute(
    history: PlayHistoryRepository,
    envoi: EnvoiDesEcoutes,
    mediaId: String,
    ecouteeLeMs: Long,
    compteDeLaPiste: String? = null,
) = withContext(NonCancellable) {
    val ecoute = envoi.preparer(mediaId, ecouteeLeMs, compteDeLaPiste)
    history.record(mediaId, ecouteeLeMs)
    ecoute?.let { envoi.mettreEnFile(it) }
}
