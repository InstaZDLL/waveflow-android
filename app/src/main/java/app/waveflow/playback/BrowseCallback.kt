package app.waveflow.playback

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.waveflow.model.StreamRendering
import app.waveflow.model.VoiceChoice
import app.waveflow.model.VoiceRequest
import app.waveflow.model.voiceSearch
import app.waveflow.model.voiceSearchNeedsStations
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * Le pont entre [BrowseTree] et ce que Media3 attend d'une bibliothèque.
 *
 * Séparé du service pour être éprouvable sans en démarrer un : tout ce qui suit
 * est de la traduction, et une traduction se vérifie.
 *
 * Les réponses de navigation sont immédiates. L'arbre lit un instantané déjà en
 * mémoire ; rien ici ne part sur le disque, et un hôte comme Android Auto
 * n'attend pas. Seule la section des radios du compte se lit sur le réseau, à
 * chaque ouverture (`docs/radios.md`, D20). L'ajout à la file peut attendre la
 * première lecture de la bibliothèque, au démarrage à froid, et le réseau pour
 * une station ou une phrase qui la cherche — voir [addMediaItems].
 *
 * @param rendering le rendu à demander au serveur pour les pistes distantes,
 *   dès qu'il est connu.
 * @param libraryRead se termine dès que l'arbre porte une bibliothèque lue ;
 *   une demande vocale l'attend (R11 de `docs/recherche-vocale.md`).
 */
