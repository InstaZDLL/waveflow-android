package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** La file des écritures vers le serveur (`docs/donnees-personnelles.md`, D14 à D21). */
// Room veut une fonction par requête, et chaque transaction de la file en
// compose plusieurs.
@Suppress("TooManyFunctions")
@Dao
interface EcrituresEnAttenteDao {

    /**
     * Met [ecriture] en file : elle remplace l'écriture du même compte sur la
     * même cible qui n'a jamais été essayée (D17), puis les plus anciennes
     * sortent au-delà de [plafond] (D21). Sous une transaction : la file n'est
     * jamais lue entre les deux.
     */
    @Transaction
    suspend fun ajouter(ecriture: EcritureEnAttenteEntity, plafond: Int) {
        retirerJamaisEssayee(ecriture.compte, ecriture.cible)
        inserer(ecriture)
        retirerAuDelaDe(plafond)
    }

    @Query("DELETE FROM ecritures_en_attente WHERE compte = :compte AND cible = :cible AND essayee = 0")
    suspend fun retirerJamaisEssayee(compte: String, cible: String)

    /**
     * Met en file [ecriture], qui ne fait que défaire ce que les écritures
     * d'avant sur sa cible ont posé au serveur (une file de lecture vidée,
     * `docs/playlists-du-serveur.md`, PL25). Elle remplace celle qui n'a
     * jamais été essayée, comme [ajouter] (D17). Mais si elle en remplace
     * une, et qu'aucune autre écriture de sa cible n'est encore à remettre,
     * rien n'est parti qu'elle aurait à défaire : elle n'entre pas. Sous une
     * transaction : la tournée ne peut pas essayer l'écriture remplacée entre
     * la question et la réponse.
     *
     * @return vrai si [ecriture] est entrée en file.
     */
    @Transaction
    suspend fun ajouterPourDefaire(ecriture: EcritureEnAttenteEntity, plafond: Int): Boolean {
        val remplacees = retirerLesJamaisEssayees(ecriture.compte, ecriture.cible)
        if (remplacees > 0 && aRemettre(ecriture.compte, ecriture.cible) == 0) return false
        inserer(ecriture)
        retirerAuDelaDe(plafond)
        return true
    }

    /** [retirerJamaisEssayee], qui dit combien de lignes sont sorties. */
    @Query("DELETE FROM ecritures_en_attente WHERE compte = :compte AND cible = :cible AND essayee = 0")
    suspend fun retirerLesJamaisEssayees(compte: String, cible: String): Int

