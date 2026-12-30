package app.waveflow.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.LibraryStore
import app.waveflow.data.remote.CatalogueDuServeur
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.FiltresDesComptes
import app.waveflow.data.remote.ReleveDuCatalogue
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** Où en est la lecture de la copie du catalogue. */
enum class LectureDeLaCopie { EN_COURS, ILLISIBLE, PRETE }

/**
 * Tout ce que montrent Albums, Artistes et Titres, en un seul état : le filtre,
 * les listes et l'avis sont toujours ceux d'une même session (U7).
 *
 * @property session la session dont viennent le filtre et les éléments du
 *   serveur ; `null` sans session, et les listes ne tiennent alors que l'appareil (U5).
 * @property catalogue l'état de la copie, pour l'avis ; `null` tant qu'il ne se lit pas.
 */
class EtatDeLaBibliotheque(
    val session: SessionDesignee? = null,
    val filtre: FiltreDeSource = FiltreDeSource.Tout,
    val listes: ListesMelees = ListesMelees(Library()),
    val copie: LectureDeLaCopie = LectureDeLaCopie.EN_COURS,
    val catalogue: EtatDuCatalogue? = null,
) {
    /**
     * Cet état, s'il peut se montrer sous [ouverte] : aucune ligne du serveur,
     * aucun filtre ni avis ne se montre sous une autre session que la sienne.
     * L'appareil, lui, reste : il n'est d'aucune session, et le retirer un
     * instant ferait perdre la position de la liste (E3). Un état sans session
     * ne tient que lui, et se montre toujours.
     */
    fun sous(ouverte: SessionDesignee?): EtatDeLaBibliotheque =
        if (session == null || session == ouverte) {
            this
        } else {
            EtatDeLaBibliotheque(ouverte, listes = listes.appareilSeul)
        }
}

