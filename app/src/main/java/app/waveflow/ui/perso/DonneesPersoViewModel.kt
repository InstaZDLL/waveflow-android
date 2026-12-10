package app.waveflow.ui.perso

import android.database.sqlite.SQLiteException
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
import app.waveflow.data.remote.FichesDuServeur
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.playback.RepriseAuSignet
import app.waveflow.playback.SignetsDuLecteur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Une écriture que l'écran dit ratée, et qu'il propose de réessayer. */
sealed interface EchecPerso {
    val message: String

    /** « Depuis le début » : la base a refusé d'effacer le signet (D29). */
    data class SignetNonEfface(val reprise: RepriseAuSignet) : EchecPerso {
        override val message = "Le signet n'a pas pu être effacé."
    }

    /** « Se déconnecter et effacer ses données » : déconnecté, mais rien n'est effacé (D8 bis). */
    data class DonneesNonEffacees(val compte: String) : EchecPerso {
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
     * « Depuis le début », touché sur l'avis de [reprise] alors que joue
     * [pisteEnCours] : le signet s'efface (D29), si la piste reprise joue
     * encore. Sinon rien : l'avis est d'une autre piste, qu'on ne ramène pas
     * au début.
     *
     * @return vrai si la piste en cours doit revenir au début.
     */
    fun depuisLeDebut(reprise: RepriseAuSignet, pisteEnCours: String?): Boolean {
        if (pisteEnCours != reprise.mediaId) return false
        effacerLeSignet(reprise)
        return true
    }

    private fun effacerLeSignet(reprise: RepriseAuSignet) {
        viewModelScope.launch {
            if (!signets.depuisLeDebut(reprise).await()) _echecs.send(EchecPerso.SignetNonEfface(reprise))
        }
    }

    /** Réessaie [echec], sans session : il garde son compte. */
    fun reessayer(echec: EchecPerso) {
        when (echec) {
            is EchecPerso.SignetNonEfface -> effacerLeSignet(echec.reprise)
            is EchecPerso.DonneesNonEffacees -> viewModelScope.launch { effacerLesDonnees(echec.compte) }
        }
    }

    /** Ce que montrent les écrans ; `null` sans session. */
    val vue: StateFlow<VueDesDonnees?> = donnees.vueOuverte
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), null)

    private val pisteEnCours = MutableStateFlow<String?>(null)

    /** Le lecteur joue [mediaId] : son compte se retient (voir [compteDeLaPiste]). */
    fun suivreLaPiste(mediaId: String?) {
        pisteEnCours.value = mediaId
    }

    /**
     * Le compte de la piste en cours : celui ouvert quand elle a commencé
     * (N3), comme pour ses écoutes et son signet. Ses actions personnelles ne
     * s'offrent que sous ce compte (D24).
     */
    val compteDeLaPiste: StateFlow<String?> = combine(pisteEnCours, donnees.compteOuvert) { piste, compte ->
        PisteEtCompte(piste, compte)
    }
        .scan(null as PisteEtCompte?) { avant, maintenant -> pisteEtCompteApres(avant, maintenant) }
        .map { it?.compte }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Les fiches connues du compte ouvert (D27), avec ce compte. Arrêtée,
     * l'observation oublie sa dernière valeur : celle d'un compte quitté ne
     * revient pas au premier abonné suivant.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val fichesConnues: StateFlow<Map<EntiteDuServeur, FicheEntity>> = donnees.compteOuvert
        .flatMapLatest { compte ->
            // Des flux Room : une base illisible ne montre aucune fiche (pas
            // celles du compte d'avant), sans couper l'observation des
            // comptes qui suivent.
            (compte?.let(fiches::fiches) ?: flowOf(emptyMap()))
                .catch {
                    Log.w(TAG, "Fiches illisibles", it)
                    emit(emptyMap())
                }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ARRET_MS, replayExpirationMillis = 0),
            emptyMap(),
        )

    fun basculerFavori(entite: EntiteDuServeur) {
        auMieux("Favori non enregistré") { donnees.basculerFavori(entite) }
    }

    fun noter(entite: EntiteDuServeur, note: Int) {
        auMieux("Note non enregistrée") { donnees.noter(entite, note) }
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
     * @return faux si la fiche n'a pas pu être lue : la ligne propose de
     *   réessayer.
     */
    suspend fun demanderFiche(entite: EntiteDuServeur): Boolean {
        val compte = vue.value?.compte ?: return true
        return fiches.demander(compte, entite)
    }

    /** Relance une relève : la page des favoris s'ouvre (D10). */
    fun relever() = donnees.relever()

    /**
     * Efface ce que [compte] garde sur le téléphone (D8 bis). Appelée une fois
     * la session fermée : une réponse partie avant ne recrée plus rien.
     *
     * Un échec ne lève rien : il se dit par [echecs], d'où qu'on vienne, et
     * se réessaie sans rouvrir la session.
     */
    suspend fun effacerLesDonnees(compte: String) {
        // Commencé, il va au bout : l'écran qui l'a demandé se ferme.
        val efface = withContext(NonCancellable) {
            try {
                donnees.effacerLesDonnees(compte)
                true
            } catch (panne: SQLiteException) {
                Log.w(TAG, "Données du compte non effacées", panne)
                false
            }
        }
        if (!efface) _echecs.send(EchecPerso.DonneesNonEffacees(compte))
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
