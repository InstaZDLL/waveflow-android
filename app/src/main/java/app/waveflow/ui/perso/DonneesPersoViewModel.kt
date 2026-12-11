package app.waveflow.ui.perso

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.remote.DonneesPersonnelles
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.EtatDeLaVue
import app.waveflow.data.remote.FichesDuServeur
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.playback.LectureEnCours
import app.waveflow.playback.RepriseAuSignet
import app.waveflow.playback.SignetsDuLecteur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Une écriture que l'écran dit ratée, et qu'il propose de réessayer. */
sealed interface EchecPerso {
    val message: String

    /** « Depuis le début » : la base a refusé d'effacer le signet (D29). */
    data class SignetNonEfface(val reprise: RepriseAuSignet) : EchecPerso {
        override val message = "Le signet n'a pas pu être effacé."
    }

    /**
     * « Se déconnecter et effacer ses données » : déconnecté, mais rien n'est
     * effacé (D8 bis). La demande vaut pour la session fermée quand [compte]
     * avait été ouvert [ouvertures] fois.
     */
    data class DonneesNonEffacees(val compte: String, val ouvertures: Int) : EchecPerso {
        override val message = "Déconnecté, mais les données du compte n'ont pas pu être effacées."
    }
}

/**
 * Les favoris, les notes, l'historique et les signets du compte ouvert, pour
 * les écrans (`docs/donnees-personnelles.md`, D23 à D29). Toute écriture passe
 * par la file ([DonneesPersonnelles]) : rien n'attend le réseau.
 */
