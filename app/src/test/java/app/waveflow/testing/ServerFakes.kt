package app.waveflow.testing

import app.waveflow.data.remote.AuthTokens
import app.waveflow.data.remote.CatalogApi
import app.waveflow.data.remote.ConnexionParNavigateur
import app.waveflow.data.remote.DemandeDeConnexion
import app.waveflow.data.remote.MethodesDuServeur
import app.waveflow.data.remote.PageDeRecherche
import app.waveflow.data.remote.ServerApi
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionStore
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.model.Lyrics
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteArtistDetail
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.RemoteSong
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamRendering
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Serveur simulé.
 *
 * Les jetons sont numérotés : `wfa_1` à la connexion, puis `wfa_2`, `wfa_3`…
 * à chaque renouvellement. Un test peut ainsi affirmer *lequel* est rendu, ce
 * qu'une valeur constante ne permettrait pas.
 */
class FakeServerApi(
    /** Modifiable : un test peut faire échouer une connexion puis l'accepter. */
    var loginFailure: Throwable? = null,
    private val refreshFailure: Throwable? = null,
    private val logoutFailure: Throwable? = null,
    /**
     * Si non nul, `refresh` attend ce signal avant de rendre la main.
     *
     * Sans lui, chaque renouvellement s'achève avant que le suivant ne parte :
     * deux ne sont jamais en vol ensemble, et la sérialisation ne peut pas être
     * mise à l'épreuve.
     */
    private val refreshGate: CompletableDeferred<Unit>? = null,
) : ServerApi {

    /** Si non nul, `login` attend ce signal : la connexion tient la session pendant ce temps. */
    var loginGate: CompletableDeferred<Unit>? = null

    var refreshCalls = 0
        private set
    var lastDeviceName: String? = null
        private set
    var lastRefreshToken: String? = null
        private set
    var revokedAccessToken: String? = null
        private set

    /** Ce que rend [methodes], ou l'exception qu'il lève. */
    var methodes: Result<MethodesDuServeur> = Result.success(MethodesDuServeur(motDePasse = true, fournisseur = null))

    /** Si non nul, `methodes` attend ce signal. */
    var methodesGate: CompletableDeferred<Unit>? = null

    /** Les échanges demandés : l'adresse, le code et le vérificateur de chacun. */
    val echanges = mutableListOf<Triple<String, String, String>>()
    var echangeFailure: Throwable? = null

    /** Si non nul, `echanger` attend ce signal : l'échange tient la session pendant ce temps. */
    var echangeGate: CompletableDeferred<Unit>? = null

    private var generation = 0
    private var username = "admin"

    override suspend fun methodes(serverUrl: String): MethodesDuServeur {
        methodesGate?.await()
        return methodes.getOrThrow()
    }

    override suspend fun echanger(serverUrl: String, code: String, verificateur: String): AuthTokens {
        echanges += Triple(serverUrl, code, verificateur)
        echangeGate?.await()
        echangeFailure?.let { throw it }
        return nextTokens(username)
    }

    override suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        deviceName: String,
    ): AuthTokens {
        lastDeviceName = deviceName
        loginGate?.await()
        loginFailure?.let { throw it }
        this.username = username
        return nextTokens(username)
    }

    override suspend fun refresh(serverUrl: String, refreshToken: String): AuthTokens {
        refreshCalls++
        lastRefreshToken = refreshToken
        refreshGate?.await()
        refreshFailure?.let { throw it }
        // Le compte reste celui de la connexion : le serveur ne le change pas
        // au renouvellement.
        return nextTokens(username)
    }

    override suspend fun logout(serverUrl: String, accessToken: String) {
        revokedAccessToken = accessToken
        logoutFailure?.let { throw it }
    }

    private fun nextTokens(username: String): AuthTokens {
        generation++
        return AuthTokens(
            accessToken = "wfa_$generation",
            refreshToken = "wfr_$generation",
            username = username,
            deviceId = "appareil-1",
            expiresInSeconds = 900L,
        )
    }
}

/**
 * Catalogue simulé.
 *
 * Retient ce qu'on lui a passé, et sait refuser un nombre donné d'appels avant
 * d'accepter — ce qu'il faut pour éprouver le rejeu après renouvellement.
 */
