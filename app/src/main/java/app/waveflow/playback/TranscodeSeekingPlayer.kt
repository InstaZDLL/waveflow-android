package app.waveflow.playback

import android.net.Uri
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import app.waveflow.model.StreamRendering
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Présente à Android la timeline logique d'un morceau transcodé.
 *
 * Un transcodage en direct n'a pas de plages : s'y déplacer, c'est relancer le
 * flux à partir d'un instant (`offset_ms`). ExoPlayer compte alors depuis zéro
 * dans un flux qui commence à 2:13. Cette enveloppe rend à tout le reste —
 * session, notification, Android Auto, et chaque écouteur du service — le
 * morceau tel qu'il est : commencé à 0:00, de sa durée entière.
 *
 * Les règles sont dans `docs/deplacement-dans-un-transcodage.md` ; les renvois
 * R1 à R30 ci-dessous y pointent.
 *
 * Parce que tout ce qui entre dans la file passe par elle, elle pose aussi
 * l'identité de chaque occurrence ([handleSetMediaItems], #137). Et, pour
 * la même raison, ce que la session montre d'une radio : aucune commande de
 * déplacement, et le titre que diffuse le flux (`docs/radios.md`, D11, D13).
 *
 * @param coalescenceMs ce qu'une relance demandée par un saut attend avant de
 *   partir, pour qu'un saut suivant la remplace (R9).
 */
