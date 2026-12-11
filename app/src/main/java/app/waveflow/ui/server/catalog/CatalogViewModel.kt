package app.waveflow.ui.server.catalog

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.CATALOG_PAGE_SIZE
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.ServerException
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Parcours du catalogue distant : albums et artistes, page par page, et les
 * radios du compte, d'un seul tenant.
 *
 * Les pages ne sont pas conservées à la déconnexion : elles appartiennent à un
 * compte, et l'écran suivant pourrait être celui d'un autre. Pour la même
 * raison, une session qui en remplace une autre sans déconnexion
 * (`ServerSessionRepository.connect`) vide tout et recharge, dès que le compte
 * change ([AccountKey]) ; un jeton renouvelé, lui, ne recharge rien. Un détail
 * ouvert se relit s'il vient du serveur du nouveau compte, et se ferme sinon.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogViewModel(
    private val catalogRepository: CatalogRepository,
    session: StateFlow<ServerSession>,
) : ViewModel() {

    private val _albums = MutableStateFlow(PagedList<RemoteAlbum>())
    val albums: StateFlow<PagedList<RemoteAlbum>> = _albums.asStateFlow()

    private val _artists = MutableStateFlow(PagedList<RemoteArtist>())
    val artists: StateFlow<PagedList<RemoteArtist>> = _artists.asStateFlow()

    private val _albumDetail = MutableStateFlow(AlbumDetailState())
    val albumDetail: StateFlow<AlbumDetailState> = _albumDetail.asStateFlow()

    private val _artistDetail = MutableStateFlow(ArtistDetailState())
    val artistDetail: StateFlow<ArtistDetailState> = _artistDetail.asStateFlow()

    private val _search = MutableStateFlow(RemoteSearchState())
    val search: StateFlow<RemoteSearchState> = _search.asStateFlow()

    /**
     * Les radios du compte (`docs/radios.md`, D2). Le serveur les rend en un
     * seul tableau : [PagedList.endReached] dit seulement qu'une lecture a
     * abouti. Faux, la liste n'a jamais été lue, et son vide ne veut pas
     * encore dire « aucune radio ».
     */
    private val _radios = MutableStateFlow(PagedList<RadioStation>())
    val radios: StateFlow<PagedList<RadioStation>> = _radios.asStateFlow()

    /** Une seule page en vol par liste : deux requêtes doubleraient le contenu. */
    private var albumsJob: Job? = null
    private var artistsJob: Job? = null
    private var radiosJob: Job? = null

    /**
     * Vrai dès que la vue des radios a été ouverte. Les radios ne se lisent
     * qu'à la demande : une session qui s'ouvre, ou un autre compte, ne les
     * relit que si l'auditeur les a déjà regardées.
     */
    private var radiosDemandees = false

    /**
     * Un job par sorte de détail.
     *
     * Un job commun ferait annuler le chargement d'un artiste par l'ouverture
     * d'un album depuis sa page : l'écran de l'artiste, encore dans la pile,
     * resterait alors bloqué sur son indicateur au retour.
     */
    private var albumDetailJob: Job? = null
    private var artistDetailJob: Job? = null

    /** Le compte dont les listes et les détails sont tirés, nul sans session. */
    private var account: AccountKey? = null

    /**
     * Le serveur d'où vient chaque détail tenu, fixé à son chargement : un
     * identifiant ne vaut que pour lui. La déconnexion ne l'efface pas, le
     * message de la page change, pas la provenance de son identifiant.
     */
    private var albumServer: String? = null
    private var artistServer: String? = null

    init {
        session
            .map(::accountOf)
            .distinctUntilChanged()
            .onEach { next ->
                val previous = account
                account = next
                when {
                    next == null -> clear()
                    previous == null -> loadFirstPages()
                    else -> switchAccount(next)
                }
            }
            .launchIn(viewModelScope)

        // Contrairement à la recherche locale, qui filtre en mémoire à chaque
        // frappe, celle-ci part sur le réseau : sans délai de grâce, taper
        // « écho » lancerait quatre requêtes dont trois inutiles.
        _search
            .map { it.query.trim() }
            .distinctUntilChanged()
            .flatMapLatest { query -> searchFlow(query) }
            .onEach { outcome -> _search.update { outcome(it) } }
            .launchIn(viewModelScope)
    }

    fun onSearchQueryChange(query: String) {
        _search.update { it.copy(query = query) }
    }

    fun clearSearch() {
        _search.value = RemoteSearchState()
    }

    /**
     * Une recherche, sous forme de mises à jour successives de l'état.
     *
     * Renvoyer des transformations plutôt que des états complets évite d'écraser
     * la requête que l'utilisateur continue de taper pendant l'appel.
     *
     * Le délai de grâce est **dans** ce flux, et non avant `flatMapLatest` :
     * placé avant, il retarderait aussi l'arrivée de la nouvelle requête, et la
     * précédente continuerait de courir pendant ce temps — jusqu'à rendre des
     * résultats périmés sous une requête déjà changée. Ici, une frappe annule
     * immédiatement l'attente comme l'appel en cours.
     *
     * Une requête vide n'attend pas : effacer le champ doit vider l'écran tout
     * de suite.
     */
    private fun searchFlow(query: String): Flow<(RemoteSearchState) -> RemoteSearchState> = flow {
        if (query.isBlank()) {
            emit { it.copy(results = RemoteSearchResults(), isSearching = false, errorMessage = null) }
            return@flow
        }

        delay(SEARCH_DEBOUNCE_MS)
        emit { it.copy(isSearching = true, errorMessage = null) }
        try {
            val results = catalogRepository.search(query)
            emit { it.copy(results = results, isSearching = false) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            emit {
                it.copy(
                    results = RemoteSearchResults(),
                    isSearching = false,
                    errorMessage = error.toMessage(),
                )
            }
        }
    }

    /** Charge la page suivante d'albums, si elle a lieu d'être. */
    fun loadMoreAlbums() {
        albumsJob = loadNextPage(_albums, albumsJob) { catalogRepository.albums(offset = it) }
    }

    fun loadMoreArtists() {
        artistsJob = loadNextPage(_artists, artistsJob) { catalogRepository.artists(offset = it) }
    }

    /**
     * Ajoute une page à [state], ou ne fait rien s'il n'y a pas lieu.
     *
     * @param inFlight la page en cours pour cette liste, le cas échéant. Le
     *   défilement redemande sans attendre : sans cette garde, la même page
     *   serait chargée deux fois et affichée en double.
     * @return le job à retenir — celui qui vient de partir, ou [inFlight].
     */
    private fun <T> loadNextPage(
        state: MutableStateFlow<PagedList<T>>,
        inFlight: Job?,
        fetch: suspend (offset: Int) -> List<T>,
    ): Job? {
        val current = state.value
        if (inFlight?.isActive == true || current.endReached) return inFlight

        return viewModelScope.launch {
            state.value = current.copy(isLoading = true, errorMessage = null)
            try {
                val page = fetch(current.items.size)
                state.value = PagedList(
                    items = current.items + page,
                    isLoading = false,
                    // Le serveur ne dit pas combien il en reste : une page plus
                    // courte que demandée est le seul signal de fin.
                    endReached = page.size < CATALOG_PAGE_SIZE,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                state.value = current.copy(isLoading = false, errorMessage = error.toMessage())
            }
        }
    }

    /**
     * Repart de zéro : après l'échec de la première page, quand il n'y a rien
     * à garder. L'échec d'une page suivante se reprend par [loadMoreAlbums],
     * qui redemande la seule page manquante sans effacer celles déjà lues.
     */
    fun retryAlbums() {
        albumsJob?.cancel()
        _albums.value = PagedList()
        loadMoreAlbums()
    }

    fun retryArtists() {
        artistsJob?.cancel()
        _artists.value = PagedList()
        loadMoreArtists()
    }

    /**
     * Relit les radios : à chaque ouverture de leur vue, et pour réessayer
     * (`docs/radios.md`, D2). La liste déjà lue reste affichée pendant la
     * relecture, et un échec ne l'efface pas. Une lecture déjà en vol suffit :
     * l'auditeur qui revient sur la vue pendant qu'elle court n'en lance pas
     * une seconde.
     */
    fun loadRadios() {
        radiosDemandees = true
        if (account == null || radiosJob?.isActive == true) return
        val current = _radios.value
        radiosJob = viewModelScope.launch {
            _radios.value = current.copy(isLoading = true, errorMessage = null)
            try {
                _radios.value = PagedList(items = catalogRepository.radioStations(), endReached = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _radios.value = current.copy(isLoading = false, errorMessage = error.toMessage())
            }
        }
    }

    /**
     * Charge le détail de [albumId], sauf s'il est déjà là : revenir sur sa
     * page depuis une page ouverte d'elle le viderait le temps de l'appel, et
     * sa liste y perdrait sa position. Un échec, lui, se relit.
     */
    fun openAlbum(albumId: String) {
        if (_albumDetail.value.let { it.id == albumId && it.value != null }) return
        loadAlbum(albumId)
    }

    private fun loadAlbum(albumId: String) {
        albumServer = account?.serverUrl
        albumDetailJob?.cancel()
        _albumDetail.value = AlbumDetailState(id = albumId, isLoading = true)
        albumDetailJob = viewModelScope.launch {
            try {
                _albumDetail.value = AlbumDetailState(id = albumId, value = catalogRepository.album(albumId))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _albumDetail.value = AlbumDetailState(id = albumId, errorMessage = error.toMessage())
            }
        }
    }

    /** Comme [openAlbum], pour la page d'un artiste. */
    fun openArtist(artistId: String) {
        if (_artistDetail.value.let { it.id == artistId && it.value != null }) return
        loadArtist(artistId)
    }

    private fun loadArtist(artistId: String) {
        artistServer = account?.serverUrl
        artistDetailJob?.cancel()
        _artistDetail.value = ArtistDetailState(id = artistId, isLoading = true)
        artistDetailJob = viewModelScope.launch {
            try {
                _artistDetail.value = ArtistDetailState(id = artistId, value = catalogRepository.artist(artistId))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _artistDetail.value = ArtistDetailState(id = artistId, errorMessage = error.toMessage())
            }
        }
    }

    private fun loadFirstPages() {
        loadMoreAlbums()
        loadMoreArtists()
        if (radiosDemandees) loadRadios()
    }

    private fun clear() {
        dropLists()
        // Une page de détail encore ouverte garde son identifiant et dit que
        // la session est fermée : sans lui, elle attendrait un détail qui ne
        // viendra plus, sans rien pour réessayer.
        _albumDetail.value = AlbumDetailState(id = _albumDetail.value.id, errorMessage = SESSION_CLOSED)
        _artistDetail.value = ArtistDetailState(id = _artistDetail.value.id, errorMessage = SESSION_CLOSED)
        _search.value = RemoteSearchState()
    }

    /**
     * Une session en a remplacé une autre, d'un autre compte : rien de ce qui
     * venait de l'ancien ne reste. Les listes repartent de la première page.
     *
     * Un détail tenu qui vient du serveur du nouveau compte se relit sous
     * celui-ci, sans quoi sa page, encore dans la pile, garderait l'album de
     * l'ancien (la session reste connectée, la page ne redemande rien
     * d'elle-même).
     *
     * Venu d'un autre serveur, il se ferme : un identifiant ne vaut que pour le
     * serveur qui l'a donné, et le relire ailleurs rendrait une erreur, ou une
     * ressource étrangère qui porte le même. Sa page garde son identifiant et
     * le dit, sans proposer de réessayer. La provenance, et non le message,
     * en décide : après une déconnexion, ou un second changement de compte sur
     * le nouveau serveur, l'identifiant vient toujours de l'ancien.
     */
    private fun switchAccount(next: AccountKey) {
        val album = _albumDetail.value.id
        val artist = _artistDetail.value.id
        dropLists()
        _search.value = RemoteSearchState()
        if (album != null) {
            if (albumServer == next.serverUrl) {
                loadAlbum(album)
            } else {
                _albumDetail.value = AlbumDetailState(id = album, errorMessage = OTHER_SERVER)
            }
        }
        if (artist != null) {
            if (artistServer == next.serverUrl) {
                loadArtist(artist)
            } else {
                _artistDetail.value = ArtistDetailState(id = artist, errorMessage = OTHER_SERVER)
            }
        }
        loadFirstPages()
    }

    /** Arrête tout chargement en vol et vide les listes. */
    private fun dropLists() {
        albumsJob?.cancel()
        artistsJob?.cancel()
        radiosJob?.cancel()
        albumDetailJob?.cancel()
        artistDetailJob?.cancel()
        _albums.value = PagedList()
        _artists.value = PagedList()
        _radios.value = PagedList()
    }

    private fun Exception.toMessage(): String = when (this) {
        is ServerException.Unauthorized -> "Session expirée. Reconnectez-vous."
        is ServerException.Unreachable -> "Serveur injoignable."
        is ServerException -> "Le serveur n'a pas pu répondre."
        else -> {
            // Un échec qui n'est pas de nature réseau : le journaliser, sinon
            // il ne resterait qu'un message générique sans trace.
            Log.w(TAG, "Échec inattendu du catalogue", this)
            "Une erreur inattendue est survenue."
        }
    }

    /**
     * Ce qui distingue un compte d'un autre : l'adresse du serveur et
     * l'utilisateur. Le jeton n'en est pas : renouvelé, il ne change pas de
     * compte.
     */
    private data class AccountKey(val serverUrl: String, val username: String)

    companion object {
        private const val TAG = "CatalogViewModel"

        /** De quoi laisser finir un mot avant d'interroger le serveur. */
        private const val SEARCH_DEBOUNCE_MS = 300L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as WaveFlowApp
                CatalogViewModel(
                    catalogRepository = app.container.catalogRepository,
                    session = app.container.serverSessionRepository.session,
                )
            }
        }

        private fun accountOf(session: ServerSession): AccountKey? =
            (session as? ServerSession.Connected)?.let { AccountKey(it.serverUrl, it.username) }
    }
}
