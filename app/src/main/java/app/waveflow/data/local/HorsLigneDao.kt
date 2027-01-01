package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** La pochette ou les paroles de cette ligne de `pistes_gardees` restent à demander (HO27). */
private const val UN_COMPLEMENT_MANQUE = """(
    (
        pistes_gardees.fiche_pochette IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM complements c WHERE c.compte = pistes_gardees.compte AND c.sorte = 'POCHETTE'
                AND c.cible = pistes_gardees.fiche_pochette AND c.etat <> 'A_REPRENDRE'
        )
    ) OR NOT EXISTS (
        SELECT 1 FROM complements c WHERE c.compte = pistes_gardees.compte AND c.sorte = 'PAROLES'
            AND c.cible = pistes_gardees.piste_id AND c.etat <> 'A_REPRENDRE'
    )
)"""

/**
 * La musique gardée (`docs/hors-ligne.md`). Seul le moteur y écrit, sous son
 * verrou : lire une ligne puis la récrire ne laisse passer personne entre les
 * deux.
 */
@Suppress("TooManyFunctions") // Une requête par question : aucune ne se compose à la main.
@Dao
interface HorsLigneDao {

    // Les gestes

    /**
     * Retient un geste et ce qu'il demande ; les pistes que rien ne demandait
     * encore entrent en attente. Un geste déjà fait ne change rien.
     *
     * @return faux si le geste était déjà fait.
     */
    @Transaction
    suspend fun garder(geste: GesteEntity, pistes: List<String>, rendu: String): Boolean {
        val id = insererGeste(geste)
        if (id == DEJA_LA) return false
        insererContenu(pistes.mapIndexed { position, piste -> ContenuDeGesteEntity(id, position, piste) })
        val connues = pistesConnues(geste.compte).toSet()
        insererPistes(
            (pistes.toSet() - connues).map { PisteGardeeEntity(compte = geste.compte, pisteId = it, rendu = rendu) },
        )
        return true
    }

    /**
     * Oublie un geste, et les pistes que plus rien ne demande.
     *
     * @return les pistes oubliées : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun retirer(compte: String, sorte: String, cible: String): List<PisteGardeeEntity> {
        retirerGeste(compte, sorte, cible)
        return pistesSansGeste(compte).also { retirerPistes(it) }
    }

    /**
     * Oublie tout de [compte].
     *
     * @return ses pistes : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun effacerLeCompte(compte: String): List<PisteGardeeEntity> {
        retirerGestes(compte)
        return pistesDe(compte).also { retirerPistes(it) }
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insererGeste(geste: GesteEntity): Long

    @Insert
    suspend fun insererContenu(contenu: List<ContenuDeGesteEntity>)

    @Insert
    suspend fun insererPistes(pistes: List<PisteGardeeEntity>)

    @Delete
    suspend fun retirerPistes(pistes: List<PisteGardeeEntity>)

    @Query("DELETE FROM gestes WHERE compte = :compte AND sorte = :sorte AND cible_id = :cible")
    suspend fun retirerGeste(compte: String, sorte: String, cible: String)

    @Query("DELETE FROM gestes WHERE compte = :compte")
    suspend fun retirerGestes(compte: String)

    @Query("SELECT DISTINCT piste_id FROM pistes_gardees WHERE compte = :compte")
    suspend fun pistesConnues(compte: String): List<String>

    @Query(
        """
        SELECT * FROM pistes_gardees WHERE compte = :compte AND piste_id NOT IN (
            SELECT c.piste_id FROM contenus_des_gestes c JOIN gestes g ON g.id = c.geste_id
            WHERE g.compte = :compte
        )
        """,
    )
    suspend fun pistesSansGeste(compte: String): List<PisteGardeeEntity>

    // Les pistes

    @Update
    suspend fun modifier(piste: PisteGardeeEntity)

    @Query("SELECT * FROM pistes_gardees WHERE id = :id")
    suspend fun piste(id: Long): PisteGardeeEntity?

    @Query("SELECT * FROM pistes_gardees WHERE cle = :cle")
    suspend fun pisteParCle(cle: String): PisteGardeeEntity?

    @Query("SELECT * FROM pistes_gardees WHERE compte = :compte")
    suspend fun pistesDe(compte: String): List<PisteGardeeEntity>

    /** Les lignes d'une piste : deux pendant que sa nouvelle version remplace l'ancienne (HO33). */
    @Query("SELECT * FROM pistes_gardees WHERE compte = :compte AND piste_id = :piste ORDER BY id")
    suspend fun pistesDe(compte: String, piste: String): List<PisteGardeeEntity>

