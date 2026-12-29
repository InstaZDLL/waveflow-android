package app.waveflow.data.remote

import app.waveflow.data.PreferencesStore
import app.waveflow.model.FiltreDeSource
import kotlinx.coroutines.flow.Flow

/**
 * Le filtre de source de chaque compte, gardé dans les réglages et effacé avec
 * les données du compte (`docs/bibliotheque-unifiee.md`, U2 et E4).
 *
 * Il s'écrit par ici, jamais directement dans [preferences] : un choix fait
 * juste avant l'effacement de son compte recréerait sinon la clé après lui.
 *
 * Un écran détruit pendant l'écriture rend le verrou avant qu'elle finisse :
 * c'est alors DataStore, qui traite ses écritures dans l'ordre reçu, qui fait
 * passer le retrait après elle. Course non éprouvée.
 */
class FiltresDesComptes(
    private val preferences: PreferencesStore,
    private val donnees: DonneesPersonnelles,
) {

    fun de(compte: String): Flow<FiltreDeSource> = preferences.filtreDeSource(compte)

    /** Garde [filtre] pour le compte de [session]. @return faux si [session] n'est plus ouverte. */
    suspend fun garder(session: SessionDesignee, filtre: FiltreDeSource): Boolean =
        donnees.reglerSous(session) { preferences.setFiltreDeSource(session.compte, filtre) }
}
