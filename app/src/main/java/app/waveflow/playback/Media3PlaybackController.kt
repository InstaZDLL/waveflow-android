package app.waveflow.playback

import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import app.waveflow.data.remote.ServerException
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.VoiceRequest
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Implémentation Media3 de [PlaybackController].
 *
 * Se connecte au [PlaybackService] via un [MediaController] et republie l'état
 * du lecteur sous forme de [PlaybackState]. La synchronisation passe par
 * `onEvents`, ce qui garantit que l'état est correct dès la connexion — y
 * compris quand l'UI rejoint une lecture déjà en cours (retour depuis les
 * récents, rotation de l'écran).
 *
 * Toutes les interactions avec le contrôleur ont lieu sur le thread principal,
 * comme l'exige Media3.
 */
class Media3PlaybackController(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : PlaybackController {

    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var positionJob: Job? = null

    /** La demande vocale arrivée avant la liaison, envoyée à la connexion. */
    private var pendingVoiceRequest: VoiceRequest? = null

    /**
     * La lecture choisie avant la liaison, lancée à la connexion : une radio,
     * un épisode de podcast, une file du serveur ou de l'appareil.
     *
     * Seuls les écrans gardés par la permission audio lient le service ;
     * l'écran Serveur, d'où l'on choisit une radio ou un épisode, ne l'est
     * pas, ni la section du serveur des playlists
     * (`docs/playlists-du-serveur.md`, PL1). Sans la permission, la lecture
     * lance donc elle-même la liaison, et l'attend ici ([jouerOuAttendre]).
     * Une file de l'appareil y passe aussi : touchée pendant que la liaison
     * s'établit, elle doit l'emporter sur un contenu du serveur qui l'attendait
     * déjà. Il en va de même après une session fermée ([oublierLeLecteur]).
     */
    private var pendingLecture: ((MediaController) -> Unit)? = null

    /**
     * L'ordre de lecture que la session va confirmer après un remaniement de
     * la file fait par ce contrôleur en aléatoire. `null` en dehors, à une
     * exception sans effet : confirmé par l'ordre de la liste, il reste posé,
     * et vaut alors lui-même l'ordre de la liste ([readPlayOrder]).
     *
     * Le `MediaController` applique un remaniement sans attendre la session :
     * il publie aussitôt une timeline « de masquage » qui porte la nouvelle
     * file, mais pas l'ordre tiré — elle prend l'ordre de la liste
     * (`MediaUtils.generateUnshuffledIndices`, media3-session 1.11.1). Lue
     * telle quelle, elle annoncerait un instant l'ordre de la file, jusqu'à ce
     * que la session envoie le vrai. Cet ordre se prévoit pourtant : le lecteur
     * garde ses rangs tirés quand un morceau se déplace, et ne fait que retirer
     * celui d'un morceau retiré ([ordreApresRetrait]).
     */
    private var ordreAttendu: OrdreAttendu? = null

    private val playerListener = object : Player.Listener {
        // Un seul point de synchronisation plutôt qu'un callback par champ :
        // on relit l'état complet du lecteur à chaque salve d'événements.
        override fun onEvents(player: Player, events: Player.Events) = syncFrom(
            player = player,
            // La file ne bouge qu'avec la timeline. Passer d'un morceau au
            // suivant la relirait sinon en entier, à chaque piste, pour rendre
            // exactement la même liste.
            refreshQueue = events.contains(Player.EVENT_TIMELINE_CHANGED),
            // L'ordre de lecture bouge aussi avec l'aléatoire : le basculer ne
            // touche pas à la timeline, mais change la façon de la parcourir.
            refreshOrder = events.containsAny(
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
            ),
        )
    }

    override fun connect() {
        if (controllerFuture != null) return

        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            // Sans ça, Media3 déduit le Looper du thread appelant. Il est
            // toujours principal aujourd'hui, mais autant le fixer plutôt que
            // d'en dépendre.
            .setApplicationLooper(Looper.getMainLooper())
            .setListener(ecouteurDeLaSession)
            .buildAsync()
        controllerFuture = future
        // Une nouvelle tentative : l'échec de la précédente est dit, et une
        // seconde le dira de nouveau.
        if (_state.value.failure == PlaybackFailure.ServiceUnavailable) {
            _state.value = _state.value.copy(failure = null)
        }

        future.addListener(
            {
                // Relâché entre-temps ([release]) : ce n'est plus la liaison en cours.
                if (controllerFuture !== future) return@addListener
                val ctrl = runCatching { future.get() }.getOrNull()
                // Déjà déconnecté : la session s'est fermée avant que cette
                // réponse ne passe, et [oublierLeLecteur] l'a ignorée, faute
                // de contrôleur retenu. Garde **non éprouvée** : la fenêtre
                // tient entre deux messages de la boucle principale.
                if (ctrl == null || !ctrl.isConnected) {
                    echecDeLaLiaison()
                    return@addListener
                }
                controller = ctrl
                ctrl.addListener(playerListener)
                syncFrom(ctrl)
                pendingVoiceRequest?.let { request ->
                    pendingVoiceRequest = null
                    sendVoiceRequest(ctrl, request)
                }
                pendingLecture?.let { lecture ->
                    pendingLecture = null
                    lecture(ctrl)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /**
     * La liaison a échoué (service refusé, introuvable). La tentative ratée ne
     * verrouille pas la suivante : [connect] la refera, et une station ou un
     * épisode touché de nouveau la relance. La demande qui l'attendait est perdue, et cela se
     * dit, plutôt qu'un appui resté sans effet. Sans demande en attente, on
     * reste simplement déconnecté, comme avant.
     */
    private fun echecDeLaLiaison() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        val enAttente = pendingLecture != null || pendingVoiceRequest != null
        pendingLecture = null
        pendingVoiceRequest = null
        if (enAttente) _state.value = _state.value.copy(failure = PlaybackFailure.ServiceUnavailable)
    }

    /** Ce que la session dit du contrôleur lui-même, et non du lecteur. */
    private val ecouteurDeLaSession = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) = oublierLeLecteur(controller)
    }

    /**
     * La session a fermé la liaison (service détruit, session relâchée) alors
     * que l'application vit encore : le contrôleur est mort, et toute commande
     * passée par lui resterait sans effet. On l'oublie, avec sa liaison ;
     * la lecture suivante relie le service ([jouerOuAttendre]), comme au
     * premier jour. L'état redevient celui d'avant la liaison : la file que
     * montrait l'écran n'existe plus.
     *
     * Rien n'attend la liaison à cet instant : une lecture ou une demande
     * vocale n'attend que sans contrôleur, et la connexion envoie aussitôt
     * celle qui attendait. Une demande reçue après la déconnexion attend la
     * liaison suivante, comme au démarrage à froid (R10).
     *
     * Media3 dit aussi la déconnexion d'un contrôleur qu'on relâche soi-même
     * ([release], [echecDeLaLiaison]) : [ctrl] n'est alors plus celui qu'on
     * retient, et rien ne se fait.
     */
    private fun oublierLeLecteur(ctrl: MediaController) {
        if (ctrl !== controller) return
        ctrl.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        stopPositionUpdates()
        ordreAttendu = null
        _state.value = PlaybackState()
    }

    override fun play(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty()) return

        jouerOuAttendre { ctrl ->
            // Symétrique de [playShuffled] : démarrer explicitement sur un morceau
            // veut dire « dans cet ordre ». Sans ça, un aléatoire laissé actif par
            // une lecture précédente rendrait le bouton Lecture sans effet.
            ctrl.shuffleModeEnabled = false
            ctrl.setMediaItems(songs.map { it.toMediaItem() }, startIndex.coerceIn(songs.indices), 0L)
            ctrl.prepare()
            ctrl.play()
        }
    }

    override fun playRemote(songs: List<RemoteSong>, startIndex: Int) {
        if (songs.isEmpty()) return

        jouerOuAttendre { ctrl ->
            ctrl.shuffleModeEnabled = false
            ctrl.setMediaItems(songs.map { it.toMediaItem() }, startIndex.coerceIn(songs.indices), 0L)
            ctrl.prepare()
            ctrl.play()
        }
    }

    override fun reprendreLaFile(songs: List<RemoteSong>, startIndex: Int, positionMs: Long) {
        if (songs.isEmpty()) return

        val index = startIndex.coerceIn(songs.indices)
        jouerOuAttendre { ctrl ->
            ctrl.shuffleModeEnabled = false
            // Au début de la piste, puis un saut : le saut passe par l'enveloppe,
            // qui sait se déplacer dans un transcodage ; une position de départ
            // irait au lecteur sans elle (R16).
            ctrl.setMediaItems(songs.map { it.toMediaItem() }, index, 0L)
            ctrl.prepare()
            if (positionMs > 0L) ctrl.seekTo(index, positionMs)
            ctrl.play()
        }
    }

    override fun playRadio(station: RadioStation) = jouerSeul(station.toMediaItem())

    override fun playEpisode(episode: PodcastEpisode) = jouerSeul(episode.toMediaItem())

    /**
     * Une station (D10 de `docs/radios.md`) ou un épisode (P5 de
     * `docs/podcasts.md`), seul dans la file ; sans liaison, il l'attend
     * comme toute lecture ([jouerOuAttendre]).
     */
    private fun jouerSeul(item: MediaItem) = jouerOuAttendre { jouerLeSeul(it, item) }

    /**
     * Lance [lecture] sur le service lié ; sans liaison, la garde pour la
     * connexion et lance celle-ci ([pendingLecture]). La dernière demande
     * l'emporte, vocale comprise : c'est ce que l'utilisateur vient de toucher.
     */
    private fun jouerOuAttendre(lecture: (MediaController) -> Unit) {
        val ctrl = controller
        if (ctrl == null) {
            pendingVoiceRequest = null
            pendingLecture = lecture
            connect()
            return
        }
        lecture(ctrl)
    }

    private fun jouerLeSeul(ctrl: MediaController, item: MediaItem) {
        // Rien avant ni après lui.
        ctrl.shuffleModeEnabled = false
        ctrl.setMediaItem(item)
        ctrl.prepare()
        ctrl.play()
    }

    override fun playShuffled(songs: List<Song>) {
        if (songs.isEmpty()) return

        jouerOuAttendre { ctrl ->
            // Le mode aléatoire doit être posé avant la file : Media3 construit
            // son ordre de lecture au moment où les items arrivent.
            ctrl.shuffleModeEnabled = true
            oublierOrdreAttendu()
            ctrl.setMediaItems(songs.map { it.toMediaItem() }, songs.indices.random(), 0L)
            ctrl.prepare()
            ctrl.play()
        }
    }

    override fun playRemoteShuffled(songs: List<RemoteSong>) {
        if (songs.isEmpty()) return

        jouerOuAttendre { ctrl -> jouerEnAleatoire(ctrl, songs) }
    }

    private fun jouerEnAleatoire(ctrl: MediaController, songs: List<RemoteSong>) {
        // Comme pour la file locale : le mode aléatoire doit être posé avant
        // les items, Media3 construisant son ordre de lecture à leur arrivée.
        ctrl.shuffleModeEnabled = true
        oublierOrdreAttendu()
        ctrl.setMediaItems(songs.map { it.toMediaItem() }, songs.indices.random(), 0L)
        ctrl.prepare()
        ctrl.play()
    }

    override fun playFromSearch(request: VoiceRequest) {
        val ctrl = controller
        if (ctrl == null) {
            // La dernière demande l'emporte : c'est celle que l'utilisateur
            // vient de prononcer.
            pendingVoiceRequest = request
            pendingLecture = null
            return
        }
        sendVoiceRequest(ctrl, request)
    }

    /**
     * La session résout la phrase, puis remplace la file et la lance ; si rien
     * n'est trouvé, elle ne touche à rien (R9), pas même à une file en pause.
     * D'où une seule commande plutôt que `setMediaItem`, `prepare` et `play` :
     * voir [BrowseCallback.onCustomCommand].
     *
     * Le mode aléatoire n'est pas touché, à la différence de [play] : la
     * voiture ne le touche pas non plus.
     */
    private fun sendVoiceRequest(ctrl: MediaController, request: VoiceRequest) {
        oublierOrdreAttendu()
        ctrl.sendCustomCommand(PLAY_FROM_SEARCH, request.toExtras())
    }

    /**
     * Une nouvelle file ne doit rien hériter de l'ordre prévu pour l'ancienne.
     *
     * Sans quoi un déplacement ou un retrait encore en vol survivrait à la
     * relance : si la nouvelle file porte les mêmes morceaux dans le même rang
     * et que la session tire l'ordre de la liste, ce tirage ressemble trait
     * pour trait à une timeline de masquage, et l'ordre prévu resterait
     * affiché à sa place ([readPlayOrder]).
     *
     * [play] et [playRemote] n'en ont pas besoin : ils coupent l'aléatoire, et
     * un ordre lu sans lui lève l'attente. La demande vocale, si : la session y
     * remplace la file sans toucher à l'aléatoire. Ce dernier cas est **non
     * éprouvé** — il demanderait que la session tire l'ordre de la liste sur
     * une recherche qui rend exactement la file prévue.
     */
    private fun oublierOrdreAttendu() {
        ordreAttendu = null
    }

    /**
     * Bascule selon ce que propose le bouton ([showsPlayButton]), et non selon
     * le son : un chargement avec lecture demandée se met en pause. « Lecture »
     * passe par `play`, que la session sait mener depuis une file à l'arrêt ou
     * finie.
     */
    override fun playPause() {
        val ctrl = controller ?: return
        if (ctrl.showsPlayButton()) ctrl.play() else ctrl.pause()
    }

    override fun skipNext() {
        controller?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
    }

    override fun skipPrevious() {
        controller?.seekToPreviousMediaItem()
    }

    override fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    /**
     * Par la session : c'est le service qui sait quelle lecture est en cours.
     * Attend sa réponse ; une commande perdue (contrôleur relâché, service
     * parti) vaut un refus.
     */
    override suspend fun revenirAuDebut(lecture: Long): Boolean {
        val ctrl = controller ?: return false
        val reponse = ctrl.sendCustomCommand(DEPUIS_LE_DEBUT, argumentsDepuisLeDebut(lecture))
        return suspendCancellableCoroutine { suite ->
            reponse.addListener(
                {
                    val faite = runCatching { reponse.get().resultCode == SessionResult.RESULT_SUCCESS }
                    suite.resume(faite.getOrDefault(false))
                },
                MoreExecutors.directExecutor(),
            )
        }
    }

    override fun currentPositionMs(): Long =
        controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    override fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    override fun playQueueItem(index: Int) {
        val ctrl = controller ?: return
        if (index !in 0 until ctrl.mediaItemCount) return
        ctrl.seekToDefaultPosition(index)
        ctrl.play()
    }

    /**
     * Les rangs viennent d'une liste que l'écran affichait : entre son rendu et
     * le geste, la file a pu se vider ou raccourcir.
     *
     * Ces gardes sont défensives et **non éprouvées** : le `MediaController`
     * d'aujourd'hui borne déjà les rangs qu'on lui passe, si bien que les
     * retirer ne fait tomber aucun test. C'est l'interface `Player` qu'elles
     * regardent, et celle-ci ne promet rien de tel.
     */
    override fun moveQueueItem(from: Int, to: Int) {
        val ctrl = controller ?: return
        if (from !in 0 until ctrl.mediaItemCount || to !in 0 until ctrl.mediaItemCount) return
        prevoirOrdre(
            ctrl,
            file = { ids -> ids.toMutableList().apply { add(to, removeAt(from)) } },
            ordre = { it },
        )
        ctrl.moveMediaItem(from, to)
    }

    override fun removeQueueItem(index: Int) {
        val ctrl = controller ?: return
        if (index !in 0 until ctrl.mediaItemCount) return
        prevoirOrdre(
            ctrl,
            file = { ids -> ids.filterIndexed { rang, _ -> rang != index } },
            ordre = { ordreApresRetrait(it, index) },
        )
        ctrl.removeMediaItem(index)
    }

    /**
     * Retient l'ordre que le remaniement va produire, pour que la timeline de
     * masquage ne l'efface pas (voir [ordreAttendu]).
     *
     * La prévision part de l'état publié ; elle n'est posée que s'il décrit
     * bien la file que le contrôleur a en main. Sinon — un événement pas encore
     * livré —, elle partirait d'une file périmée : mieux vaut alors laisser
     * passer l'ordre de masquage, que la session corrige aussitôt.
     */
    private inline fun prevoirOrdre(
        ctrl: MediaController,
        file: (List<String>) -> List<String>,
        ordre: (List<Int>) -> List<Int>,
    ) {
        val etat = _state.value
        val ids = etat.queue.map { it.mediaId }
        val aJour = ids == List(ctrl.mediaItemCount) { ctrl.getMediaItemAt(it).mediaId }
        ordreAttendu = if (ctrl.shuffleModeEnabled && etat.shuffleEnabled && aJour) {
            OrdreAttendu(mediaIds = file(ids), ordre = ordre(etat.playOrder))
        } else {
            null
        }
    }

    override fun cycleRepeatMode() {
        val ctrl = controller ?: return
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    override fun release() {
        stopPositionUpdates()
        pendingVoiceRequest = null
        pendingLecture = null
        ordreAttendu = null
        controller?.removeListener(playerListener)
        // Oublié avant d'être relâché : la déconnexion que Media3 en dit ne
        // le vise plus ([oublierLeLecteur]).
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        _state.value = PlaybackState()
    }

    /**
     * @param refreshQueue relire la file entière, ce qui coûte un parcours de
     *   la timeline. Inutile quand seul le morceau courant a changé — le rang
     *   suffit alors, et il se lit en temps constant.
     * @param refreshOrder relire l'ordre de lecture, un second parcours de la
     *   timeline. Il ne bouge qu'avec elle ou avec l'aléatoire.
     */
    private fun syncFrom(player: Player, refreshQueue: Boolean = true, refreshOrder: Boolean = true) {
        val queue = if (refreshQueue) player.readQueue() else _state.value.queue
        val playOrder = if (refreshOrder) player.readPlayOrder(queue) else _state.value.playOrder

        _state.value = PlaybackState(
            isConnected = true,
            current = player.currentMediaItem?.toPlayingTrack(),
            titreDiffuse = player.titreDiffuse(),
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            playWhenReady = player.playWhenReady,
            showsPlay = player.showsPlayButton(),
            isEnded = player.playbackState == Player.STATE_ENDED,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> RepeatMode.All
                Player.REPEAT_MODE_ONE -> RepeatMode.One
                else -> RepeatMode.Off
            },
            failure = player.playerError?.toPlaybackFailure(),
            queue = queue,
            queueIndex = player.currentMediaItemIndex.takeIf { queue.isNotEmpty() } ?: -1,
            playOrder = playOrder,
        )

        if (player.isPlaying) startPositionUpdates() else stopPositionUpdates()
    }

    // Le lecteur ne notifie pas l'avancée du temps : on l'échantillonne, mais
    // seulement pendant la lecture effective.
    private fun startPositionUpdates() {
        if (positionJob?.isActive == true) return
        positionJob = scope.launch {
            while (isActive) {
                delay(POSITION_POLL_MS)
                val ctrl = controller ?: break
                _state.update { it.copy(positionMs = ctrl.currentPosition.coerceAtLeast(0L)) }
            }
        }
    }

    private fun stopPositionUpdates() {
        positionJob?.cancel()
        positionJob = null
    }

    /**
     * La file dans l'ordre où elle a été posée.
     *
     * L'ordre de la timeline, et non celui du parcours aléatoire : c'est la
     * liste que l'utilisateur a constituée, et celle qu'il retrouve en coupant
     * la lecture aléatoire.
     */
    private fun Player.readQueue(): List<PlayingTrack> =
        List(mediaItemCount) { getMediaItemAt(it).toPlayingTrack() }

    /**
     * L'ordre de lecture de [queue], lu sur la timeline courante.
     *
     * Pendant un remaniement en aléatoire, la timeline de masquage rend
     * l'ordre de la liste : on lui substitue l'ordre attendu, tant qu'elle
     * porte bien la file prévue. Le premier ordre tiré qui arrive — celui de la
     * session — met fin à l'attente, de même qu'une autre file ou l'aléatoire
     * coupé. Si la session rend elle aussi l'ordre de la liste, l'ordre prévu
     * l'était déjà : la substitution ne change alors rien — à condition que
     * nulle autre file ne soit venue entre-temps ([oublierOrdreAttendu]).
     */
    private fun Player.readPlayOrder(queue: List<PlayingTrack>): List<Int> {
        val lu = playOrderOf(currentTimeline, shuffleModeEnabled)
        val attendu = ordreAttendu ?: return lu
        val masque = shuffleModeEnabled &&
            lu == List(lu.size) { it } &&
            queue.map { it.mediaId } == attendu.mediaIds
        if (masque) return attendu.ordre
        ordreAttendu = null
        return lu
    }

    /** Un ordre de lecture prévu, et la file, par identifiants, qu'il décrit. */
    private class OrdreAttendu(val mediaIds: List<String>, val ordre: List<Int>)

    private companion object {
        const val POSITION_POLL_MS = 500L
    }
}

/**
 * Les rangs de [timeline] dans l'ordre où ils seront joués, du premier au
 * dernier.
 *
 * Le parcours se fait toujours sans répétition : en « répéter un », le suivant
 * d'un rang serait lui-même, et la liste ne dirait plus rien de la suite. La
 * borne sur la taille garde le fil principal d'une timeline dont l'ordre
 * bouclerait : la liste s'arrête alors au nombre de fenêtres.
 */
internal fun playOrderOf(timeline: Timeline, shuffle: Boolean): List<Int> {
    if (timeline.isEmpty) return emptyList()
    val count = timeline.windowCount
    return buildList(count) {
        var rang = timeline.getFirstWindowIndex(shuffle)
        while (rang != C.INDEX_UNSET && size < count) {
            add(rang)
            rang = timeline.getNextWindowIndex(rang, Player.REPEAT_MODE_OFF, shuffle)
        }
    }
}

/**
 * L'ordre de lecture une fois le rang [index] retiré de la file : son rang
 * disparaît, ceux qui le suivaient dans la file descendent d'un cran, et
 * l'ordre tiré ne change pas autrement — ce que fait l'ordre aléatoire par
 * défaut de Media3 (`DefaultShuffleOrder.cloneAndRemove`).
 */
internal fun ordreApresRetrait(ordre: List<Int>, index: Int): List<Int> =
    ordre.filter { it != index }.map { if (it > index) it - 1 else it }

/**
 * Le titre que diffuse la radio courante, `null` s'il n'en annonce aucun ou
 * si ce n'est pas une radio (`docs/radios.md`, D13).
 *
 * La session le montre en titre, à la place du nom de la station tant que le
 * flux n'en dit rien : un titre égal au nom n'est pas un titre diffusé.
 */
internal fun Player.titreDiffuse(): String? {
    val item = currentMediaItem?.takeIf { it.estUneRadio } ?: return null
    val station = item.mediaMetadata.title?.toString()
    return mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() && it != station }
}

