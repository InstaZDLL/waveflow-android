package app.waveflow.playback

import app.waveflow.model.PodcastEpisode
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.VoiceRequest
import kotlinx.coroutines.flow.StateFlow

/** Mode de répétition, indépendant des constantes Media3. */
enum class RepeatMode {
    /** La file se termine après le dernier morceau. */
    Off,

    /** La file reboucle au début. */
    All,

    /** Le morceau courant se répète. */
    One,
}

/**
 * Ce qui a empêché la lecture, quand elle s'est arrêtée sans reprendre.
 *
 * Media3 distingue une trentaine de codes d'erreur ; l'écran n'a besoin que de
 * savoir s'il faut incriminer la liaison ou la piste, car ce n'est pas la même
 * chose à dire ni le même geste à suggérer.
 */
enum class PlaybackFailure {
    /** Le serveur n'a pas répondu : hors ligne, ou ticket impossible à obtenir. */
    Unreachable,

    /** La piste elle-même n'a pu être ni ouverte ni décodée. */
    Unplayable,

    /**
     * Le serveur a refusé de transcoder, essais épuisés, et la liaison ne
     * portait pas l'original. Il répond : il est occupé, pas injoignable.
     */
    Busy,

    /**
     * La liaison au service de lecture a échoué alors qu'une demande
     * l'attendait : une station touchée ou une phrase prononcée avant elle.
     * La demande est perdue, mais la tentative ratée ne verrouille pas la
     * suivante : une station touchée de nouveau relance la liaison, et une
     * phrase de nouveau prononcée la relance à la reprise de l'activité.
     */
    ServiceUnavailable,
}

/**
 * État de lecture observable, projeté depuis le lecteur Media3.
 *
 * @property isConnected `true` une fois la liaison au service établie ; tant
 *   qu'il est `false`, les commandes sont ignorées.
 * @property current morceau courant, `null` si la file est vide. Décrit par ce
 *   que le lecteur en sait : il peut venir de l'appareil comme d'un serveur.
 * @property isPlaying lecture réellement en cours (pas seulement demandée).
 * @property isBuffering le lecteur travaille sans encore produire de son. Pour
 *   une piste distante, cela couvre l'obtention du ticket, qui précède toute
 *   requête de diffusion — c'est là que se joue l'essentiel de l'attente.
 *   Il travaille aussi en pause, le temps d'un déplacement : seul
 *   [showsPlay] dit si ce chargement mène à du son.
 * @property playWhenReady la lecture est demandée : le lecteur jouera dès
 *   qu'il le pourra. Faux en pause, même pendant un chargement.
 * @property showsPlay le bouton de lecture propose « Lecture » plutôt que
 *   « Pause » ([showsPlayButton]) : la même règle que celle de `playPause`,
 *   pour que le bouton fasse ce qu'il montre. Vrai sans lecture demandée, et
 *   quand elle ne peut pas avoir lieu : lecteur à l'arrêt, au bout de la
 *   file, ou suspendu.
 * @property isEnded le lecteur est allé au bout de ce qu'il avait à jouer
 *   (`Player.STATE_ENDED`) : le dernier morceau de l'ordre de lecture joué
 *   jusqu'à sa fin, sans répétition. Une pause, même dans la dernière
 *   seconde, ne l'est pas ; un déplacement ou une nouvelle file en sortent.
 * @property positionMs position de lecture en millisecondes.
 * @property durationMs durée du morceau courant, 0 si inconnue.
 * @property shuffleEnabled lecture aléatoire active.
 * @property repeatMode mode de répétition courant.
 * @property failure panne en cours, `null` tant que le lecteur va bien. Elle
 *   s'efface d'elle-même à la reprise : Media3 oublie son erreur dès qu'on le
 *   prépare à nouveau.
 * @property queue la file telle qu'elle a été posée, dans son ordre d'origine.
 *   La lecture aléatoire ne la réordonne pas : elle change l'ordre de parcours,
 *   pas la liste — c'est pourquoi la désactiver rend la suite intacte.
 * @property queueIndex rang du morceau courant dans [queue], `-1` si la file
 *   est vide.
 * @property playOrder les rangs de [queue] dans l'ordre où ils seront joués,
 *   du premier au dernier, chacun une fois : l'ordre de la file sans
 *   l'aléatoire, l'ordre tiré avec. Il ne boucle pas : la répétition se dit à
 *   part, par [repeatMode]. Lu sur la même timeline que [queue], il en a
 *   toujours la taille.
 * @property titreDiffuse le morceau qu'annonce la radio courante, `null` sans
 *   radio ou tant qu'elle n'en annonce aucun (`docs/radios.md`, D13). À part
 *   de [current] : un titre qui change ne change pas de piste.
 */
data class PlaybackState(
    val isConnected: Boolean = false,
    val current: PlayingTrack? = null,
    val titreDiffuse: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playWhenReady: Boolean = false,
    val showsPlay: Boolean = true,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val failure: PlaybackFailure? = null,
    val queue: List<PlayingTrack> = emptyList(),
    val queueIndex: Int = -1,
    val playOrder: List<Int> = emptyList(),
)

