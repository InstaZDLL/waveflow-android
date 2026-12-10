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
import app.waveflow.data.remote.FichesDuServeur
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.playback.RepriseAuSignet
import app.waveflow.playback.SignetsDuLecteur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    /** « Depuis le début » : le signet de [reprise] s'efface (D29). */
    fun depuisLeDebut(reprise: RepriseAuSignet) = signets.depuisLeDebut(reprise)

    /** Ce que montrent les écrans ; `null` sans session. */
    val vue: StateFlow<VueDesDonnees?> = donnees.vueOuverte
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), null)

    /** Les fiches connues du compte ouvert (D27). */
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
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), emptyMap())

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
     */
    suspend fun demanderFiche(entite: EntiteDuServeur) {
        val compte = vue.value?.compte ?: return
        fiches.demander(compte, entite)
    }

    /** Relance une relève : la page des favoris s'ouvre (D10). */
    fun relever() = donnees.relever()

    /**
     * Efface ce que [compte] garde sur le téléphone (D8 bis). Appelée une fois
     * la session fermée : une réponse partie avant ne recrée plus rien.
     */
    suspend fun effacerLesDonnees(compte: String) {
        // Commencé, il va au bout : l'écran qui l'a demandé se ferme.
        withContext(NonCancellable) { donnees.effacerLesDonnees(compte) }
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
