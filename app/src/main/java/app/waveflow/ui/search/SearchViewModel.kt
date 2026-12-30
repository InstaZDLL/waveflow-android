package app.waveflow.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.remote.CATALOG_PAGE_SIZE
import app.waveflow.data.remote.PageDeRecherche
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.RemoteSearchResults
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.filtreApplique
import app.waveflow.ui.server.catalog.enMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** Où l'on cherche : ce que [listes] montrent sous [source], pour [session]. */
data class Fonds(val session: SessionDesignee?, val source: FiltreDeSource, val listes: ListesMelees)

/** Ce que [requete] a trouvé dans [fonds], l'appareil et la copie. */
class Trouvaille(val requete: String, val fonds: Fonds, val resultats: ResultatsMeles)

/**
 * Une recherche à faire sur le serveur, et sur lui seul : [bibliotheques] n'ont
 * pas de copie, `null` pour toutes celles du compte (U21).
 */
data class DemandeAuServeur(val session: SessionDesignee, val requete: String, val bibliotheques: Set<String>?)

/** La partie « Sur le serveur », et la [demande] à laquelle elle répond. */
data class ReponseDuServeur(
    val demande: DemandeAuServeur,
    val trouve: TrouveSurLeServeur = TrouveSurLeServeur(),
    val enCours: Boolean = false,
    val erreur: String? = null,
)

