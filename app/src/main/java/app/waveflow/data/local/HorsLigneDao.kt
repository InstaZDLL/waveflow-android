package app.waveflow.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Tout ce que garde un compte, à un instant.
 *
 * @property contenus les pistes de chaque geste, dans l'ordre, doublons compris.
 */
@Suppress("LongParameterList") // Une propriété par table, lues ensemble.
class PhotoDesGestes(
    val compte: String,
    val gestes: List<GesteEntity>,
    val contenus: Map<Long, List<String>>,
    val listes: Map<Long, ListeDuJournalEntity>,
    val departs: List<DepartDAlbumEntity>,
    val pistes: List<PisteGardeeEntity>,
    val suivis: Map<String, SuiviEntity>,
)

/** Les pistes que porte une liste rangée en texte. */
internal fun String.enPistes(): List<String> = split(' ').filter { it.isNotEmpty() }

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
     * @param tailles celles que le serveur vient de dire ; la fiche de chaque
     *   piste les redira avant son téléchargement.
     * @param montrees pour une playlist, les pistes que le serveur y a montrées :
     *   celles que le geste en prend comptent comme vues (HO4).
     * @return faux si le geste était déjà fait.
     */
    @Transaction
    suspend fun garder(
        geste: GesteEntity,
        pistes: List<String>,
        rendu: String,
        tailles: Map<String, Long> = emptyMap(),
        montrees: Set<String> = emptySet(),
    ): Boolean {
        val id = insererGeste(geste)
        if (id == DEJA_LA) return false
        insererContenu(pistes.mapIndexed { position, piste -> ContenuDeGesteEntity(id, position, piste) })
        val connues = pistesConnues(geste.compte).toSet()
        insererPistes(
            (pistes.toSet() - connues).map {
                PisteGardeeEntity(compte = geste.compte, pisteId = it, rendu = rendu, taille = tailles[it])
            },
        )
        // Le contenu du geste a pu être lu bien avant : la prochaine relève le relit.
        perimerLesSuivis(geste.compte)
        if (geste.sorte == SorteDeGeste.PLAYLIST.name) {
            val vues = pistes.toSet() intersect montrees
            rangerLaListe(ListeDuJournalEntity(id, pistes = null, vues = vues.joinToString(" ")))
        }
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
        oublierLesRetraits(compte)
        oublierLesSuivis(compte)
        return retirerTout(compte)
    }

    /**
     * Défait tous les gestes de [compte].
     *
     * @return ses pistes, oubliées : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun retirerTout(compte: String): List<PisteGardeeEntity> {
        retirerGestes(compte)
        return pistesDe(compte).also { retirerPistes(it) }
    }

    /**
     * Oublie les pistes de [compte] qui ne sont dans aucune des bibliothèques
     * [presentes], et les gestes qu'elles vident ; ce qui reste d'un geste
     * demeure (HO32). Une piste dont la fiche n'est pas lue reste : on ne sait
     * pas d'où elle vient.
     *
     * Le nombre de titres à dire s'écrit dans la même transaction : un
     * processus tué ensuite ne l'oublie pas.
     *
     * @param noms le nom de chaque bibliothèque, s'il est connu.
     * @return les pistes oubliées : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ): List<PisteGardeeEntity> {
        val perdues = pistesDe(compte).filter { piste -> piste.fiche?.let { it.bibliotheque !in presentes } == true }
        if (perdues.isEmpty()) return emptyList()
        for (pistes in perdues.map { it.pisteId }.distinct().chunked(PAR_REQUETE)) {
            val touches = gestesAvec(compte, pistes)
            // Chaque titre peut avoir son geste : ensemble, ils passeraient la borne d'une requête.
            touches.chunked(PAR_REQUETE).forEach { gestes ->
                retirerDesGestes(gestes, pistes)
                retirerLesGestesVides(gestes)
            }
        }
        retirerPistes(perdues)
        perdues.groupBy { it.fiche?.bibliotheque }.forEach { (bibliotheque, pistes) ->
            annoncer(
                RetraitADireEntity(
                    compte = compte,
                    bibliotheque = noms[bibliotheque],
                    titres = pistes.distinctBy { it.pisteId }.size,
                ),
            )
        }
        return perdues
    }

    @Query(
        """
        SELECT DISTINCT g.id FROM gestes g JOIN contenus_des_gestes c ON c.geste_id = g.id
        WHERE g.compte = :compte AND c.piste_id IN (:pistes)
        """,
    )
    suspend fun gestesAvec(compte: String, pistes: List<String>): List<Long>

    @Query("DELETE FROM contenus_des_gestes WHERE geste_id IN (:gestes) AND piste_id IN (:pistes)")
    suspend fun retirerDesGestes(gestes: List<Long>, pistes: List<String>)

    @Query(
        "DELETE FROM gestes WHERE id IN (:gestes) AND id NOT IN (SELECT geste_id FROM contenus_des_gestes)",
    )
    suspend fun retirerLesGestesVides(gestes: List<Long>)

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
     * plusieurs gestes prend le rang du premier. La nouvelle version d'un
     * fichier déjà gardé passe après tout ce qui n'a aucune copie (HO33).
     */
    @Query(
        """
        SELECT p.* FROM pistes_gardees p
        JOIN contenus_des_gestes c ON c.piste_id = p.piste_id
        JOIN gestes g ON g.id = c.geste_id AND g.compte = p.compte
        WHERE p.compte = :compte AND p.etat = 'EN_ATTENTE'
        GROUP BY p.id ORDER BY EXISTS(
            SELECT 1 FROM pistes_gardees a
            WHERE a.compte = p.compte AND a.piste_id = p.piste_id AND a.etat = 'GARDEE'
        ), MIN(c.geste_id * 1000000 + c.position), p.id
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
     * Accepte un réseau facturé pour celles de [pistes] qui attendent, et pour
     * rien d'autre (HO15), sauf les pochettes et les paroles des pistes déjà
     * gardées.
     */
    @Transaction
    suspend fun accorderLesMobiles(compte: String, pistes: Collection<String>) {
        pistes.distinct().chunked(PAR_REQUETE).forEach { accorderLesPistes(compte, it) }
        accorderLesComplements(compte)
    }

    @Query(
        """
        UPDATE pistes_gardees SET accord_mobile = 1
        WHERE compte = :compte AND piste_id IN (:pistes) AND etat IN ('EN_ATTENTE', 'EN_COURS')
        """,
    )
    suspend fun accorderLesPistes(compte: String, pistes: List<String>)

    @Query(
        """
        UPDATE pistes_gardees SET accord_mobile = 1
        WHERE compte = :compte AND etat = 'GARDEE' AND $UN_COMPLEMENT_MANQUE
        """,
    )
    suspend fun accorderLesComplements(compte: String)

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

    /** Les titres retirés avec leur bibliothèque, que l'application n'a pas encore dits (HO32). */
    @Query("SELECT * FROM retraits_a_dire WHERE compte = :compte ORDER BY id")
    fun observerLesRetraits(compte: String): Flow<List<RetraitADireEntity>>

    @Insert
    suspend fun annoncer(retrait: RetraitADireEntity)

    @Query("DELETE FROM retraits_a_dire WHERE id = :id")
    suspend fun oublierLeRetrait(id: Long)

    @Query("DELETE FROM retraits_a_dire WHERE compte = :compte")
    suspend fun oublierLesRetraits(compte: String)

    // Ce que disent les relèves (HO4)

    /**
     * Range le dernier `track_ids` de chaque playlist gardée de [compte]. Une
     * liste qui ne se lit pas (`null`) rompt la suite, comme un trou.
     */
    @Transaction
    suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) {
        val gestes = playlistsGardees(compte).associateBy { it.cibleId }
        for ((playlist, recue) in listes) {
            val geste = gestes[playlist] ?: continue
            val precedente = liste(geste.id)
            val avant = precedente?.vues?.enPistes().orEmpty()
            rangerLaListe(
                ListeDuJournalEntity(
                    gesteId = geste.id,
                    pistes = recue?.joinToString(" "),
                    vues = recue?.let { (avant + it).toSet().joinToString(" ") }.orEmpty(),
                    recue = (precedente?.recue ?: 0) + 1,
                ),
            )
        }
    }

    /** Une relève a lu le journal de [compte] jusqu'au bout ; elle était partie avant les gestes sur [sauf]. */
    @Transaction
    suspend fun noterLeBout(compte: String, sauf: Set<String>) = playlistsGardees(compte)
        .filter { it.cibleId !in sauf }
        .mapNotNull { liste(it.id) }
        .filterNot { it.auBout }
        .forEach { rangerLaListe(it.copy(auBout = true)) }

    /** Le journal de [compte] a un trou : aucune de ses playlists gardées n'a plus rien de sûr. */
    @Transaction
    suspend fun rompreLeJournal(compte: String) = playlistsGardees(compte).forEach { oublierCeQuOnAVu(it.id) }

    /**
     * Le serveur de [compte] vient d'une sauvegarde : le journal n'a plus rien
     * de sûr, et [suivis] remplace les têtes qui ont reculé, sans quoi chaque
     * relève suivante le romprait encore.
     */
    @Transaction
    suspend fun repartirDUneSauvegarde(compte: String, suivis: List<SuiviEntity>) {
        rompreLeJournal(compte)
        rangerLesSuivis(suivis)
    }

    /** Rien de ce que le journal a dit de la playlist [geste] n'est plus sûr. */
    suspend fun oublierCeQuOnAVu(geste: Long) =
        rangerLaListe(ListeDuJournalEntity(geste, pistes = null, vues = "", recue = (liste(geste)?.recue ?: 0) + 1))

    /**
     * Le serveur a encore les playlists [presentes], et n'a plus [disparues] :
     * celles que [compte] garde le disent (HO5).
     */
    @Transaction
    suspend fun noterLesPlaylists(compte: String, presentes: Set<String>, disparues: Set<String>) {
        for (geste in playlistsGardees(compte)) {
            val introuvable = when (geste.cibleId) {
                in presentes -> false
                in disparues -> true
                else -> continue
            }
            if (geste.introuvable != introuvable) modifierLeGeste(geste.copy(introuvable = introuvable))
        }
    }

    /** Un instantané de [compte] n'a que les playlists [presentes] : les autres ont disparu (HO5). */
    @Transaction
    suspend fun noterLInstantane(compte: String, presentes: Set<String>) {
        rompreLeJournal(compte)
        noterLesPlaylists(compte, presentes, playlistsGardees(compte).map { it.cibleId }.toSet() - presentes)
    }

    @Update
    suspend fun modifierLeGeste(geste: GesteEntity)

    @Query("SELECT * FROM gestes WHERE compte = :compte AND sorte = 'PLAYLIST'")
    suspend fun playlistsGardees(compte: String): List<GesteEntity>

    @Query("SELECT piste_id FROM contenus_des_gestes WHERE geste_id = :geste ORDER BY position")
    suspend fun contenuDe(geste: Long): List<String>

    @Query("SELECT * FROM listes_du_journal WHERE geste_id = :geste")
    suspend fun liste(geste: Long): ListeDuJournalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rangerLaListe(liste: ListeDuJournalEntity)

    // Le suivi (HO3 à HO5, HO31, HO33)

    /** Ce que [compte] garde, lu d'un seul coup ; `null` s'il ne garde rien. */
    @Transaction
    suspend fun photo(compte: String): PhotoDesGestes? {
        val gestes = gestesDe(compte).ifEmpty { return null }
        return PhotoDesGestes(
            compte = compte,
            gestes = gestes,
            contenus = contenusDe(compte).groupBy({ it.gesteId }, { it.pisteId }),
            listes = listesDe(compte).associateBy { it.gesteId },
            departs = departsDe(compte),
            pistes = pistesDe(compte),
            suivis = suivisDe(compte).associateBy { it.bibliotheque },
        )
    }

    @Query("SELECT * FROM gestes WHERE compte = :compte ORDER BY id")
    suspend fun gestesDe(compte: String): List<GesteEntity>

    @Query("SELECT * FROM gestes WHERE id = :id")
    suspend fun geste(id: Long): GesteEntity?

    @Query(
        """
        SELECT c.* FROM contenus_des_gestes c JOIN gestes g ON g.id = c.geste_id
        WHERE g.compte = :compte ORDER BY c.geste_id, c.position
        """,
    )
    suspend fun contenusDe(compte: String): List<ContenuDeGesteEntity>

    @Query("SELECT l.* FROM listes_du_journal l JOIN gestes g ON g.id = l.geste_id WHERE g.compte = :compte")
    suspend fun listesDe(compte: String): List<ListeDuJournalEntity>

    @Query("SELECT d.* FROM departs_d_album d JOIN gestes g ON g.id = d.geste_id WHERE g.compte = :compte")
    suspend fun departsDe(compte: String): List<DepartDAlbumEntity>

    @Query("SELECT * FROM departs_d_album WHERE geste_id = :geste")
    suspend fun departsDuGeste(geste: Long): List<DepartDAlbumEntity>

    @Insert
    suspend fun insererDeparts(departs: List<DepartDAlbumEntity>)

    @Query("DELETE FROM departs_d_album WHERE geste_id = :geste")
    suspend fun oublierLesDeparts(geste: Long)

    @Query("SELECT * FROM suivis WHERE compte = :compte")
    suspend fun suivisDe(compte: String): List<SuiviEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rangerLesSuivis(suivis: List<SuiviEntity>)

    /** Fait tout relire, sans oublier les têtes : elles seules disent un serveur restauré (HO4). */
    @Query("UPDATE suivis SET fait_le = 0 WHERE compte = :compte")
    suspend fun perimerLesSuivis(compte: String)

    @Query("DELETE FROM suivis WHERE compte = :compte")
    suspend fun oublierLesSuivis(compte: String)

    /**
     * Donne au geste [geste] son nouveau [contenu], dans l'ordre. Les pistes
     * [nouvelles] que rien ne gardait entrent en attente ; celles de [retirees]
     * que plus aucun geste ne demande sont oubliées.
     *
     * @return les pistes oubliées : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun ajuster(
        geste: GesteEntity,
        contenu: List<String>,
        nouvelles: List<PisteGardeeEntity>,
        retirees: Set<String>,
    ): List<PisteGardeeEntity> {
        viderLeContenu(geste.id)
        insererContenu(contenu.mapIndexed { position, piste -> ContenuDeGesteEntity(geste.id, position, piste) })
        if (nouvelles.isNotEmpty()) {
            val connues = pistesConnues(geste.compte).toSet()
            insererPistes(nouvelles.filter { it.pisteId !in connues })
        }
        if (retirees.isEmpty()) return emptyList()
        return pistesSansGeste(geste.compte).filter { it.pisteId in retirees }.also { retirerPistes(it) }
    }

    @Query("DELETE FROM contenus_des_gestes WHERE geste_id = :geste")
    suspend fun viderLeContenu(geste: Long)

    /**
     * Écrit [gardee], la nouvelle copie entière d'une piste, et retire dans la
     * même transaction les lignes d'avant elle : il n'y a jamais un instant sans
     * copie, ni un processus tué qui en laisse deux (HO33).
     *
     * @return les lignes remplacées : leurs octets restent à effacer.
     */
    @Transaction
    suspend fun remplacer(gardee: PisteGardeeEntity): List<PisteGardeeEntity> {
        modifier(gardee)
        val anciennes = pistesDe(gardee.compte, gardee.pisteId).filter { it.id < gardee.id }
        if (anciennes.isNotEmpty()) {
            retirerPistes(anciennes)
            redemanderLesParoles(gardee.compte, gardee.pisteId)
        }
        return anciennes
    }

    /** Les paroles de [piste] viennent peut-être de son fichier : elles se relisent, et servent d'ici là. */
    @Query(
        "UPDATE complements SET etat = 'A_REPRENDRE', essais = 0 " +
            "WHERE compte = :compte AND sorte = 'PAROLES' AND cible = :piste",
    )
    suspend fun redemanderLesParoles(compte: String, piste: String)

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

    /** @return négatif si elle l'était déjà. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun marquer(marque: MarqueEntity): Long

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
        val _ = marquer(MarqueEntity(MarqueEntity.RECONSTRUCTION_FINIE))
    }

    private companion object {
        /** Ce que Room rend d'une insertion ignorée. */
        const val DEJA_LA = -1L

        /** SQLite borne le nombre de valeurs d'une requête, à 999 sur les anciens Android. */
        const val PAR_REQUETE = 400
    }
}