/**
 * La bibliothèque des écrans : l'appareil ([LibraryStore]) et la copie du
 * compte ouvert ([CatalogueDuServeur]), sous le filtre que ce compte garde
 * (`docs/bibliotheque-unifiee.md`, U1 à U18).
 *
 * Les listes se rangent sur [calcul], jamais sur le fil principal ni pendant
 * une composition.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val libraryStore: LibraryStore,
    private val serverSession: ServerSessionRepository,
    private val filtres: FiltresDesComptes,
    private val catalogue: CatalogueDuServeur,
    private val releve: ReleveDuCatalogue,
    private val calcul: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val library: StateFlow<Library> = libraryStore.library

    val session: StateFlow<ServerSession> = serverSession.session

    /**
     * Vrai dès la première ouverture de la Bibliothèque ou de la Recherche : la
     * copie ne se lit pas avant, et se tient ensuite à jour, pour qu'un retour sur la liste la
     * retrouve telle quelle.
     */
    private val ouverte = MutableStateFlow(false)

    /** L'état publié. Il peut avoir une session de retard : il ne se montre que par [aMontrer]. */
    val etat: StateFlow<EtatDeLaBibliotheque> =
        session.map { serverSession.designee() }
            .distinctUntilChanged()
            .flatMapLatest { if (it == null) deLAppareil() else sousLaSession(it) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, EtatDeLaBibliotheque())

    /**
     * [publie] tel qu'il peut se montrer maintenant. La session se lit à
     * l'instant : l'état suivant se calcule encore quand elle change, et celui
     * d'avant ne doit pas rester une image de plus (U7).
     */
    fun aMontrer(publie: EtatDeLaBibliotheque): EtatDeLaBibliotheque = publie.sous(serverSession.designee())

    private fun deLAppareil(): Flow<EtatDeLaBibliotheque> =
        library.mapLatest { EtatDeLaBibliotheque(listes = ListesMelees(it).preparer()) }.flowOn(calcul)

    private fun sousLaSession(session: SessionDesignee): Flow<EtatDeLaBibliotheque> = combine(
        listesDe(session),
        filtres.de(session.compte),
        // Un état d'une autre session peut encore passer ; et l'avis ne retient
        // pas les listes : son premier état se lit dans la base. Non éprouvés.
        catalogue.etat.filter { it.session == session }.map<EtatDuCatalogue, EtatDuCatalogue?> { it }
            .onStart { emit(null) },
    ) { (listes, copie), filtre, etatDuCatalogue ->
        EtatDeLaBibliotheque(session, filtre, listes, copie, etatDuCatalogue)
    }

    private fun listesDe(session: SessionDesignee): Flow<Pair<ListesMelees, LectureDeLaCopie>> = flow {
        var appareilMontre = false
        var relu = false
        var precedent: Library? = null
        var melees: ListesMelees? = null
        emitAll(
            combine(library, contenuDe(session)) { appareil, contenu -> appareil to contenu }
                .transformLatest { (appareil, contenu) ->
                    // Avant tout calcul : l'état suivant peut couper celui-ci. Course non éprouvée.
                    // Ce qui suit un échec le relit, même si la lecture, trop brève, ne s'est pas vue passer.
                    val suitUnEchec = precedent?.errorMessage != null && precedent !== appareil
                    precedent = appareil
                    if (appareil.isLoading || suitUnEchec) {
                        appareilMontre = false
                        relu = suitUnEchec || appareil.relecture
                    }
                    if (contenu is ContenuDuCatalogue.Pret) {
                        // L'appareil n'attend jamais le serveur (U13), pas même le temps de les mêler.
                        // Le filtre « Serveur », lui, garde la liste qu'il montrait déjà, et « Tout »
                        // aussi après une relecture, qui n'y laissait que le serveur (E7). Un appareil
                        // vide n'a rien à montrer d'avance : il se dirait vide à tort (non éprouvé).
                        if (!appareilMontre && !appareil.isLoading && !appareil.isEmpty) {
                            emit(
                                ListesMelees(appareil, enAttendant = melees, apresRelecture = relu).preparer() to
                                    if (melees == null) LectureDeLaCopie.EN_COURS else LectureDeLaCopie.PRETE,
                            )
                        }
                        val pretes = ListesMelees(appareil, contenu).preparer()
                        melees = pretes
                        emit(pretes to LectureDeLaCopie.PRETE)
                    } else {
                        val illisible = contenu is ContenuDuCatalogue.Illisible
                        emit(
                            ListesMelees(appareil).preparer() to
                                if (illisible) LectureDeLaCopie.ILLISIBLE else LectureDeLaCopie.EN_COURS,
                        )
                    }
                    appareilMontre = !appareil.isLoading
                },
        )
    }.flowOn(calcul)

    /**
     * La copie de [session] et d'aucune autre : le catalogue suit la session de
     * son côté, et peut avoir un temps de retard. Course non éprouvée.
     */
    private fun contenuDe(session: SessionDesignee): Flow<ContenuDuCatalogue> =
        ouverte.flatMapLatest { if (it) catalogue.contenu else flowOf(ContenuDuCatalogue.Chargement) }
            .map { contenu ->
                val sienne = when (contenu) {
                    is ContenuDuCatalogue.Pret -> contenu.session == session
                    is ContenuDuCatalogue.Illisible -> contenu.session == session
                    else -> false
                }
                if (sienne) contenu else ContenuDuCatalogue.Chargement
            }
            .distinctUntilChanged()

    /** Le MediaStore n'est lisible qu'une fois la permission audio accordée. */
    fun onAudioAccessGranted() = libraryStore.load()

    fun retry() = libraryStore.retry()

    /** Albums, Artistes ou Titres s'ouvre : la copie se lit, et se relève si elle date (U14). */
    fun bibliothequeOuverte() {
        ouverte.value = true
        releve.bibliothequeOuverte()
    }

    /**
     * La Recherche s'ouvre : la copie se lit. Rien ne se relève pour autant,
     * U14 ne le prévoit qu'à l'ouverture de la Bibliothèque.
     */
    fun rechercheOuverte() {
        ouverte.value = true
    }

    /**
     * Garde [filtre] pour le compte de [session], celle que l'écran montrait au
     * toucher ; rien si elle s'est fermée depuis (U2, E4).
     */
    fun filtrer(session: SessionDesignee, filtre: FiltreDeSource) {
        viewModelScope.launch { val _ = filtres.garder(session, filtre) }
    }

    fun reessayerLeCatalogue() = releve.reessayer()

    fun releverMaintenant() = releve.releverMaintenant()

    /**
     * Donne l'accord que [demande] propose. Une demande remplacée entre-temps
     * ne donne rien, et rien n'est annoncé : celle qui la remplace se montre à
     * sa place, avec ses propres volumes.
     */
    fun accepter(demande: DemandeDAccord) {
        val _ = releve.accepter(demande)
    }

    fun refuser(demande: DemandeDAccord) = releve.refuser(demande)

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = (this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp)
                    .container
                LibraryViewModel(
                    libraryStore = container.libraryStore,
                    serverSession = container.serverSessionRepository,
                    filtres = container.filtresDesComptes,
                    catalogue = container.catalogueDuServeur,
                    releve = container.releveDuCatalogue,
                )
            }
        }
    }
}
