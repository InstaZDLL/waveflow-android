package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Un changement du journal du serveur, lu et prêt à s'appliquer à la
 * projection d'un compte (D4 de `docs/donnees-personnelles.md`). Chacun
 * s'applique de façon idempotente : le même, reçu deux fois, laisse la même
 * projection (D13).
 */
sealed interface ChangementPerso {
    data class FavoriPose(val sorte: String, val entiteId: String, val poseLeMs: Long) : ChangementPerso
    data class FavoriRetire(val sorte: String, val entiteId: String) : ChangementPerso
    data class NotePosee(val sorte: String, val entiteId: String, val note: Int) : ChangementPerso
    data class NoteEffacee(val sorte: String, val entiteId: String) : ChangementPerso
    data class EcouteTerminee(val trackId: String, val joueLeMs: Long) : ChangementPerso
    data class SignetPose(
        val trackId: String,
        val positionMs: Long,
        val commentaire: String?,
        val majLeMs: Long,
    ) : ChangementPerso

    data class SignetEfface(val trackId: String) : ChangementPerso

    /**
     * Une playlist du serveur, relue après son changement dans le journal :
     * elle remplace l'ancienne, entrées et fiches comprises
     * (`docs/playlists-du-serveur.md`, PL5).
     */
    data class PlaylistRemplacee(val recue: PlaylistRecue) : ChangementPerso

    /** Une playlist du serveur supprimée, ou qui n'est plus au compte (PL5). */
    data class PlaylistSupprimee(val id: String) : ChangementPerso
}

/**
 * Un instantané du serveur, prêt à remplacer la projection d'un compte (D2).
 *
 * @property fiches celles que l'instantané porte déjà : la piste de chaque
 *   signet (D27).
 * @property playlists les playlists du compte, avec les fiches de leurs
 *   pistes (`docs/playlists-du-serveur.md`, PL4).
 */
data class InstantanePerso(
    val curseur: Long,
    val favoris: List<FavoriEntity>,
    val notes: List<NoteEntity>,
    val historique: List<EcouteDuServeurEntity>,
    val signets: List<SignetEntity>,
    val fiches: List<FicheEntity>,
    val playlists: List<PlaylistRecue> = emptyList(),
)

/**
 * Ce que montre l'affichage d'un compte (D16), lu d'un seul coup : sa
 * projection et sa file d'écritures, dans une même transaction.
 */
data class LectureDeLaVue(
    val favoris: List<FavoriEntity>,
    val notes: List<NoteEntity>,
    val signets: List<SignetEntity>,
    val historique: List<EcouteDuServeurEntity>,
    val ecritures: List<EcritureEnAttenteEntity>,
)

/**
 * La projection des données personnelles, par compte
 * (`docs/donnees-personnelles.md`). Chaque lecture filtre sur le compte (D1).
 *
 * Les écritures passent par des insertions `OR REPLACE` et `OR IGNORE`, et non
 * par `ON CONFLICT … DO UPDATE`, que le SQLite d'avant Android 10 ne connaît
 * pas (voir [PlayHistoryDao.record]).
 */
// Room veut une fonction par requête, et la projection tient neuf tables :
// les découper en autant de DAO éparpillerait les transactions qui les
// remplacent ensemble.
@Suppress("TooManyFunctions")
@Dao
interface DonneesPersoDao {

    /** Le curseur du compte, `null` s'il n'a jamais été relevé (D2). */
    @Query("SELECT curseur FROM synchro_curseurs WHERE compte = :compte")
    suspend fun curseur(compte: String): Long?

    /**
     * Remplace toute la projection de [compte] par [instantane], curseur
     * compris, en une transaction (D2) : une relève interrompue ne laisse
     * jamais une projection à moitié remplacée. Les écritures remises jusqu'à
     * [remisesJusqua] y sont : elles quittent l'affichage dans la même
     * transaction (D16).
     */
    @Transaction
    suspend fun remplacer(compte: String, instantane: InstantanePerso, remisesJusqua: Long? = null) {
        remisesJusqua?.let { oublierLesRemises(compte, it) }
        effacerLaProjection(compte)
        insererFavoris(instantane.favoris)
        insererNotes(instantane.notes)
        insererEcoutes(instantane.historique)
        rognerHistorique(compte, HISTORIQUE_MAX)
        insererSignets(instantane.signets)
        oublierLesAbsentes(compte)
        rangerFiches(instantane.fiches)
        instantane.playlists.forEach { insererPlaylist(it) }
        poserCurseur(CurseurDeSynchroEntity(compte, instantane.curseur))
    }

