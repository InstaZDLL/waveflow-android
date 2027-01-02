package app.waveflow.horsligne

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.scheduler.Requirements
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.HorsLigneDao
import app.waveflow.data.local.HorsLigneDatabase
import app.waveflow.data.local.MarqueEntity
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.data.local.SorteDeComplement
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.MusiqueGardee
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.model.StreamRendering
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * La musique gardée sur le téléphone : retient les gestes, télécharge les
 * pistes, les contrôle et les réconcilie (HO2, HO6 à HO12, HO15 à HO18, HO22 à
 * HO24 et HO30 de `docs/hors-ligne.md`).
 *
 * La file d'attente est dans `hors_ligne.db` ; Media3 ne reçoit que les pistes
 * qui peuvent partir tout de suite, [ENSEMBLE] au plus (HO18). [droit] dit
 * lesquelles, et [activite] où on en est : c'est d'elle qu'[ArrierePlan] déduit
 * s'il faut un service ou un travail de fond.
 *
 * Tout ce qui change une ligne passe sous [verrou] : un geste, un retrait, la
 * fin d'un téléchargement. Media3 rend ses nouvelles en différé, et chacune
 * relit donc la ligne avant d'agir. Sous ce verrou, le moteur ne demande jamais
 * rien au serveur ni à la session qui puisse attendre : l'effacement d'un
 * compte s'appelle sous le verrou de la session (D8 ter de
 * `docs/donnees-personnelles.md`), et les deux s'attendraient l'un l'autre.
 *
 * @param playlists ce que le reste du téléphone sait des playlists ; ses bases
 *   se lisent sous [verrou], et n'attendent jamais le moteur.
 * @param principal le fil de `DownloadManager`, qui n'en admet qu'un.
 * @param relances combien de fois Media3 retente tout de suite une panne avant
 *   de nous la rendre, en une dizaine de secondes ; un test n'attend pas autant.
 * @param octetsLibres la place libre là où est un fichier.
 * @param horloge l'heure, en millisecondes : deux relèves du suivi se comparent
 *   d'un processus à l'autre.
 */