@Suppress("TooManyFunctions") // Une réécriture par commande du lecteur que l'enveloppe corrige.
internal class TranscodeSeekingPlayer(
    player: Player,
    private val coalescenceMs: Long = COALESCENCE_MS,
) : ForwardingSimpleBasePlayer(player) {

    /**
     * L'identifiant logique d'une fenêtre relancée, par identifiant de fenêtre du
     * lecteur enveloppé : celui qu'elle avait avant sa première relance (R5).
     */
    private val fenetresLogiques = HashMap<Any, Any>()

    /** La même chose pour les périodes, d'où `SimpleBasePlayer` tire ses discontinuités. */
    private val periodesLogiques = HashMap<Any, Any>()

    /** Le décalage du flux de chaque fenêtre relancée ; absente, elle part du début. */
    private val decalages = HashMap<Any, Long>()

    /**
     * Le rendu qu'avait une piste avant son repli sur l'original, par
     * identifiant de fenêtre du lecteur enveloppé. Le repli ne vaut que pour
     * l'écoute en cours (R22) : la piste quittée ou répétée le retrouve.
     */
    private val rendusAvantRepli = HashMap<Any, StreamRendering>()

    /**
     * Vrai quand le lecteur enveloppé s'est arrêté sur une erreur, faux dès
     * qu'on le prépare ou qu'on l'arrête. Son `playerError` ne suffit pas à le
     * dire : un `stop` demandé après une panne la lui laisse.
     */
    private var arreteSurErreur = false

    /** Ce qu'il faut annoncer à la place de la discontinuité que provoque une relance. */
    private var sautAnnonce: SautAnnonce? = null

    /** Le lecteur enveloppé, quand c'en est un : lui seul sait s'arrêter au bout d'une piste (R12). */
    private val exoPlayer = player as? ExoPlayer

    /** Ce que la fenêtre ne dit pas quand la répétition de la courante est déjà préparée (R7). */
    private val fluxDeplacables = exoPlayer?.let(::FluxDeplacables)

    /**
     * La répétition choisie, tant que l'ExoPlayer ne la tient pas lui-même
     * (R12) ; `null` quand il la tient. Voir [accorderLaRepetition].
     */
    private var repetitionSuspendue: @Player.RepeatMode Int? = null

    /** Le dernier `playWhenReady` annoncé : une pause demandée se distingue ainsi de celle du bout d'un segment. */
    private var lectureVoulue = player.playWhenReady

    /** Vrai le temps d'un remplacement : la piste courante n'a pas encore son décalage. */
    private var enRemplacement = false

    /** Vrai quand un flux vient de finir et de reprendre sur la même piste : R12. */
    private var segmentRepete = false

    /** La relance qu'un saut a demandée et qui n'est pas encore partie (R9). */
    private var sautEnAttente: SautEnAttente? = null

    /** La dernière série de reprises après une coupure (R30) ; un saut l'efface. */
    private var reprises: Reprises? = null

    /**
     * Vrai quand une relance différée vient de partir : le saut a été annoncé au
     * moment du geste, la discontinuité que provoque le remplacement ne doit pas
     * l'annoncer une seconde fois.
     */
    private var relanceTue = false

    /**
     * Le dernier titre annoncé par le flux d'une radio, avec l'identifiant de
     * la fenêtre qui l'a reçu : il ne vaut que pour elle (`docs/radios.md`,
     * D13). Il ne change que les métadonnées que la session montre, jamais la
     * file ni la lecture.
     */
    private var titreDiffuse: Pair<Any, String>? = null

    /** Sur la boucle de l'application, celle où l'enveloppe vit et où arrivent les sauts. */
    private val minuterie = Handler(player.applicationLooper)

    private val lancerLeSautEnAttente = Runnable { lancerSautEnAttente() }

    init {
        // Quatre choses ne se déduisent pas d'un état mais d'un événement : la
        // fin d'un flux qui se répète, une nouvelle écoute, une piste relancée
        // qu'on vient de quitter, et un arrêt causé par une panne plutôt que
        // demandé.
        player.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (reason != DISCONTINUITY_REASON_AUTO_TRANSITION) return
                    // R30 : une nouvelle écoute, d'une autre piste ou de la même
                    // répétée. La piste retrouvée plus tard — la file qui se
                    // répète — garde son identifiant logique : sans cela, les
                    // reprises de l'écoute d'avant compteraient encore.
                    reprises = null
                    if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex) {
                        segmentRepete = true
                    } else if (repetitionSuspendue != null) {
                        revenirAuSegmentQuitte(oldPosition.mediaItemIndex)
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    val jouait = lectureVoulue
                    lectureVoulue = playWhenReady
                    if (reason == PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) enchainerLeSegmentFini(jouait)
                }

                // Rappels individuels, livrés dans l'appel qui change la file :
                // la répétition est rendue avant que quiconque la relise.
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = accorderLaRepetition()

                override fun onTimelineChanged(timeline: Timeline, reason: Int) = accorderLaRepetition()

                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = accorderLaRepetition()

                // La répétition mise de côté pendant une radio revient à
                // l'ExoPlayer après les rappels ci-dessus : l'enveloppe s'y est
                // abonnée avant [RepetitionHorsDuDirect]. Les changements
                // qu'elle fait elle-même repassent ici sans rien y changer :
                // la répétition suspendue l'est déjà, la rendue ne l'est plus.
                override fun onRepeatModeChanged(repeatMode: Int) = accorderLaRepetition()

                override fun onPlayerError(error: PlaybackException) {
                    arreteSurErreur = true
                }

                override fun onPlayerErrorChanged(error: PlaybackException?) {
                    // Préparé de nouveau, d'où qu'en vienne l'ordre.
                    if (error == null) arreteSurErreur = false
                }

                override fun onMetadata(metadata: Metadata) {
                    // D13 : le titre d'une radio. ExoPlayer le reçoit mais le
                    // masque derrière le nom de l'élément ; l'enveloppe le rend.
                    val titre = titreDiffuseDe(metadata) ?: return
                    val fenetre = radioCourante(player.currentTimeline, player.currentMediaItemIndex) ?: return
                    // Un titre vide annoncé efface celui d'avant : la station
                    // reprend son nom, plutôt que le morceau qui a fini.
                    titreDiffuse = titre.takeIf { it.isNotEmpty() }?.let { fenetre.uid to it }
                    invalidateState()
                }

                override fun onEvents(player: Player, events: Player.Events) = veillerAuxSegments()
            },
        )
    }

    override fun getState(): State {
        val etat = super.getState()
        val brute = etat.timeline
        oublierLesAbsentes(brute)
        val logique = LogicalTimeline(
            timeline = brute,
            fenetres = HashMap(fenetresLogiques),
            periodes = HashMap(periodesLogiques),
            decalages = HashMap(decalages),
        )
        val radio = radioCourante(brute, etat.currentMediaItemIndex)
        val metadonnees = if (radio == null) {
            etat.currentMetadata
        } else {
            // Le titre retenu n'est celui de la station courante que s'il vient
            // de sa fenêtre : une radio remplace la file (D10), mais un
            // contrôleur peut en ajouter une seconde et passer à elle, la
            // première restant dans la file avec son titre.
            val titre = titreDiffuse?.takeIf { it.first == radio.uid }?.second
            etat.currentMetadata.duDirect(radio.mediaItem.mediaMetadata, titre)
        }
        val builder = etat.buildUpon().setPlaylist(logique, etat.currentTracks, metadonnees)
        if (radio != null) builder.setAvailableCommands(etat.availableCommands.duDirect())
        repetitionSuspendue?.let(builder::setRepeatMode)
        if (!brute.isEmpty) corrigerLaPisteCourante(etat, logique, builder)
        return builder.build()
    }

    /** La fenêtre [index] du lecteur enveloppé, si c'est une radio ; `null` sinon. */
    private fun radioCourante(timeline: Timeline, index: Int): Timeline.Window? {
        if (timeline.isEmpty) return null
        val rang = index.takeIf { it != C.INDEX_UNSET && it < timeline.windowCount } ?: 0
        return timeline.getWindow(rang, Timeline.Window()).takeIf { it.mediaItem.estUneRadio }
    }

    private fun corrigerLaPisteCourante(etat: State, logique: Timeline, builder: State.Builder) {
        val index = etat.currentMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: 0
        val brute = etat.timeline.getWindow(index, Timeline.Window())
        if (!brute.mediaItem.isRemoteTranscode()) return

        val decalage = decalages[brute.uid] ?: 0L
        val dureeMs = logique.getWindow(index, Timeline.Window()).durationMs

        val attente = sautEnAttente?.takeIf { it.fenetre == brute.uid }
        if (attente != null) {
            // R9 et R6 : la relance n'est pas partie, mais la position est déjà
            // la cible — et un « avancer » de plus se compte depuis elle.
            // Constante : une position posée en nombre s'extrapole tant que
            // l'ancien flux joue, et la cible dériverait pendant l'attente.
            val cible = SimpleBasePlayer.PositionSupplier.getConstant(attente.cibleMs)
            builder
                .setContentPositionMs(cible)
                .setContentBufferedPositionMs(cible)
        } else {
            builder
                .setContentPositionMs(etat.contentPositionMsSupplier.logique(decalage, dureeMs))
                .setContentBufferedPositionMs(etat.contentBufferedPositionMsSupplier.logique(decalage, dureeMs))
        }

        builder
            // R4 : ExoPlayer retire ces commandes d'une piste non déplaçable, et
            // « précédent » du premier titre de la file, qu'il tient pour un
            // direct sans début où revenir.
            .setAvailableCommands(
                etat.availableCommands.buildUpon()
                    .addAll(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD)
                    .add(COMMAND_SEEK_TO_PREVIOUS)
                    // R12 : ce que l'ExoPlayer offre d'une file d'un seul titre
                    // qui se répète, et retire quand sa répétition est suspendue.
                    .addIf(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, repetitionSuspendue == REPEAT_MODE_ALL)
                    .addIf(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, repetitionSuspendue == REPEAT_MODE_ALL)
                    .addIf(COMMAND_SEEK_TO_NEXT, repetitionSuspendue == REPEAT_MODE_ALL)
                    .build(),
            )

        val saut = sautAnnonce
        if (saut != null) {
            sautAnnonce = null
            builder.setPositionDiscontinuity(saut.raison, saut.positionMs)
        } else if (relanceTue) {
            builder.clearPositionDiscontinuity()
        } else if (etat.hasPositionDiscontinuity) {
            builder.setPositionDiscontinuity(
                etat.positionDiscontinuityReason,
                logicalPositionMs(etat.discontinuityPositionMs, decalage, dureeMs),
            )
        }
    }

    /**
     * `BasePlayer` a déjà calculé la cible sur l'état de l'enveloppe, donc sur la
     * position logique ; `ForwardingSimpleBasePlayer` la jetterait pour laisser
     * l'ExoPlayer la recalculer sur sa position brute (R13).
     */
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        // R9 : un saut chasse le précédent. S'il demande à son tour une
        // relance, [allerA] la remet en attente à sa propre cible.
        annulerSautEnAttente()
        // R30 : la lecture repart d'où l'on a voulu, les reprises d'avant ne
        // disent plus rien du flux à venir.
        reprises = null
        val courant = player.currentMediaItemIndex
        when (seekCommand) {
            COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD ->
                allerA(courant, positionMs)

            COMMAND_SEEK_TO_MEDIA_ITEM -> allerA(mediaItemIndex, positionMs)

            // `seekToDefaultPosition()` sans rang, qu'un contrôleur envoie pour
            // revenir au début : le début du morceau est un décalage `0`, là où
            // l'ExoPlayer ramènerait au début du flux, c'est-à-dire au milieu du
            // morceau. La variante avec rang, celle de la file, passe par
            // `COMMAND_SEEK_TO_MEDIA_ITEM`, juste au-dessus.
            COMMAND_SEEK_TO_DEFAULT_POSITION -> allerA(mediaItemIndex, C.TIME_UNSET)

            // Recommencer ou reculer d'une piste : tranché sur la position
            // logique. Reculer d'une piste reste à l'ExoPlayer, qui connaît
            // l'ordre aléatoire.
            COMMAND_SEEK_TO_PREVIOUS ->
                if (mediaItemIndex == courant) allerA(courant, 0L) else player.seekToPreviousMediaItem()

            // R12 : la file d'un seul titre qui se répète ramène à lui-même. La
            // répétition suspendue, l'ExoPlayer n'y verrait plus de suivante.
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ->
                if (mediaItemIndex == courant && repetitionSuspendue != null) {
                    allerA(courant, 0L)
                } else {
                    return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
                }

            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    /** R7 : nativement quand l'ExoPlayer le peut, par relance sinon. */
    private fun allerA(index: Int, positionMs: Long) {
        val timeline = player.currentTimeline
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return

        val fenetre = timeline.getWindow(index, Timeline.Window())
        val cible = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        val decalage = decalages[fenetre.uid] ?: 0L
        val natif = !fenetre.mediaItem.isRemoteTranscode() ||
            (decalage == 0L && (cible == 0L || estDeplacable(index, fenetre)))

        val borne = bornerAuMorceau(cible, fenetre.mediaItem)
        when {
            natif -> player.seekTo(index, positionMs)
            // Le début exact du segment en cours : le relancer donnerait la
            // même URI, que l'ExoPlayer met à jour sur place sans rien
            // recharger. Revenir au début de son flux le fait redemander.
            borne == decalage -> player.seekTo(index, 0L)
            // La relance en attente reprendra le lecteur à son départ.
            index == player.currentMediaItemIndex && coalescenceMs > 0L -> return mettreEnAttente(fenetre, borne)
            else -> relancer(index, fenetre, borne)
        }
        reprendreApresUnePanne()
    }

    /** R7 : de la piste courante, c'est le flux qui joue qui compte, pas sa répétition préparée d'avance. */
    private fun estDeplacable(index: Int, fenetre: Timeline.Window): Boolean =
        fluxDeplacables?.takeIf { index == player.currentMediaItemIndex }?.courantDeplacable(fenetre)
            ?: fenetre.isSeekable

    /**
     * R9 : un lecteur arrêté sur une panne — le dernier refus d'une liaison
     * facturée — reprend au saut qui suit, natif ou relancé ; sans cela le saut
     * resterait sans suite. Un arrêt demandé (`stop`) se respecte, même après
     * une panne dont le lecteur garde l'erreur.
     */
    private fun reprendreApresUnePanne() {
        if (player.playbackState == STATE_IDLE && arreteSurErreur) player.prepare()
    }

    /**
     * R9 : la relance attend [coalescenceMs] avant de partir, et un saut suivant
     * prend sa place. Une rafale ne coûte ainsi qu'un transcodage au serveur.
     *
     * Seul le saut dans la piste courante attend : changer de piste n'est pas
     * une rafale, et la piste visée doit commencer à charger.
     */
    private fun mettreEnAttente(fenetre: Timeline.Window, cibleMs: Long) {
        sautEnAttente = SautEnAttente(fenetre.uid, cibleMs)
        // R6 : annoncé tout de suite, le curseur ne revient pas en arrière.
        sautAnnonce = SautAnnonce(cibleMs)
        minuterie.postDelayed(lancerLeSautEnAttente, coalescenceMs)
    }

    /**
     * L'attente échue : relance, si la piste visée est toujours la courante. Une
     * file reposée ou une piste quittée entre-temps la rendent caduque.
     */
    private fun lancerSautEnAttente() {
        val saut = sautEnAttente ?: return
        sautEnAttente = null

        val index = player.currentMediaItemIndex
        val timeline = player.currentTimeline
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return
        val fenetre = timeline.getWindow(index, Timeline.Window())
        if (fenetre.uid != saut.fenetre) return

        remplacer(index, fenetre, saut.cibleMs)
        quitterLaFin(index)
        reprendreApresUnePanne() // Le flux quitté a pu échouer avant le geste ou pendant l'attente.
        // Le lecteur enveloppé a déjà notifié son remplacement, dans l'appel
        // même : l'état relu ici le porte. Le drapeau ne vit que le temps de
        // cette relecture, pour ne jamais taire une discontinuité étrangère.
        relanceTue = true
        try {
            invalidateState()
        } finally {
            relanceTue = false
        }
    }

    private fun annulerSautEnAttente() {
        sautEnAttente = null
        minuterie.removeCallbacks(lancerLeSautEnAttente)
    }

    /**
     * R22 : remplace le flux transcodé de la piste courante par l'original, à la
     * position logique où elle en était, sans changement de piste.
     *
     * L'original se déplace nativement (R7) : sa position est celle de son flux,
     * et la piste n'a plus de décalage. Le lecteur, arrêté sur son erreur, est
     * préparé de nouveau ; il reprend s'il jouait. Le rendu d'avant est retenu :
     * la piste le retrouve une fois quittée ou répétée.
     *
     * @return faux, sans rien changer, si la piste courante n'est pas un
     *   transcodage du serveur.
     */
    fun revenirAlOriginal(): Boolean {
        val index = player.currentMediaItemIndex
        val timeline = player.currentTimeline
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return false
        val fenetre = timeline.getWindow(index, Timeline.Window())
        val item = fenetre.mediaItem
        val rendu = item.localConfiguration?.uri
            ?.takeIf { item.isRemoteTranscode() }
            ?.let(::renderingOfRemoteUri)
            ?: return false

        val position = positionDeReprise(fenetre)
        annulerSautEnAttente()

        val original = remplacerPar(index, fenetre, item.withRendering(StreamRendering.ORIGINAL))
        rendusAvantRepli[original] = rendu
        player.seekTo(index, position)
        player.prepare()
        return true
    }

    /**
     * R25 : reprend le transcodage de la piste courante là où le son s'est tu,
     * après une coupure que le serveur refuse de reprendre à l'octet atteint.
     *
     * Une relance comme une autre (R27) : même rendu, même identité, au décalage
     * de la position logique — ou à la cible d'un saut en attente (R28). Le
     * lecteur, arrêté sur son erreur, est préparé de nouveau ; il reprend s'il
     * jouait.
     *
     * @return faux, sans rien changer, si la piste courante n'est pas un
     *   transcodage du serveur (R26), ou après trois reprises de suite sans
     *   écoute (R30) : l'erreur suit alors son cours.
     */
    fun reprendreApresCoupure(): Boolean {
        val fenetre = transcodageCourant() ?: return false
        val item = fenetre.mediaItem

        val position = positionDeReprise(fenetre)
        if (!compterLaReprise(fenetre, position)) return false

        // R28 : le saut est pris en charge par la reprise. Le remplacement
        // suffirait d'ailleurs à le rendre caduc — la fenêtre qu'il visait
        // change d'identifiant —, si bien que cette annulation, qui retire
        // aussi le rappel de la minuterie, n'est éprouvée par aucun test.
        annulerSautEnAttente()
        relancer(player.currentMediaItemIndex, fenetre, bornerAuMorceau(position, item))
        player.prepare()
        return true
    }

    /**
     * Fait reprendre la piste courante depuis [item], la même piste jouée
     * d'ailleurs : du serveur quand sa copie gardée ne se lit pas, de sa copie
     * quand le serveur ne répond plus (HO25 et HO28 de `docs/hors-ligne.md`).
     *
     * Même identité, même position logique ou cible d'un saut en attente. Un
     * transcodage repart par un décalage (R7), tout le reste se déplace
     * nativement. Le lecteur, arrêté sur son erreur, est préparé de nouveau ; il
     * reprend s'il jouait.
     */
    fun changerDeSource(item: MediaItem) {
        val index = player.currentMediaItemIndex
        val timeline = player.currentTimeline
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return
        val fenetre = timeline.getWindow(index, Timeline.Window())
        val position = positionDeReprise(fenetre)
        annulerSautEnAttente()

        if (item.isRemoteTranscode() && position > 0L) {
            val decalage = bornerAuMorceau(position, item)
            remplacerPar(index, fenetre, item.withStreamOffset(decalage))
            sautAnnonce = SautAnnonce(decalage)
        } else {
            remplacerPar(index, fenetre, item)
            player.seekTo(index, position)
        }
        player.prepare()
    }

    /**
     * Passe au début de la piste [index] après une panne qui a arrêté le lecteur
     * (HO28 de `docs/hors-ligne.md`), comme un saut de l'utilisateur : ce qui
     * attendait dans la piste quittée n'a plus cours.
     */
    fun passerA(index: Int) {
        annulerSautEnAttente()
        reprises = null
        allerA(index, C.TIME_UNSET)
    }

    /**
     * Où reprendre cette piste, la courante : la position logique, ou la cible
     * d'un saut en attente, qui dit où l'utilisateur veut être et l'emporte sur
     * la position du flux arrêté. Hors transcodage, celle du lecteur est la
     * vraie : la durée du catalogue, parfois fausse, ne la borne pas.
     */
    private fun positionDeReprise(fenetre: Timeline.Window): Long =
        sautEnAttente?.takeIf { it.fenetre == fenetre.uid }?.cibleMs
            ?: player.currentPosition.takeIf { !fenetre.mediaItem.isRemoteTranscode() }?.coerceAtLeast(0L)
            ?: logicalPositionMs(
                streamPositionMs = player.currentPosition,
                offsetMs = decalages[fenetre.uid] ?: 0L,
                durationMs = fenetre.mediaItem.mediaMetadata.durationMs ?: C.TIME_UNSET,
            ).coerceAtLeast(0L)

    /** La fenêtre courante du lecteur enveloppé, si c'est un transcodage du serveur (R26). */
    private fun transcodageCourant(): Timeline.Window? {
        val index = player.currentMediaItemIndex
        val timeline = player.currentTimeline
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return null
        return timeline.getWindow(index, Timeline.Window()).takeIf { it.mediaItem.isRemoteTranscode() }
    }

    /**
     * R30 : compte une reprise à [positionMs] dans la série de son écoute.
     *
     * La série se compte sur l'écoute, identifiée par sa fenêtre logique, que
     * les relances ne changent pas ; elle repart de zéro quand la reprise
     * d'avant a été entendue.
     *
     * @return faux, sans rien compter, si la reprise dépasserait la borne.
     */
    private fun compterLaReprise(fenetre: Timeline.Window, positionMs: Long): Boolean {
        val ecoute = fenetresLogiques[fenetre.uid] ?: fenetre.uid
        val serie = reprises?.takeIf { it.ecoute == ecoute && positionMs < it.positionMs + REPRISE_ENTENDUE_MS }
        val nombre = (serie?.nombre ?: 0) + 1
        if (nombre > REPRISES_SANS_ECOUTE_MAX) return false
        reprises = Reprises(ecoute, positionMs, nombre)
        return true
    }

    /**
     * R9 : un lecteur arrivé au bout de la file joue la relance qu'on lui
     * demande. Remplacer sa piste ne suffit pas : l'ExoPlayer ne quitte
     * `STATE_ENDED` que sur un saut, et garderait la nouvelle source sans
     * jamais la charger.
     */
    private fun quitterLaFin(index: Int) {
        if (player.playbackState == STATE_ENDED) player.seekTo(index, 0L)
    }

    private fun relancer(
        index: Int,
        fenetre: Timeline.Window,
        decalageMs: Long,
        raison: @Player.DiscontinuityReason Int = DISCONTINUITY_REASON_SEEK,
    ) {
        remplacer(index, fenetre, decalageMs)

        if (index == player.currentMediaItemIndex) {
            quitterLaFin(index)
            // R6 : annoncé tout de suite, le curseur ne revient pas en arrière.
            sautAnnonce = SautAnnonce(decalageMs, raison)
        } else {
            player.seekTo(index, 0L)
        }
    }

    /**
     * Échange le flux d'une piste contre celui qui commence à [decalageMs], en
     * lui gardant son identité.
     *
     * L'ExoPlayer ne sait pas mettre à jour une source dont l'URI change : il
     * retire et ajoute, d'où de nouveaux identifiants. Les rattacher juste après
     * suffit — Media3 livre `onEvents` par un message posté, et l'enveloppe ne
     * relit donc son état qu'ensuite.
     */
    private fun remplacer(index: Int, fenetre: Timeline.Window, decalageMs: Long) =
        remplacerPar(index, fenetre, fenetre.mediaItem.withStreamOffset(decalageMs))

    /**
     * Remplace la piste [index] du lecteur enveloppé sans rien déranger d'autre :
     * ni la piste qu'il joue, ni l'ordre de lecture.
     *
     * L'ExoPlayer ajoute la nouvelle source juste après l'ancienne, puis retire
     * l'ancienne, et envoie au fil de lecture l'ordre aléatoire de **chaque**
     * étape (éprouvé en 1.11.1). Par défaut, l'ajout place la nouvelle source à
     * un rang tiré au hasard, que l'aléatoire soit actif ou non. Glissée entre
     * la courante et la suivante, elle fait retirer à l'ExoPlayer la suivante
     * qu'il préparait ; s'il la lisait déjà pour l'enchaîner, il relance la
     * courante — une coupure, que reposer l'ordre à la fin ne rattrape pas (R1).
     * Retirer la piste courante lui fait chercher la suivante dans ce même ordre :
     * il changeait de morceau.
     *
     * Le temps du remplacement, l'ordre en place ([OrdreEnPlace]) range la
     * nouvelle source juste après l'ancienne : à chaque étape, elle en prend la
     * place exacte, et la suivante de la piste courante retirée est la nouvelle
     * source. Toute piste remplacée y passe, courante ou non (R14, R22). L'ordre
     * tiré est rétabli ensuite : c'est lui qui placera au hasard les pistes
     * ajoutées plus tard.
     *
     * Sous `REPEAT_MODE_ONE`, la suivante de l'ancienne est l'ancienne elle-même,
     * retirée : il s'arrêtait. La répétition est donc suspendue ; [remplacerPar]
     * la rend ensuite, sauf à un segment (R12).
     */
    private fun remplacerSansDeranger(index: Int, item: MediaItem) {
        val courante = index == player.currentMediaItemIndex
        val ordre = exoPlayer?.shuffleOrder
        if (courante && player.repeatMode != REPEAT_MODE_OFF) {
            repetitionSuspendue = player.repeatMode
            player.repeatMode = REPEAT_MODE_OFF
        }
        if (ordre != null) exoPlayer.setShuffleOrder(OrdreEnPlace.de(ordre))
        try {
            player.replaceMediaItem(index, item)
        } finally {
            // Un remplacement interrompu entre ses deux étapes laisserait une
            // longueur que l'ordre relevé ne couvre plus (garde non éprouvée).
            if (ordre != null && exoPlayer.shuffleOrder.length == ordre.length) exoPlayer.shuffleOrder = ordre
        }
    }

    /**
     * R12 : ne laisse pas l'ExoPlayer répéter un segment.
     *
     * Il préparerait la répétition d'avance, et le reste d'un morceau étant
     * court, plusieurs fois de suite : autant de transcodages demandés au
     * serveur, pour un flux qu'on ne veut pas réentendre. Tant que le segment
     * est la courante, l'ExoPlayer ne répète donc rien et s'arrête au bout
     * (`pauseAtEndOfMediaItems`), sans passer à la suivante ; c'est
     * [enchainerLeSegmentFini] qui repart du début. La répétition choisie est
     * gardée ici, et c'est elle que l'enveloppe publie ; l'ExoPlayer la
     * retrouve dès que la courante n'est plus un segment qui se répéterait.
     */
    private fun accorderLaRepetition() {
        if (enRemplacement) return
        val voulue = repetitionSuspendue ?: player.repeatMode
        if (repeteraitUnSegment(voulue)) {
            repetitionSuspendue = voulue
            exoPlayer?.pauseAtEndOfMediaItems = true
            player.repeatMode = REPEAT_MODE_OFF
        } else if (repetitionSuspendue != null) {
            repetitionSuspendue = null
            exoPlayer?.pauseAtEndOfMediaItems = false
            player.repeatMode = voulue
        }
    }

    /**
     * Vrai si, sous [repetition], ce qui suit la courante est elle-même alors
     * qu'elle joue un segment : le titre répété, ou une file d'un seul titre.
     */
    private fun repeteraitUnSegment(repetition: @Player.RepeatMode Int): Boolean {
        val fenetre = transcodageCourant()?.takeIf { exoPlayer != null } ?: return false
        if ((decalages[fenetre.uid] ?: 0L) == 0L) return false
        val index = player.currentMediaItemIndex
        return player.currentTimeline.getNextWindowIndex(index, repetition, player.shuffleModeEnabled) == index
    }

    /**
     * R12 : le segment qu'on répète est fini, et l'ExoPlayer s'est mis en pause
     * à son bout. Le morceau repart du début, et s'annonce comme une
     * répétition : c'est une nouvelle écoute pour l'historique.
     *
     * Appelé dans le rappel de l'ExoPlayer, avant que l'enveloppe ne relise
     * l'état (R23) : la pause n'est jamais publiée. Si la répétition vient
     * d'être retirée, la lecture continue simplement.
     *
     * @param jouait faux si une pause était déjà demandée — l'utilisateur, la
     *   minuterie de veille — quand le bout a été atteint : elle se respecte.
     */
    private fun enchainerLeSegmentFini(jouait: Boolean) {
        if (repetitionSuspendue != null) {
            reprises = null
            repartirDuDebut(DISCONTINUITY_REASON_AUTO_TRANSITION)
        }
        if (jouait) player.play()
    }

    /**
     * R12 : l'ExoPlayer a quitté le segment qu'on répète pour la piste suivante.
     *
     * Il s'arrête d'ordinaire à son bout ; mais une pause demandée à cet instant
     * masque la sienne, et la lecture reprise passe outre. Le morceau repart du
     * début, comme si le bout avait été vu.
     */
    private fun revenirAuSegmentQuitte(index: Int) {
        val timeline = player.currentTimeline
        if (index >= timeline.windowCount) return
        relancer(index, timeline.getWindow(index, Timeline.Window()), 0L)
        sautAnnonce = SautAnnonce(0L, DISCONTINUITY_REASON_AUTO_TRANSITION)
    }

    /** R12 : la répétition choisie, que l'ExoPlayer la tienne ou non. Voir [accorderLaRepetition]. */
    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repetitionSuspendue = repeatMode
        accorderLaRepetition()
        return Futures.immediateVoidFuture()
    }

    /**
     * Échange la piste [index] contre [item] en lui gardant son identité ; voir
     * [remplacer].
     *
     * @return l'identifiant brut de la fenêtre qui la remplace.
     */
    private fun remplacerPar(index: Int, fenetre: Timeline.Window, item: MediaItem): Any {
        val avant = player.currentTimeline
        val fenetreLogique = fenetresLogiques[fenetre.uid] ?: fenetre.uid
        val periodeBrute = avant.getUidOfPeriod(fenetre.firstPeriodIndex)
        val periodeLogique = periodesLogiques[periodeBrute] ?: periodeBrute

        enRemplacement = true
        try {
            remplacerSansDeranger(index, item)

            val apres = player.currentTimeline
            val nouvelle = apres.getWindow(index, Timeline.Window())
            fenetresLogiques[nouvelle.uid] = fenetreLogique
            periodesLogiques[apres.getUidOfPeriod(nouvelle.firstPeriodIndex)] = periodeLogique
            val decalageMs = item.localConfiguration?.uri?.let(::streamOffsetOfRemoteUri) ?: 0L
            if (decalageMs > 0L) decalages[nouvelle.uid] = decalageMs
            return nouvelle.uid
        } finally {
            enRemplacement = false
            accorderLaRepetition()
        }
    }

    /**
     * R12 : un flux qui se répète rejouerait les dernières secondes d'un segment
     * sans fin ; on repart du début du morceau. R14 : une piste relancée qu'on a
     * quittée retrouve son marqueur nu, sans quoi y revenir la ferait repartir au
     * milieu.
     */
    private fun veillerAuxSegments() {
        var change = false

        if (segmentRepete) {
            segmentRepete = false
            change = repartirDuDebut()
        }

        val timeline = player.currentTimeline
        for (index in 0 until timeline.windowCount) {
            if (index == player.currentMediaItemIndex) continue
            val fenetre = timeline.getWindow(index, Timeline.Window())
            val rendu = rendusAvantRepli.remove(fenetre.uid)
            if (rendu != null) {
                // R22 : le repli ne valait que pour l'écoute quittée.
                remplacerPar(index, fenetre, fenetre.mediaItem.withRendering(rendu))
                change = true
            } else if ((decalages[fenetre.uid] ?: 0L) > 0L) {
                remplacer(index, fenetre, 0L)
                change = true
            }
        }

        if (change) invalidateState()
    }

    /**
     * Ce que défait un morceau qui recommence : un saut en attente (R9), un
     * segment (R12), un repli sur l'original (R22).
     *
     * @param raison ce que la relance d'un segment annonce : un saut, ou la
     *   répétition elle-même quand rien d'autre ne l'a dite.
     * @return vrai si l'état est à relire.
     */
    private fun repartirDuDebut(raison: @Player.DiscontinuityReason Int = DISCONTINUITY_REASON_SEEK): Boolean {
        val courant = player.currentMediaItemIndex
        val courante = player.currentTimeline
        // Bornée comme dans [allerA] : la file peut s'être vidée entre la
        // discontinuité et cette salve d'événements, et il ne reste alors
        // aucune fenêtre à lire. Garde **non éprouvée** — la fenêtre est
        // trop étroite pour qu'un test la vise —, mais une exception ici
        // emporterait le service de lecture.
        if (courant == C.INDEX_UNSET || courant >= courante.windowCount) return false
        val fenetre = courante.getWindow(courant, Timeline.Window())

        // R9 : le morceau recommence, comme un changement de piste ; un saut
        // demandé dans l'écoute qui vient de finir n'a plus de sens.
        val attendait = sautEnAttente != null
        annulerSautEnAttente()
        val rendu = rendusAvantRepli.remove(fenetre.uid)
        when {
            // R22 : l'original répété, c'est une nouvelle écoute ; elle
            // redemande le rendu choisi, depuis le début.
            rendu != null -> {
                remplacerPar(courant, fenetre, fenetre.mediaItem.withRendering(rendu))
                sautAnnonce = SautAnnonce(0L, raison)
            }

            (decalages[fenetre.uid] ?: 0L) > 0L -> relancer(courant, fenetre, 0L, raison)

            // L'état déjà relu pour cette salve annonce encore la cible de
            // l'attente : sans relecture, le curseur y resterait.
            else -> return attendait
        }
        return true
    }

    /**
     * Chaque entrée de la file reçoit une identité d'occurrence neuve (#137),
     * même quand un contrôleur renvoie un élément qu'il a lu dans la file : deux
     * occurrences ne partagent jamais la leur.
     */
    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> = super.handleSetMediaItems(nouvellesOccurrences(mediaItems), startIndex, startPositionMs)

    /** Voir [handleSetMediaItems]. */
    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> =
        super.handleAddMediaItems(index, nouvellesOccurrences(mediaItems))

    /**
     * Remplacer une entrée par le même titre, c'est la même occurrence sous un
     * autre rendu (la qualité réécrite des pistes à venir) : elle garde son
     * identité. Un autre titre mis à sa place (par un contrôleur, Android Auto
     * ou une autre application) est une occurrence neuve, comme ce qui dépasse
     * le nombre d'entrées remplacées.
     */
    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<*> {
        val items = mediaItems.mapIndexed { i, item ->
            val rang = fromIndex + i
            val remplace = if (rang < toIndex) player.getMediaItemAt(rang) else null
            val identite = remplace?.takeIf { it.mediaId == item.mediaId }?.occurrence
            item.withOccurrence(identite ?: nouvelleOccurrence())
        }
        return super.handleReplaceMediaItems(fromIndex, toIndex, items.toMutableList())
    }

    private fun nouvellesOccurrences(items: List<MediaItem>): MutableList<MediaItem> =
        items.mapTo(ArrayList(items.size)) { it.withOccurrence(nouvelleOccurrence()) }

    private var occurrences = 0L

    private fun nouvelleOccurrence(): String = "occurrence:" + ++occurrences

    /**
     * Une radio se joue à ×1 (`docs/radios.md`, D12), d'où que vienne la
     * demande : le service pose la vitesse réglée, mais un contrôleur peut en
     * demander une autre par la session pendant le direct. La commande reste
     * offerte, parce que le service lui-même s'en sert pour ramener la radio
     * à ×1 ; c'est ici qu'elle se borne.
     */
    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        val enDirect = radioCourante(player.currentTimeline, player.currentMediaItemIndex) != null
        return super.handleSetPlaybackParameters(
            if (enDirect) playbackParameters.withSpeed(VITESSE_DU_DIRECT) else playbackParameters,
        )
    }

    /** R9 : un arrêt demandé, même après une panne, n'est pas une panne à réparer. */
    override fun handleStop(): ListenableFuture<*> {
        arreteSurErreur = false
        return super.handleStop()
    }

    /** Une relance en attente ne doit pas survivre au lecteur qu'elle viserait. */
    override fun handleRelease(): ListenableFuture<*> {
        annulerSautEnAttente()
        return super.handleRelease()
    }

    /** Ce que le lecteur enveloppé ne connaît plus n'a plus à être rattaché à rien. */
    private fun oublierLesAbsentes(timeline: Timeline) {
        val fenetres = HashSet<Any>()
        val periodes = HashSet<Any>()
        val fenetre = Timeline.Window()
        for (i in 0 until timeline.windowCount) fenetres += timeline.getWindow(i, fenetre).uid
        for (i in 0 until timeline.periodCount) periodes += timeline.getUidOfPeriod(i)
        fenetresLogiques.keys.retainAll(fenetres)
        decalages.keys.retainAll(fenetres)
        rendusAvantRepli.keys.retainAll(fenetres)
        periodesLogiques.keys.retainAll(periodes)
        if (titreDiffuse?.first !in fenetres) titreDiffuse = null
    }

    /** Une relance demandée, par l'identifiant brut de la fenêtre qu'elle vise. */
    private data class SautEnAttente(val fenetre: Any, val cibleMs: Long)

    /** Une discontinuité à annoncer, à la position logique où elle mène. */
    private data class SautAnnonce(
        val positionMs: Long,
        val raison: @Player.DiscontinuityReason Int = DISCONTINUITY_REASON_SEEK,
    )

    /**
     * La dernière reprise d'une écoute, et combien l'ont précédée sans qu'on ait
     * rien entendu entre deux (R30).
     *
     * @param ecoute l'identifiant logique de la fenêtre reprise.
     */
    private data class Reprises(val ecoute: Any, val positionMs: Long, val nombre: Int)

    companion object {
        /** R30 : au-delà, la coupure remonte comme une panne du réseau. */
        const val REPRISES_SANS_ECOUTE_MAX = 3

        /** R30 : ce qu'une reprise doit avoir rendu pour compter comme entendue. */
        const val REPRISE_ENTENDUE_MS = 5_000L

        /**
         * Le délai qu'Android laisse entre deux touchers d'un même geste
         * (`ViewConfiguration.getDoubleTapTimeout`) : deux pressions plus
         * rapprochées font une rafale (R9).
         */
        const val COALESCENCE_MS = 300L
    }
}