    @Query("SELECT * FROM pistes_gardees")
    suspend fun toutes(): List<PisteGardeeEntity>

    @Query("SELECT * FROM pistes_gardees WHERE etat = 'EN_COURS'")
    suspend fun enCours(): List<PisteGardeeEntity>

    /**
     * Une page de la file d'attente de [compte], dans l'ordre des gestes, puis
     * dans celui de l'album ou de la playlist (HO18). Une piste demandée par
     * plusieurs gestes prend le rang du premier.
     */
    @Query(
        """
        SELECT p.* FROM pistes_gardees p
        JOIN contenus_des_gestes c ON c.piste_id = p.piste_id
        JOIN gestes g ON g.id = c.geste_id AND g.compte = p.compte
        WHERE p.compte = :compte AND p.etat = 'EN_ATTENTE'
        GROUP BY p.id ORDER BY MIN(c.geste_id * 1000000 + c.position), p.id
        LIMIT :nombre OFFSET :rang
        """,
    )
    suspend fun enAttente(compte: String, nombre: Int, rang: Int): List<PisteGardeeEntity>

    /** Ce qui attend dans la file de [compte], en un total. */
    @Query(
        """
        SELECT COUNT(*) AS nombre, COALESCE(SUM(taille), 0) AS octets,
            COALESCE(SUM(taille IS NULL), 0) AS sans_taille, COALESCE(SUM(accord_mobile), 0) AS accordees
        FROM pistes_gardees WHERE compte = :compte AND etat = 'EN_ATTENTE'
        """,
    )
    suspend fun resumeDeLAttente(compte: String): ResumeDeLAttente

    /**
     * Accepte un réseau facturé pour ce qui attend à ce moment, et pour rien
     * d'autre (HO15) : les pistes, et celles déjà gardées dont la pochette ou les
     * paroles attendent encore.
     */
    @Query(
        """
        UPDATE pistes_gardees SET accord_mobile = 1
        WHERE compte = :compte AND (
            etat IN ('EN_ATTENTE', 'EN_COURS') OR (etat = 'GARDEE' AND $UN_COMPLEMENT_MANQUE)
        )
        """,
    )
    suspend fun accorderLesMobiles(compte: String)

    // Les commandes

    @Query("SELECT * FROM commandes")
    suspend fun commandes(): List<CommandeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rangerCommandes(commandes: List<CommandeEntity>)

    // Les écrans

    @Query("SELECT * FROM gestes WHERE compte = :compte ORDER BY id")
    fun observerGestes(compte: String): Flow<List<GesteEntity>>

    @Query(
        """
        SELECT c.* FROM contenus_des_gestes c JOIN gestes g ON g.id = c.geste_id
        WHERE g.compte = :compte ORDER BY c.geste_id, c.position
        """,
    )
    fun observerContenus(compte: String): Flow<List<ContenuDeGesteEntity>>

    @Query("SELECT * FROM pistes_gardees WHERE compte = :compte ORDER BY id")
    fun observerPistes(compte: String): Flow<List<PisteGardeeEntity>>

    /** Les copies entières de [compte], pour la lecture ; la dernière d'une piste l'emporte (HO33). */
    @Query(
        """
        SELECT piste_id, cle FROM pistes_gardees
        WHERE compte = :compte AND etat = 'GARDEE' AND cle IS NOT NULL ORDER BY id
        """,
    )
    fun observerCopies(compte: String): Flow<List<CopieEntiere>>

    // Les pochettes et les paroles (HO27)

    /** Les pistes gardées de [compte] dont la pochette reste à demander, la plus ancienne d'abord. */
    @Query(
        """
        SELECT * FROM pistes_gardees p
        WHERE p.compte = :compte AND p.etat = 'GARDEE' AND p.fiche_pochette IS NOT NULL
            AND NOT EXISTS (
                SELECT 1 FROM complements c WHERE c.compte = p.compte AND c.sorte = 'POCHETTE'
                    AND c.cible = p.fiche_pochette AND c.etat <> 'A_REPRENDRE'
            )
        ORDER BY p.id LIMIT :nombre OFFSET :rang
        """,
    )
    suspend fun sansPochette(compte: String, nombre: Int, rang: Int): List<PisteGardeeEntity>