@Suppress(
    // Une fonction par geste et par nouvelle, toutes sous le même verrou.
    "TooManyFunctions",
    "LargeClass",
    "LongParameterList", // Les quatre derniers ne servent qu'aux tests.
)
class MoteurHorsLigne(
    context: Context,
    http: ServerHttp,
    private val session: ServerSessionRepository,
    private val playlists: EtatDesPlaylists,
    private val droit: DroitDePartir = RienNePart,
    private val principal: CoroutineDispatcher = Dispatchers.Main,
    private val relances: Int = DownloadManager.DEFAULT_MIN_RETRY_COUNT,
    private val octetsLibres: (File) -> Long = File::getUsableSpace,
    private val horloge: () -> Long = System::currentTimeMillis,
) : MusiqueGardee {
    private val context = context.applicationContext
    private val serveur = ServeurHorsLigne(http, session)
    private val pochettes = PochettesGardees(this.context)
    private val verrou = Mutex()
    private val ouverture = MutableStateFlow<Ouverture>(Ouverture.EnCours)
    private val nouvelles = Channel<Nouvelle>(Channel.UNLIMITED)
    private val _activite = MutableStateFlow(Activite())

    private val suivi = Suivi(serveur, horloge, playlists, ::ecrireLeSuivi)

    /**
     * Les playlists gardées ou relues depuis que la relève du journal a
     * commencé : elle a pu le lire avant, et son bout ne prouve rien d'elles (HO4).
     */
    private val enAvanceSurLeJournal: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Les passages du suivi que les relèves demandent, un par compte ; vide quand ils sont pris. */
    private val passagesVoulus = MutableStateFlow<Map<String, PassageDuSuivi>>(emptyMap())

    /** Sonne à chaque passage voulu : le même, redemandé pendant qu'il se fait, se refait. */
    private val sonnetteDuSuivi = Channel<Unit>(Channel.CONFLATED)

    /** Le nombre de passages demandés depuis le démarrage ; avance après [passagesVoulus]. */
    private val demandesDuSuivi = MutableStateFlow(0L)

    /** Où en est le suivi : les demandes auxquelles il a répondu, et si son dernier tour a abouti. */
    private data class SuiviFait(val jusqua: Long = 0, val abouti: Boolean = true)

    private val suiviFait = MutableStateFlow(SuiviFait())

    /** Les passages du suivi finis, menés au bout ou non : un test d'absence les attend. */
    @VisibleForTesting
    internal val passages = MutableStateFlow(0)

    /** Change quand des octets sont partis : [activite] n'en dit rien. */
    private val effacements = MutableStateFlow(0)

    /** Où en sont les téléchargements du compte ouvert, à jour après chaque décision. */
    val activite: StateFlow<Activite> = _activite.asStateFlow()

    /** Les copies que tient le lecteur : voir [tenir], qui seul l'écrit. */
    @Volatile
    private var tenues = emptySet<String>()

    // Lus et écrits sous [verrou] seulement.

    /** Les copies retirées dont le lecteur tenait encore les octets (HO36). */
    private val aEffacer = mutableSetOf<String>()

    /** Les pistes qui ont échoué, et n'essaient plus avant le prochain réveil (HO22). */
    private val attendentUnReveil = mutableSetOf<Long>()

    /** Arrêtées dans Media3, mais que la base dit encore en cours : elle a refusé d'écrire. */
    private val arreteesSansLeDire = mutableSetOf<Long>()

    /** Celles dont la version a déjà changé depuis le dernier réveil. */
    private val versionsChangees = mutableSetOf<Long>()

    /** La panne qui vaut pour toutes les pistes : la file attend le prochain réveil. */
    private var arretDeLaFile: RaisonDEchec? = null

    /** Ce qui s'est gardé depuis que la file du compte s'est remplie (HO19). */
    private var serie = Serie(compte = null)

    /** Une lecture de fiches est en route. */
    private var lectureEnRoute = false

    /** Une pochette ou des paroles sont en route (HO27) : une à la fois. */
    private var complementEnRoute = false

    /** Le nombre de réveils traités. */
    private var reveils = 0

    /** Ce qui a été remis à Media3 depuis le dernier réveil : l'échec des autres ne dit rien d'à présent. */
    private val remisesDuReveil = mutableSetOf<String>()

    /** Les fins de téléchargement que la base n'a pas pu noter : Media3 ne les redira pas. */
    private val finsARejouer = mutableListOf<Nouvelle.Fini>()

    /** Les copies refaites ou complétées parce que la lecture n'a pas pu les lire. */
    private val refaites = mutableSetOf<String>()

    private sealed interface Ouverture {
        /** Le démarrage n'a pas fini son contrôle. */
        data object EnCours : Ouverture

        /** Rien n'a jamais été gardé : ni base ni dossier, et rien n'est créé pour le savoir. */
        data object Vide : Ouverture

        data object Impossible : Ouverture

        class Prete(
            val base: HorsLigneDatabase,
            val magasin: MagasinHorsLigne,
            pochettes: PochettesGardees,
        ) : Ouverture {
            val dao: HorsLigneDao = base.horsLigneDao()
            val complements = Complements(dao, pochettes)

            /** Créé au premier besoin, puis gardé. Écrit sous [verrou]. */
            @Volatile
            var gestionnaire: DownloadManager? = null

            /** Ce que dit la base, relu à l'ouverture (HO23). Écrit sous [verrou]. */
            val commandesSuivies = MutableStateFlow(Commandes())
            var commandes: Commandes by commandesSuivies::value
        }
    }

    /**
     * Un passage du suivi pour [compte].
     *
     * @property tetes celles de la dernière relève du catalogue ; `null` si seul
     *   le journal a été relevé.
     */
    private data class PassageDuSuivi(val compte: String, val tetes: Map<String, Long>?) {
        /** Le même, avec les têtes de [ancien] s'il n'en a pas. */
        fun completePar(ancien: PassageDuSuivi?) = copy(tetes = tetes ?: ancien?.tetes)
    }

    /** Ce qui arrive au moteur du dehors, traité dans l'ordre par [tourner]. */
    private sealed interface Nouvelle {
        /** Se complète une fois la nouvelle traitée, si quelqu'un l'attend. */
        val traitee: CompletableDeferred<Unit>? get() = null

        class Reveil(override val traitee: CompletableDeferred<Unit>? = null) : Nouvelle

        class DroitChange(override val traitee: CompletableDeferred<Unit>? = null) : Nouvelle

        /** Media3 a fini d'effacer des octets. */
        data object PlaceLiberee : Nouvelle

        /** Le lecteur ne tient plus une copie qu'il tenait. */
        data object CopiesQuittees : Nouvelle

        /** Un téléchargement a fini ; [echec] est nul s'il a réussi. */
        class Fini(val cle: String, val remise: String?, val reussi: Boolean, val echec: Exception?) : Nouvelle

        /**
         * Les fiches de [lignes] sont arrivées, ou [panne] dit pourquoi non.
         * [reveil] est celui où elles ont été demandées.
         */
        class Fiches(
            val lignes: List<PisteGardeeEntity>,
            val versions: Map<String, VersionDuServeur>,
            val panne: RaisonDEchec?,
            val reveil: Int,
        ) : Nouvelle

        /** Ce que le serveur a rendu pour [demande], ou [panne] dit pourquoi rien. */
        class Complement(
            val demande: DemandeDeComplement,
            val recu: ComplementRecu?,
            val panne: RaisonDEchec?,
            val reveil: Int,
        ) : Nouvelle
    }

    // Ce que les écrans et la lecture demandent

    /**
     * Garde ce que désigne [geste], sans rien demander au réseau : le geste est
     * retenu, et ses pistes partiront quand elles en auront le droit.
     *
     * Le compte est comparé à la session sous [verrou], que prend aussi
     * [effacerLeCompte] : un geste fait pendant une déconnexion qui efface ne
     * peut pas s'écrire après l'effacement.
     *
     * @param pistes les pistes du serveur, dans l'ordre de l'album ou de la
     *   playlist, doublons compris.
     * @param tailles celles que [peserSurLeServeur] vient de dire : le geste
     *   suivant compte ainsi ce que celui-ci prendra.
     */
    suspend fun garder(
        compte: String,
        geste: Geste,
        pistes: List<String>,
        tailles: Map<String, Long> = emptyMap(),
    ): SuiteDuGeste =
        sousLeVerrou(siImpossible = SuiteDuGeste.INDISPONIBLE) {
            if (session.designee()?.compte != compte) return@sousLeVerrou SuiteDuGeste.AUTRE_COMPTE
            val prete = ouvrir() ?: return@sousLeVerrou SuiteDuGeste.INDISPONIBLE
            val enPlaylist = geste.sorte == SorteDeGeste.PLAYLIST
            val _ = prete.dao.garder(
                GesteEntity(
                    compte = compte,
                    sorte = geste.sorte.name,
                    cibleId = geste.cible,
                    titre = geste.titre,
                    artiste = geste.artiste,
                    pochette = geste.pochette,
                    faitLeMs = System.currentTimeMillis(),
                ),
                pistes,
                rendu = StreamRendering.FORMAT_ORIGINAL,
                tailles = tailles,
                // L'écran pose dessus les écritures du téléphone : seul compte ce que le serveur a montré.
                montrees = if (enPlaylist) playlists.montrees(compte, geste.cible) else emptySet(),
            )
            if (enPlaylist) enAvanceSurLeJournal += geste.cible
            replanifier()
            SuiteDuGeste.FAIT
        }

    /**
     * Défait un geste. Les pistes que plus aucun autre ne demande quittent la
     * base, puis leurs octets s'effacent : un processus tué entre les deux
     * laisse des fichiers sans fiche, que le démarrage suivant efface (HO11).
     *
     * Le compte se compare comme dans [garder] : rien ne s'efface d'un compte
     * qui n'est plus ouvert, hors de ses propres gestes ([effacerLeCompte],
     * [effacerLesAutresComptes]).
     */
    suspend fun retirer(compte: String, sorte: SorteDeGeste, cible: String): SuiteDuGeste =
        effacerSi({ it == compte }) { oublier(it, it.dao.retirer(compte, sorte.name, cible)) }

    /** Défait tous les gestes de [compte], comme [retirer] : « Tout retirer » (HO36). */
    suspend fun retirerTout(compte: String): SuiteDuGeste =
        effacerSi({ it == compte }) { oublier(it, it.dao.retirerTout(compte)) }

    /**
     * Efface ce que gardent les autres comptes que [ouvert] : « Autres comptes »
     * (HO35). Le compte ouvert se compare sous [verrou] : ouvert pendant la
     * confirmation, un autre compte verrait partir ce qu'il vient de retrouver.
     *
     * Refusé tant que la session n'est pas relue : elle se dit fermée, et la
     * musique du compte qui va se rouvrir passerait pour celle d'un autre.
     *
     * @param ouvert le compte que l'écran montrait ; `null` sans session.
     */
    suspend fun effacerLesAutresComptes(ouvert: String?): SuiteDuGeste = effacerSi({ it == ouvert }) { prete ->
        val autres = prete.dao.toutes().map { it.compte }.distinct() - setOfNotNull(ouvert)
        oublier(prete, autres.flatMap { prete.dao.effacerLeCompte(it) })
    }

    /** @param bonCompte dit, sous [verrou], si le compte de la session est celui que visait le geste. */
    private suspend fun effacerSi(
        bonCompte: (ouvert: String?) -> Boolean,
        geste: suspend (Ouverture.Prete) -> Unit,
    ): SuiteDuGeste {
        var suite = SuiteDuGeste.FAIT
        try {
            siElleExiste("Musique gardée non effacée") { prete ->
                // Le drapeau d'abord : levé, le compte qui suit est celui de la session relue.
                suite = when {
                    !session.restored.value -> SuiteDuGeste.INDISPONIBLE
                    !bonCompte(session.designee()?.compte) -> SuiteDuGeste.AUTRE_COMPTE
                    else -> SuiteDuGeste.FAIT.also { geste(prete) }
                }
            }
        } catch (_: IOException) {
            // Déjà journalisée.
            suite = SuiteDuGeste.INDISPONIBLE
        }
        return suite
    }

    /**
     * Le lecteur tient les copies [cles] et elles seules : retirées, leurs octets
     * attendent qu'il les quitte (HO36). Si le processus meurt avant, le contrôle
     * du démarrage les efface.
     */
    fun tenir(cles: Set<String>) {
        val quittees = tenues - cles
        tenues = cles
        if (quittees.isNotEmpty()) nouvelles.trySend(Nouvelle.CopiesQuittees)
    }

    /**
     * Ce que pèse la musique gardée, lu à l'instant ; `null` si elle ne se lit
     * pas. N'ouvre ni ne crée rien.
     */
    suspend fun peser(): Poids? = when (val ouverte = ouverture.value) {
        Ouverture.EnCours, Ouverture.Impossible -> null
        Ouverture.Vide -> Poids(Place(prise = 0L, libre = libres()), emptyMap())
        is Ouverture.Prete -> try {
            val pistes = ouverte.dao.toutes()
            val place = mesurerLaPlace(ouverte)
            withContext(Dispatchers.IO) {
                val recus = pistes.associateWith { recus(ouverte, it) }
                Poids(
                    place = place,
                    parCompte = recus.entries.groupBy({ it.key.compte }, { it.value }).mapValues { it.value.sum() },
                    aVenir = recus.entries.groupBy({ it.key.compte }) { (piste, recu) -> piste.aVenir(recu) }
                        .mapValues { it.value.sum() },
                )
            }
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Place prise illisible", panne)
            null
        }
    }

    /** [peser], à chaque ouverture, piste arrivée ou effacement. */
    fun observerLePoids(): Flow<Poids?> =
        combine(ouverture, activite, effacements) { _, _, _ -> }.conflate().map { peser() }

    /**
     * Ce que pèse chacune de [pistes] sur le serveur, demandé maintenant ;
     * celles qu'il ne rend pas y manquent. Ne retient rien.
     *
     * @return `null` s'il ne répond pas, ou si [compte] n'est plus ouvert.
     */
    suspend fun peserSurLeServeur(compte: String, pistes: Collection<String>): Map<String, Long>? = try {
        pistes.distinct().chunked(FICHES_PAR_LECTURE).fold(emptyMap()) { poids, lot ->
            poids + serveur.versions(compte, lot).mapValues { it.value.taille }
        }
    } catch (panne: IOException) {
        Log.w(TAG, "Taille à garder inconnue", panne)
        null
    } catch (refus: RefusDeTelechargement) {
        Log.w(TAG, "Taille à garder inconnue", refus)
        null
    }

    /**
     * Vrai une seule fois, après le premier geste : c'est le moment de demander
     * la permission de notifier (HO19).
     */
    suspend fun notificationsADemander(): Boolean = sousLeVerrou(siImpossible = false) {
        val prete = ouverture.value as? Ouverture.Prete ?: return@sousLeVerrou false
        prete.dao.marquer(MarqueEntity(MarqueEntity.NOTIFICATIONS_DEMANDEES)) >= 0
    }

    /** Les octets de [piste] déjà sur le téléphone. */
    private fun recus(prete: Ouverture.Prete, piste: PisteGardeeEntity): Long {
        // Sa taille se connaît parfois avant sa fiche : rien n'est encore reçu.
        val taille = piste.taille?.takeIf { piste.cle != null } ?: return 0L
        return if (piste.etatLu == EtatDePiste.GARDEE) taille else taille - resteDe(prete, piste).coerceAtMost(taille)
    }

    /** Ce qu'une piste demandée prendra encore, à ce qu'on en sait. */
    private fun PisteGardeeEntity.aVenir(recu: Long): Long =
        if (etatLu == EtatDePiste.EN_ATTENTE || etatLu == EtatDePiste.EN_COURS) (taille ?: 0L) - recu else 0L

    /** Remet en attente une piste en échec : « Réessayer » (HO22). */
    suspend fun reessayer(compte: String, piste: String): SuiteDuGeste =
        sousLeVerrou(siImpossible = SuiteDuGeste.INDISPONIBLE) {
            if (session.designee()?.compte != compte) return@sousLeVerrou SuiteDuGeste.AUTRE_COMPTE
            val prete = ouvrir() ?: return@sousLeVerrou SuiteDuGeste.INDISPONIBLE
            prete.dao.pistesDe(compte, piste).filter { it.etatLu == EtatDePiste.ECHEC }
                .forEach { remettreEnFile(prete, it) }
            arretDeLaFile = null
            replanifier()
            SuiteDuGeste.FAIT
        }

    /** Fait repartir de zéro une piste laissée en échec. Sous [verrou]. */
    private suspend fun remettreEnFile(prete: Ouverture.Prete, ligne: PisteGardeeEntity) {
        prete.dao.modifier(ligne.copy(etat = EtatDePiste.EN_ATTENTE.name, cause = null, essais = 0))
        attendentUnReveil -= ligne.id
        versionsChangees -= ligne.id
    }

    /**
     * Met les téléchargements en pause, ou la lève (HO23). Durable : elle
     * survit à la mort du processus, et ne lève qu'elle-même.
     *
     * @return faux si la base n'a pas voulu l'écrire : rien n'a changé.
     */
    suspend fun mettreEnPause(pause: Boolean): Boolean = commander { it.copy(pause = pause) }

    /** Autorise toujours les données mobiles, ou non (HO15). Voir [mettreEnPause]. */
    suspend fun toujoursSurMobiles(oui: Boolean): Boolean = commander { it.copy(mobilesToujours = oui) }

    /**
     * Change la limite de place, en octets ; `null` pour aucune (HO16). Plus
     * basse que la place prise, elle n'efface rien (HO17). Voir [mettreEnPause].
     */
    suspend fun limiter(octets: Long?): Boolean = commander { it.copy(limite = octets) }

    /** Ce que l'utilisateur a demandé ; `null` tant que la base n'est pas ouverte. */
    val commandes: Commandes? get() = (ouverture.value as? Ouverture.Prete)?.commandes

    /** [commandes], au fil des changements ; celles par défaut tant que rien n'a été gardé. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observerLesCommandes(): Flow<Commandes> =
        ouverture.flatMapLatest { (it as? Ouverture.Prete)?.commandesSuivies ?: flowOf(Commandes()) }

    /**
     * « Continuer sur les données mobiles » : vaut pour [pistes], celles que
     * l'écran a montrées, et pas pour ce qui a été gardé depuis (HO15).
     */
    suspend fun continuerSurMobiles(compte: String, pistes: Collection<String>): SuiteDuGeste =
        sousLeVerrou(siImpossible = SuiteDuGeste.INDISPONIBLE) {
            if (session.designee()?.compte != compte) return@sousLeVerrou SuiteDuGeste.AUTRE_COMPTE
            val prete = ouvrir() ?: return@sousLeVerrou SuiteDuGeste.INDISPONIBLE
            prete.dao.accorderLesMobiles(compte, pistes)
            reveiller()
            SuiteDuGeste.FAIT
        }

    private suspend fun commander(changer: (Commandes) -> Commandes): Boolean = sousLeVerrou(siImpossible = false) {
        val prete = ouvrir() ?: return@sousLeVerrou false
        val voulues = changer(prete.commandes)
        prete.dao.rangerCommandes(voulues.enLignes())
        prete.commandes = voulues
        // Un réveil, et non une simple relecture du droit : un geste mérite un
        // essai de plus.
        reveiller()
        true
    }

    /**
     * Efface tout ce que [compte] garde, en deux temps comme [retirer].
     *
     * S'appelle quand sa session est fermée, sous le verrou de la session au
     * besoin.
     *
     * Revenue sans erreur, les fiches sont parties ; des octets que le disque
     * n'aurait pas voulu effacer partent au démarrage suivant.
     *
     * @throws IOException si la base ne s'ouvre ou ne s'écrit pas : rien n'est
     *   effacé, et l'effacement reste à reprendre.
     */
    override suspend fun effacerLeCompte(compte: String) =
        siElleExiste("Musique gardée non effacée") { oublier(it, it.dao.effacerLeCompte(compte)) }

    // Ce que les relèves apprennent (HO4, HO32)

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) =
        siElleExiste("Playlists gardées non suivies") { it.dao.noterLesListes(compte, listes) }

    override fun journalCommence() = enAvanceSurLeJournal.clear()

    override suspend fun noterLeBout(compte: String) = try {
        siElleExiste("Bout du journal non noté") { it.dao.noterLeBout(compte, enAvanceSurLeJournal.toSet()) }
    } catch (panne: IOException) {
        val _ = Log.w(TAG, "Aucun retrait ne se jugera avant la relève suivante", panne)
    }

    override suspend fun noterLInstantane(compte: String, playlists: Set<String>) =
        siElleExiste("Trou du journal non noté") { it.dao.noterLInstantane(compte, playlists) }

    override suspend fun noterLesPlaylists(compte: String, presentes: Set<String>, disparues: Set<String>) =
        siElleExiste("Playlists disparues non notées") { it.dao.noterLesPlaylists(compte, presentes, disparues) }

    override fun journalReleve(compte: String) = vouloirUnPassage(PassageDuSuivi(compte, tetes = null))

    override fun catalogueReleve(compte: String, tetes: Map<String, Long>) =
        vouloirUnPassage(PassageDuSuivi(compte, tetes))

    /** Deux relèves rapprochées d'un compte ne font qu'un passage, le plus complet des deux. */
    private fun vouloirUnPassage(voulu: PassageDuSuivi) {
        passagesVoulus.update { it + (voulu.compte to voulu.completePar(it[voulu.compte])) }
        sonnerLeSuivi()
    }

    /** Redemande [passage], sans prendre la place d'une relève arrivée depuis. */
    private fun refaireLePassage(passage: PassageDuSuivi) {
        passagesVoulus.update { it + (passage.compte to (it[passage.compte]?.completePar(passage) ?: passage)) }
        sonnerLeSuivi()
    }

    private fun sonnerLeSuivi() {
        demandesDuSuivi.update { it + 1 }
        val _ = sonnetteDuSuivi.trySend(Unit)
    }

    override suspend fun suiviFini(): Boolean =
        combine(demandesDuSuivi, suiviFait) { demandes, fait -> fait.takeIf { it.jusqua >= demandes } }
            .filterNotNull()
            .first()
            .abouti

    /** Fait les passages du suivi, un à la fois, au fil des relèves (HO3). */
    private suspend fun suivre() = sonnetteDuSuivi.receiveAsFlow().collect {
        // Lu avant les passages : une demande arrivée depuis a sa propre sonnerie.
        val jusqua = demandesDuSuivi.value
        val aboutis = passagesVoulus.getAndUpdate { emptyMap() }.values.map { faireLePassage(it) }
        // Un tour sans passage suit celui qui a pris le sien : il en garde l'issue.
        suiviFait.update { avant ->
            SuiviFait(jusqua, abouti = if (aboutis.isEmpty()) avant.abouti else aboutis.all { it })
        }
    }

    /**
     * Un passage refusé, ou en panne, laisse faire ceux des autres comptes.
     *
     * @return faux s'il est tombé en panne, ou n'a pas pu s'écrire, sous un compte toujours ouvert.
     */
    private suspend fun faireLePassage(passage: PassageDuSuivi): Boolean {
        try {
            // Rien de gardé, ou pas lisible : rien ne se demande au serveur.
            if (ouverture.value !is Ouverture.Prete) {
                return !inaccessible || session.designee()?.compte != passage.compte
            }
            val issue = suivi.passer(passage.compte, passage.tetes)
            replanifier()
            if (issue == IssueDuPassage.A_REFAIRE) refaireLePassage(passage)
            return issue != IssueDuPassage.NON_ECRIT || session.designee()?.compte != passage.compte
        } catch (annule: CancellationException) {
            throw annule
        } catch (panne: Exception) {
            // La relève suivante recommence ; d'ici là, tout reste.
            Log.i(TAG, "Suivi sans suite : ${raisonDe(panne)}")
            return session.designee()?.compte != passage.compte
        } finally {
            passages.update { it + 1 }
        }
    }

    /**
     * Fait une écriture du suivi sous [verrou], si le compte qui a lu est
     * toujours celui de la session relue.
     *
     * @return faux si rien n'a été écrit.
     */
    private suspend fun ecrireLeSuivi(compte: String, ecriture: suspend AccesDuSuivi.() -> Unit): Boolean =
        sousLeVerrou(siImpossible = false) {
            val prete = ouverture.value as? Ouverture.Prete ?: return@sousLeVerrou false
            if (!session.restored.value || session.designee()?.compte != compte) return@sousLeVerrou false
            AccesDuSuivi(
                dao = prete.dao,
                magasin = prete.magasin,
                oublier = { lignes -> if (lignes.isNotEmpty()) oublier(prete, lignes) },
                changerDeVersion = { ligne, version -> changerDeVersion(prete, ligne, version) },
                remettreEnFile = { remettreEnFile(prete, it) },
                relueEnAvance = { enAvanceSurLeJournal += it },
            ).ecriture()
            true
        }

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) {
        try {
            siElleExiste("Bibliothèques non suivies") {
                oublier(it, it.dao.garderLesBibliotheques(compte, presentes, noms))
            }
        } catch (panne: IOException) {
            val _ = Log.w(TAG, "Accès retiré non appliqué, à la prochaine liste", panne)
        }
    }

    /**
     * Fait [geste] si quelque chose a déjà été gardé ; sinon ne fait rien, et ne
     * crée rien pour le savoir. Peut passer avant le contrôle du démarrage : il
     * se fait alors ici.
     *
     * @throws IOException si la base ne s'ouvre ou ne s'écrit pas.
     */
    private suspend fun siElleExiste(echec: String, geste: suspend (Ouverture.Prete) -> Unit) {
        val fait = sousLeVerrou(siImpossible = false) {
            if (ouverture.value == Ouverture.EnCours && !dejaUtilise()) return@sousLeVerrou true
            if (ouverture.value == Ouverture.Vide) return@sousLeVerrou true
            val prete = ouvrir() ?: return@sousLeVerrou false
            geste(prete)
            true
        }
        if (!fait) throw IOException(echec)
    }

    /** Les titres retirés avec leur bibliothèque, que l'application n'a pas encore dits à [compte] (HO32). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun retraitsADire(compte: String): Flow<List<RetraitADireEntity>> = ouverture.flatMapLatest { ouverte ->
        (ouverte as? Ouverture.Prete)?.dao?.observerLesRetraits(compte) ?: flowOf(emptyList())
    }.retryWhen { panne, _ ->
        // Comme [observer] : une panne passagère ne fait pas taire la suite.
        if (panne !is SQLiteException) return@retryWhen false
        Log.w(TAG, "Retraits à dire illisibles", panne)
        delay(RELECTURE)
        true
    }

    /** [retrait] est dit. */
    suspend fun retraitDit(retrait: RetraitADireEntity) = sousLeVerrou(siImpossible = Unit) {
        (ouverture.value as? Ouverture.Prete)?.dao?.oublierLeRetrait(retrait.id) ?: Unit
    }

    /**
     * Retente ce qui attend : le réseau est revenu, un travail de fond
     * commence, l'application s'ouvre (HO22). N'attend rien.
     */
    fun reveiller() {
        val _ = nouvelles.trySend(Nouvelle.Reveil())
    }

    /**
     * Le même réveil, mais revient quand la file a été reprise : [activite] en
     * dit alors le résultat. Attend aussi le contrôle du démarrage.
     */
    suspend fun reveillerEtAttendre() = attendreLaFin(Nouvelle::Reveil)

    /** Revient quand [activite] tient compte du droit de cet instant. Ne retente rien. */
    suspend fun faireLePoint() = attendreLaFin(Nouvelle::DroitChange)

    private suspend fun attendreLaFin(nouvelle: (CompletableDeferred<Unit>) -> Nouvelle) {
        val traitee = CompletableDeferred<Unit>()
        nouvelles.send(nouvelle(traitee))
        traitee.await()
    }

    /** Revient quand quelque chose a déjà été gardé, ou l'est : avant, rien n'a à être surveillé. */
    suspend fun attendreUneGarde() {
        val _ = ouverture.first { it is Ouverture.Prete }
    }

    /** Vrai si la musique gardée existe, mais ne s'ouvre pas pour l'instant. */
    val inaccessible: Boolean get() = ouverture.value == Ouverture.Impossible

    /** Les octets reçus des pistes en route, ceux d'avant une reprise compris. */
    suspend fun octetsEnRoute(): Long {
        val gestionnaire = (ouverture.value as? Ouverture.Prete)?.gestionnaire ?: return 0L
        return withContext(principal) {
            gestionnaire.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }.sumOf { it.bytesDownloaded }
        }
    }

    /** La musique gardée de [compte], au fil de ses changements. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observer(compte: String): Flow<EtatHorsLigne> = ouverture.flatMapLatest { ouverte ->
        when (ouverte) {
            Ouverture.EnCours -> flowOf(EtatHorsLigne.Verification)
            Ouverture.Vide -> flowOf(EtatHorsLigne.Pret(emptyList(), emptyList()))
            Ouverture.Impossible -> flowOf(EtatHorsLigne.Indisponible)
            is Ouverture.Prete -> combine(
                ouverte.dao.observerGestes(compte),
                ouverte.dao.observerContenus(compte),
                ouverte.dao.observerPistes(compte),
            ) { gestes, contenus, pistes ->
                val parGeste = contenus.groupBy({ it.gesteId }, { it.pisteId })
                EtatHorsLigne.Pret(gestes.map { GesteGarde(it, parGeste[it.id].orEmpty()) }, pistes)
            }.retryWhen<EtatHorsLigne> { panne, _ ->
                // Une panne passagère ne fige pas l'écran sur sa réponse. Non
                // éprouvé : aucun test ne sait faire échouer une seule lecture.
                if (panne !is SQLiteException) return@retryWhen false
                Log.w(TAG, "Musique gardée illisible", panne)
                emit(EtatHorsLigne.Indisponible)
                delay(RELECTURE)
                true
            }
        }
    }

    /**
     * La copie entière de [piste], si [compte] en garde une ; `null` tant que
     * le contrôle du démarrage n'est pas fini. Ses octets sont dans [cache],
     * sous sa [PisteGardeeEntity.cle].
     */
    suspend fun copieGardee(compte: String, piste: String): PisteGardeeEntity? {
        val prete = ouverture.value as? Ouverture.Prete ?: return null
        return try {
            prete.dao.pistesDe(compte, piste).lastOrNull { it.etatLu == EtatDePiste.GARDEE }
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Copie gardée illisible", panne)
            null
        }
    }

    /**
     * La clé de chaque copie entière de [compte], par piste, au fil des
     * changements. N'émet rien tant que le contrôle du démarrage n'est pas
     * fini : « inconnu » n'est pas « aucune ».
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun copies(compte: String): Flow<Map<String, String>> = ouverture.flatMapLatest { ouverte ->
        when (ouverte) {
            Ouverture.EnCours -> emptyFlow()
            Ouverture.Vide, Ouverture.Impossible -> flowOf(emptyMap())
            is Ouverture.Prete -> ouverte.dao.observerCopies(compte)
                .map { copies -> copies.associate { it.pisteId to it.cle } }
                .retryWhen { panne, _ ->
                    // Rien ne s'annonce : ce qu'on savait vaut mieux que rien.
                    // Non éprouvé, comme dans [observer].
                    if (panne !is SQLiteException) return@retryWhen false
                    Log.w(TAG, "Copies gardées illisibles", panne)
                    delay(RELECTURE)
                    true
                }
        }
    }.distinctUntilChanged()

    /**
     * La lecture n'a pas pu lire la copie [cle] : s'il y manque des octets, elle
     * redevient à télécharger (HO25). Entière, elle est laissée telle quelle,
     * sauf si [contenu] dit que ses octets sont en cause — le même original
     * vient de se lire depuis le serveur. Elle est alors refaite en entier, une
     * seule fois par processus : un téléphone qui ne sait pas la relire la
     * retéléchargerait sinon à chaque écoute. Une copie complétée ne l'est plus
     * non plus : la preuve peut arriver après elle, et viser celle d'avant.
     */
    suspend fun signalerIllisible(cle: String, contenu: Boolean) = sousLeVerrou(siImpossible = Unit) {
        val prete = ouverture.value as? Ouverture.Prete ?: return@sousLeVerrou
        val ligne = prete.dao.pisteParCle(cle)?.takeIf { it.etatLu == EtatDePiste.GARDEE } ?: return@sousLeVerrou
        val taille = ligne.taille ?: return@sousLeVerrou
        val entiere = withContext(Dispatchers.IO) { prete.magasin.estEntiere(cle, taille) }
        if (entiere && (!contenu || cle in refaites)) return@sousLeVerrou
        prete.dao.modifier(
            ligne.copy(
                etat = EtatDePiste.EN_ATTENTE.name,
                cause = RaisonDEchec.COPIE_PERDUE.name,
                accordMobile = false,
            ),
        )
        refaites += cle
        if (entiere) {
            effacerLesOctets(prete, listOf(ligne))
        } else {
            withContext(Dispatchers.IO) { prete.magasin.preparerLaReprise(cle, taille) }
        }
        replanifier()
    }

    /**
     * Ce que le téléphone sait des paroles de [piste] ; `null` s'il n'en sait
     * rien. Attend un peu le contrôle du démarrage : le serveur, demandé à la
     * place, ne répond pas hors ligne.
     */
    suspend fun paroles(compte: String, piste: String): ParolesGardees? {
        val prete = withTimeoutOrNull(ATTENTE_DU_CONTROLE) {
            ouverture.first { it != Ouverture.EnCours }
        } as? Ouverture.Prete ?: return null
        return try {
            prete.complements.paroles(compte, piste)
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Paroles gardées illisibles", panne)
            null
        }
    }

    /**
     * Le fichier de la pochette [empreinte], si [compte] la garde. Lit le
     * disque, et n'attend rien d'autre : pas même le contrôle du démarrage.
     */
    fun pochette(compte: String, empreinte: String): File? = pochettes.fichier(compte, empreinte)

    /** Les octets gardés ; `null` tant que le contrôle du démarrage n'est pas fini. */
    val cache: Cache? get() = (ouverture.value as? Ouverture.Prete)?.magasin?.cache

    // La vie du moteur

    /**
     * Contrôle ce qui est gardé, puis suit les téléchargements, la session et
     * le droit de partir, pour la vie du processus. Si rien n'a jamais été
     * gardé, rien ne s'ouvre et rien ne se crée.
     */
    suspend fun tourner() = coroutineScope {
        sousLeVerrou(siImpossible = Unit) { demarrer() }
        launch {
            session.session.map { session.designee() }.distinctUntilChanged().collect { reveiller() }
        }
        launch { droit.changements.collect { nouvelles.trySend(Nouvelle.DroitChange()) } }
        launch { suivre() }
        for (nouvelle in nouvelles) {
            val traitee = sousLeVerrou(siImpossible = false) {
                traiter(nouvelle, portee = this@coroutineScope)
                true
            }
            // La base n'a rien voulu dire : une file crue en cours tiendrait le
            // service debout pour rien. On la reprendra plus tard. Non éprouvé.
            if (!traitee) _activite.update { it.copy(enCours = false, suite = it.suite ?: Suite(surMobiles = false)) }
            val _ = nouvelle.traitee?.complete(Unit)
        }
    }

    private suspend fun demarrer() {
        if (ouverture.value != Ouverture.EnCours) return
        if (dejaUtilise()) {
            val _ = ouvrir()
        } else {
            ouverture.value = Ouverture.Vide
        }
    }

    private suspend fun dejaUtilise(): Boolean = withContext(Dispatchers.IO) {
        context.getDatabasePath(HorsLigneDatabase.NAME).exists() || MagasinHorsLigne.dossier(context).exists()
    }

    /**
     * Le magasin et la base, contrôlés ; `null` s'ils ne s'ouvrent pas. Un
     * échec se retente au prochain appel : le disque a pu se libérer.
     */
    private suspend fun ouvrir(): Ouverture.Prete? {
        (ouverture.value as? Ouverture.Prete)?.let { return it }
        // Commencée, l'ouverture va au bout : annulée au milieu, elle
        // laisserait un cache ouvert que plus personne ne tient, et le dossier
        // refuserait de s'ouvrir jusqu'à la mort du processus.
        return withContext(NonCancellable + Dispatchers.IO) {
            val base = HorsLigneDatabase.build(context)
            var magasin: MagasinHorsLigne? = null
            try {
                // La base d'abord : si elle ne s'ouvre pas, le cache n'a pas à l'être.
                val _ = base.horsLigneDao().marquee(MarqueEntity.RECONSTRUCTION_FINIE)
                magasin = MagasinHorsLigne.ouvrir(context)
                Reconciliation(base.horsLigneDao(), magasin).faire()
                Ouverture.Prete(base, magasin, pochettes).also {
                    it.commandes = Commandes.lire(it.dao.commandes())
                    // Sans pochette ni paroles, la musique contrôlée se joue.
                    sansArreter("Pochettes et paroles non contrôlées") { it.complements.reconcilier() }
                }
            } catch (panne: Exception) {
                Log.w(TAG, "Musique gardée non ouverte, rien n'est effacé", panne)
                magasin?.fermer()
                base.close()
                null
            }.also { ouverture.value = it ?: Ouverture.Impossible }
        }
    }

    private suspend fun traiter(nouvelle: Nouvelle, portee: CoroutineScope) {
        if (nouvelle is Nouvelle.Fiches) lectureEnRoute = false
        if (nouvelle is Nouvelle.Complement) complementEnRoute = false
        val prete = when (ouverture.value) {
            Ouverture.Vide, Ouverture.EnCours -> return
            else -> ouvrir() ?: return
        }
        when (nouvelle) {
            is Nouvelle.DroitChange -> Unit
            is Nouvelle.Reveil -> reprendreLaFile(prete)
            Nouvelle.PlaceLiberee -> {
                effacements.update { it + 1 }
                // Faute de place, la file attendait un réveil : en voilà un (HO17).
                if (arretDeLaFile == RaisonDEchec.STOCKAGE) reprendreLaFile(prete)
            }
            Nouvelle.CopiesQuittees -> effacerLesQuittees(prete)
            is Nouvelle.Fini -> finir(prete, nouvelle)
            is Nouvelle.Fiches -> ranger(prete, nouvelle)
            is Nouvelle.Complement -> ranger(prete, nouvelle)
        }
        planifier(prete, portee)
    }

    private suspend fun reprendreLaFile(prete: Ouverture.Prete) {
        // Avant de rouvrir la file : un échec d'avant ce réveil ne doit pas
        // l'arrêter de nouveau.
        val aRejouer = finsARejouer.toList()
        finsARejouer.clear()
        aRejouer.forEach { finir(prete, it) }
        attendentUnReveil.clear()
        versionsChangees.clear()
        remisesDuReveil.clear()
        arretDeLaFile = null
        prete.complements.reveiller()
        reveils++
    }

    // La file

    /** Laisse [tourner] reprendre la file : le geste qui l'appelle est écrit, et n'attend pas Media3. */
    private fun replanifier() {
        val _ = nouvelles.trySend(Nouvelle.DroitChange())
    }

    /**
     * Arrête ce qui a perdu son droit, puis remet à Media3 les premières pistes
     * de la file qui l'ont, dans la limite de [ENSEMBLE].
     */
    private suspend fun planifier(prete: Ouverture.Prete, portee: CoroutineScope) {
        val compte = session.designee()?.compte
        val enCours = prete.dao.enCours().map { it to resteDe(prete, it) }
        // La place se lit après ce qui reste : un morceau fini entre les deux
        // compte alors deux fois plutôt qu'aucune.
        var etat = EtatDuMoteur(compte, prete.commandes, mesurerLaPlace(prete))
        val gardees = mutableListOf<PisteGardeeEntity>()
        var refus: SQLiteException? = null
        for ((piste, reste) in enCours) {
            val arretee = piste.id in arreteesSansLeDire
            if (!arretee && piste.compte == compte && droit.causes(piste, reste, etat).isEmpty()) {
                etat = etat.reserver(reste)
                gardees += piste
            } else {
                // La base qui refuse pour l'une ne laisse pas l'autre continuer.
                try {
                    suspendre(prete, piste)
                } catch (panne: SQLiteException) {
                    refus = refus ?: panne
                }
            }
        }
        refus?.let { throw it }
        if (compte != null && arretDeLaFile == null) {
            val places = ENSEMBLE - gardees.size
            if (places > 0) etat = remplir(prete, compte, etat, places, portee)
            demanderUnComplement(prete, compte, etat, portee)
        }
        publier(prete, compte, etat)
    }

    /** @return [etat], moins la place des pistes remises. */
    private suspend fun remplir(
        prete: Ouverture.Prete,
        compte: String,
        etat: EtatDuMoteur,
        places: Int,
        portee: CoroutineScope,
    ): EtatDuMoteur {
        var libres = places
        var restant = etat
        val partantes = partantes(prete, compte, etat)
        for (piste in partantes) {
            val reste = resteDe(prete, piste)
            // À la limite on s'arrête (HO17) : une piste plus courte, plus
            // loin, ne passe pas devant celle qui ne tient plus.
            val part = libres > 0 && droit.causes(piste, reste, restant).isEmpty()
            // L'ordre des gestes tient : on attend sa fiche plutôt que de
            // laisser passer les suivantes.
            if (part && piste.cle == null) {
                demanderLesFiches(compte, etat.commandes, partantes.filter { it.cle == null }, portee)
            }
            if (!part || piste.cle == null) break
            if (remettre(prete, piste)) {
                libres--
                restant = restant.reserver(reste)
            }
        }
        return restant
    }

    /**
     * Les premières pistes de la file qui peuvent partir, dans l'ordre, si la
     * place y est : elle se juge ensuite, piste après piste. Autant qu'une
     * lecture de fiches en admet : celles qui en manquent se lisent ensemble.
     */
    private suspend fun partantes(
        prete: Ouverture.Prete,
        compte: String,
        etat: EtatDuMoteur,
    ): List<PisteGardeeEntity> {
        val partantes = mutableListOf<PisteGardeeEntity>()
        var rang = 0
        do {
            val page = prete.dao.enAttente(compte, PAGE, rang)
            partantes += page.filter {
                it.id !in attendentUnReveil && (droit.causes(it, AU_MOINS, etat) - CauseDAttente.DE_PLACE).isEmpty()
            }
            rang += PAGE
        } while (page.size == PAGE && partantes.size < FICHES_PAR_LECTURE)
        return partantes.take(FICHES_PAR_LECTURE)
    }

    /** Les octets qui manquent à [piste] ; [AU_MOINS] quand on ne sait pas encore sa taille. */
    private fun resteDe(prete: Ouverture.Prete, piste: PisteGardeeEntity): Long {
        val cle = piste.cle
        val taille = piste.taille
        return if (cle == null || taille == null) AU_MOINS else prete.magasin.reste(cle, taille)
    }

    /**
     * La place prise, morceaux et pochettes de tous les comptes compris, sans
     * relire les dossiers : le cache et les pochettes tiennent leur total.
     */
    private suspend fun mesurerLaPlace(prete: Ouverture.Prete) = Place(
        prise = prete.magasin.cache.cacheSpace + pochettes.octetsPris,
        libre = libres(),
    )

    /** Mesuré au-dessus du dossier de la musique, qui n'existe pas avant la première garde. */
    private suspend fun libres(): Long =
        withContext(Dispatchers.IO) { octetsLibres(MagasinHorsLigne.dossier(context).parentFile ?: context.filesDir) }

    /** Dit dans [activite] où on en est, une fois la file servie. */
    private suspend fun publier(prete: Ouverture.Prete, compte: String?, etat: EtatDuMoteur) {
        if (compte == null) {
            _activite.value = Activite()
            return
        }
        val enRoute = prete.dao.enCours().filter { it.compte == compte }
        val attente = prete.dao.resumeDeLAttente(compte)
        if (serie.compte != compte || (enRoute.isEmpty() && attente.nombre == 0)) serie = Serie(compte)
        val premiere = prete.dao.enAttente(compte, nombre = 1, rang = 0).firstOrNull()
        val causes = premiere?.let { droit.causes(it, resteDe(prete, it), etat) }.orEmpty()
        val suite = suiteDe(
            commandes = etat.commandes,
            accordees = attente.accordees + enRoute.count { it.accordMobile } +
                prete.dao.complementsAccordes(compte),
            reste = enRoute.isNotEmpty() ||
                // La limite attend un geste ; réveiller la file n'y changerait rien.
                (premiere != null && CauseDAttente.LIMITE !in causes) ||
                prete.complements.enAttente(compte),
        )
        _activite.value = Activite(
            enCours = enRoute.isNotEmpty() || ((lectureEnRoute || complementEnRoute) && suite != null),
            finies = serie.pistes,
            total = serie.pistes + enRoute.size + attente.nombre,
            octetsFinis = serie.octets,
            octetsTotal = (serie.octets + attente.octets + enRoute.sumOf { it.taille ?: 0L })
                .takeIf { attente.sansTaille == 0 },
            causes = causes,
            suite = suite,
        )
    }

    /** @return faux si la ligne ne dit pas de quoi la demander : elle n'est pas partie. */
    private suspend fun remettre(prete: Ouverture.Prete, piste: PisteGardeeEntity): Boolean {
        val remise = UUID.randomUUID().toString()
        val demande = piste.demande(remise)
        if (demande == null) {
            noter(prete, piste, RaisonDEchec.INATTENDUE)
            return false
        }
        // La base d'abord : tuée entre les deux, l'application retrouve une
        // piste en cours que Media3 ne connaît pas, et la remet en attente.
        prete.dao.modifier(piste.copy(etat = EtatDePiste.EN_COURS.name, cause = null, remise = remise))
        remisesDuReveil += remise
        val gestionnaire = gestionnaire(prete)
        withContext(principal) { gestionnaire.addDownload(demande.pourMedia3()) }
        return true
    }

    /**
     * Media3 s'arrête même si la base refuse d'écrire : le transfert n'en a
     * plus le droit. Le prochain passage reprendra la ligne.
     */
    private suspend fun suspendre(prete: Ouverture.Prete, piste: PisteGardeeEntity) {
        arreteesSansLeDire += piste.id
        try {
            prete.dao.modifier(piste.copy(etat = EtatDePiste.EN_ATTENTE.name))
            arreteesSansLeDire -= piste.id
        } finally {
            val cle = piste.cle
            val gestionnaire = prete.gestionnaire
            if (cle != null && gestionnaire != null) {
                withContext(principal) { gestionnaire.setStopReason(cle, MagasinHorsLigne.ARRETEE) }
            }
        }
    }

    /**
     * Lit les fiches de [demandees], hors du verrou : un geste ou un retrait
     * n'attend pas le serveur. La réponse revient par [nouvelles]. Si le réseau
     * vient de changer, son annonce fera redemander.
     */
    private fun demanderLesFiches(
        compte: String,
        commandes: Commandes,
        demandees: List<PisteGardeeEntity>,
        portee: CoroutineScope,
    ) {
        if (lectureEnRoute) return
        val reseau = droit.reseau()
        val lignes = demandees.filter { reseauPermis(it, commandes, reseau) }.ifEmpty { return }
        lectureEnRoute = true
        val reveil = reveils
        portee.launch {
            val reponse = try {
                val versions = serveur.versions(compte, lignes.map { it.pisteId }.distinct())
                Nouvelle.Fiches(lignes, versions, panne = null, reveil)
            } catch (annule: CancellationException) {
                throw annule
            } catch (panne: Exception) {
                Nouvelle.Fiches(lignes, emptyMap(), raisonDe(panne), reveil)
            }
            nouvelles.send(reponse)
        }
    }

    /**
     * Une ligne relue ici a pu être retirée, ou servie, pendant la lecture. Et
     * une panne d'avant le dernier réveil ne dit plus rien : le réseau est
     * revenu depuis, ou un autre compte s'est ouvert. La file la redemande.
     */
    private suspend fun ranger(prete: Ouverture.Prete, fiches: Nouvelle.Fiches) {
        if (fiches.panne != null && fiches.reveil != reveils) return
        for (lue in fiches.lignes) {
            val ligne = prete.dao.piste(lue.id)?.takeIf { it.cle == null } ?: continue
            val version = fiches.versions[ligne.pisteId]
            when {
                version == null -> noter(prete, ligne, fiches.panne ?: RaisonDEchec.INTROUVABLE)
                dejaPortee(prete, ligne, version) -> oublierLaDoublure(prete, ligne)
                else -> prete.dao.modifier(ligne.avec(version).copy(cause = null))
            }
        }
    }

    // Les pochettes et les paroles

    /**
     * Demande la prochaine pochette ou les prochaines paroles d'une piste déjà
     * gardée, hors du verrou. Leurs pannes ne regardent pas la musique : la
     * file continue.
     */
    private suspend fun demanderUnComplement(
        prete: Ouverture.Prete,
        compte: String,
        etat: EtatDuMoteur,
        portee: CoroutineScope,
    ) {
        if (complementEnRoute) return
        val reseau = droit.reseau()
        val demande = prete.complements.prochain(compte) {
            droit.causes(it, reste = 0L, etat).isEmpty() && reseauPermis(it, etat.commandes, reseau)
        } ?: return
        // La recherche a lu la base : si le réseau a changé depuis, son annonce fera redemander.
        if (droit.reseau() != reseau) return
        complementEnRoute = true
        val reveil = reveils
        portee.launch {
            val reponse = try {
                val recu = when (demande.sorte) {
                    SorteDeComplement.POCHETTE ->
                        serveur.pochette(compte, demande.cible)?.let(ComplementRecu::Pochette)
                    SorteDeComplement.PAROLES ->
                        serveur.paroles(compte, demande.cible)?.let(ComplementRecu::Paroles)
                }
                Nouvelle.Complement(demande, recu ?: ComplementRecu.Aucun, panne = null, reveil)
            } catch (annule: CancellationException) {
                throw annule
            } catch (panne: Exception) {
                Nouvelle.Complement(demande, recu = null, raisonDe(panne), reveil)
            }
            nouvelles.send(reponse)
        }
    }

    /** Une panne d'avant le dernier réveil ne dit plus rien, comme pour les fiches. */
    private suspend fun ranger(prete: Ouverture.Prete, complement: Nouvelle.Complement) {
        if (complement.recu != null) {
            prete.complements.ranger(complement.demande, complement.recu)
        } else if (complement.panne != null && complement.reveil == reveils) {
            prete.complements.echouer(complement.demande, complement.panne)
        }
    }

    // Les fins de téléchargement

    /** Note une fin, ou la garde pour le prochain réveil si la base refuse d'écrire. */
    private suspend fun finir(prete: Ouverture.Prete, fin: Nouvelle.Fini) = try {
        noterLaFin(prete, fin)
    } catch (panne: SQLiteException) {
        Log.w(TAG, "Fin de téléchargement non notée, à rejouer", panne)
        finsARejouer += fin
    }

    private suspend fun noterLaFin(prete: Ouverture.Prete, fin: Nouvelle.Fini) {
        // Absente : retirée pendant le téléchargement ou son contrôle. D'une
        // autre remise : retirée puis gardée de nouveau, ou déjà relancée.
        val ligne = prete.dao.pisteParCle(fin.cle)?.takeIf { it.remise == fin.remise } ?: return
        if (fin.reussi) {
            controler(prete, ligne)
        } else if (ligne.etatLu == EtatDePiste.EN_COURS) {
            val refus = fin.echec as? RefusDeTelechargement
            if (refus?.version != null) {
                changerDeVersion(prete, ligne, refus.version)
            } else if (refus?.raison == RaisonDEchec.COPIE_INCOMPLETE) {
                refaire(prete, ligne)
            } else {
                val raison = raisonDe(fin.echec)
                // Une coupure si brève que son retour ne s'annoncera pas.
                val revenu = raison == RaisonDEchec.RESEAU_NON_PERMIS &&
                    reseauPermis(ligne, prete.commandes, droit.reseau())
                noter(prete, ligne, raison, perime = revenu || fin.remise !in remisesDuReveil)
            }
        }
    }

    /** « Gardée » ne se dit qu'une fois la taille contrôlée (HO10). */
    private suspend fun controler(prete: Ouverture.Prete, ligne: PisteGardeeEntity) {
        val entiere = withContext(Dispatchers.IO) {
            val cle = ligne.cle
            val taille = ligne.taille
            cle != null && taille != null && prete.magasin.estEntiere(cle, taille)
        }
        if (entiere) {
            // Remplacée, l'ancienne copie s'efface, ou attend que le lecteur la quitte (HO33).
            val remplacees = prete.dao.remplacer(
                ligne.copy(etat = EtatDePiste.GARDEE.name, cause = null, essais = 0),
            )
            if (remplacees.isNotEmpty()) oublier(prete, remplacees)
            if (serie.compte == ligne.compte) serie = serie.plus(ligne.taille ?: 0L)
        } else {
            refaire(prete, ligne)
        }
    }

    /**
     * Efface une copie qui n'a pas la taille annoncée, et relit la fiche avant
     * l'essai suivant : c'est peut-être cette taille qui était fausse. L'accord
     * sur les données mobiles tombe : il valait pour un volume déjà reçu (HO15).
     */
    private suspend fun refaire(prete: Ouverture.Prete, ligne: PisteGardeeEntity) {
        effacerLesOctets(prete, listOf(ligne))
        // L'empreinte dit quel fichier n'arrive pas entier : un autre repartira de zéro (HO33).
        val aRelire = ligne.copy(taille = null, cle = null, accordMobile = false)
        noter(prete, aRelire, RaisonDEchec.COPIE_INCOMPLETE, perime = ligne.remise !in remisesDuReveil)
    }

    /**
     * Le fichier a changé sur le serveur : son début déjà reçu s'efface, et la
     * piste repart sous sa nouvelle clé (HO24). Une seule fois par réveil : un
     * serveur qui change d'avis à chaque réponse ne la fait pas tourner sans
     * fin. L'accord sur les données mobiles tombe, comme dans [refaire].
     */
    private suspend fun changerDeVersion(prete: Ouverture.Prete, ligne: PisteGardeeEntity, version: VersionDuServeur) {
        if (dejaPortee(prete, ligne, version)) {
            oublierLaDoublure(prete, ligne)
            return
        }
        prete.dao.modifier(
            ligne.avec(version).copy(
                etat = EtatDePiste.EN_ATTENTE.name,
                cause = RaisonDEchec.VERSION_CHANGEE.name,
                remise = null,
                accordMobile = false,
            ),
        )
        effacerLesOctets(prete, listOf(ligne))
        if (!versionsChangees.add(ligne.id)) attendentUnReveil += ligne.id
    }

    /**
     * Vrai si une autre ligne de la piste a déjà cette version : l'ancienne
     * copie et la nouvelle ont chacune la leur, et l'une a rejoint l'autre (HO33).
     */
    private suspend fun dejaPortee(
        prete: Ouverture.Prete,
        ligne: PisteGardeeEntity,
        version: VersionDuServeur,
    ): Boolean = ligne.avec(version).cle?.let { prete.dao.pisteParCle(it) }?.let { it.id != ligne.id } == true

    private suspend fun oublierLaDoublure(prete: Ouverture.Prete, ligne: PisteGardeeEntity) {
        prete.dao.retirerPistes(listOf(ligne))
        oublier(prete, listOf(ligne))
    }

    /**
     * Garde la cause d'un échec, et décide s'il y aura un autre essai (HO22).
     * Il attend le prochain réveil, sauf s'il est [perime] : parti avant le
     * dernier.
     */
    private suspend fun noter(
        prete: Ouverture.Prete,
        ligne: PisteGardeeEntity,
        raison: RaisonDEchec,
        perime: Boolean = false,
    ) {
        val essais = if (raison.comptee) ligne.essais + 1 else ligne.essais
        val etat = if (raison.comptee && essais >= RaisonDEchec.ESSAIS_AU_PLUS) {
            EtatDePiste.ECHEC
        } else {
            EtatDePiste.EN_ATTENTE
        }
        // En échec, elle n'attend plus : l'accord qui valait pour elle tombe (HO15).
        val accord = ligne.accordMobile && etat == EtatDePiste.EN_ATTENTE
        prete.dao.modifier(
            ligne.copy(etat = etat.name, cause = raison.name, essais = essais, accordMobile = accord),
        )
        if (perime) return
        attendentUnReveil += ligne.id
        if (raison.arreteLaFile) arretDeLaFile = raison
    }

    // Les octets

    /**
     * Les lignes sont déjà parties de la base : si leurs octets ne s'effacent
     * pas, le geste est fait quand même, et le démarrage suivant les efface.
     * La musique d'abord : ses fiches parties, rien d'autre ne l'effacerait
     * avant. Les pochettes et les paroles se nettoient aussi au démarrage.
     *
     * La file se relit ensuite : de la place s'est libérée, ou une piste en
     * cours n'est plus demandée.
     */
    private suspend fun oublier(prete: Ouverture.Prete, lignes: List<PisteGardeeEntity>) {
        lignes.forEach {
            attendentUnReveil -= it.id
            versionsChangees -= it.id
        }
        try {
            effacerSaufTenues(prete, lignes.mapNotNull { it.cle })
        } catch (panne: IOException) {
            Log.w(TAG, "Octets non effacés, laissés au prochain démarrage", panne)
        }
        sansArreter("Pochettes et paroles non effacées, laissées au prochain démarrage") {
            prete.complements.nettoyer()
        }
        replanifier()
    }

    /** Gardée de nouveau entre-temps, une copie reste : elle est déjà là. */
    private suspend fun effacerLesQuittees(prete: Ouverture.Prete) {
        val quittees = aEffacer - tenues
        aEffacer -= quittees
        val perdues = quittees.filter { prete.dao.pisteParCle(it) == null }
        sansArreter("Octets quittés non effacés, laissés au prochain démarrage") { effacerSaufTenues(prete, perdues) }
    }

    /**
     * Efface [cles], sauf ce que tient le lecteur, qui attend qu'il le quitte.
     * Le tri se fait sur sa boucle, d'où vient [tenir] : il n'a pas pu reprendre
     * une copie entre le tri et la demande à Media3. L'annonce d'une copie
     * quittée depuis se traite après, sous [verrou].
     */
    private suspend fun effacerSaufTenues(prete: Ouverture.Prete, cles: List<String>) {
        val gestionnaire = prete.gestionnaire
        val (jouees, libres) = withContext(principal) {
            cles.partition { it in tenues }.also { (_, libres) ->
                if (gestionnaire != null) libres.forEach(gestionnaire::removeDownload)
            }
        }
        aEffacer += jouees
        if (gestionnaire == null) withContext(Dispatchers.IO) { libres.forEach(prete.magasin::effacer) }
        effacements.update { it + 1 }
    }

    /** Fait [geste] ; si la base ou le disque refuse, le journalise et continue. */
    private suspend fun sansArreter(message: String, geste: suspend () -> Unit) = try {
        geste()
    } catch (panne: SQLiteException) {
        Log.w(TAG, message, panne)
    } catch (panne: IOException) {
        Log.w(TAG, message, panne)
    }

    /**
     * Efface les octets de [lignes]. Media3 s'en charge s'il tourne : lui seul
     * sait arrêter d'abord un téléchargement en cours.
     */
    private suspend fun effacerLesOctets(prete: Ouverture.Prete, lignes: List<PisteGardeeEntity>) {
        val cles = lignes.mapNotNull { it.cle }
        val gestionnaire = prete.gestionnaire
        if (gestionnaire == null) {
            withContext(Dispatchers.IO) { cles.forEach(prete.magasin::effacer) }
        } else {
            withContext(principal) { cles.forEach(gestionnaire::removeDownload) }
        }
        effacements.update { it + 1 }
    }

    /**
     * Le `DownloadManager`, créé à la première remise.
     *
     * Il reprend de lui-même ce que le processus précédent n'a pas fini. Or
     * c'est [droit] qui décide, piste par piste : tout est donc arrêté avant
     * d'être mis en route, et chaque remise lève l'arrêt de la sienne.
     */
    private suspend fun gestionnaire(prete: Ouverture.Prete): DownloadManager = prete.gestionnaire
        ?: withContext(principal + NonCancellable) {
            DownloadManager(
                context,
                prete.magasin.index,
                DefaultDownloaderFactory(copieur(prete), Runnable::run),
            ).apply {
                maxParallelDownloads = ENSEMBLE
                minRetryCount = relances
                // [droit] juge seul du réseau. Un second juge, Media3, garderait
                // « en file » ce que le nôtre tient pour parti, et le service
                // attendrait avec lui.
                requirements = Requirements(0)
                addListener(Ecouteur())
                setStopReason(/* id = */ null, MagasinHorsLigne.ARRETEE)
                resumeDownloads()
                prete.gestionnaire = this
            }
        }

    private fun copieur(prete: Ouverture.Prete): CacheDataSource.Factory {
        val reseau = DefaultHttpDataSource.Factory()
        return CacheDataSource.Factory()
            .setCache(prete.magasin.cache)
            .setUpstreamDataSourceFactory(
                DataSource.Factory {
                    SourceDesTelechargements(prete.dao, serveur, reseau.createDataSource()) { piste ->
                        reseauPermis(piste, prete.commandes, droit.reseau())
                    }
                },
            )
    }

    /** Sur le fil principal : ne fait que transmettre, [tourner] agit. */
    private inner class Ecouteur : DownloadManager.Listener {
        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?,
        ) {
            if (!download.isTerminalState) return
            val _ = nouvelles.trySend(
                Nouvelle.Fini(
                    cle = download.request.id,
                    remise = DemandeDeTelechargement.lire(download.request.data)?.remise,
                    reussi = download.state == Download.STATE_COMPLETED,
                    echec = finalException,
                ),
            )
        }

        override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
            val _ = nouvelles.trySend(Nouvelle.PlaceLiberee)
        }
    }

    /** Les pistes gardées d'affilée pour [compte], sans que sa file se soit vidée. */
    private data class Serie(val compte: String?, val pistes: Int = 0, val octets: Long = 0L) {
        fun plus(taille: Long) = copy(pistes = pistes + 1, octets = octets + taille)
    }

    /**
     * Fait [bloc] sous [verrou]. Une panne, du disque d'abord, ne fait tomber ni
     * l'application ni la boucle : [bloc] rend [siImpossible], et le prochain
     * réveil reprend.
     *
     * Commencé, [bloc] ne s'annule plus : un écran quitté entre l'écriture d'un
     * retrait et l'arrêt du téléchargement le laisserait aller au bout.
     */
    private suspend fun <T> sousLeVerrou(siImpossible: T, bloc: suspend () -> T): T = verrou.withLock {
        withContext(NonCancellable) {
            try {
                bloc()
            } catch (annule: CancellationException) {
                throw annule
            } catch (panne: Exception) {
                Log.w(TAG, "Musique gardée non lue ou non écrite", panne)
                siImpossible
            }
        }
    }

    /**
     * Rend ce que le moteur tient : un test qui rouvre les mêmes fichiers
     * remplace ainsi la mort du processus. L'application ne l'appelle pas.
     */
    @VisibleForTesting
    internal suspend fun fermer() = verrou.withLock {
        val prete = ouverture.value as? Ouverture.Prete ?: return@withLock
        prete.gestionnaire?.let { withContext(principal) { it.release() } }
        withContext(Dispatchers.IO) {
            prete.magasin.fermer()
            prete.base.close()
        }
        ouverture.value = Ouverture.EnCours
    }

    private companion object {
        const val TAG = "MoteurHorsLigne"

        /** HO18. */
        const val ENSEMBLE = 2

        const val PAGE = 100

        /** Ce que demande au moins une piste dont la taille n'est pas encore lue. */
        const val AU_MOINS = 1L

        /** Au-delà, les paroles se demandent au serveur. */
        val ATTENTE_DU_CONTROLE = 3.seconds

        /** L'attente avant de relire la base pour un écran. */
        val RELECTURE = 5.seconds

        /** Le plus que `catalog/lookup` accepte d'un coup. */
        const val FICHES_PAR_LECTURE = 500
    }
}