/**
 * Façade de la lecture audio.
 *
 * Concentre tout ce qui touche à Media3 — connexion au service, possession du
 * `MediaController`, traduction des callbacks en [StateFlow] — pour que les
 * ViewModels restent de simples orchestrateurs.
 */
interface PlaybackController {

    val state: StateFlow<PlaybackState>

    /** Établit la liaison avec le service de lecture. Idempotent. */
    fun connect()

    /**
     * Charge [songs] comme file d'attente et démarre à [startIndex].
     *
     * Comme toute lecture, elle lance la liaison au service si rien ne l'a
     * faite, et part dès qu'elle est établie : la dernière lecture demandée
     * l'emporte. Les autres commandes, elles, sont ignorées sans liaison.
     */
    fun play(songs: List<Song>, startIndex: Int)

    /**
     * Même chose pour des morceaux du serveur.
     *
     * File distincte plutôt que mêlée à la locale : les deux sources sont
     * séparées partout ailleurs dans l'app, et rien ne permet de dire qu'une
     * piste distante et une piste locale sont le même enregistrement.
     */
    fun playRemote(songs: List<RemoteSong>, startIndex: Int)

    /**
     * Reprend la file laissée sur un autre appareil
     * (`docs/playlists-du-serveur.md`, PL23) : [songs] remplacent la file, la
     * lecture part de [startIndex] à [positionMs]. La position passe par un
     * saut de l'enveloppe, jamais par une position de départ (R16).
     */
    fun reprendreLaFile(songs: List<RemoteSong>, startIndex: Int, positionMs: Long)

    /**
     * Joue une radio du serveur, seule dans la file (`docs/radios.md`, D10) :
     * elle remplace ce qui s'y trouvait.
     */
    fun playRadio(station: RadioStation)

    /**
     * Joue un épisode de podcast du serveur, seul dans la file
     * (`docs/podcasts.md`, P5) : il remplace ce qui s'y trouvait. Comme une
     * station, il lance lui-même la liaison au service si rien ne l'a faite.
     */
    fun playEpisode(episode: PodcastEpisode)

    /**
     * Charge [songs] en activant la lecture aléatoire et démarre sur un
     * morceau au hasard.
     */
    fun playShuffled(songs: List<Song>)

    /** Même chose pour des morceaux du serveur. */
    fun playRemoteShuffled(songs: List<RemoteSong>)

    /**
     * Transmet une demande vocale du téléphone au service, qui la résout comme
     * celles d'Android Auto (R10 de `docs/recherche-vocale.md`).
     *
     * Comme les lectures, elle n'est **pas** ignorée avant la connexion :
     * elle arrive le plus souvent au démarrage à froid, avant la liaison au
     * service, et part dès que celle-ci est établie. Elle ne la lance pas
     * elle-même, à la différence des lectures (R10).
     */
    fun playFromSearch(request: VoiceRequest)

    fun playPause()

    fun skipNext()

    fun skipPrevious()

    fun seekTo(positionMs: Long)

    /**
     * « Depuis le début » d'une piste reprise à son signet (D29 de
     * `docs/donnees-personnelles.md`) : elle revient à 0:00 si la lecture
     * [lecture] ([LectureEnCours]) est encore en cours quand le service
     * exécute la demande, et seulement alors.
     *
     * @return vrai si le service l'a fait ; faux s'il l'a refusé, ou si
     *   l'écran n'est pas lié à lui.
     */
    suspend fun revenirAuDebut(lecture: Long): Boolean

    /**
     * La position de lecture, lue à l'instant de la demande.
     *
     * [PlaybackState.positionMs] ne suffit pas pour poser une borne de boucle :
     * il est échantillonné toutes les demi-secondes, ce qui ajouterait au temps
     * de réaction de l'utilisateur un quart de seconde d'erreur moyenne. Sur un
     * passage qu'on repique à l'instrument, cela s'entend.
     */
    fun currentPositionMs(): Long

    fun toggleShuffle()

    /** Fait tourner le mode de répétition : Off -> All -> One -> Off. */
    fun cycleRepeatMode()

    /** Saute au rang [index] de la file et joue. */
    fun playQueueItem(index: Int)

    /**
     * Déplace un morceau dans la file.
     *
     * Déplacer celui qui joue ne l'interrompt pas : Media3 suit la piste
     * courante à travers le remaniement, et c'est ce qu'on attend en tirant une
     * ligne pendant qu'elle sonne.
     */
    fun moveQueueItem(from: Int, to: Int)

    /**
     * Retire un morceau de la file.
     *
     * Retirer celui qui joue enchaîne sur le suivant plutôt que d'arrêter tout :
     * l'utilisateur a écarté un morceau, pas demandé le silence.
     */
    fun removeQueueItem(index: Int)

    /** Libère le contrôleur ; le service, lui, continue de jouer. */
    fun release()
}
