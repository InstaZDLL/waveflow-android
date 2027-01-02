package app.waveflow.ui.playlists

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.FileDuServeur
import app.waveflow.data.remote.PartageSansAdresse
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.PlaylistEvaluee
import app.waveflow.data.remote.PlaylistIntelligente
import app.waveflow.data.remote.PlaylistsDuServeur
import app.waveflow.data.remote.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ce que la section « Sur le serveur » des playlists montre
 * (`docs/playlists-du-serveur.md`, PL1 et PL2). `compte` nul : pas de
 * section.
 */
data class EtatDuServeur(
    val compte: String? = null,
    val playlists: List<PlaylistAffichee> = emptyList(),
    val intelligentes: List<PlaylistIntelligente> = emptyList(),
    val file: FileDuServeur? = null,
    /** La projection n'a pas pu se lire : la section le dit, sans se croire vide. */
    val illisible: Boolean = false,
)

/** Une playlist intelligente ouverte (PL17). */
sealed interface EtatIntelligente {
    data object Chargement : EtatIntelligente
    data class Prete(val playlist: PlaylistEvaluee) : EtatIntelligente

    /** Réessayer ne s'offre que si [reessayable] : sans compte, rien ne se relance. */
    data class Echec(val message: String, val reessayable: Boolean = true) : EtatIntelligente
}

/** Ce que la section « Sur le serveur » fait des gestes de l'utilisateur. */
class ActionsDuServeur(
    val onReprendreLaFile: (FileDuServeur) -> Unit,
    val onOuvrirPlaylist: (PlaylistAffichee) -> Unit,
    val onOuvrirIntelligente: (PlaylistIntelligente) -> Unit,
    val onCreer: (nom: String) -> Unit,
)

/** Un avis de l'écran, avec Réessayer s'il se réessaie. */
data class AvisDuServeur(val message: String, val reessayer: (() -> Unit)? = null)

