package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.PlaylistsDuServeurDao
import app.waveflow.model.RemoteSong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map

/**
 * Les playlists du serveur pour les écrans (`docs/playlists-du-serveur.md`) :
 * celles du compte, projetées par la relève et modifiées par la file des
 * écritures ; les playlists intelligentes, la file laissée ailleurs et les
 * partages, lus en direct.
 */
@Suppress("TooManyFunctions") // Une fonction par geste de l'écran.
class PlaylistsDuServeur(
    private val dao: PlaylistsDuServeurDao,
    private val persoDao: DonneesPersoDao,
    private val donnees: DonneesPersonnelles,
    private val api: PlaylistsApi,
    private val session: ServerSessionRepository,
) {

    /** Les playlists de [compte] telles qu'elles s'affichent (PL13), relues à chaque changement. */
    fun playlists(compte: String): Flow<List<PlaylistAffichee>> = dao.observer(compte)
        .conflate()
        .map { superposerLesPlaylists(dao.lire(compte, ::titresEnAttente)) }

    /**
     * Crée une playlist de [nom] avec [trackIds] (PL15, PL16) ; faux si rien
     * n'est en file. Les fiches de [pistes] se rangent avec, quand l'écran les a.
     */
    suspend fun creer(
        compte: String,
        nom: String,
        trackIds: List<String> = emptyList(),
        pistes: List<RemoteSong> = emptyList(),
    ): Boolean {
        val ecriture = Ecriture.creationDePlaylist(nom, trackIds) ?: return false
        return donnees.ecrire(compte, ecriture) { ranger(compte, pistes) }
    }

    /** Renomme [playlistId] (PL9). */
    suspend fun renommer(compte: String, playlistId: String, nom: String): Boolean =
        Ecriture.renommage(playlistId, nom)?.let { donnees.ecrire(compte, it) } ?: false

    /**
     * Ajoute [trackId] à la fin de [playlistId]. La fiche de [piste], si
     * l'écran l'a, se range avec, pour l'afficher hors ligne (PL13) ; sinon
     * c'est celle que le catalogue a déjà rangée.
     */
    suspend fun ajouter(compte: String, playlistId: String, trackId: String, piste: RemoteSong? = null): Boolean {
        val ecriture = Ecriture.ajout(playlistId, trackId) ?: return false
        return donnees.ecrire(compte, ecriture) { ranger(compte, listOfNotNull(piste)) }
    }

    /** Retire l'entrée affichée à [position], qui montrait [trackId] au toucher (PL10). */
    suspend fun retirer(compte: String, playlistId: String, position: Int, trackId: String): Boolean =
        Ecriture.retrait(playlistId, position, trackId)?.let { donnees.ecrire(compte, it) } ?: false

    /** Déplace l'entrée affichée à [depuis] vers [vers], qui montrait [trackId] au toucher (PL10). */
    suspend fun deplacer(compte: String, playlistId: String, depuis: Int, vers: Int, trackId: String): Boolean =
        Ecriture.deplacement(playlistId, depuis, vers, trackId)?.let { donnees.ecrire(compte, it) } ?: false

    /** Supprime [playlistId] (PL9). */
    suspend fun supprimer(compte: String, playlistId: String): Boolean =
        Ecriture.suppression(playlistId)?.let { donnees.ecrire(compte, it) } ?: false

    /** Les playlists intelligentes de [compte] (PL17). */
    suspend fun intelligentes(compte: String): List<PlaylistIntelligente> =
        autorise(compte) { url, jeton -> api.intelligentes(url, jeton) }

    /** Une playlist intelligente évaluée à l'instant (PL17) ; `null` si elle n'existe plus. */
    suspend fun intelligente(compte: String, id: String): PlaylistEvaluee? =
        autorise(compte) { url, jeton -> api.intelligente(url, jeton, id) }

    /** La file que [compte] a laissée ailleurs (PL22) ; `null` sans file. */
    suspend fun fileLaissee(compte: String): FileDuServeur? =
        autorise(compte) { url, jeton -> api.file(url, jeton) }

    /**
     * Crée un lien de partage de [trackIds] sous [operationId], tiré une fois
     * par geste et repris par ses réessais (PL20).
     */
    suspend fun partager(compte: String, operationId: String, trackIds: List<String>, description: String?): String =
        autorise(compte) { url, jeton -> api.partager(url, jeton, operationId, trackIds, description) }

    /** Range les fiches de [pistes] ; un disque qui refuse n'empêche pas l'écriture. */
    private suspend fun ranger(compte: String, pistes: List<RemoteSong>) {
        if (pistes.isEmpty()) return
        try {
            persoDao.rangerFiches(pistes.distinctBy { it.id }.map { it.ficheDe(compte) })
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Fiches non rangées", panne)
        }
    }

    /**
     * [appel] avec un jeton de [compte], réessayé une fois sur refus avec un
     * jeton neuf du même compte, comme le catalogue. Un autre compte ouvert
     * entre-temps ne reçoit rien de ce que l'écran de [compte] demandait.
     */
    private suspend fun <T> autorise(compte: String, appel: suspend (String, String) -> T): T {
        val premier = session.authorize()?.takeIf { it.compte == compte }
            ?: throw ServerException.Unauthorized(SESSION_FERMEE)
        return try {
            appel(premier.serverUrl, premier.accessToken)
        } catch (refuse: ServerException.Unauthorized) {
            session.expireAccessToken(premier.accessToken)
            val renouvele = session.authorize()?.takeIf { it.compte == compte } ?: throw refuse
            appel(renouvele.serverUrl, renouvele.accessToken)
        }
    }

    private companion object {
        const val TAG = "PlaylistsDuServeur"
        const val SESSION_FERMEE = "Session fermée"
    }
}
