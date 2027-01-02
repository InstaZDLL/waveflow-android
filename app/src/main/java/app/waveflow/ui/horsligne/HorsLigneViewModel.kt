package app.waveflow.ui.horsligne

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.R
import app.waveflow.WaveFlowApp
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.Liaison
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.Geste
import app.waveflow.horsligne.MoteurHorsLigne
import app.waveflow.horsligne.Poids
import app.waveflow.horsligne.SuiteDuGeste
import app.waveflow.playback.ReseauDuMoment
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * L'avertissement d'avant une garde qui ne tient pas (HO17), et de quoi la
 * faire quand même.
 */
internal data class Avertissement(
    val compte: String,
    val geste: Geste,
    val pistes: List<String>,
    val manque: Manque,
    /** Ce que prendra chaque piste nouvelle. */
    val tailles: Map<String, Long> = emptyMap(),
)

/**
 * « Continuer sur les données mobiles », à confirmer (HO15).
 *
 * @property pistes celles que l'écran montre : l'accord ne vaut que pour elles.
 * @property octets `null` s'ils ne sont pas connus ; [calcul] dit s'ils se
 *   demandent encore.
 */
internal data class AccordADonner(
    val compte: String,
    val reseau: ReseauDuMoment,
    val pistes: Set<String>,
    val octets: Long? = null,
    val calcul: Boolean = false,
) {
    val titres: Int get() = pistes.size
}

/** Un album ou une playlist que [compte] veut garder, et dont la taille se demande encore. */
internal data class Preparation(val compte: String, val sorte: SorteDeGeste, val cible: String)

/**
 * La musique gardée, pour tous les écrans. [MoteurHorsLigne] reste la seule
 * porte : rien ici n'ouvre ni ne crée quoi que ce soit, tant qu'un geste ne le
 * demande pas.
 *
 * Chaque geste porte le compte que l'écran montrait ; le moteur le compare à
 * celui de la session.
 *
 * @param sessionRelue ce qui dit que [compteOuvert] est celui de la session relue.
 * @param compteOuvert le compte de la session, `null` sans session.
 */