    /**
     * Applique une page de changements à la projection de [compte], et pose
     * son curseur, en une transaction (D3). Sur la dernière page, les
     * écritures remises jusqu'à [remisesJusqua] quittent l'affichage (D16).
     * Chaque playlist relue emporte, elle, ses propres écritures remises
     * jusqu'à [remisesRelues], lu avant la page : relue après leur remise, elle
     * les porte déjà, et la superposition ne les rejoue pas (PL5).
     */
    @Transaction
    suspend fun appliquer(
        compte: String,
        curseur: Long,
        changements: List<ChangementPerso>,
        remisesJusqua: Long? = null,
        remisesRelues: Long? = null,
    ) {
        remisesJusqua?.let { oublierLesRemises(compte, it) }
        changements.forEach { changement ->
            appliquerUn(compte, changement)
            if (changement is ChangementPerso.PlaylistRemplacee && remisesRelues != null) {
                oublierLesRemisesDe(compte, "playlist:${changement.recue.playlist.id}:", remisesRelues)
            }
        }
        rognerHistorique(compte, HISTORIQUE_MAX)
        oublierLesAbsentes(compte)
        poserCurseur(CurseurDeSynchroEntity(compte, curseur))
    }

    /** Un changement, sous la transaction de [appliquer]. */
    suspend fun appliquerUn(compte: String, changement: ChangementPerso) {
        when (changement) {
            is ChangementPerso.FavoriPose -> insererFavoris(
                listOf(FavoriEntity(compte, changement.sorte, changement.entiteId, changement.poseLeMs)),
            )
            is ChangementPerso.FavoriRetire -> retirerFavori(compte, changement.sorte, changement.entiteId)
            is ChangementPerso.NotePosee -> insererNotes(
                listOf(NoteEntity(compte, changement.sorte, changement.entiteId, changement.note)),
            )
            is ChangementPerso.NoteEffacee -> retirerNote(compte, changement.sorte, changement.entiteId)
            is ChangementPerso.EcouteTerminee -> insererEcoutes(
                listOf(EcouteDuServeurEntity(compte, changement.trackId, changement.joueLeMs)),
            )
            is ChangementPerso.SignetPose -> insererSignets(
                listOf(
                    SignetEntity(
                        compte = compte,
                        trackId = changement.trackId,
                        positionMs = changement.positionMs,
                        commentaire = changement.commentaire,
                        majLeMs = changement.majLeMs,
                    ),
                ),
            )
            is ChangementPerso.SignetEfface -> retirerSignet(compte, changement.trackId)
            is ChangementPerso.PlaylistRemplacee -> {
                retirerLaPlaylist(compte, changement.recue.playlist.id)
                insererPlaylist(changement.recue)
            }
            is ChangementPerso.PlaylistSupprimee -> retirerLaPlaylist(compte, changement.id)
        }
    }

    /** Une playlist et ses entrées ; sous la transaction qui l'appelle. */
    suspend fun insererPlaylist(recue: PlaylistRecue) {
        insererPlaylists(listOf(recue.playlist))
        insererPistesDePlaylists(recue.pistes)
        rangerFiches(recue.fiches)
    }