/**
 * La recherche commune à l'appareil et au serveur, sous le filtre de la
 * Bibliothèque (`docs/bibliotheque-unifiee.md`, U19 à U21).
 *
 * Ce qu'il publie peut avoir une session, une requête ou un filtre de retard :
 * chaque résultat dit à quoi il répond, et l'écran ne montre que ce qui répond
 * à ce qu'on lui demande maintenant ([vueDeLaRecherche]).
 *
 * @param etat les listes de la Bibliothèque : la recherche n'en range pas d'autres.
 * @param demander une page de recherche du serveur, sous la session dite et aucune autre.
 * @param calcul le fil des clés, des comparaisons et de la fonte des pages, jamais le fil principal.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    etat: Flow<EtatDeLaBibliotheque>,
    private val demander: suspend (SessionDesignee, PageDeRecherche) -> RemoteSearchResults,
    private val calcul: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val sansPermission = MutableStateFlow(false)
    private val ouverte = MutableStateFlow(false)

    /** Ce que le bouton « Chercher sur le serveur » a demandé, session et requête. */
    private val appuyee = MutableStateFlow<Pair<SessionDesignee, String>?>(null)

    /** « Plus de titres », « Réessayer » : la page suivante de la réponse en cours. */
    private val suites = Channel<Unit>(Channel.CONFLATED)

    /**
     * Les clés se préparent à l'ouverture de l'écran, et se refont quand les
     * listes ou la source changent ; une frappe ne fait que les comparer. Elles
     * se rendent quand l'écran est quitté, la dernière trouvaille reste.
     */
    val trouvaille: StateFlow<Trouvaille?> =
        combine(etat, sansPermission) { bibliotheque, sans ->
            Fonds(bibliotheque.session, sourceCherchee(bibliotheque, sans), bibliotheque.listes)
        }
            .distinctUntilChanged()
            .mapLatest { fonds -> fonds to IndexDeRecherche(fonds.listes, fonds.source) }
            .let { index ->
                combine(index, _query) { (fonds, cles), requete -> Triple(fonds, cles, requete.trim()) }
            }
            .distinctUntilChanged()
            .mapLatest { (fonds, cles, requete) -> Trouvaille(requete, fonds, cles.chercher(requete)) }
            .flowOn(calcul)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /**
     * Ce qui est à demander maintenant, `null` tant que l'écran n'est pas
     * ouvert : une requête restée dans le champ se relancerait sinon à chaque
     * connexion.
     */
    private val voulues: StateFlow<Voulue?> =
        combine(etat, _query, sansPermission, appuyee, ouverte) { bibliotheque, requete, sans, appui, vue ->
            if (vue) voulue(bibliotheque, requete, sans, appui) else null
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * La réponse du serveur, gardée tant que rien n'en change la demande :
     * ouvrir un album trouvé puis revenir retrouve ses pages. L'écran quitté
     * n'en change donc rien.
     */
    val reponse: StateFlow<ReponseDuServeur?> =
        voulues
            .filterNotNull()
            .distinctUntilChanged()
            .flatMapLatest { (demande, parAppui) ->
                if (demande == null) flowOf(null) else interroger(demande, attendre = !parAppui)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** La demande à faire partir, et si c'est un appui qui la fait. */
    private data class Voulue(val demande: DemandeAuServeur?, val parAppui: Boolean = false)

    /** Sous « Serveur », la demande part avec la requête ; sous « Tout », sur l'appui du bouton (U21). */
    private fun voulue(
        etat: EtatDeLaBibliotheque,
        requete: String,
        sansPermission: Boolean,
        appui: Pair<SessionDesignee, String>?,
    ): Voulue {
        val demande = demandeAuServeur(etat, requete, sansPermission)
        val parAppui = demande != null && appui == demande.session to demande.requete
        val delleMeme = filtreApplique(etat, sansPermission) == FiltreDeSource.Serveur
        return if (parAppui || delleMeme) Voulue(demande, parAppui) else Voulue(null)
    }

    /**
     * Le délai de grâce est dans ce flux, et non avant : une frappe annule
     * aussitôt l'attente comme l'appel en cours. Un appui, lui, n'attend pas.
     * Chaque page refond toutes celles d'avant : c'est le travail de [calcul].
     */
    private fun interroger(demande: DemandeAuServeur, attendre: Boolean): Flow<ReponseDuServeur?> = flow {
        val lecture = LectureParBibliotheque(demande.requete, demande.bibliotheques, CATALOG_PAGE_SIZE) {
            demander(demande.session, it)
        }
        var reponse = ReponseDuServeur(demande, enCours = true)
        emit(reponse)
        if (attendre) {
            delay(DELAI_DE_FRAPPE_MS)
            // L'écran a pu se quitter pendant l'attente : la demande part à son
            // retour, si elle est encore voulue. Guetter le seul retour la ferait
            // partir avant que celle qui la remplace ne l'annule.
            val _ = voulues.first { it?.demande == demande }
        }
        while (true) {
            reponse = try {
                reponse.copy(trouve = withContext(calcul) { lecture.lireLaSuite() }, enCours = false)
            } catch (annulation: CancellationException) {
                throw annulation
            } catch (panne: Exception) {
                reponse.copy(enCours = false, erreur = panne.enMessage())
            }
            // Un appui resté d'une réponse d'avant n'est pas pour celle-ci.
            val _ = suites.tryReceive()
            emit(reponse)
            suites.receive()
            reponse = reponse.copy(enCours = true, erreur = null)
            emit(reponse)
        }
    }

    /** Une requête modifiée oublie l'appui : y revenir en tapant ne la redemande pas. */
    fun onQueryChange(value: String) {
        if (value.trim() != _query.value.trim()) appuyee.value = null
        _query.value = value
    }

    /** L'écran s'ouvre, ou se quitte. */
    fun ecranOuvert(oui: Boolean) {
        ouverte.value = oui
    }

    /** Sans la permission audio, seul le serveur se cherche (U6). */
    fun accesALAppareil(accorde: Boolean) {
        sansPermission.value = !accorde
    }

    /** Cherche sur le serveur ce que [demande] dit, telle que l'écran la montrait à l'appui. */
    fun chercherSurLeServeur(demande: DemandeAuServeur) {
        appuyee.value = demande.session to demande.requete
    }

    /** Demande la page suivante de la réponse montrée, ou refait celle qui a échoué. */
    fun suiteDuServeur() {
        val _ = suites.trySend(Unit)
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        /** De quoi laisser finir un mot avant d'interroger le serveur. */
        internal const val DELAI_DE_FRAPPE_MS = 300L

        /** @param etat les listes de la Bibliothèque, que tient le ViewModel voisin, de même durée de vie. */
        fun factory(etat: Flow<EtatDeLaBibliotheque>): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp
                SearchViewModel(etat, app.container.catalogRepository::chercher)
            }
        }
    }
}