@Suppress("TooManyFunctions") // Un geste de l'écran par fonction.
@OptIn(ExperimentalCoroutinesApi::class)
internal class HorsLigneViewModel(
    private val moteur: MoteurHorsLigne,
    sessionRelue: Flow<Boolean>,
    compteOuvert: Flow<String?>,
    reseaux: Flow<ReseauDuMoment>,
    val pochette: (empreinte: String) -> Uri?,
) : ViewModel() {

    /** Muet tant que la session n'est pas relue : son `null` d'alors ne veut rien dire. */
    private val compte = flow {
        val _ = sessionRelue.first { it }
        emitAll(compteOuvert)
    }.distinctUntilChanged()

    /** Sous un compte nouveau, rien de l'ancien ne reste le temps de la première lecture (HO35). */
    val vue: StateFlow<VueHorsLigne> = compte.flatMapLatest { compte ->
        if (compte == null) {
            flowOf(RIEN)
        } else {
            moteur.observer(compte).map { VueHorsLigne(compte, it) }
                .onStart { emit(VueHorsLigne(compte, EtatHorsLigne.Verification)) }
        }
    }.flowOn(Dispatchers.Default).tenu(PAS_ENCORE_LUE)

    val conditions: StateFlow<Conditions> =
        combine(moteur.observerLesCommandes(), moteur.activite, reseaux, ::Conditions).partage(Conditions())

    /** Ce que pèse la musique gardée, tous comptes compris ; `null` si elle ne se lit pas. */
    val poids: StateFlow<Poids?> =
        moteur.observerLePoids().partage(null)

    /** Les octets déjà reçus des pistes en route, relus tant qu'un écran les montre. */
    val octetsEnRoute: Flow<Long> = moteur.activite.map { it.enCours }.distinctUntilChanged().flatMapLatest { enCours ->
        if (!enCours) {
            flowOf(0L)
        } else {
            flow {
                while (true) {
                    emit(moteur.octetsEnRoute())
                    delay(1.seconds)
                }
            }
        }
    }

    private val avisADire = Channel<Int>(Channel.BUFFERED)

    /** Un geste qui n'a pas abouti, à dire en passant. */
    val avis: Flow<Int> = avisADire.receiveAsFlow()

    private val permissionADemander = Channel<Unit>(Channel.CONFLATED)

    /** C'est le moment de demander la permission de notifier (HO19). */
    val notificationsADemander: Flow<Unit> = permissionADemander.receiveAsFlow()

    /** Le prochain retrait à dire au compte ouvert (HO32), ou `null`. */
    val retraitADire: Flow<RetraitADireEntity?> = compte.flatMapLatest { compte ->
        compte?.let { moteur.retraitsADire(it).map { retraits -> retraits.firstOrNull() }.onStart { emit(null) } }
            ?: flowOf(null)
    }.distinctUntilChanged()

    fun retraitDit(retrait: RetraitADireEntity) {
        viewModelScope.launch { moteur.retraitDit(retrait) }
    }

    // Garder

    private val _enPreparation = MutableStateFlow<Set<Preparation>>(emptySet())

    /** Les gestes dont la taille se demande encore. */
    val enPreparation: StateFlow<Set<Preparation>> = _enPreparation.asStateFlow()

    /** Le dernier compte pour lequel les questions ont été triées. Fil principal seulement. */
    private var compteDesQuestions: String? = null

    /** Deux albums peuvent attendre leur taille ensemble : chacun aura sa question. */
    private val avertissements = MutableStateFlow<List<Avertissement>>(emptyList())
    val avertissement: StateFlow<Avertissement?> = combine(avertissements, compte) { avertissements, compte ->
        avertissements.firstOrNull { it.compte == compte }
    }.tenu(null)

    init {
        // Rouvrir un compte ne ramène pas la question qu'il avait laissée.
        viewModelScope.launch {
            compte.collect { ouvert ->
                compteDesQuestions = ouvert
                avertissements.update { tous -> tous.filter { it.compte == ouvert } }
            }
        }
    }

    /**
     * « Garder hors ligne » (HO1). Un album ou une playlist qui ne tiendrait
     * pas le dit d'abord (HO17). Une taille que le serveur ne donne pas, ou pas
     * assez vite, n'arrête rien : la limite, elle, tiendra.
     */
    fun garder(compte: String, geste: Geste, pistes: List<String>) {
        if (geste.sorte == SorteDeGeste.PISTE) {
            viewModelScope.launch { retenir(compte, geste, pistes) }
            return
        }
        val cle = Preparation(compte, geste.sorte, geste.cible)
        if (cle in _enPreparation.value) return
        _enPreparation.update { it + cle }
        viewModelScope.launch {
            try {
                val pesee = withTimeoutOrNull(ATTENTE_DE_LA_TAILLE) { peserAvant(compte, pistes) } ?: Pesee()
                if (pesee.manque == null) {
                    retenir(compte, geste, pistes, pesee.tailles)
                } else if (compte == compteDesQuestions) {
                    avertissements.update { it + Avertissement(compte, geste, pistes, pesee.manque, pesee.tailles) }
                }
            } finally {
                _enPreparation.update { it - cle }
            }
        }
    }

    /** @property tailles ce que prendra chaque piste nouvelle : gardées avec le geste, le suivant les compte. */
    private class Pesee(val tailles: Map<String, Long> = emptyMap(), val manque: Manque? = null)

    private suspend fun peserAvant(compte: String, pistes: List<String>): Pesee {
        val dejaLa = vue.first { it.compte == compte && it.etat != EtatHorsLigne.Verification }
        val nouvelles = pistes.toSet() - dejaLa.toutes
        val poids = if (nouvelles.isEmpty()) null else moteur.peser()
        val tailles = poids?.let { moteur.peserSurLeServeur(compte, nouvelles) } ?: return Pesee()
        val limite = moteur.observerLesCommandes().first().limite
        return Pesee(tailles, manqueDePlace(tailles.values.sum(), poids.aVenir[compte] ?: 0L, poids, limite))
    }

    fun garderQuandMeme(avertissement: Avertissement) {
        renoncer(avertissement)
        viewModelScope.launch {
            retenir(avertissement.compte, avertissement.geste, avertissement.pistes, avertissement.tailles)
        }
    }

    fun renoncer(avertissement: Avertissement) = avertissements.update { it - avertissement }

    private suspend fun retenir(
        compte: String,
        geste: Geste,
        pistes: List<String>,
        tailles: Map<String, Long> = emptyMap(),
    ) {
        if (dire(moteur.garder(compte, geste, pistes, tailles)) && moteur.notificationsADemander()) {
            val _ = permissionADemander.trySend(Unit)
        }
    }

    // Retirer, réessayer

    fun retirer(compte: String, sorte: SorteDeGeste, cible: String) = faire { moteur.retirer(compte, sorte, cible) }

    fun retirerTout(compte: String) = faire { moteur.retirerTout(compte) }

    /** @param ouvert le compte que l'écran montrait, `null` sans session. */
    fun effacerLesAutresComptes(ouvert: String?) = faire { moteur.effacerLesAutresComptes(ouvert) }

    /** « Réessayer » (HO22) : celles de [pistes] qui ont échoué. */
    fun reessayer(compte: String, pistes: Collection<String>) = faire {
        pistes.map { moteur.reessayer(compte, it) }.firstOrNull { it != SuiteDuGeste.FAIT } ?: SuiteDuGeste.FAIT
    }

    private fun faire(geste: suspend () -> SuiteDuGeste) {
        viewModelScope.launch { dire(geste()) }
    }

    private fun dire(suite: SuiteDuGeste): Boolean {
        when (suite) {
            SuiteDuGeste.FAIT -> return true
            SuiteDuGeste.AUTRE_COMPTE -> avertir(R.string.hl_autre_compte)
            SuiteDuGeste.INDISPONIBLE -> avertir(R.string.hl_geste_impossible)
        }
        return false
    }

    private fun avertir(@StringRes texte: Int) {
        val _ = avisADire.trySend(texte)
    }

    // La pause, le réseau, la limite

    fun mettreEnPause(pause: Boolean) = regler { moteur.mettreEnPause(pause) }

    fun toujoursSurMobiles(oui: Boolean) = regler { moteur.toujoursSurMobiles(oui) }

    fun limiter(octets: Long?) = regler { moteur.limiter(octets) }

    private fun regler(reglage: suspend () -> Boolean) {
        viewModelScope.launch { if (!reglage()) avertir(R.string.hl_reglage_impossible) }
    }

    private val accordDemande = MutableStateFlow<String?>(null)

    /**
     * L'accord à confirmer, tenu à jour : il porte sur ce qui attend, et nomme
     * le réseau de l'instant. Il se ferme si plus rien ne l'attend.
     */
    val accord: StateFlow<AccordADonner?> = accordDemande.flatMapLatest { demande ->
        if (demande == null) return@flatMapLatest flowOf(null)
        combine(vue, conditions) { vue, conditions ->
            val attendent = vue.takeIf { it.compte == demande }?.sansAccord(vue.toutes, conditions.commandes).orEmpty()
            attendent.map { it.pisteId to it.taille } to conditions.reseau
        }.distinctUntilChanged().flatMapLatest { (attendent, reseau) ->
            if (attendent.isEmpty() || reseau.liaison != Liaison.FACTUREE) {
                // Sans quoi la question reviendrait d'elle-même avec le prochain réseau facturé.
                val _ = accordDemande.compareAndSet(demande, null)
                flowOf(null)
            } else {
                volumeDe(AccordADonner(demande, reseau, attendent.map { it.first }.toSet()), attendent)
            }
        }
    }.tenu(null)

    private fun volumeDe(accord: AccordADonner, attendent: List<Pair<String, Long?>>) = flow {
        val connus = attendent.sumOf { it.second ?: 0L }
        val inconnues = attendent.filter { it.second == null }.map { it.first }
        if (inconnues.isNotEmpty()) {
            emit(accord.copy(calcul = true))
            val lues = withTimeoutOrNull(ATTENTE_DE_LA_TAILLE) { moteur.peserSurLeServeur(accord.compte, inconnues) }
            // Une seule taille qui manque, et le total serait trop bas.
            val toutes = lues?.takeIf { it.keys.containsAll(inconnues) }
            emit(accord.copy(octets = toutes?.let { connus + it.values.sum() }))
        } else {
            emit(accord.copy(octets = connus))
        }
    }

    fun demanderLAccord(compte: String) {
        accordDemande.value = compte
    }

    fun refuserLAccord() {
        accordDemande.value = null
    }

    /** Vaut pour ce que montrait [accord], et rien de plus (HO15). */
    fun donnerLAccord(accord: AccordADonner) {
        accordDemande.value = null
        faire { moteur.continuerSurMobiles(accord.compte, accord.pistes) }
    }

    /** Ce qui ne dépend d'aucun compte : relu au retour de l'écran, sa dernière valeur en attendant. */
    private fun <T> Flow<T>.partage(depart: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), depart)

    /**
     * Ce qui nomme un compte se suit aussi sans écran. Arrêté puis repris, il
     * montrerait au retour soit un compte fermé entre-temps, soit une page vide
     * qui perdrait sa place et fermerait ses questions.
     */
    private fun <T> Flow<T>.tenu(depart: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.Lazily, depart)

    companion object {
        private const val ARRET_MS = 5_000L

        /** Au-delà, le geste n'attend plus le serveur. */
        private val ATTENTE_DE_LA_TAILLE = 4.seconds

        private val RIEN = VueHorsLigne(compte = null, etat = EtatHorsLigne.Verification)
        private val PAS_ENCORE_LUE =
            VueHorsLigne(compte = null, etat = EtatHorsLigne.Verification, sessionRelue = false)

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as WaveFlowApp
                HorsLigneViewModel(
                    moteur = app.container.moteurHorsLigne,
                    sessionRelue = app.container.serverSessionRepository.restored,
                    compteOuvert = app.container.donneesPersonnelles.compteOuvert,
                    reseaux = app.container.reseauxDuMoment,
                    pochette = app.container::adresseDePochette,
                )
            }
        }
    }
}