    /** Une playlist et ses entrées ; sous la transaction qui l'appelle. */
    suspend fun retirerLaPlaylist(compte: String, id: String) {
        retirerPlaylist(compte, id)
        retirerPistesDeLaPlaylist(compte, id)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insererPlaylists(playlists: List<PlaylistDuServeurEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insererPistesDePlaylists(pistes: List<PisteDePlaylistEntity>)

    @Query("DELETE FROM playlists_du_serveur WHERE compte = :compte AND id = :id")
    suspend fun retirerPlaylist(compte: String, id: String)

    @Query("DELETE FROM pistes_des_playlists_du_serveur WHERE compte = :compte AND playlist_id = :id")
    suspend fun retirerPistesDeLaPlaylist(compte: String, id: String)

    @Query("DELETE FROM playlists_du_serveur WHERE compte = :compte")
    suspend fun effacerPlaylists(compte: String)

    @Query("DELETE FROM pistes_des_playlists_du_serveur WHERE compte = :compte")
    suspend fun effacerPistesDesPlaylists(compte: String)

    /**
     * Retire tout ce que [compte] garde, et de lui seul (D8 bis) : sa
     * projection, son curseur, ses fiches, ses écritures en attente et la
     * révision de sa file de lecture (`docs/playlists-du-serveur.md`, PL36). Les
     * écoutes en attente, elles, restent.
     */
    @Transaction
    suspend fun effacerLeCompte(compte: String) {
        effacerLaProjection(compte)
        effacerLesFiches(compte)
        effacerLesEcritures(compte)
        effacerLaRevisionDeLaFile(compte)
    }

    /**
     * La projection et le curseur de [compte], playlists comprises
     * (`docs/playlists-du-serveur.md`, PL28) ; ni ses fiches, ni sa file
     * d'écritures.
     */
    @Transaction
    suspend fun effacerLaProjection(compte: String) {
        effacerFavoris(compte)
        effacerNotes(compte)
        effacerHistorique(compte)
        effacerSignets(compte)
        effacerPlaylists(compte)
        effacerPistesDesPlaylists(compte)
        effacerCurseur(compte)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun poserCurseur(curseur: CurseurDeSynchroEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insererFavoris(favoris: List<FavoriEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insererNotes(notes: List<NoteEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insererEcoutes(ecoutes: List<EcouteDuServeurEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insererSignets(signets: List<SignetEntity>)

    @Query("DELETE FROM favoris_du_serveur WHERE compte = :compte AND sorte = :sorte AND entite_id = :entiteId")
    suspend fun retirerFavori(compte: String, sorte: String, entiteId: String)

    @Query("DELETE FROM notes_du_serveur WHERE compte = :compte AND sorte = :sorte AND entite_id = :entiteId")
    suspend fun retirerNote(compte: String, sorte: String, entiteId: String)

    @Query("DELETE FROM signets_du_serveur WHERE compte = :compte AND track_id = :trackId")
    suspend fun retirerSignet(compte: String, trackId: String)

    /**
     * Garde les [max] écoutes les plus récentes de [compte] (D7). Sans écoute
     * au-delà, la sous-requête rend toutes les lignes et rien ne sort.
     */
    @Query(
        """
        DELETE FROM historique_du_serveur WHERE compte = :compte AND rowid NOT IN (
            SELECT rowid FROM historique_du_serveur WHERE compte = :compte
            ORDER BY joue_le DESC LIMIT :max
        )
        """,
    )
    suspend fun rognerHistorique(compte: String, max: Int)

    @Query("DELETE FROM favoris_du_serveur WHERE compte = :compte")
    suspend fun effacerFavoris(compte: String)

    @Query("DELETE FROM notes_du_serveur WHERE compte = :compte")
    suspend fun effacerNotes(compte: String)

    @Query("DELETE FROM historique_du_serveur WHERE compte = :compte")
    suspend fun effacerHistorique(compte: String)

    @Query("DELETE FROM signets_du_serveur WHERE compte = :compte")
    suspend fun effacerSignets(compte: String)

    @Query("DELETE FROM synchro_curseurs WHERE compte = :compte")
    suspend fun effacerCurseur(compte: String)

    @Query("DELETE FROM fiches_du_serveur WHERE compte = :compte")
    suspend fun effacerLesFiches(compte: String)

    @Query("DELETE FROM revisions_de_la_file WHERE compte = :compte")
    suspend fun effacerLaRevisionDeLaFile(compte: String)

    @Query("DELETE FROM ecritures_en_attente WHERE compte = :compte")
    suspend fun effacerLesEcritures(compte: String)

    /** La dernière écriture de [compte] que le serveur a reçue ; `null` sans (D16). */
    @Query("SELECT MAX(id) FROM ecritures_en_attente WHERE compte = :compte AND remise = 1")
    suspend fun derniereRemise(compte: String): Long?

    /** Les écritures remises de [compte] jusqu'à [jusqua] : la relève les a ramenées (D16). */
    @Query("DELETE FROM ecritures_en_attente WHERE compte = :compte AND remise = 1 AND id <= :jusqua")
    suspend fun oublierLesRemises(compte: String, jusqua: Long)

    /** Les écritures remises de [compte] jusqu'à [jusqua] dont la cible commence par [prefixe] (PL5). */
    @Query(
        "DELETE FROM ecritures_en_attente WHERE compte = :compte AND remise = 1 AND id <= :jusqua " +
            "AND substr(cible, 1, length(:prefixe)) = :prefixe",
    )
    suspend fun oublierLesRemisesDe(compte: String, prefixe: String, jusqua: Long)

    /** Les fiches absentes se redemandent après chaque relève (D27). */
    @Query("DELETE FROM fiches_du_serveur WHERE compte = :compte AND absente = 1")
    suspend fun oublierLesAbsentes(compte: String)

    /** Les favoris de [compte], le plus récent d'abord. */
    @Query("SELECT * FROM favoris_du_serveur WHERE compte = :compte ORDER BY pose_le DESC, entite_id")
    fun observerFavoris(compte: String): Flow<List<FavoriEntity>>

    @Query("SELECT * FROM notes_du_serveur WHERE compte = :compte")
    fun observerNotes(compte: String): Flow<List<NoteEntity>>

    /** Les signets de [compte], le plus récemment posé d'abord. */
    @Query("SELECT * FROM signets_du_serveur WHERE compte = :compte ORDER BY maj_le DESC, track_id")
    fun observerSignets(compte: String): Flow<List<SignetEntity>>

    /** Les [limite] dernières écoutes terminées de [compte] (D28). */
    @Query("SELECT * FROM historique_du_serveur WHERE compte = :compte ORDER BY joue_le DESC LIMIT :limite")
    fun observerHistorique(compte: String, limite: Int): Flow<List<EcouteDuServeurEntity>>

    @Query("SELECT * FROM signets_du_serveur WHERE compte = :compte AND track_id = :trackId")
    suspend fun signet(compte: String, trackId: String): SignetEntity?

    /**
     * Change avec ce que montre l'affichage de [compte] : Room relance la
     * requête, et l'émet, à chaque écriture sur ces cinq tables, même si le
     * compte reste le même. Sa valeur ne sert pas : [lireLaVue] lit le reste.
     */
    @Query(
        "SELECT (SELECT COUNT(*) FROM favoris_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM notes_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM signets_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM historique_du_serveur WHERE compte = :compte)" +
            " + (SELECT COUNT(*) FROM ecritures_en_attente WHERE compte = :compte)",
    )
    fun observerLaVue(compte: String): Flow<Long>

    /**
     * La projection de [compte] et sa file, lues dans une même transaction :
     * une relève qui retire une écriture remise et pose son effet ne se voit
     * pas à moitié (D16).
     */
    @Transaction
    suspend fun lireLaVue(compte: String, historique: Int): LectureDeLaVue = LectureDeLaVue(
        favoris = favoris(compte),
        notes = notes(compte),
        signets = signets(compte),
        historique = historique(compte, historique),
        ecritures = ecritures(compte),
    )

    @Query("SELECT * FROM favoris_du_serveur WHERE compte = :compte ORDER BY pose_le DESC, entite_id")
    suspend fun favoris(compte: String): List<FavoriEntity>

    @Query("SELECT * FROM notes_du_serveur WHERE compte = :compte")
    suspend fun notes(compte: String): List<NoteEntity>

    @Query("SELECT * FROM signets_du_serveur WHERE compte = :compte ORDER BY maj_le DESC, track_id")
    suspend fun signets(compte: String): List<SignetEntity>

    @Query("SELECT * FROM historique_du_serveur WHERE compte = :compte ORDER BY joue_le DESC LIMIT :limite")
    suspend fun historique(compte: String, limite: Int): List<EcouteDuServeurEntity>

    /** La file de [compte], dans l'ordre où elle partira. */
    @Query("SELECT * FROM ecritures_en_attente WHERE compte = :compte ORDER BY id")
    suspend fun ecritures(compte: String): List<EcritureEnAttenteEntity>

    @Query("SELECT * FROM fiches_du_serveur WHERE compte = :compte AND sorte = :sorte AND entite_id = :entiteId")
    suspend fun fiche(compte: String, sorte: String, entiteId: String): FicheEntity?

    @Query("SELECT * FROM fiches_du_serveur WHERE compte = :compte")
    fun observerFiches(compte: String): Flow<List<FicheEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rangerFiches(fiches: List<FicheEntity>)

    /**
     * Range des fiches lues sur le serveur (D27) : une fiche lue remplace
     * celle qui est rangée ; une absente (`404`) ne remplace rien. Une fiche
     * rangée pendant que la requête était en vol, par la relève ou le
     * catalogue, reste : le `404` arrivé après ne la masque pas.
     */
    @Transaction
    suspend fun rangerLesReponses(fiches: List<FicheEntity>) {
        rangerFiches(fiches.filterNot { it.absente })
        rangerSansRemplacer(fiches.filter { it.absente })
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rangerSansRemplacer(fiches: List<FicheEntity>)

    companion object {
        /** D7 : la borne de l'instantané lui-même. */
        const val HISTORIQUE_MAX = 500
    }
}