/**
 * Traduit un échec Media3 en ce que l'écran saura dire.
 *
 * Deux chemins mènent à « injoignable », et il faut les deux.
 *
 * Le code d'erreur d'abord, quand la pile HTTP de Media3 a elle-même échoué.
 * Les autres codes d'entrée-sortie restent volontairement dehors : un fichier
 * local effacé rend `ERROR_CODE_IO_FILE_NOT_FOUND`, et accuser le serveur
 * enverrait chercher la panne là où il n'y en a pas.
 *
 * La cause ensuite, qui est le cas réel d'une piste distante. Le ticket est
 * résolu avant toute requête de diffusion, et son échec remonte enveloppé dans
 * un `IOException` que Media3 ne peut que classer `ERROR_CODE_IO_UNSPECIFIED` —
 * indiscernable, par son seul code, d'un fichier illisible. Le type que l'appli
 * a posé elle-même en profondeur, lui, ne laisse aucun doute.
 *
 * Un transcodage refusé se range à part, et avant tout le reste : son code est
 * celui d'un statut HTTP hostile, mais le serveur a bel et bien répondu — il
 * est occupé, pas injoignable (R24 de `docs/deplacement-dans-un-transcodage.md`).
 * Le contrôleur de l'application vit dans le processus du service : Media3 lui
 * passe l'erreur telle quelle, causes comprises, sans la sérialiser.
 */
