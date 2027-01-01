package app.waveflow.data.remote

import android.util.Log
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Une adresse de serveur et un jeton d'accès **de la même session**.
 *
 * Les deux ne valent qu'ensemble : un jeton n'a de sens que pour le serveur qui
 * l'a émis, et l'envoyer ailleurs reviendrait à le confier à un tiers. Les lire
 * en deux temps laisserait la session changer entre les deux — d'où cette
 * paire, rendue en une seule prise du verrou.
 */
data class AuthorizedCall(
    val serverUrl: String,
    val accessToken: String,
    val username: String,
    /** L'appareil de la session, pour l'accusé de synchronisation (D13). */
    val deviceId: String = "",
) {
    /** Le compte de cette session ; voir [cleDuCompte]. */
    val compte: String get() = cleDuCompte(serverUrl, username)
}

/**
 * Une session ouverte, désignée sans ses jetons : son [compte] ([cleDuCompte])
 * et le nombre d'[ouvertures] du compte quand elle l'était
 * ([ServerSessionRepository.ouvertures]). Un jeton renouvelé la laisse la
 * même ; une reconnexion, même au même compte, en fait une autre.
 */
data class SessionDesignee(val compte: String, val ouvertures: Int)

/**
 * La clé d'un compte : l'adresse du serveur, puis l'utilisateur.
 *
 * L'adresse est prise sous la forme où partent les requêtes
 * ([ServerHttp.parseBase]) : `https://musique.test/` et `https://musique.test`
 * sont le même serveur, et donc le même compte. Le schéma, le port et le
 * chemin restent : deux serveurs qui en diffèrent sont deux comptes.
 *
 * Une adresse ne contient pas « # » une fois normalisée : deux comptes
 * différents ne donnent jamais la même clé. Ce qui se range par compte — la
 * suggestion du jour, les écoutes à envoyer — prend cette clé-ci.
 */
internal fun cleDuCompte(serverUrl: String, username: String): String = "${adresseDuCompte(serverUrl)}#$username"

/**
 * [compte] haché, pour les clés des deux caches et le marqueur des pistes : il
 * contient l'adresse du serveur, et Media3 écrit clés et marqueurs dans le
 * journal (HO9 et HO35 de `docs/hors-ligne.md`).
 */
internal fun compteHache(compte: String): String = hacher(compte)