class FakeCatalogApi(
    private val failuresBeforeSuccess: Int = 0,
    private val failure: Throwable? = null,
    private val albums: List<RemoteAlbum> = emptyList(),
    private val artists: List<RemoteArtist> = emptyList(),
) : CatalogApi {

    var calls = 0
        private set
    var lastServerUrl: String? = null
        private set
    var lastAccessToken: String? = null
        private set
    var lastPage: Pair<Int, Int>? = null
        private set

    /**
     * Exécuté à chaque appel, avant l'échec éventuel.
     *
     * De quoi faire bouger la session pendant que le dépôt attend sa réponse :
     * c'est la fenêtre où il ne tient aucun verrou.
     */
    var pendantLAppel: (suspend () -> Unit)? = null

    override suspend fun albums(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteAlbum> {
        record(serverUrl, accessToken, offset to limit)
        return albums
    }

    override suspend fun artists(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteArtist> {
        record(serverUrl, accessToken, offset to limit)
        return artists
    }

    override suspend fun album(
        serverUrl: String,
        accessToken: String,
        albumId: String,
    ): RemoteAlbumDetail {
        record(serverUrl, accessToken, null)
        return RemoteAlbumDetail(
            album = RemoteAlbum(albumId, "Album", null, null, null, null),
            songs = emptyList(),
        )
    }

    override suspend fun artist(
        serverUrl: String,
        accessToken: String,
        artistId: String,
    ): RemoteArtistDetail {
        record(serverUrl, accessToken, null)
        return RemoteArtistDetail(
            artist = RemoteArtist(artistId, "Artiste", null, null),
            albums = emptyList(),
        )
    }

    override suspend fun search(
        serverUrl: String,
        accessToken: String,
        page: PageDeRecherche,
    ): RemoteSearchResults {
        record(serverUrl, accessToken, page.titres to page.limite)
        return RemoteSearchResults()
    }

    override suspend fun streamTicket(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        rendering: StreamRendering,
        offsetMs: Long,
    ): String {
        record(serverUrl, accessToken, null)
        lastRendering = rendering
        lastOffsetMs = offsetMs
        return "$serverUrl/api/v2/stream/ticket-$trackId"
    }

    /** Les paroles que le serveur rend, pour toute piste. */
    var lyrics: Lyrics? = null

    /** La piste dont les paroles ont été demandées en dernier. */
    var lastLyricsTrackId: String? = null
        private set

    override suspend fun lyrics(serverUrl: String, accessToken: String, trackId: String): Lyrics? {
        record(serverUrl, accessToken, null)
        lastLyricsTrackId = trackId
        return lyrics
    }

    override suspend fun mix(
        serverUrl: String,
        accessToken: String,
        mixId: String,
        limit: Int,
        utcOffsetMinutes: Int,
    ): List<RemoteSong> {
        record(serverUrl, accessToken, null)
        return emptyList()
    }

    override suspend fun similarSongs(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        limit: Int,
    ): List<RemoteSong> {
        record(serverUrl, accessToken, null)
        return emptyList()
    }

    override suspend fun track(serverUrl: String, accessToken: String, trackId: String): RemoteSong? {
        record(serverUrl, accessToken, null)
        return null
    }

    override suspend fun radioStations(serverUrl: String, accessToken: String): List<RadioStation> {
        record(serverUrl, accessToken, null)
        return emptyList()
    }

    /** Le rendu demandé au dernier ticket. */
    var lastRendering: StreamRendering? = null
        private set

    /** Le décalage demandé au dernier ticket. */
    var lastOffsetMs: Long? = null
        private set

    private suspend fun record(serverUrl: String, accessToken: String, page: Pair<Int, Int>?) {
        calls++
        lastServerUrl = serverUrl
        lastAccessToken = accessToken
        page?.let { lastPage = it }

        pendantLAppel?.invoke()
        failure?.let { throw it }
        if (calls <= failuresBeforeSuccess) {
            throw ServerException.Unauthorized("jeton refusé")
        }
    }
}

/**
 * Catalogue simulé qui pagine pour de vrai.
 *
 * Découpe [albums] et [artists] selon l'offset et la limite reçus : une fixture
 * qui rendrait toujours la même page ne prouverait rien de la pagination.
 */
class PagingCatalogApi(
    private val albums: List<RemoteAlbum> = emptyList(),
    private val artists: List<RemoteArtist> = emptyList(),
    /** Numéro d'appel à partir duquel les listes échouent, 0 pour jamais. */
    private var failFromCall: Int = 0,
    private val detailFailure: Throwable? = null,
    /**
     * Si non nul, les listes attendent ce signal avant de rendre la main.
     *
     * Sans lui, un dispatcher non confiné termine chaque page avant que la
     * suivante ne parte : aucune requête n'est jamais réellement en vol, et la
     * garde contre le doublement ne peut pas être mise à l'épreuve.
     */
    private val gate: CompletableDeferred<Unit>? = null,
    /** Même rôle que [gate], pour les détails. */
    private val detailGate: CompletableDeferred<Unit>? = null,
    /** Même rôle, pour la recherche. */
    private val searchGate: CompletableDeferred<Unit>? = null,
    private val searchFailure: Throwable? = null,
    private val searchResults: List<RemoteSong> = emptyList(),
    /**
     * Si non nul, les albums que sert le compte qui appelle, d'après
     * l'adresse et le jeton reçus, à la place de [albums].
     *
     * Deux comptes rendent alors des albums distincts sous les mêmes
     * identifiants, comme deux serveurs : un test voit de quel compte vient
     * chaque album affiché.
     */
    private val albumsOf: ((serverUrl: String, accessToken: String) -> List<RemoteAlbum>)? = null,
    /**
     * Les radios que sert le compte qui appelle, d'après l'adresse et le jeton
     * reçus, comme [albumsOf] ; aucune par défaut.
     */
    private val radiosOf: (serverUrl: String, accessToken: String) -> List<RadioStation> = { _, _ -> emptyList() },
    /** Même rôle que [gate], pour les radios. */
    private val radioGate: CompletableDeferred<Unit>? = null,
) : CatalogApi {

    /** Lectures de la liste des radios : ce que coûte l'ouverture de la vue. */
    var radioCalls = 0
        private set

    /** Si non nul, la lecture des radios échoue avec cette exception. */
    var radioFailure: Throwable? = null

    var albumCalls = 0
        private set

    /**
     * L'adresse et le jeton de chaque appel aux listes et aux détails, dans
     * l'ordre : à qui le catalogue a été demandé.
     */
    val requests = mutableListOf<Pair<String, String>>()
    var artistCalls = 0
        private set

    /** Détails d'album et d'artiste demandés : ce que coûte une relecture. */
    var detailCalls = 0
        private set

    fun stopFailing() {
        failFromCall = 0
    }

    override suspend fun albums(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteAlbum> {
        albumCalls++
        requests += serverUrl to accessToken
        gate?.await()
        failIfDue(albumCalls)
        return albumsFor(serverUrl, accessToken).page(offset, limit)
    }

    override suspend fun artists(
        serverUrl: String,
        accessToken: String,
        offset: Int,
        limit: Int,
    ): List<RemoteArtist> {
        artistCalls++
        requests += serverUrl to accessToken
        gate?.await()
        failIfDue(artistCalls)
        return artists.page(offset, limit)
    }

    override suspend fun album(
        serverUrl: String,
        accessToken: String,
        albumId: String,
    ): RemoteAlbumDetail {
        detailCalls++
        requests += serverUrl to accessToken
        detailGate?.await()
        detailFailure?.let { throw it }
        return RemoteAlbumDetail(
            album = albumsFor(serverUrl, accessToken).firstOrNull { it.id == albumId }
                ?: RemoteAlbum(albumId, "Album", null, null, null, null),
            songs = emptyList(),
        )
    }

    override suspend fun artist(
        serverUrl: String,
        accessToken: String,
        artistId: String,
    ): RemoteArtistDetail {
        detailCalls++
        requests += serverUrl to accessToken
        detailGate?.await()
        detailFailure?.let { throw it }
        return RemoteArtistDetail(
            artist = artists.firstOrNull { it.id == artistId }
                ?: RemoteArtist(artistId, "Artiste", null, null),
            albums = emptyList(),
        )
    }

    /** Requêtes reçues, dans l'ordre : c'est l'anti-rebond qu'on éprouve. */
    val searchQueries = mutableListOf<String>()

    override suspend fun search(
        serverUrl: String,
        accessToken: String,
        page: PageDeRecherche,
    ): RemoteSearchResults {
        searchQueries += page.requete
        searchGate?.await()
        searchFailure?.let { throw it }
        return RemoteSearchResults(
            songs = searchResults
                .filter { it.title.contains(page.requete, ignoreCase = true) }
                .page(page.titres, page.limite),
        )
    }

    override suspend fun streamTicket(
        serverUrl: String,
        accessToken: String,
        trackId: String,
        rendering: StreamRendering,
        offsetMs: Long,
    ): String = "$serverUrl/api/v2/stream/ticket-$trackId"

    override suspend fun lyrics(serverUrl: String, accessToken: String, trackId: String): Lyrics? = null

    override suspend fun mix(
        serverUrl: String,
        accessToken: String,
        mixId: String,
        limit: Int,
        utcOffsetMinutes: Int,
    ): List<RemoteSong> = emptyList()

    override suspend fun similarSongs(serverUrl: String, accessToken: String, trackId: String, limit: Int) =
        emptyList<RemoteSong>()

    override suspend fun track(serverUrl: String, accessToken: String, trackId: String): RemoteSong? = null

    override suspend fun radioStations(serverUrl: String, accessToken: String): List<RadioStation> {
        radioCalls++
        requests += serverUrl to accessToken
        radioGate?.await()
        radioFailure?.let { throw it }
        return radiosOf(serverUrl, accessToken)
    }

    private fun albumsFor(serverUrl: String, accessToken: String): List<RemoteAlbum> =
        albumsOf?.invoke(serverUrl, accessToken) ?: albums

    private fun failIfDue(call: Int) {
        if (failFromCall > 0 && call >= failFromCall) {
            throw ServerException.Unreachable("coupure")
        }
    }

    private fun <T> List<T>.page(offset: Int, limit: Int): List<T> =
        drop(offset).take(limit)
}

/**
 * Persistance en mémoire, qui retient ce qu'on lui a demandé d'écrire.
 *
 * Les fermetures pour effacer suivent les règles du vrai magasin
 * (`DataStoreSessionStoreTest`) : une session ouverte retire son compte, une
 * fermeture simple les garde.
 */
class FakeSessionStore(
    private var stored: ServerSession = ServerSession.Disconnected,
    /** Si non nul, toute écriture ou effacement échoue avec cette exception. */
    var writeFailure: Throwable? = null,
    /** Si non nul, la lecture échoue avec cette exception, comme le vrai magasin hors IOException. */
    private val readFailure: Throwable? = null,
    /** Si non nul, la lecture des fermetures pour effacer échoue avec cette exception. */
    var fermeesFailure: Throwable? = null,
) : SessionStore {

    /** Les comptes fermés pour être effacés, et pas rouverts depuis. */
    var fermees: Set<String> = emptySet()
        private set

    var written: ServerSession? = null
        private set
    var cleared = false
        private set

    /**
     * Si non nul, une écriture faite attend cet acquittement avant de rendre
     * la main, comme DataStore, qui écrit dans sa propre portée et n'attend
     * l'acquittement que dans celle de l'appelant : annulé pendant cette
     * attente, l'appelant voit une `CancellationException` alors que
     * l'écriture est faite.
     */
    var acquittement: CompletableDeferred<Unit>? = null

    override suspend fun read(): ServerSession {
        readFailure?.let { throw it }
        return stored
    }

    override suspend fun write(session: ServerSession) {
        when (session) {
            is ServerSession.Disconnected -> clear()
            is ServerSession.Connected -> {
                writeFailure?.let { throw it }
                fermees = fermees - cleDuCompte(session.serverUrl, session.username)
                demande = null
                stored = session
                written = session
                acquittement?.await()
            }
        }
    }

    override suspend fun clear() {
        writeFailure?.let { throw it }
        stored = ServerSession.Disconnected
        cleared = true
        acquittement?.await()
    }

    override suspend fun fermerPourEffacer(compte: String) {
        writeFailure?.let { throw it }
        stored = ServerSession.Disconnected
        fermees = fermees + compte
        cleared = true
        acquittement?.await()
    }

    override suspend fun fermeesPourEffacer(): Set<String> {
        fermeesFailure?.let { throw it }
        return fermees
    }

    override suspend fun oublierLesFermetures(comptes: Set<String>) {
        writeFailure?.let { throw it }
        fermees = fermees - comptes
        acquittement?.await()
    }

    /** La demande de connexion sur le disque ; un test peut l'y poser avant le démarrage. */
    var demande: DemandeDeConnexion? = null

    /** Si non nul, l'écriture d'une demande attend ce signal avant d'atteindre le disque. */
    var demandeGate: CompletableDeferred<Unit>? = null

    /** Combien de demandes sont parties s'écrire, abouties ou non. */
    var demandesEcrites = 0
        private set

    /** Si non nul, un retrait attend ce signal avant d'atteindre le disque. */
    var retraitGate: CompletableDeferred<Unit>? = null

    override suspend fun demandeDeConnexion(): DemandeDeConnexion? = demande

    override suspend fun ecrireLaDemande(demande: DemandeDeConnexion) {
        demandesEcrites++
        demandeGate?.await()
        writeFailure?.let { throw it }
        this.demande = demande
    }

    override suspend fun retirerLaDemande() {
        retraitGate?.await()
        writeFailure?.let { throw it }
        demande = null
    }
}

/**
 * Passe à un autre compte comme l'application le permet : une session ouverte
 * n'est jamais remplacée, il faut d'abord la fermer
 * (`docs/connexion-navigateur.md`, D7).
 */
suspend fun ServerSessionRepository.changerDeCompte(serverUrl: String, username: String, password: String) {
    disconnect()
    connect(serverUrl, username, password)
}

/** La connexion par le navigateur sur [session], déjà relue ; [api] et [store] sont à partager avec elle. */
fun connexionDeTest(
    session: ServerSessionRepository,
    dispatcher: CoroutineDispatcher,
    api: ServerApi = FakeServerApi(),
    store: SessionStore = FakeSessionStore(),
    now: () -> Long = { 0L },
) = ConnexionParNavigateur(
    api = api,
    store = store,
    session = session,
    appareil = "Pixel de test",
    portee = CoroutineScope(SupervisorJob() + dispatcher),
    now = now,
)