@Suppress("LongParameterList") // Une dépendance par sujet, chacune remplaçable en test.
class BrowseCallback internal constructor(
    private val tree: BrowseTree,
    private val rendering: () -> ListenableFuture<StreamRendering>,
    private val libraryRead: () -> ListenableFuture<*> = { Futures.immediateVoidFuture() },
    /** Le numéro de la lecture en cours ([LectureEnCours]), lu sur le fil du lecteur. */
    private val lectureEnCours: () -> Long? = { null },
    /** Les stations du compte, pour la voiture et la voix (D19 à D23) ; `null` sans radios. */
    private val radios: RadiosDuServeur? = null,
    /** La station dont l'adresse est une liste, rendue jouable (D18). */
    private val resoudreLaListe: (MediaItem) -> ListenableFuture<MediaItem> = { Futures.immediateFuture(it) },
    /** Le compte ouvert et ses copies gardées, dès qu'ils sont connus ([CopiesDuLecteur.aLEntree]). */
    private val copies: () -> ListenableFuture<CopiesGardees> = { Futures.immediateFuture(CopiesGardees(null)) },
    /** Les mêmes, relues sans attendre une fois [copies] terminé ([CopiesDuLecteur.aPresent]). */
    private val copiesAPresent: () -> CopiesGardees = { Futures.getDone(copies()) },
) : MediaLibrarySession.Callback {

    /**
     * Les nœuds qu'un navigateur a demandé à suivre, au moins une fois.
     *
     * Media3 tient la liste des abonnés d'un nœud donné, mais ne sait pas dire
     * quels nœuds ont un abonné : il faut donc les retenir pour savoir qui
     * prévenir quand la bibliothèque change. C'est aussi ce qui borne le coût —
     * notifier tous les albums d'une bibliothèque reviendrait à la parcourir une
     * fois par album, quand un navigateur n'en regarde qu'un.
     *
     * Une liste de candidats, et non l'état des abonnements : c'est la session
     * qui dit lesquels valent encore, et elle seule peut le dire. Deux
     * navigateurs peuvent suivre le même nœud, et compter les abonnements ici
     * reviendrait à tenir en double une comptabilité qu'elle tient déjà — un
     * désabonnement retirerait un nœud que l'autre regarde encore.
     *
     * Concurrent parce que rien ne garantit que les abonnements et les mises à
     * jour de la bibliothèque arrivent du même fil.
     */
    private val watched: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        watched += parentId
        // Le comportement par défaut est conservé : c'est lui qui envoie au
        // navigateur le premier état du nœud, aussitôt après l'abonnement.
        return super.onSubscribe(session, browser, parentId, params)
    }

    /**
     * Prévient les navigateurs que l'arbre a changé sous eux.
     *
     * Sans cet appel, un navigateur garde ce qu'il a lu la première fois. Le cas
     * n'est pas marginal : Android Auto se connecte au démarrage de la voiture,
     * avant que la bibliothèque de l'appareil ne soit lue, et resterait donc
     * devant un arbre vide jusqu'à ce qu'on l'oblige à redemander.
     *
     * Les nœuds que plus personne ne regarde sont oubliés au passage. On le
     * demande à la session plutôt que de le déduire des désabonnements : un
     * navigateur peut disparaître sans se désabonner, et un nœud que deux
     * navigateurs suivent reste suivi quand l'un des deux s'en va.
     */
    fun notifySubscribers(session: MediaLibrarySession) {
        val compte = tree.compte()
        val compteChange = compte != compteNotifie
        compteNotifie = compte
        watched.removeAll { session.getSubscribedControllers(it).isEmpty() }
        watched.forEach { parentId ->
            if (parentId != BrowseTree.RADIOS_ID) {
                session.notifyChildrenChanged(parentId, tree.children(parentId).size, /* params = */ null)
            } else if (compteChange) {
                // D22 : la section ne change qu'avec le compte, et ne se relit
                // pas pour autant. Le nombre annoncé est le nœud d'échec sans
                // compte, sinon ce qu'en dit la dernière lecture du compte ;
                // sans lecture encore, il est inconnu, ce que Media3 note
                // `Int.MAX_VALUE`, et non vide.
                session.notifyChildrenChanged(parentId, enfantsAnnonces(compte), /* params = */ null)
            }
        }
    }

    /** Le nombre d'enfants de la section des radios, tel que [notifySubscribers] l'annonce. */
    private fun enfantsAnnonces(compte: String?): Int {
        if (compte == null) return 1
        return when (val lue = radios?.derniereLecture()) {
            is RadiosDuServeur.Lecture.Stations -> lue.stations.size
            is RadiosDuServeur.Lecture.Echec -> 1
            null -> Int.MAX_VALUE
        }
    }

    /**
     * Le compte que [notifySubscribers] a vu la dernière fois. Sur le fil
     * principal, d'où l'instantané se publie.
     */
    private var compteNotifie: String? = null

    /**
     * La racine, avec le style par défaut de l'arbre joint aux extras reçus.
     *
     * L'ancien protocole, celui d'Android Auto, ne transmet de la racine que
     * son identifiant et ces extras : le style que porte son [MediaItem] n'y
     * arrive pas. Les extras de l'hôte sont gardés, et le style s'y ajoute.
     */
    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(tree.root(), params.withRootStyle()))

    private fun LibraryParams?.withRootStyle(): LibraryParams {
        val extras = Bundle(this?.extras ?: Bundle.EMPTY).apply { putAll(BrowseTree.ROOT_CONTENT_STYLE.toExtras()) }
        return LibraryParams.Builder()
            .setExtras(extras)
            .setOffline(this?.isOffline ?: false)
            .setRecent(this?.isRecent ?: false)
            .setSuggested(this?.isSuggested ?: false)
            .build()
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId == BrowseTree.RADIOS_ID && radios != null) return enfantsDesRadios(radios, page, pageSize, params)
        val slice = tree.children(parentId).page(page, pageSize)

        return Futures.immediateFuture(
            LibraryResult.ofItemList(ImmutableList.copyOf(slice), params),
        )
    }

    /**
     * Les stations du compte (D20) : relues à la première page, découpées dans
     * la dernière lecture pour les suivantes. Un échec rend un seul nœud qui
     * dit pourquoi, en première page, et des pages suivantes vides.
     */
    private fun enfantsDesRadios(
        radios: RadiosDuServeur,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val derniere = radios.derniereLecture()
        val lecture = if (page > 0 && derniere != null) {
            Futures.immediateFuture(derniere)
        } else {
            radios.relire()
        }
        return Futures.transform(
            lecture,
            { lue: RadiosDuServeur.Lecture ->
                val enfants = when (lue) {
                    is RadiosDuServeur.Lecture.Stations -> lue.stations.map(tree::stationLeaf).page(page, pageSize)
                    is RadiosDuServeur.Lecture.Echec ->
                        if (page == 0) listOf(tree.radiosEnEchec(lue.raison)) else emptyList()
                }
                LibraryResult.ofItemList(ImmutableList.copyOf(enfants), params)
            },
            MoreExecutors.directExecutor(),
        )
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (estUneRadio(mediaId) && radios != null) {
            return Futures.transform(
                radios.station(mediaId.removePrefix(RADIO_PREFIX)),
                { station ->
                    station?.let { LibraryResult.ofItem(tree.stationLeaf(it), null) }
                        ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                },
                MoreExecutors.directExecutor(),
            )
        }
        val item = tree.item(mediaId)
            ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))

        return Futures.immediateFuture(LibraryResult.ofItem(item, null))
    }

    /**
     * Donne au lecteur des éléments qu'il sait ouvrir.
     *
     * Ceux que l'hôte renvoie viennent de [BrowseTree.children] : ils portent un
     * `mediaId` et des métadonnées, mais **pas d'URI** — l'hôte les affiche, il
     * ne les lit pas. Sans cette résolution, le lecteur recevrait des éléments
     * sans source et ne jouerait rien.
     *
     * Un élément qui porte déjà une URI est laissé tel quel : il vient alors de
     * l'application elle-même, qui construit ses files complètes.
     *
     * C'est aussi par ici qu'arrive une demande vocale — « joue Nevermind » —
     * d'Android Auto comme du téléphone : voir `docs/recherche-vocale.md`.
     */
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        // Un ajout venu d'un contrôleur est une demande (D18) ; la pose de
        // Media3, qui passe par ici, a déjà pris la sienne.
        val celleCi = if (dansUnePose) demandes else nouvelleDemande()
        val compte = radios?.compte()
        val resolus = addMediaItems(mediaItems)
        if (resolus.isDone) return resolus
        // Sur le fil du lecteur : l'ajout ne se fait pas si une autre demande
        // est arrivée depuis, ni, pour une station, si son compte a changé
        // (D20). La pose de Media3 passe par ici : de même pour elle.
        return Futures.transformAsync(
            resolus,
            { items ->
                if (demandes == celleCi && posable(items, compte)) {
                    Futures.immediateFuture(items)
                } else {
                    Futures.immediateCancelledFuture()
                }
            },
            surLeFilDe(mediaSession.player),
        )
    }

    /**
     * Vrai pendant que [onSetMediaItems] délègue à Media3, qui appelle
     * [onAddMediaItems] : cet appel-là n'est pas un ajout, mais la pose
     * elle-même. Sur le fil de la session.
     */
    private var dansUnePose = false

    /**
     * Le nombre de files demandées à la session, par un contrôleur ou par une
     * phrase du téléphone : de quoi savoir, une phrase résolue, si une demande
     * plus récente est arrivée entre-temps. Tenu sur le fil de la session, le
     * seul qui le touche.
     */
    private var demandes = 0

    /**
     * Les résolutions lancées depuis la dernière demande : annulées quand une
     * autre arrive. Une liste de station qui attend encore son tour ne le
     * prend plus (D18) : elle laisserait sinon attendre celles de la demande
     * suivante. Sur le fil de la session.
     *
     * Une demande — une pose, un ajout ou une phrase — n'arrive ici qu'une
     * fois résolue celle d'avant du même contrôleur : Media3 les traite dans
     * l'ordre. Seule la demande d'un autre contrôleur, ou une phrase, annule
     * donc des résolutions en attente.
     */
    private val resolutionsEnCours = mutableListOf<ListenableFuture<*>>()

    /** Une nouvelle demande : celles d'avant n'ont plus de destinataire. */
    private fun nouvelleDemande(): Int {
        // Annuler la demande d'un contrôleur fait passer aussitôt, sur ce fil,
        // la suivante qu'il avait envoyée : Media3 reprend sa file en ligne.
        // Elle repasse ici pendant l'annulation, et ses résolutions s'ajoutent
        // à la liste : celle-ci est vidée avant chaque tour, jusqu'à ce qu'il
        // n'en reste plus. Le numéro se prend après : celle-ci reste la plus
        // récente.
        while (resolutionsEnCours.isNotEmpty()) {
            val perimees = resolutionsEnCours.toList()
            resolutionsEnCours.clear()
            perimees.forEach { it.cancel(false) }
        }
        return ++demandes
    }

    /**
     * Une file posée par un contrôleur — une piste, une station, une liste —
     * compte comme une demande : voir [onCustomCommand]. Le reste est celui de
     * Media3, qui passe par [onAddMediaItems].
     *
     * Une piste de l'arbre posée seule pose la file de son nœud, à partir
     * d'elle (F2 de `docs/android-auto.md`) : c'est ici, et non dans
     * [onAddMediaItems], que Media3 laisse choisir où la lecture commence, et
     * qu'un appui se distingue d'un ajout. L'aléatoire est alors coupé, comme
     * quand l'application lance un morceau précis : tirée au sort, la piste
     * touchée pourrait être la dernière de l'ordre, et rien ne la suivrait.
     * Seulement quand la file se pose : une demande remplacée n'y touche pas.
     *
     * Une file dont la résolution attend — la bibliothèque (R11), le réseau
     * pour une station ou une phrase (D18, R14) — ne remplace la file que si
     * aucune autre n'a été demandée entre-temps (R15 de
     * `docs/recherche-vocale.md`), et, si elle porte une station, que si le
     * compte de la demande est encore ouvert (D20 de `docs/radios.md`,
     * vérifié dans [onAddMediaItems]). Les vérifications se font sur le fil
     * de la session, où Media3 pose aussitôt la file qu'elles laissent passer.
     */
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val celleCi = nouvelleDemande()
        val touchee = mediaItems.singleOrNull()?.takeIf { it.localConfiguration == null }?.mediaId
        val appui = touchee?.let(tree::appuiSur)
        // F3 : sans son nœud, la piste ne se joue pas seule. Un futur en échec,
        // Media3 garde la file en cours et son état.
        if (appui == Appui.NoeudDisparu) {
            return Futures.immediateFailedFuture(NoSuchElementException("La liste touchée n'existe plus"))
        }
        val duNoeud = appui as? Appui.FileDuNoeud
        // Le compte se vérifie dans [onAddMediaItems], par où passe
        // super.onSetMediaItems, sur le même fil et dans la même tâche.
        dansUnePose = true
        val resolue = try {
            super.onSetMediaItems(
                mediaSession,
                controller,
                duNoeud?.pistes ?: mediaItems,
                duNoeud?.rang ?: startIndex,
                startPositionMs,
            )
        } finally {
            dansUnePose = false
        }
        if (resolue.isDone) {
            if (duNoeud != null) mediaSession.player.shuffleModeEnabled = false
            return resolue
        }
        return Futures.transformAsync(
            resolue,
            { file ->
                if (demandes == celleCi) {
                    if (duNoeud != null) mediaSession.player.shuffleModeEnabled = false
                    Futures.immediateFuture(file)
                } else {
                    Futures.immediateCancelledFuture()
                }
            },
            surLeFilDe(mediaSession.player),
        )
    }

    /**
     * Ajoute la commande de la recherche vocale du téléphone (R10 de
     * `docs/recherche-vocale.md`) aux contrôleurs de confiance — dont
     * l'application elle-même. Les autres gardent les commandes par défaut de
     * Media3, en lecture seule.
     *
     * L'Assistant n'est de confiance que parce que le manifeste rend son paquet
     * visible (R16).
     *
     * Non éprouvé : les contrôleurs des tests ont l'UID de l'application, donc
     * sont tous de confiance, et retirer la garde ne fait tomber aucun test.
     */
    override fun onConnectAsync(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.ConnectionResult> {
        val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
        if (controller.isTrusted) {
            builder.setAvailableSessionCommands(
                builder.build().availableSessionCommands.buildUpon()
                    .add(PLAY_FROM_SEARCH)
                    .add(DEPUIS_LE_DEBUT)
                    .build(),
            )
        }
        return Futures.immediateFuture(builder.build())
    }

    /**
     * La recherche vocale du téléphone : comme Media3 pour `onPlayFromSearch`,
     * la file n'est remplacée, préparée et lancée **qu'une fois résolue**.
     *
     * Trois commandes envoyées à la suite par le contrôleur — `setMediaItem`,
     * `prepare`, `play` — ne le permettent pas : la première échoue quand rien
     * ne correspond (R9), et `play` relancerait la file en pause.
     *
     * La phrase peut attendre la bibliothèque (R11). Une file demandée
     * entre-temps — une station touchée, une autre phrase — se joue sans
     * l'attendre, et c'est elle que l'utilisateur a voulue en dernier : la
     * phrase résolue ne la remplace pas. La vérification et le remplacement se
     * font sur le fil de la session, d'un seul tenant.
     */
    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        if (customCommand.customAction == DEPUIS_LE_DEBUT.customAction) {
            return Futures.immediateFuture(depuisLeDebut(session.player, args))
        }
        if (customCommand.customAction != PLAY_FROM_SEARCH.customAction) {
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        val player = session.player
        val celleCi = nouvelleDemande()
        val compte = radios?.compte()
        val played = Futures.transform(
            addMediaItems(listOf(voiceRequestOf(args).toSearchItem())),
            { items ->
                if (demandes != celleCi ||
                    !posable(items, compte)
                ) {
                    return@transform SessionResult(SessionError.INFO_CANCELLED)
                }
                player.setMediaItems(items)
                player.prepare()
                player.play()
                SessionResult(SessionResult.RESULT_SUCCESS)
            },
            surLeFilDe(player),
        )
        return Futures.catching(
            played,
            NoSuchElementException::class.java,
            { SessionResult(SessionError.ERROR_BAD_VALUE) },
            MoreExecutors.directExecutor(),
        )
    }

    /**
     * « Depuis le début » (D29) : la piste revient à 0:00 si la lecture visée
     * est encore en cours. Appelé sur le fil du lecteur, où la lecture en
     * cours se publie aussi : la vérification et le saut ne se séparent pas,
     * et une autre lecture commencée depuis l'avis n'est pas ramenée au début.
     */
    private fun depuisLeDebut(player: Player, args: Bundle): SessionResult {
        val visee = lectureVisee(args)
        if (visee == null || visee != lectureEnCours()) return SessionResult(SessionError.ERROR_INVALID_STATE)
        player.revenirAuDebut()
        return SessionResult(SessionResult.RESULT_SUCCESS)
    }

    /**
     * Ce que [onAddMediaItems] répond, sans la session qu'il ne consulte pas.
     *
     * Les pistes du serveur y reçoivent le rendu choisi. C'est ici, dans le
     * service, et non dans l'application qui bâtit la file : une file arrive
     * aussi d'Android Auto ou d'une reprise de lecture, sans écran ouvert.
     *
     * Le rendu est lu **une fois pour toute la file**. Une file ne doit pas se
     * partager entre deux qualités parce que le réglage a changé pendant qu'on
     * la traduisait. Le compte ouvert et ses copies gardées aussi (HO25 et HO35
     * de `docs/hors-ligne.md`), que seule une file avec une piste du serveur
     * attend.
     *
     * La réponse attend ce rendu s'il n'est pas encore connu — quelques
     * millisecondes au démarrage à froid, le temps de lire le fichier de
     * préférences. Poser le défaut à sa place ferait partir en qualité
     * d'origine une écoute réglée en Économie, précisément sur le forfait
     * qu'on voulait ménager.
     */
    internal fun addMediaItems(mediaItems: List<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
        val resolus = if (mediaItems.none { it.voiceRequestOrNull() != null }) {
            translate(mediaItems)
        } else {
            // R11 : chercher dans une bibliothèque pas encore lue ne trouverait
            // rien. Le cas est celui du démarrage à froid, où la demande arrive
            // avec la liaison qui crée le service.
            Futures.transformAsync(libraryRead(), { translate(mediaItems) }, MoreExecutors.directExecutor())
        }
        resolutionsEnCours.removeAll { it.isDone }
        if (!resolus.isDone) resolutionsEnCours += resolus
        return resolus
    }

    private fun translate(mediaItems: List<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
        // Une phrase, ou ce que l'hôte demande par son seul `mediaId` : une
        // station, une piste, un nœud.
        val cherchee = mediaItems.any { it.localConfiguration == null }
        val resolus = Futures.transform(
            Futures.allAsList(mediaItems.map(::traduire)),
            { it.flatten() },
            MoreExecutors.directExecutor(),
        )
        return Futures.transformAsync(
            resolus,
            { resolved ->
                // R9 : une file vide viderait le lecteur. Un futur en échec,
                // Media3 ignore la demande et la lecture en cours continue. De
                // même pour une station (D20) ou une piste (F3) qui n'existe
                // plus.
                if (cherchee && resolved.isEmpty()) {
                    Futures.immediateFailedFuture(NoSuchElementException("Rien ne correspond à la demande"))
                } else {
                    pourLaFile(resolved)
                }
            },
            MoreExecutors.directExecutor(),
        )
    }

    /**
     * Les pistes du serveur de [items], sous le compte ouvert, dans le rendu
     * choisi ou depuis leur copie. Le rendu se lit une fois les copies connues :
     * le réseau a pu changer pendant qu'on les attendait (Q4). Elles se relisent
     * après lui, qui s'attend aussi au démarrage à froid, mais sans attendre une
     * seconde fois.
     */
    private fun pourLaFile(items: List<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
        val duServeur = items.any { it.estUnePisteDuServeur }
        val attendues: ListenableFuture<*> = if (duServeur) copies() else Futures.immediateVoidFuture()
        val direct = MoreExecutors.directExecutor()
        return Futures.transform(
            Futures.transformAsync(attendues, { rendering() }, direct),
            { choisi ->
                val gardees = if (duServeur) copiesAPresent() else CopiesGardees(null)
                items.map { it.pourLaFile(choisi, gardees) }.toMutableList()
            },
            direct,
        )
    }

    /**
     * Ce qu'un élément demandé met dans la file : lui-même s'il porte une URI,
     * sa liste lue si c'est une station (D18), ce que l'arbre ou les stations
     * en tirent sinon.
     */
    private fun traduire(item: MediaItem): ListenableFuture<List<MediaItem>> {
        val voice = item.voiceRequestOrNull()
        return when {
            voice != null -> chercher(voice)
            item.localConfiguration != null ->
                if (item.estUneRadio) resoudreLaStation(item) else Futures.immediateFuture(listOf(item))
            item.estUneRadio && radios != null -> Futures.transformAsync(
                radios.station(item.mediaId.removePrefix(RADIO_PREFIX)),
                { station ->
                    station?.let { resoudreLaStation(it.toMediaItem()) }
                        ?: Futures.immediateFuture(emptyList())
                },
                MoreExecutors.directExecutor(),
            )
            else -> Futures.immediateFuture(tree.resolve(item.mediaId))
        }
    }

    /**
     * Une demande vocale : la bibliothèque seule quand elle répond exactement,
     * et les stations du compte sinon (R13, R14). Une lecture des stations qui
     * échoue vaut une liste vide.
     */
    private fun chercher(voice: VoiceRequest): ListenableFuture<List<MediaItem>> {
        val bibliotheque = tree.library()
        if (radios == null || !bibliotheque.voiceSearchNeedsStations(voice)) {
            return Futures.immediateFuture(tree.search(voice))
        }
        return Futures.transformAsync(
            radios.relire(),
            { lecture ->
                val stations = (lecture as? RadiosDuServeur.Lecture.Stations)?.stations.orEmpty()
                when (val choix = bibliotheque.voiceSearch(voice, stations)) {
                    is VoiceChoice.Songs -> Futures.immediateFuture(choix.songs.map { it.toMediaItem() })
                    is VoiceChoice.Station -> resoudreLaStation(choix.station.toMediaItem())
                }
            },
            MoreExecutors.directExecutor(),
        )
    }

    /** La station [item] telle qu'elle se joue : sa liste lue (D18). */
    private fun resoudreLaStation(item: MediaItem): ListenableFuture<List<MediaItem>> =
        Futures.transform(resoudreLaListe(item), { listOf(it) }, MoreExecutors.directExecutor())

    /**
     * Vrai si [file] peut se poser : elle ne porte aucune station, ou le compte
     * sous lequel elle a été demandée, [compte], est encore ouvert (D20).
     *
     * Appelé sur le fil du lecteur, juste avant que la file se pose ou que
     * l'ajout se fasse : la liste d'une station se lit sur un autre fil, et le
     * compte peut se fermer pendant cette lecture comme après elle.
     */
    private fun posable(file: List<MediaItem>, compte: String?): Boolean =
        file.none { it.estUneRadio } || radios?.compte() == compte

    /** Exécute une tâche sur le fil de [player], aussitôt si l'on y est déjà. */
    private fun surLeFilDe(player: Player): Executor {
        val fil = Handler(player.applicationLooper)
        return Executor { task -> if (Looper.myLooper() == fil.looper) task.run() else fil.post(task) }
    }
}