    /** Les pistes gardées de [compte] dont les paroles restent à demander, la plus ancienne d'abord. */
    @Query(
        """
        SELECT * FROM pistes_gardees p
        WHERE p.compte = :compte AND p.etat = 'GARDEE'
            AND NOT EXISTS (
                SELECT 1 FROM complements c WHERE c.compte = p.compte AND c.sorte = 'PAROLES'
                    AND c.cible = p.piste_id AND c.etat <> 'A_REPRENDRE'
            )
        ORDER BY p.id LIMIT :nombre OFFSET :rang
        """,
    )
    suspend fun sansParoles(compte: String, nombre: Int, rang: Int): List<PisteGardeeEntity>

    /** Combien de pistes gardées dont un complément reste à demander ont l'accord des données mobiles. */
    @Query(
        """
        SELECT COUNT(*) FROM pistes_gardees
        WHERE compte = :compte AND etat = 'GARDEE' AND accord_mobile = 1 AND $UN_COMPLEMENT_MANQUE
        """,
    )
    suspend fun complementsAccordes(compte: String): Int

    /** Retire l'accord des pistes gardées qui montrent la pochette [empreinte]. */
    @Query(
        "UPDATE pistes_gardees SET accord_mobile = 0 " +
            "WHERE compte = :compte AND etat = 'GARDEE' AND fiche_pochette = :empreinte",
    )
    suspend fun retirerLesAccords(compte: String, empreinte: String)

    @Query("SELECT * FROM complements WHERE compte = :compte AND sorte = :sorte AND cible = :cible")
    suspend fun complement(compte: String, sorte: String, cible: String): ComplementEntity?

    @Query("SELECT * FROM complements WHERE sorte = :sorte")
    suspend fun complements(sorte: String): List<ComplementEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rangerComplement(complement: ComplementEntity)

    @Delete
    suspend fun retirerComplements(complements: List<ComplementEntity>)

    /** Vrai si une piste de [compte], gardée ou non, demande encore ce complément. */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM pistes_gardees WHERE compte = :compte AND CASE :sorte
                WHEN 'POCHETTE' THEN fiche_pochette = :cible ELSE piste_id = :cible END
        )
        """,
    )
    suspend fun complementDemande(compte: String, sorte: String, cible: String): Boolean

    /** Oublie les compléments que plus aucune piste ne demande ; les fichiers restent à effacer. */
    @Query(
        """
        DELETE FROM complements WHERE NOT EXISTS (
            SELECT 1 FROM pistes_gardees p WHERE p.compte = complements.compte AND CASE complements.sorte
                WHEN 'POCHETTE' THEN p.fiche_pochette = complements.cible
                ELSE p.piste_id = complements.cible END
        )
        """,
    )
    suspend fun oublierLesComplementsOrphelins()

    // La reconstruction

    @Query("SELECT EXISTS(SELECT 1 FROM marques WHERE nom = :nom)")
    suspend fun marquee(nom: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun marquer(marque: MarqueEntity)

    /**
     * Remet les pistes relues de l'index de Media3, gardées une à une, et
     * écrit dans la même transaction que c'est fini (HO11) : un processus tué
     * au milieu ne laisse rien, et la reconstruction repart du début.
     */
    @Transaction
    suspend fun reconstruire(pistes: List<PisteGardeeEntity>, maintenant: Long) {
        for (piste in pistes) {
            val geste = insererGeste(
                GesteEntity(
                    compte = piste.compte,
                    sorte = SorteDeGeste.PISTE.name,
                    cibleId = piste.pisteId,
                    titre = piste.fiche?.titre,
                    artiste = piste.fiche?.artiste,
                    pochette = piste.fiche?.pochette,
                    faitLeMs = maintenant,
                ),
            )
            if (geste == DEJA_LA) continue
            insererContenu(listOf(ContenuDeGesteEntity(geste, position = 0, pisteId = piste.pisteId)))
            insererPistes(listOf(piste))
        }
        marquer(MarqueEntity(MarqueEntity.RECONSTRUCTION_FINIE))
    }

    private companion object {
        /** Ce que Room rend d'une insertion ignorée. */
        const val DEJA_LA = -1L
    }
}
