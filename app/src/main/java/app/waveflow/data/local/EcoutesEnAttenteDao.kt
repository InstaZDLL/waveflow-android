package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/** La file des écoutes à envoyer au serveur (`docs/ecoutes-vers-le-serveur.md`). */
@Dao
interface EcoutesEnAttenteDao {

    /**
     * Met une écoute en file, puis fait sortir les plus anciennes au-delà de
     * [plafond] (N7). Sous une transaction : une file qui déborderait un
     * instant n'est jamais lue.
     */
    @Transaction
    suspend fun ajouter(ecoute: EcouteEnAttenteEntity, plafond: Int) {
        inserer(ecoute)
        retirerAuDelaDe(plafond)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun inserer(ecoute: EcouteEnAttenteEntity)

    /**
     * Garde les [plafond] plus récentes. Sans écoute au rang [plafond], la
     * sous-requête est nulle et la comparaison fausse : rien ne sort.
     */
    @Query(
        """
        DELETE FROM ecoutes_en_attente WHERE id <= (
            SELECT id FROM ecoutes_en_attente ORDER BY id DESC LIMIT 1 OFFSET :plafond
        )
        """,
    )
    suspend fun retirerAuDelaDe(plafond: Int)

    /** La plus ancienne écoute de ce compte, la prochaine à partir (N10). */
    @Query("SELECT * FROM ecoutes_en_attente WHERE compte = :compte ORDER BY id LIMIT 1")
    suspend fun premiere(compte: String): EcouteEnAttenteEntity?

    @Query("DELETE FROM ecoutes_en_attente WHERE id = :id")
    suspend fun retirer(id: Long)

    /**
     * Compte un échec, et abandonne l'écoute qui atteint [plafond] (N9).
     *
     * @return vrai si l'écoute est abandonnée.
     */
    @Transaction
    suspend fun compterUnEchec(id: Long, plafond: Int): Boolean {
        compterUnEssai(id)
        return retirerSiEpuisee(id, plafond) > 0
    }

    @Query("UPDATE ecoutes_en_attente SET essais = essais + 1 WHERE id = :id")
    suspend fun compterUnEssai(id: Long)

    @Query("DELETE FROM ecoutes_en_attente WHERE id = :id AND essais >= :plafond")
    suspend fun retirerSiEpuisee(id: Long, plafond: Int): Int

    /** Toute la file, la plus ancienne d'abord. */
    @Query("SELECT * FROM ecoutes_en_attente ORDER BY id")
    suspend fun toutes(): List<EcouteEnAttenteEntity>
}