/**
 * La tranche que l'hôte réclame, bornée à ce qui existe.
 *
 * Une page hors bornes n'est pas une erreur : c'est la fin de la liste. Rendre
 * un échec ferait apparaître un avertissement là où il n'y a simplement rien de
 * plus à voir — et une tranche calculée sans borne lèverait, ce qui couperait
 * la navigation au lieu de la terminer.
 *
 * Une taille de page nulle ou négative ne décrit aucune tranche : rien à rendre.
 */
internal fun <T> List<T>.page(page: Int, pageSize: Int): List<T> {
    if (pageSize <= 0 || page < 0) return emptyList()

    val from = (page.toLong() * pageSize).coerceAtMost(size.toLong()).toInt()
    val to = (from.toLong() + pageSize).coerceAtMost(size.toLong()).toInt()
    return subList(from, to)
}

/**
 * Ramène la piste en cours à 0:00 (« Depuis le début », D29), **par son rang**.
 *
 * `seekTo(0)` passe par `COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM`, que l'ExoPlayer
 * n'offre qu'une fois la source prête ; l'enveloppe ([TranscodeSeekingPlayer],
 * un `SimpleBasePlayer`) ignore en silence une commande absente. Touché avant
 * la préparation, le bouton ne faisait rien. Le saut vers le rang est toujours
 * offert, et l'ExoPlayer le garde jusqu'à la préparation.
 */
internal fun Player.revenirAuDebut() = seekTo(currentMediaItemIndex, 0L)