    /** Les écritures de [compte] sur [cible] pas encore remises. */
    @Query("SELECT COUNT(*) FROM ecritures_en_attente WHERE compte = :compte AND cible = :cible AND remise = 0")
    suspend fun aRemettre(compte: String, cible: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun inserer(ecriture: EcritureEnAttenteEntity)

    /**
     * Garde les [plafond] plus récentes. Sans écriture au rang [plafond], la
     * sous-requête est nulle et la comparaison fausse : rien ne sort. Une
     * écriture essayée et pas encore remise reste (D21) : c'est la tête de
     * son compte, peut-être en cours d'envoi, et sa sortie dit l'effacement
     * de son compte (D8 bis, PL33).
     */
    @Query(
        """
        DELETE FROM ecritures_en_attente WHERE id <= (
            SELECT id FROM ecritures_en_attente ORDER BY id DESC LIMIT 1 OFFSET :plafond
        ) AND NOT (essayee = 1 AND remise = 0)
        """,
    )
    suspend fun retirerAuDelaDe(plafond: Int)

    /** La plus ancienne écriture de ce compte pas encore remise, la prochaine à partir (D19). */
    @Query("SELECT * FROM ecritures_en_attente WHERE compte = :compte AND remise = 0 ORDER BY id LIMIT 1")
    suspend fun premiere(compte: String): EcritureEnAttenteEntity?

    /**
     * Le serveur l'a reçue : elle ne part plus, et reste sur l'affichage
     * jusqu'à la relève qui la ramène (D16).
     *
     * @return le nombre de lignes marquées : 0 si elle a quitté la file
     *   pendant son envoi (l'effacement de son compte, D8 bis).
     */
    @Query("UPDATE ecritures_en_attente SET remise = 1 WHERE id = :id")
    suspend fun marquerRemise(id: Long): Int

    /**
     * Elle part : le serveur a pu l'appliquer, elle ne se remplace plus (D17).
     *
     * @return le nombre de lignes marquées : 0 si une écriture plus récente
     *   l'a remplacée depuis qu'on l'a lue.
     */
    @Query("UPDATE ecritures_en_attente SET essayee = 1 WHERE id = :id")
    suspend fun marquerEssayee(id: Long): Int

    /**
     * [marquerEssayee], et son corps devient [corps] dans la même écriture :
     * une file de lecture y reçoit sa révision, qu'elle garde pour tous ses
     * envois (`docs/playlists-du-serveur.md`, PL31).
     *
     * @return 0 si une écriture plus récente l'a remplacée depuis qu'on l'a lue.
     */
    @Query("UPDATE ecritures_en_attente SET essayee = 1, corps = :corps WHERE id = :id")
    suspend fun marquerEssayeeAvec(id: Long, corps: String?): Int

    /**
     * La révision de la file de lecture que le téléphone tient pour
     * [compte] ; `null` s'il n'en tient aucune (PL29).
     */
    @Query("SELECT revision FROM revisions_de_la_file WHERE compte = :compte")
    suspend fun revisionDeLaFile(compte: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun retenirLaRevision(revision: RevisionDeLaFileEntity)

    @Query("DELETE FROM revisions_de_la_file WHERE compte = :compte")
    suspend fun oublierLaRevision(compte: String)

    /**
     * Une file de lecture de [compte] remise : elle laisse sur le serveur la
     * révision [laissee], ou une révision inconnue (`null`) si elle n'en
     * nommait aucune (PL32). Sous une transaction avec la marque de la
     * remise : l'une ne se fait jamais sans l'autre. Une écriture sortie de
     * la file pendant son envoi (l'effacement de son compte, D8 bis) ne
     * retient rien : la révision s'oublie, comme le reste du compte (PL36).
     */
    @Transaction
    suspend fun marquerRemiseDeLaFile(id: Long, compte: String, laissee: Long?) {
        val toujoursEnFile = marquerRemise(id) > 0
        if (laissee == null || !toujoursEnFile) {
            oublierLaRevision(compte)
        } else {
            retenirLaRevision(RevisionDeLaFileEntity(compte, laissee))
        }
    }

    /**
     * Un `412` : la file de lecture a bougé sur le serveur (PL33). Les
     * écritures de [cible] de [compte] encore à remettre sortent, celle qui
     * a été refusée ([id]) comprise, et la révision tenue s'oublie, ensemble.
     * Si l'écriture refusée est déjà sortie de la file pendant son envoi
     * (l'effacement de son compte, D8 bis), la réponse est d'avant
     * l'effacement : rien ne sort, les écritures acceptées depuis sont des
     * décisions prises après. La vérification et la purge sont sous la même
     * transaction : un effacement ne passe pas entre les deux.
     *
     * @return vrai si la file est abandonnée.
     */
    @Transaction
    suspend fun abandonnerLaFile(id: Long, compte: String, cible: String): Boolean {
        if (estEnFile(id) == 0) return false
        oublierLaRevision(compte)
        retirerARemettre(compte, cible)
        return true
    }

    @Query("SELECT COUNT(*) FROM ecritures_en_attente WHERE id = :id")
    suspend fun estEnFile(id: Long): Int

    @Query("DELETE FROM ecritures_en_attente WHERE compte = :compte AND cible = :cible AND remise = 0")
    suspend fun retirerARemettre(compte: String, cible: String)

    @Query("DELETE FROM ecritures_en_attente WHERE id = :id")
    suspend fun retirer(id: Long)

    /**
     * Compte un échec, et abandonne l'écriture qui atteint [plafond] (D21).
     *
     * @return vrai si l'écriture est abandonnée.
     */
    @Transaction
    suspend fun compterUnEchec(id: Long, plafond: Int): Boolean {
        compterUnEssai(id)
        return retirerSiEpuisee(id, plafond) > 0
    }

    /**
     * Un `409` `conflict` : l'identifiant a servi ailleurs. L'écriture en
     * reçoit un neuf, et l'échec compte (D20).
     *
     * @return vrai si l'écriture est abandonnée.
     */
    @Transaction
    suspend fun renouvelerLOperation(id: Long, operationId: String, plafond: Int): Boolean {
        changerLOperation(id, operationId)
        return compterUnEchec(id, plafond)
    }

    @Query("UPDATE ecritures_en_attente SET operation_id = :operationId WHERE id = :id")
    suspend fun changerLOperation(id: Long, operationId: String)

    @Query("UPDATE ecritures_en_attente SET essais = essais + 1 WHERE id = :id")
    suspend fun compterUnEssai(id: Long)

    @Query("DELETE FROM ecritures_en_attente WHERE id = :id AND essais >= :plafond")
    suspend fun retirerSiEpuisee(id: Long, plafond: Int): Int

    /**
     * Les écritures de [compte], en attente ou remises sans être encore
     * revenues par la relève, la plus ancienne d'abord : ce que l'affichage
     * pose sur la projection (D16).
     */
    @Query("SELECT * FROM ecritures_en_attente WHERE compte = :compte ORDER BY id")
    fun observer(compte: String): Flow<List<EcritureEnAttenteEntity>>

    /**
     * Vrai si [compte] a une écriture dont la cible commence par [prefixe], en
     * attente ou remise sans être encore revenue par la relève (D16).
     */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM ecritures_en_attente WHERE compte = :compte " +
            "AND substr(cible, 1, length(:prefixe)) = :prefixe)",
    )
    suspend fun aUneEcritureSur(compte: String, prefixe: String): Boolean

    /** Toute la file, la plus ancienne d'abord. */
    @Query("SELECT * FROM ecritures_en_attente ORDER BY id")
    suspend fun toutes(): List<EcritureEnAttenteEntity>
}
