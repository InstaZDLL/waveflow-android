package app.waveflow.horsligne

import app.waveflow.data.local.EcrituresEnAttenteDao
import app.waveflow.data.local.PlaylistsDuServeurDao
import app.waveflow.data.remote.PREFIXE_PLAYLIST

/** Ce que le reste du téléphone sait d'une playlist du serveur, et que la preuve d'un retrait demande (HO4). */
interface EtatDesPlaylists {

    /** Les pistes que le serveur y a montrées, sans ce que le téléphone n'a fait qu'y ajouter. */
    suspend fun montrees(compte: String, playlist: String): Set<String>

    /**
     * La date que le serveur en donnait quand la relève l'a lue, sur sa propre
     * horloge ; `null` si elle n'est pas connue. Chaque changement l'avance, la
     * purge d'un fichier comprise : une plus ancienne vient d'une sauvegarde.
     */
    suspend fun dateConnue(compte: String, playlist: String): Long?

    /** Vrai tant qu'une écriture du téléphone sur elle n'est pas revenue par la relève. */
    suspend fun ecritureEnAttente(compte: String, playlist: String): Boolean
}

/**
 * [EtatDesPlaylists] d'après la projection de la relève et la file des écritures.
 *
 * Une écriture quitte la file dans la transaction de la première page qui relit
 * sa playlist (`docs/playlists-du-serveur.md`, PL5), une fois notées les listes
 * de cette page. Celle qui la porte est peut-être dans une page suivante : d'ici
 * là, c'est le journal pas encore lu jusqu'au bout qui protège. Une création a sa propre cible : tant que le
 * serveur ne l'a pas rendue, la playlist ne s'ouvre pas, et ne se garde pas.
 */
class EtatDesPlaylistsDuTelephone(
    private val playlists: PlaylistsDuServeurDao,
    private val ecritures: EcrituresEnAttenteDao,
) : EtatDesPlaylists {

    override suspend fun montrees(compte: String, playlist: String): Set<String> =
        playlists.titresDe(compte, playlist).toSet()

    override suspend fun dateConnue(compte: String, playlist: String): Long? = playlists.majDe(compte, playlist)

    override suspend fun ecritureEnAttente(compte: String, playlist: String): Boolean =
        ecritures.aUneEcritureSur(compte, "$PREFIXE_PLAYLIST$playlist:")
}