class DonneesPersoViewModel(
    private val donnees: DonneesPersonnelles,
    private val fiches: FichesDuServeur,
    private val signets: SignetsDuLecteur,
) : ViewModel() {

    /** Les reprises au signet, que l'écran annonce (D29). */
    val reprises: SharedFlow<RepriseAuSignet> = signets.reprises

    private val _echecs = Channel<EchecPerso>(Channel.BUFFERED)

    /**
     * Ce qui n'a pas pu s'écrire et se réessaie : l'écran le dit ([reessayer]).
     * Un échec attend qu'on le lise : l'écran qui l'a demandé a pu se fermer,
     * ou l'activité se recréer.
     */
    val echecs: Flow<EchecPerso> = _echecs.receiveAsFlow()

    /**
     * La lecture en cours, que tient le service : sa piste et le compte ouvert
     * quand elle a commencé (N3). Un écran rouvert pendant la lecture la
     * retrouve telle quelle, même si la session a changé depuis.
     */
    val lecture: StateFlow<LectureEnCours?> = signets.lecture

    /**
     * « Depuis le début », touché sur l'avis de [reprise] (D29) : si la
     * lecture reprise est toujours celle en cours, [sauter] demande au service
     * le retour au début, et le signet ne s'efface que s'il l'a fait. Sinon
     * rien : l'avis est d'une autre lecture — une autre piste, ou le même
     * titre relancé —, qu'on ne ramène pas au début ; ou le service a refusé
     * le saut, ou n'est pas lié.
     *
     * Le tout dans la portée du ViewModel : l'écran qui l'a demandé peut
     * s'en aller pendant que le service répond (une rotation), le signet
     * s'efface quand même si le saut est fait.
     *
     * @param sauter le retour au début de la lecture de ce numéro ; vrai si
     *   le service l'a fait.
     * @return vrai si la piste est revenue au début.
     */
    suspend fun depuisLeDebut(reprise: RepriseAuSignet, sauter: suspend (lecture: Long) -> Boolean): Boolean =
        viewModelScope.async {
            val fait = lecture.value?.numero == reprise.lecture && sauter(reprise.lecture)
            if (fait) effacerLeSignet(reprise)
            fait
        }.await()

    private fun effacerLeSignet(reprise: RepriseAuSignet) {
        viewModelScope.launch {
            if (!signets.depuisLeDebut(reprise).await()) _echecs.send(EchecPerso.SignetNonEfface(reprise))
        }
    }

    /**
     * Réessaie [echec], sans session : il garde son compte. Un réessai devenu
     * sans objet ne fait rien : le signet d'une lecture qui n'est plus en
     * cours (le même titre relancé a pu en poser un autre, D29), ou les
     * données d'un compte rouvert depuis (D8 bis).
     */
    fun reessayer(echec: EchecPerso) {
        when (echec) {
            is EchecPerso.SignetNonEfface ->
                if (lecture.value?.numero == echec.reprise.lecture) {
                    effacerLeSignet(echec.reprise)
                } else {
                    Log.i(TAG, "Réessai d'un signet d'une lecture qui n'est plus en cours : abandonné")
                }
            is EchecPerso.DonneesNonEffacees ->
                viewModelScope.launch { effacerLesDonnees(echec.compte, echec.ouvertures) }
        }
    }

    /** Ce que montre la page des favoris : chargement, sans session, base illisible ou la vue. */
    val etat: StateFlow<EtatDeLaVue> = donnees.etatOuvert
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), EtatDeLaVue.Chargement)

    /** Ce que montrent les cœurs et les notes ; `null` tant qu'il n'y a pas de vue à montrer. */
    val vue: StateFlow<VueDesDonnees?> = etat
        .map { (it as? EtatDeLaVue.Prete)?.vue }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), null)

    /** Avancée par une demande de fiche quand l'observation des fiches est tombée. */
    private val relanceDesFiches = MutableStateFlow(0)

    private val _fichesEnPanne = MutableStateFlow(false)

    /**
     * Vrai depuis que l'observation des fiches est tombée, jusqu'à sa relance
     * ou au compte suivant. Une ligne sans fiche le lit : elle dit « Fiche
     * indisponible » et propose de réessayer, même si sa demande avait abouti
     * (D27).
     */
    val fichesEnPanne: StateFlow<Boolean> = _fichesEnPanne.asStateFlow()

    /**
     * Les fiches connues du compte ouvert (D27), avec ce compte. Arrêtée,
     * l'observation oublie sa dernière valeur : celle d'un compte quitté ne
     * revient pas au premier abonné suivant. Tombée sur une base illisible,
     * elle repart à la demande de fiche suivante ([demanderFiche]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val fichesConnues: StateFlow<Map<EntiteDuServeur, FicheEntity>> = donnees.compteOuvert
        .combine(relanceDesFiches) { compte, _ -> compte }
        .flatMapLatest { compte ->
            // Des flux Room : une base illisible ne montre aucune fiche (pas
            // celles du compte d'avant), sans couper l'observation des
            // comptes qui suivent.
            (compte?.let(fiches::fiches) ?: flowOf(emptyMap()))
                // Une observation qui commence n'est pas en panne : celle d'un
                // compte quitté ne passe pas au suivant.
                .onStart { _fichesEnPanne.value = false }
                .catch {
                    Log.w(TAG, "Fiches illisibles", it)
                    _fichesEnPanne.value = true
                    emit(emptyMap())
                }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ARRET_MS, replayExpirationMillis = 0),
            emptyMap(),
        )

    /** Le cœur touché sur [entite], sous [compte], celui que l'écran montrait (D24). */
    fun basculerFavori(compte: String, entite: EntiteDuServeur) {
        auMieux("Favori non enregistré") { donnees.basculerFavori(compte, entite) }
    }

    /** La note [note] posée sur [entite], sous [compte], celui que l'écran montrait (D25). */
    fun noter(compte: String, entite: EntiteDuServeur, note: Int) {
        auMieux("Note non enregistrée") { donnees.noter(compte, entite, note) }
    }

    /** Une base illisible ne fait pas tomber l'écran : le toucher se perd, rien d'autre. */
    private fun auMieux(echec: String, ecrire: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                ecrire()
            } catch (annulee: CancellationException) {
                throw annulee
            } catch (panne: Exception) {
                Log.w(TAG, echec, panne)
            }
        }
    }

    /**
     * Demande la fiche de [entite] pour une ligne composée, et attend : la
     * composition qui l'appelle l'annule en sortant (D27).
     *
     * Si l'observation des fiches est tombée, la demande la relance : une
     * fiche rangée doit se voir sans quitter la page.
     *
     * @return faux si la fiche n'a pas pu être lue, ou si l'observation est
     *   déjà retombée : la ligne propose de réessayer. Si elle retombe plus
     *   tard, [fichesEnPanne] le dit à la ligne.
     */
    suspend fun demanderFiche(entite: EntiteDuServeur): Boolean {
        val compte = vue.value?.compte ?: return true
        if (_fichesEnPanne.compareAndSet(expect = true, update = false)) relanceDesFiches.update { it + 1 }
        return fiches.demander(compte, entite) && !_fichesEnPanne.value
    }

    /**
     * Relance une relève : la page des favoris s'ouvre (D10), ou propose de
     * réessayer une base illisible, dont la lecture repart aussi.
     */
    fun relever() = donnees.relever()

    /**
     * Efface ce que le compte de [fermee] garde sur le téléphone (D8 bis).
     * Appelée une fois cette session fermée : une réponse partie avant ne
     * recrée plus rien. Rien si le compte s'est rouvert depuis.
     *
     * Un échec ne lève rien : il se dit par [echecs], d'où qu'on vienne, et
     * se réessaie sans rouvrir la session — pas après : un compte rouvert
     * depuis garde ses données.
     */
    suspend fun effacerLesDonnees(fermee: SessionDesignee) = effacerLesDonnees(fermee.compte, fermee.ouvertures)

    private suspend fun effacerLesDonnees(compte: String, ouvertures: Int) {
        // Commencé, il va au bout : l'écran qui l'a demandé se ferme.
        val efface = withContext(NonCancellable) {
            try {
                // Faux pour une demande abandonnée : rien à réessayer.
                donnees.effacerLesDonnees(compte, ouvertures)
                true
            } catch (annulee: CancellationException) {
                throw annulee
            } catch (panne: Exception) {
                // Pas seulement la base : rien ne doit quitter ce chemin sans
                // que l'écran le dise et propose de réessayer.
                Log.w(TAG, "Données du compte non effacées", panne)
                false
            }
        }
        if (!efface) _echecs.send(EchecPerso.DonneesNonEffacees(compte, ouvertures))
    }

    companion object {
        private const val ARRET_MS = 5_000L
        private const val TAG = "DonneesPersoViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as WaveFlowApp
                DonneesPersoViewModel(
                    donnees = app.container.donneesPersonnelles,
                    fiches = app.container.fichesDuServeur,
                    signets = app.container.signetsDuLecteur,
                )
            }
        }
    }
}