/**
 * Les playlists du serveur, les intelligentes, la file laissée ailleurs et
 * les partages, pour les écrans. Les écritures passent par la file des
 * écritures ; les lectures directes ne gardent rien sur le disque.
 *
 * @param compteOuvert le compte ouvert, `null` sans session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistsDuServeurViewModel(
    private val depot: PlaylistsDuServeur,
    private val compteOuvert: Flow<String?>,
    private val playlistsDe: (String) -> Flow<List<PlaylistAffichee>> = depot::playlists,
) : ViewModel() {

    // Par compte : une lecture lente d'un compte quitté n'écrase pas celle du suivant.
    private val intelligentes = MutableStateFlow<Map<String, List<PlaylistIntelligente>>>(emptyMap())
    private val file = MutableStateFlow<Map<String, FileDuServeur?>>(emptyMap())

    /** Une observation de la projection en panne : la prochaine ouverture la relance. */
    private val observationEnPanne = AtomicBoolean(false)
    private val relances = MutableStateFlow(0)

    /** Le compte du dernier état publié : une bascule ne garde pas celui d'avant. */
    @Volatile
    private var comptePublie: String? = null

    val etat: StateFlow<EtatDuServeur> = combine(compteOuvert, relances) { compte, _ ->
        compte
    }.flatMapLatest { compte ->
        if (compte == null) {
            flowOf(EtatDuServeur())
        } else {
            combine(
                playlistsDe(compte).map<List<PlaylistAffichee>, List<PlaylistAffichee>?> { it }.catch {
                    Log.w(TAG, "Playlists du serveur illisibles", it)
                    observationEnPanne.set(true)
                    emit(null)
                },
                intelligentes,
                file,
            ) { playlists, intelligentes, file ->
                EtatDuServeur(
                    compte = compte,
                    playlists = playlists.orEmpty(),
                    illisible = playlists == null,
                    // Celles d'un autre compte, lues avant la bascule, ne se montrent pas.
                    intelligentes = intelligentes[compte].orEmpty(),
                    file = file[compte],
                )
            }.onStart {
                // Sous un autre compte que le dernier publié, rien ne se montre
                // avant la première lecture : ni ses playlists, ni sa file, qu'une
                // reprise enverrait sous celui-ci. Le même compte, relu, garde son état.
                if (comptePublie != compte) emit(EtatDuServeur())
            }
        }
    }.onEach { comptePublie = it.compte }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), EtatDuServeur())

    /** La dernière playlist intelligente ouverte : son compte, son identifiant, son état. */
    private data class Ouverte(val compte: String, val id: String, val etat: EtatIntelligente)

    private val derniereOuverte = MutableStateFlow<Ouverte?>(null)

    /**
     * La playlist intelligente [id], sous le compte ouvert seulement : celle
     * d'un compte quitté ne se montre plus, comme dans [etat], et celle
     * ouverte avant, sous un autre identifiant, ne se montre pas sous [id].
     */
    fun intelligenteDe(id: String): Flow<EtatIntelligente> = combine(compteOuvert, derniereOuverte) { compte, ouverte ->
        when {
            compte == null -> EtatIntelligente.Echec(SANS_COMPTE, reessayable = false)
            ouverte != null && ouverte.compte == compte && ouverte.id == id -> ouverte.etat
            else -> EtatIntelligente.Chargement
        }
    }
    private var chargementIntelligente: Job? = null

    /** Les lectures de la dernière ouverture : la suivante les annule. */
    private var ouverture: List<Job> = emptyList()

    private val _avis = Channel<AvisDuServeur>(Channel.BUFFERED)

    /** Ce que l'écran dit en passant : une écriture refusée, un partage raté. */
    val avis: Flow<AvisDuServeur> = _avis.receiveAsFlow()

    /** Les liens créés, avec le compte qui les a demandés. */
    private val _liens = Channel<Pair<String, String>>(Channel.BUFFERED)

    /**
     * Les liens de partage créés, que l'écran copie (PL21). Le compte se
     * vérifie quand l'écran le reçoit, juste avant la copie : un lien revenu,
     * ou resté en attente, après une bascule de compte ne quitte pas celui qui
     * l'a demandé.
     */
    val liens: Flow<String> = _liens.receiveAsFlow()
        .filter { (compte, _) -> compteOuvert.first() == compte }
        .map { (_, lien) -> lien }

    /**
     * L'ouverture des playlists sous [compte] : les intelligentes et la file
     * laissée ailleurs se relisent (PL17, PL22). Un échec ne montre rien.
     *
     * @return ces lectures : « tirer pour actualiser » en attend la fin.
     */
    fun ouvrir(compte: String): List<Job> {
        if (observationEnPanne.compareAndSet(true, false)) relances.update { it + 1 }
        // Une ouverture plus récente remplace la précédente : la réponse lente
        // d'avant ne remet pas une file que celle-ci a vue partie.
        ouverture.forEach(Job::cancel)
        // Pendant la relecture, la file d'avant ne se propose plus : un autre
        // appareil l'a peut-être vidée, et la reprendre remplacerait la file locale.
        file.update { it - compte }
        ouverture = listOf(
            viewModelScope.launch {
                val lues = lireAuMieux { depot.intelligentes(compte) }.orEmpty()
                intelligentes.update { it + (compte to lues) }
            },
            viewModelScope.launch {
                // Sans file sur le serveur, ou sans réponse : celle d'avant ne se propose plus.
                val lue = lireAuMieux { depot.fileLaissee(compte) }
                file.update { it + (compte to lue) }
            },
        )
        return ouverture
    }

    /** Ouvre la playlist intelligente [id], évaluée à l'instant (PL17). */
    fun ouvrirIntelligente(compte: String, id: String) {
        chargementIntelligente?.cancel()
        derniereOuverte.value = Ouverte(compte, id, EtatIntelligente.Chargement)
        chargementIntelligente = viewModelScope.launch {
            val etat = try {
                depot.intelligente(compte, id)?.let(EtatIntelligente::Prete)
                    ?: EtatIntelligente.Echec("Cette playlist n'existe plus sur le serveur.")
            } catch (panne: ServerException) {
                EtatIntelligente.Echec(messageDe(panne, EVALUATION_TARDIVE))
            }
            derniereOuverte.value = Ouverte(compte, id, etat)
        }
    }

    fun creer(compte: String, nom: String, trackIds: List<String> = emptyList()) =
        ecrire { depot.creer(compte, nom, trackIds) }

    fun renommer(compte: String, playlistId: String, nom: String) = ecrire { depot.renommer(compte, playlistId, nom) }

    fun ajouter(compte: String, playlistId: String, trackId: String) =
        ecrire { depot.ajouter(compte, playlistId, trackId) }

    fun retirer(compte: String, playlistId: String, position: Int, trackId: String) =
        ecrire { depot.retirer(compte, playlistId, position, trackId) }

    fun deplacer(compte: String, playlistId: String, depuis: Int, vers: Int, trackId: String) =
        ecrire { depot.deplacer(compte, playlistId, depuis, vers, trackId) }

    fun supprimer(compte: String, playlistId: String) = ecrire { depot.supprimer(compte, playlistId) }

    /**
     * Crée un lien de partage de [trackIds] (PL20). L'identifiant
     * d'opération est tiré ici, une fois par geste : Réessayer le reprend, et
     * le serveur ne crée pas deux liens.
     */
    fun partager(compte: String, trackIds: List<String>, description: String?) {
        partagerSous(UUID.randomUUID().toString(), compte, trackIds, description)
    }

    private fun partagerSous(operationId: String, compte: String, trackIds: List<String>, description: String?) {
        if (trackIds.isEmpty()) return
        if (trackIds.size > PARTAGE_MAX) {
            _avis.trySend(AvisDuServeur("Trop de titres pour un partage ($PARTAGE_MAX au plus)."))
            return
        }
        viewModelScope.launch {
            try {
                _liens.send(compte to depot.partager(compte, operationId, trackIds, description))
            } catch (_: PartageSansAdresse) {
                _avis.send(AvisDuServeur("Le serveur n'a pas d'adresse publique : impossible de partager."))
            } catch (panne: ServerException) {
                _avis.send(
                    AvisDuServeur("Le lien n'a pas pu être créé. ${messageDe(panne, INDISPONIBLE)}") {
                        partagerSous(operationId, compte, trackIds, description)
                    },
                )
            }
        }
    }

    private fun ecrire(ecriture: suspend () -> Boolean) {
        viewModelScope.launch {
            if (!ecriture()) _avis.send(AvisDuServeur("La modification n'a pas pu être enregistrée."))
        }
    }

    private suspend fun <T> lireAuMieux(lire: suspend () -> T): T? = try {
        lire()
    } catch (annulee: CancellationException) {
        throw annulee
    } catch (panne: ServerException) {
        Log.i(TAG, "Lecture directe des playlists impossible", panne)
        null
    }

    /** Ce que dit [panne] ; un `503` dit [sur503] : l'évaluation tardive, ou le serveur indisponible. */
    private fun messageDe(panne: ServerException, sur503: String): String = when (panne) {
        is ServerException.Unreachable -> "Le serveur est injoignable."
        is ServerException.Rejected -> if (panne.httpCode == HTTP_INDISPONIBLE) {
            sur503
        } else {
            "Le serveur a refusé la demande."
        }
        is ServerException.Unexpected -> if (panne.httpCode == HTTP_INDISPONIBLE) {
            sur503
        } else {
            "Le serveur a répondu de façon inattendue."
        }
        else -> "La session est fermée."
    }

    companion object {
        private const val TAG = "PlaylistsDuServeur"
        private const val ARRET_MS = 5_000L
        private const val SANS_COMPTE = "Aucun serveur n'est connecté."
        private const val EVALUATION_TARDIVE = "Le serveur n'a pas pu l'évaluer à temps."
        private const val INDISPONIBLE = "Le serveur est momentanément indisponible."

        /** Le plus de titres qu'un partage accepte (PL21). */
        const val PARTAGE_MAX = 400
        private const val HTTP_INDISPONIBLE = 503

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp
                PlaylistsDuServeurViewModel(
                    depot = app.container.playlistsDuServeur,
                    compteOuvert = app.container.donneesPersonnelles.compteOuvert,
                )
            }
        }
    }
}