/** [texte] en SHA-256, en hexadécimal : de quoi en faire une clé ou un nom de fichier. */
internal fun hacher(texte: String): String =
    MessageDigest.getInstance("SHA-256").digest(texte.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

/**
 * Une clé de compte relue du disque, sous la forme que [cleDuCompte] lui
 * donne aujourd'hui. Une clé écrite avant que l'adresse n'y soit normalisée
 * (`https://musique.test/#alice`) désigne le même compte que la clé d'à
 * présent (`https://musique.test#alice`) ; une clé déjà normalisée revient
 * telle quelle, son adresse ne contenant pas « # ».
 */
internal fun cleDuCompteRelue(cle: String): String =
    if ('#' in cle) cleDuCompte(cle.substringBefore('#'), cle.substringAfter('#')) else cle

/**
 * [serverUrl] telle que [ServerHttp.parseBase] la lit, sans fragment ni « / »
 * final. Une adresse que [ServerHttp.parseBase] refuse n'a pu ouvrir de
 * session : elle reste telle quelle.
 */
internal fun adresseDuCompte(serverUrl: String): String = try {
    ServerHttp.parseBase(serverUrl).newBuilder().fragment(null).build().toString().trimEnd('/')
} catch (_: ServerException) {
    serverUrl
}

/**
 * La session serveur, et les seuls chemins qui la font changer.
 *
 * Porté au niveau application : les jetons ne survivraient pas à la recréation
 * d'un ViewModel, et plusieurs appelants devront s'en servir dès que le
 * catalogue distant arrivera.
 *
 * @param now horloge injectée — l'échéance du jeton se calcule ici, et un test
 *   doit pouvoir la franchir sans attendre.
 */
@Suppress("TooManyFunctions") // Une fonction par geste sur la session, toutes sous le même verrou.
class ServerSessionRepository(
    private val api: ServerApi,
    private val store: SessionStore,
    private val deviceName: String,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val _session = MutableStateFlow<ServerSession>(ServerSession.Disconnected)
    val session: StateFlow<ServerSession> = _session.asStateFlow()

    /**
     * Vrai dès que [session] dit ce que sait le disque : la session persistée
     * est relue ([restore]), ou une autre a été écrite depuis.
     *
     * Avant, [session] vaut [ServerSession.Disconnected] sans que ce soit vrai :
     * au démarrage, la relecture tourne en fond pendant que les premiers
     * écrans se composent. Ce drapeau leur permet d'attendre au lieu de
     * conclure trop tôt à une session fermée.
     */
    private val _restored = MutableStateFlow(false)
    val restored: StateFlow<Boolean> = _restored.asStateFlow()

    /**
     * Sérialise tout ce qui touche aux jetons.
     *
     * Le serveur invalide le jeton de rafraîchissement dès qu'il en émet un
     * nouveau. Deux renouvellements concurrents partiraient du même jeton :
     * le second serait refusé, et la session tomberait alors qu'elle était
     * valide. Un seul à la fois, donc.
     */
    private val mutex = Mutex()

    /** Les ouvertures de chaque compte depuis le démarrage ([ouvertures]). */
    private val ouverturesDesComptes = ConcurrentHashMap<String, Int>()

    /**
     * Le nombre de fois que [compte] a été ouvert par [connect] depuis le
     * démarrage : une demande faite pendant qu'il était fermé, qui le lit,
     * sait ensuite s'il a été rouvert depuis (`docs/donnees-personnelles.md`,
     * D8 bis).
     */
    fun ouvertures(compte: String): Int = ouverturesDesComptes[compte] ?: 0

    /**
     * La désignation de la session publiée, écrite d'un seul coup sous
     * [mutex], juste avant elle. Lire la session puis le compteur en deux
     * temps laisserait une connexion compter sa nouvelle ouverture entre les
     * deux : l'ancienne session prendrait le compteur de la nouvelle. Course
     * entre fils, garde non éprouvée sous `runTest`.
     */
    @Volatile
    private var designeePubliee: SessionDesignee? = null

    /** La session ouverte, désignée sans ses jetons ; `null` sans session. */
    fun designee(): SessionDesignee? = designeePubliee

    /** À n'appeler que sous [mutex], où l'ouverture d'une session est déjà comptée ([connect]). */
    private fun designer(session: ServerSession): SessionDesignee? =
        (session as? ServerSession.Connected)?.let {
            val compte = cleDuCompte(it.serverUrl, it.username)
            SessionDesignee(compte, ouvertures(compte))
        }

    /**
     * Relit la session persistée. À appeler au démarrage.
     *
     * Une lecture qui échoue compte comme faite : la session reste fermée, et
     * les écrans qui attendaient [restored] le disent, au lieu d'attendre une
     * relecture qui ne viendra plus.
     *
     * Avant de publier quoi que ce soit, [reprendre] efface les comptes
     * fermés pour être effacés dont le processus est mort avant l'effacement
     * (`docs/donnees-personnelles.md`, D8 ter), et rend ceux qu'il a
     * effacés. Rien ne passe entre les deux : ni connexion, ni déconnexion,
     * ni renouvellement, qui attendent ce verrou, ni écran, qui attend
     * [restored].
     *
     * @param reprendre journalise une panne de la base, et rend les comptes
     *   qu'il a effacés. S'il lève autre chose, toutes les fermetures
     *   restent pour le démarrage suivant, et la session se relit quand même.
     */
    suspend fun restore(reprendre: suspend (fermees: Set<String>) -> Set<String> = { emptySet() }) = mutex.withLock {
        try {
            reprendreLesEffacements(reprendre)
            val relue = store.read()
            designeePubliee = designer(relue)
            _session.value = relue
        } finally {
            // Après la session : qui voit le drapeau voit aussi la session relue.
            _restored.value = true
        }
    }

    /** À n'appeler que sous [mutex], avant que la session relue soit publiée. */
    private suspend fun reprendreLesEffacements(reprendre: suspend (fermees: Set<String>) -> Set<String>) {
        val fermees = try {
            store.fermeesPourEffacer()
        } catch (illisible: IOException) {
            // Sans savoir quels comptes sont fermés, rien ne s'efface : les
            // fermetures attendent un démarrage qui sait les lire.
            Log.w(TAG, "Fermetures pour effacer illisibles, aucun effacement repris", illisible)
            emptySet()
        }
        val effaces = if (fermees.isEmpty()) {
            emptySet()
        } else {
            try {
                reprendre(fermees)
            } catch (annulation: CancellationException) {
                throw annulation
            } catch (panne: Exception) {
                // Une reprise qui échoue n'empêche pas de relire la session,
                // d'un autre compte peut-être : rien ne se dit effacé, et les
                // fermetures attendent le démarrage suivant.
                Log.w(TAG, "Effacements confirmés non repris", panne)
                emptySet()
            }
        }
        if (effaces.isNotEmpty()) oublierLesFermetures(effaces)
    }

    /**
     * Retire [comptes] des fermetures pour effacer. Un échec du disque les
     * laisse : le démarrage suivant les efface de nouveau, sans rien y
     * trouver. À n'appeler que sous [mutex].
     */
    private suspend fun oublierLesFermetures(comptes: Set<String>) {
        try {
            store.oublierLesFermetures(comptes)
        } catch (disque: IOException) {
            Log.w(TAG, "Fermetures pour effacer non retirées", disque)
        }
    }

    /**
     * Dit que les données de [fermee] sont effacées : sa fermeture pour
     * effacer n'est plus à reprendre (D8 ter). Rien si son compte s'est
     * rouvert depuis : la fermeture d'une session plus récente du même
     * compte reste à reprendre.
     */
    suspend fun effacementFait(fermee: SessionDesignee) = mutex.withLock {
        if (ouvertures(fermee.compte) == fermee.ouvertures) oublierLesFermetures(setOf(fermee.compte))
    }

    /**
     * Ouvre une session par mot de passe.
     *
     * @throws ServerException si le serveur refuse ou reste injoignable, ou si
     *   une session est déjà ouverte : elle n'est jamais remplacée
     *   (`docs/connexion-navigateur.md`, D7).
     */
    suspend fun connect(serverUrl: String, username: String, password: String) {
        if (!ouvrir(serverUrl) { api.login(serverUrl, username, password, deviceName) }) {
            throw ServerException.Rejected("Une session est déjà ouverte. Déconnectez-vous d'abord.")
        }
    }

    /**
     * Ouvre une session avec les [jetons] qu'un appel au serveur rend. La
     * vérification et l'appel se font sous le même verrou : une autre
     * connexion ne passe pas entre les deux (D7).
     *
     * @return faux, sans rien demander au serveur, si une session est ouverte.
     */
    internal suspend fun ouvrir(serverUrl: String, jetons: suspend () -> AuthTokens): Boolean = mutex.withLock {
        // Avant la relecture, [session] ne sait rien : c'est le disque qui dit
        // si une session est ouverte.
        val enCours = if (_restored.value) _session.value else store.read()
        if (enCours is ServerSession.Connected) return@withLock false
        val ouverte = jetons().toSession(serverUrl)
        persist(ouverte) {
            // Écrite, mais pas encore publiée : qui la voit ouverte voit aussi
            // cette ouverture comptée, et une écriture refusée ne compte pas.
            ouverturesDesComptes.merge(cleDuCompte(ouverte.serverUrl, ouverte.username), 1, Int::plus)
        }
        true
    }

    /**
     * Fait [bloc] sous le verrou de la session : ni connexion, ni
     * déconnexion, ni renouvellement ne passe pendant ce temps. [bloc] ne
     * rappelle aucune fonction de ce dépôt qui le prend. Commencé, il ne
     * s'annule plus : il écrirait sur le disque sans le dire en mémoire.
     */
    internal suspend fun <T> sousLeVerrou(bloc: suspend () -> T): T = mutex.withLock {
        withContext(NonCancellable) { bloc() }
    }

    /**
     * Appelé sous le verrou dès qu'une session ouverte est publiée : son
     * écriture vient de retirer la demande de connexion en attente
     * (`docs/connexion-navigateur.md`, C6).
     */
    @Volatile
    internal var aLOuverture: () -> Unit = {}

    /**
     * Ferme la session.
     *
     * La révocation côté serveur est tentée mais non exigée : l'utilisateur a
     * demandé à se déconnecter, un serveur injoignable ne doit pas l'en
     * empêcher. Le jeton reste alors valide jusqu'à son échéance, ce qui est le
     * prix d'une déconnexion hors ligne.
     */
    suspend fun disconnect() = mutex.withLock { fermer() }

    /**
     * Ferme la session si c'est encore [attendue] (`null` : aucune), désignée
     * quand la déconnexion a été demandée ; ou si aucune n'est plus ouverte et
     * que le compte d'[attendue] ne s'est pas rouvert depuis. La vérification
     * et la fermeture se font sous le même verrou : une connexion ne passe pas
     * entre les deux.
     *
     * Le réessai d'une déconnexion ratée passe par ici : il ne ferme pas une
     * session ouverte depuis, sous ce compte ou sous un autre
     * (`docs/donnees-personnelles.md`, D8 bis).
     *
     * @return faux, sans rien fermer, si la session a changé depuis la demande.
     */
    suspend fun disconnect(attendue: SessionDesignee?, pourEffacer: Boolean = false): Boolean = mutex.withLock {
        val enCours = designeePubliee
        val inchangee = enCours == attendue ||
            (enCours == null && attendue != null && ouvertures(attendue.compte) == attendue.ouvertures)
        if (inchangee) fermer(attendue?.compte?.takeIf { pourEffacer })
        inchangee
    }

    /**
     * À n'appeler que sous [mutex]. Avec [pourEffacer], la fermeture
     * confirme sur le disque l'effacement de ce compte, dans la même
     * écriture (`docs/donnees-personnelles.md`, D8 ter).
     */
    private suspend fun fermer(pourEffacer: String? = null) {
        val current = _session.value
        if (current is ServerSession.Connected) {
            try {
                api.logout(current.serverUrl, current.accessToken)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: ServerException) {
                Log.i(TAG, "Révocation impossible, session oubliée localement", error)
            }
        }
        if (pourEffacer == null) {
            persist(ServerSession.Disconnected)
        } else {
            persist(ServerSession.Disconnected, ecrire = { store.fermerPourEffacer(pourEffacer) })
        }
    }

    /**
     * De quoi appeler le serveur connecté : son adresse et un jeton d'accès
     * utilisable, renouvelé si son échéance approche.
     *
     * Renvoie `null` quand il n'y a pas de session, ou quand le renouvellement
     * a été refusé — auquel cas la session est effacée et l'utilisateur devra
     * ressaisir son mot de passe.
     *
     * Les deux sont rendus ensemble à dessein : un appelant qui lirait
     * l'adresse d'un côté et le jeton de l'autre pourrait les prendre à deux
     * sessions différentes, et adresser à l'un le jeton de l'autre.
     *
     * @throws ServerException.Unreachable si le serveur ne répond pas ; la
     *   session est conservée, l'appelant réessaiera.
     * @throws ServerException.Unexpected si la session renouvelée, ou fermée,
     *   ne s'écrit pas sur le disque : une panne que les appelants savent
     *   dire, plutôt qu'une `IOException` qui traverserait leur portée.
     */
    suspend fun authorize(): AuthorizedCall? = mutex.withLock {
        val current = _session.value as? ServerSession.Connected ?: return@withLock null
        if (now() < current.accessExpiresAtMs - EXPIRY_MARGIN_MS) {
            return@withLock AuthorizedCall(current.serverUrl, current.accessToken, current.username, current.deviceId)
        }

        try {
            val tokens = api.refresh(current.serverUrl, current.refreshToken)
            persistOuPanne(tokens.toSession(current.serverUrl))
            AuthorizedCall(current.serverUrl, tokens.accessToken, tokens.username, tokens.deviceId)
        } catch (refused: ServerException.Unauthorized) {
            // Le jeton de rafraîchissement est mort : révoqué ailleurs, ou
            // périmé. Rien à réessayer, il faut une nouvelle connexion.
            Log.i(TAG, "Rafraîchissement refusé, session fermée", refused)
            persistOuPanne(ServerSession.Disconnected)
            null
        }
    }

    /**
     * Marque [refused] comme périmé, si c'est bien le jeton courant.
     *
     * Utile quand le serveur en refuse un que l'horloge locale croit encore
     * bon — révoqué depuis un autre appareil, par exemple. Le prochain
     * [authorize] renouvellera au lieu de resservir le même.
     *
     * Le jeton refusé est exigé parce qu'un autre appelant a pu renouveler
     * entre le refus et cet appel : périmer aveuglément jetterait un jeton neuf
     * et déclencherait un renouvellement pour rien.
     */
    suspend fun expireAccessToken(refused: String) = mutex.withLock {
        val current = _session.value as? ServerSession.Connected ?: return@withLock
        if (current.accessToken != refused) return@withLock
        persist(current.copy(accessExpiresAtMs = 0L))
    }

    /** [persist], dont l'échec du disque devient une panne du serveur que les appelants rattrapent. */
    private suspend fun persistOuPanne(session: ServerSession) = try {
        persist(session)
    } catch (disque: IOException) {
        throw ServerException.Unexpected("Session non enregistrée : ${disque.message}", disque)
    }

    /** À n'appeler que sous [mutex]. */
    private suspend fun persist(
        session: ServerSession,
        ecrire: suspend () -> Unit = { store.write(session) },
        avantDePublier: () -> Unit = {},
    ) = withContext(NonCancellable) {
        // Le disque d'abord : l'état en mémoire ne doit jamais annoncer une
        // session que le prochain démarrage ne retrouverait pas.
        //
        // L'écriture et la publication ne s'annulent pas : DataStore écrit
        // dans sa propre portée et n'attend l'acquittement que dans la nôtre.
        // Annulée pendant cette attente, une écriture faite resterait sans
        // publication, et la mémoire contredirait le disque — une session
        // fermée pour effacer resterait ouverte, ses nouvelles écritures
        // effacées au démarrage suivant.
        ecrire()
        avantDePublier()
        designeePubliee = designer(session)
        _session.value = session
        _restored.value = true
        if (session is ServerSession.Connected) aLOuverture()
    }

    private fun AuthTokens.toSession(serverUrl: String) = ServerSession.Connected(
        serverUrl = serverUrl,
        username = username,
        accessToken = accessToken,
        refreshToken = refreshToken,
        deviceId = deviceId,
        accessExpiresAtMs = now() + expiresInSeconds * 1_000,
    )

    private companion object {
        const val TAG = "ServerSession"

        /**
         * De quoi couvrir l'aller-retour d'une requête lancée juste avant
         * l'échéance — sans cette marge, un jeton valide à l'envoi peut être
         * périmé à l'arrivée.
         */
        const val EXPIRY_MARGIN_MS = 60_000L
    }
}
