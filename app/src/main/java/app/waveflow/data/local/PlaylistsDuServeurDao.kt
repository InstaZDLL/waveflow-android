package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * La lecture des playlists du serveur d'un compte
 * (`docs/playlists-du-serveur.md`). Leur écriture passe par [DonneesPersoDao],
 * dans les transactions de la relève qui remplacent le reste de la
 * projection (PL4, PL5).
 */
@Dao
interface PlaylistsDuServeurDao {

    /**
     * Change avec ce que montrent les playlists de [compte] : Room relance la
     * requête, et l'émet, à chaque écriture sur ces quatre tables. Sa valeur
     * ne sert pas : [lire] lit le reste.
     */
    @Query(
        "SELECT (SELECT COUNT(*) FROM playlists_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM pistes_des_playlists_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM ecritures_en_attente WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM fiches_du_serveur WHERE compte = :compte)",
    )
    fun observer(compte: String): Flow<Long>

    /**
     * La projection des playlists de [compte], ses écritures de playlist en
     * attente et les fiches de leurs pistes, dans une même transaction : une
     * relève qui retire une écriture remise et pose son effet ne se voit pas à
     * moitié (D16). [enAttente] donne les pistes que les écritures ajoutent :
     * leurs fiches viennent avec.
     */
    @Transaction
    suspend fun lire(compte: String, enAttente: (List<EcritureEnAttenteEntity>) -> List<String>): LectureDesPlaylists {
        val ecritures = ecritures(compte)
        val ajoutees = enAttente(ecritures).distinct()
        return LectureDesPlaylists(
            playlists = playlists(compte),
            pistes = pistes(compte),
            ecritures = ecritures,
            fiches = fichesDesPlaylists(compte) + ajoutees.chunked(LOT_SQL).flatMap { fichesDe(compte, it) },
        )
    }

    /** La plus récemment modifiée d'abord (PL2). */
    @Query("SELECT * FROM playlists_du_serveur WHERE compte = :compte ORDER BY maj_le DESC, id")
    suspend fun playlists(compte: String): List<PlaylistDuServeurEntity>

    @Query("SELECT * FROM pistes_des_playlists_du_serveur WHERE compte = :compte ORDER BY playlist_id, rang")
    suspend fun pistes(compte: String): List<PisteDePlaylistEntity>

    /** Les titres de [playlist] tels que le serveur les a rendus, sans les écritures en attente. */
    @Query("SELECT track_id FROM pistes_des_playlists_du_serveur WHERE compte = :compte AND playlist_id = :playlist")
    suspend fun titresDe(compte: String, playlist: String): List<String>

    /** La date que le serveur donnait de [playlist] quand la relève l'a lue ; `null` si elle n'est pas là. */
    @Query("SELECT maj_le FROM playlists_du_serveur WHERE compte = :compte AND id = :playlist")
    suspend fun majDe(compte: String, playlist: String): Long?

    /** Les écritures de playlist de [compte], dans l'ordre où elles partiront. */
    @Query("SELECT * FROM ecritures_en_attente WHERE compte = :compte AND cible LIKE 'playlist:%' ORDER BY id")
    suspend fun ecritures(compte: String): List<EcritureEnAttenteEntity>

    @Query(
        "SELECT * FROM fiches_du_serveur WHERE compte = :compte AND sorte = 'track' AND absente = 0" +
            " AND entite_id IN (SELECT track_id FROM pistes_des_playlists_du_serveur WHERE compte = :compte)",
    )
    suspend fun fichesDesPlaylists(compte: String): List<FicheEntity>

    @Query(
        "SELECT * FROM fiches_du_serveur WHERE compte = :compte AND sorte = 'track' AND absente = 0" +
            " AND entite_id IN (:ids)",
    )
    suspend fun fichesDe(compte: String, ids: List<String>): List<FicheEntity>
}

/** Sous la borne des variables d'une requête SQLite d'avant Android 11 (999). */
private const val LOT_SQL = 500