/**
 * R8 : le serveur refuse un décalage au-delà de la durée. Un saut à la toute fin
 * rend un flux vide, qui finit aussitôt — la fin du morceau.
 */
private fun bornerAuMorceau(cibleMs: Long, item: MediaItem): Long {
    val dureeMs = item.mediaMetadata.durationMs ?: return cibleMs
    return cibleMs.coerceAtMost((dureeMs - 1L).coerceAtLeast(0L))
}

private fun SimpleBasePlayer.PositionSupplier.logique(decalageMs: Long, dureeMs: Long) =
    SimpleBasePlayer.PositionSupplier { logicalPositionMs(get(), decalageMs, dureeMs) }

/**
 * La position logique d'une position lue dans le flux (R2).
 *
 * Une position inconnue le reste : lui ajouter le décalage publierait un instant
 * plausible et faux. Et la position reste dans le morceau, un flux transcodé
 * pouvant durer un peu plus que ce que le catalogue annonce.
 */
internal fun logicalPositionMs(streamPositionMs: Long, offsetMs: Long, durationMs: Long): Long {
    if (streamPositionMs == C.TIME_UNSET) return C.TIME_UNSET
    val logique = (streamPositionMs + offsetMs).coerceAtLeast(0L)
    return if (durationMs == C.TIME_UNSET) logique else logique.coerceAtMost(durationMs)
}

/** Une piste du serveur servie transcodée : la seule dont le flux peut devoir être relancé. */
internal fun MediaItem.isRemoteTranscode(): Boolean = localConfiguration?.uri?.estUnTranscodage() == true

/**
 * Le même jugement sur le marqueur seul, tel que le voit la chaîne de lecture —
 * une politique de chargement ne connaît que l'URI qu'elle charge.
 */
internal fun Uri.estUnTranscodage(): Boolean =
    trackIdOfRemoteUri(this) != null && !renderingOfRemoteUri(this).isOriginal
