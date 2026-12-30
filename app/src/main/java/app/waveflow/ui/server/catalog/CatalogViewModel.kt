package app.waveflow.ui.server.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Ce que les pages du serveur demandent au réseau : le détail d'un album et
 * celui d'un artiste, et les radios du compte. Le reste du catalogue se
 * parcourt et se cherche dans la bibliothèque (`docs/bibliotheque-unifiee.md`,
 * U23).
 *
 * Rien n'est conservé à la déconnexion : ce qui est lu appartient à un compte,
 * et l'écran suivant pourrait être celui d'un autre. Pour la même raison, une
 * session qui en remplace une autre sans que sa fermeture se voie (un
 * `StateFlow` ne garde que sa dernière valeur) vide tout, dès que le compte
 * change ([AccountKey]) ; un jeton renouvelé, lui, ne relit rien. Un détail
 * ouvert se relit s'il vient du serveur du nouveau compte, et se ferme sinon.
 */
class CatalogViewModel(
    private val catalogRepository: CatalogRepository,
    session: StateFlow<ServerSession>,
) : ViewModel() {

    private val _albumDetail = MutableStateFlow(AlbumDetailState())
    val albumDetail: StateFlow<AlbumDetailState> = _albumDetail.asStateFlow()

    private val _artistDetail = MutableStateFlow(ArtistDetailState())
    val artistDetail: StateFlow<ArtistDetailState> = _artistDetail.asStateFlow()

    private val _radios = MutableStateFlow(RadiosState())
    val radios: StateFlow<RadiosState> = _radios.asStateFlow()

    /** Une seule lecture des radios en vol. */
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

    /** Le compte dont les radios et les détails sont tirés, nul sans session. */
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
                    previous == null -> relireLesRadios()
                    else -> switchAccount(next)
                }
            }
            .launchIn(viewModelScope)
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
            _radios.value = current.copy(errorMessage = null)
            try {
                _radios.value = RadiosState(stations = catalogRepository.radioStations(), lues = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _radios.value = current.copy(errorMessage = error.enMessage())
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
                _albumDetail.value = AlbumDetailState(id = albumId, errorMessage = error.enMessage())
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
                _artistDetail.value = ArtistDetailState(id = artistId, errorMessage = error.enMessage())
            }
        }
    }

    /** Une session vient de s'ouvrir : les radios se relisent si leur vue les attend. */
    private fun relireLesRadios() {
        if (radiosDemandees) loadRadios()
    }

    private fun clear() {
        toutArreter()
        // Une page de détail encore ouverte garde son identifiant et dit que
        // la session est fermée : sans lui, elle attendrait un détail qui ne
        // viendra plus, sans rien pour réessayer.
        _albumDetail.value = AlbumDetailState(id = _albumDetail.value.id, errorMessage = SESSION_CLOSED)
        _artistDetail.value = ArtistDetailState(id = _artistDetail.value.id, errorMessage = SESSION_CLOSED)
    }

    /**
     * Une session en a remplacé une autre, d'un autre compte : rien de ce qui
     * venait de l'ancien ne reste.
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
        toutArreter()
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
        relireLesRadios()
    }

    /** Arrête tout chargement en vol et oublie les radios. */
    private fun toutArreter() {
        radiosJob?.cancel()
        albumDetailJob?.cancel()
        artistDetailJob?.cancel()
        _radios.value = RadiosState()
    }

    /**
     * Ce qui distingue un compte d'un autre : l'adresse du serveur et
     * l'utilisateur. Le jeton n'en est pas : renouvelé, il ne change pas de
     * compte.
     */
    private data class AccountKey(val serverUrl: String, val username: String)

    companion object {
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