internal fun PlaybackException.toPlaybackFailure(): PlaybackFailure =
    when {
        refusDeTranscodage() != null -> PlaybackFailure.Busy
        errorCode in NETWORK_ERROR_CODES || hasUnreachableCause() -> PlaybackFailure.Unreachable
        else -> PlaybackFailure.Unplayable
    }

/** Cherche un serveur injoignable sous les couches d'emballage successives. */
private fun Throwable.hasUnreachableCause(): Boolean =
    generateSequence(cause) { it.cause.takeIf { next -> next !== it } }
        .take(MAX_CAUSE_DEPTH)
        .any { it is ServerException.Unreachable }

/** Garde-fou : une chaîne de causes circulaire ne doit pas figer le lecteur. */
private const val MAX_CAUSE_DEPTH = 10

/** Les codes qui désignent la liaison, et non le contenu. */
private val NETWORK_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
)

/** [showsPlayButton], lu sur le lecteur. */
private fun Player.showsPlayButton(): Boolean = showsPlayButton(playWhenReady, playbackState, playbackSuppressionReason)

/**
 * Le bouton de lecture propose-t-il « Lecture » plutôt que « Pause » ? C'est la
 * règle de `Util.shouldShowPlayButton` de Media3, relue dans la 1.11.1 et
 * récrite ici, `Util` étant une API instable. « Lecture » quand la lecture
 * n'est pas demandée, quand le lecteur est à l'arrêt (`STATE_IDLE` : rien de
 * préparé, ou une panne), au bout de la file (`STATE_ENDED`), ou quand la
 * lecture demandée est suspendue (le focus audio perdu un instant, une sortie
 * audio qui ne convient pas) — sauf pendant un balayage, qui ne l'interrompt
 * pas. Un chargement avec lecture demandée propose « Pause » : c'est elle qu'on
 * veut pouvoir retirer, et le son partirait sinon à la fin du chargement.
 */
internal fun showsPlayButton(playWhenReady: Boolean, playbackState: Int, suppressionReason: Int): Boolean =
    !playWhenReady ||
        playbackState == Player.STATE_IDLE ||
        playbackState == Player.STATE_ENDED ||
        (
            suppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                suppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_SCRUBBING
            )
