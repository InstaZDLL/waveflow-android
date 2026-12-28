package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Le plus d'identifiants dans une requête : SQLite n'accepte que 999 variables
 * avant Android 11 environ, et chaque requête en porte deux autres.
 */
private const val IDENTIFIANTS_PAR_REQUETE = 900

/** Ce qu'un titre cite : ses artistes et ses autres crédits. */
data class CreditsDUnTitre(
    @ColumnInfo(name = "artistes") val artistes: String,
    @ColumnInfo(name = "autres_credits") val autresCredits: String,
)

/**
 * La copie du catalogue (`docs/bibliotheque-unifiee.md`, U13 à U15, C1 à C7).
 *
 * Les écritures publiques sont des transactions : une page et sa progression,
 * une page du flux et son curseur, une publication entière. Leur ordre et le
 * droit d'écrire sous un compte sont l'affaire de la relève.
 */
@Dao
@Suppress("TooManyFunctions") // Les requêtes élémentaires de trois tables, que composent quelques transactions.
abstract class CatalogueDao {

    @Query("SELECT * FROM bibliotheques_du_catalogue WHERE compte = :compte ORDER BY id")
    abstract fun observerBibliotheques(compte: String): Flow<List<BibliothequeDuCatalogueEntity>>

    @Query("SELECT * FROM bibliotheques_du_catalogue WHERE compte = :compte ORDER BY id")
    abstract suspend fun bibliotheques(compte: String): List<BibliothequeDuCatalogueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun garder(bibliotheque: BibliothequeDuCatalogueEntity)

    /**
     * Aligne les bibliothèques du compte sur [presentes], leur nom par
     * identifiant : une nouvelle entre sans copie, une disparue sort avec la
     * sienne.
     */
    @Transaction
    open suspend fun aligner(compte: String, presentes: Map<String, String>) {
        val connues = bibliotheques(compte).associateBy { it.id }
        (connues.keys - presentes.keys).forEach { id ->
            val partie = connues.getValue(id)
            listOfNotNull(partie.copie, partie.brouillon).forEach { retirerLeReleve(compte, it) }
            retirerLaBibliotheque(compte, id)
        }
        presentes.forEach { (id, nom) ->
            val connue = connues[id]
            if (connue == null) {
                garder(BibliothequeDuCatalogueEntity(compte = compte, id = id, nom = nom))
            } else if (connue.nom != nom) {
                garder(connue.copy(nom = nom))
            }
        }
    }

    /**
     * Commence un relevé de [bibliotheque] depuis la première ligne, sur
     * [tete]. Ce qu'un relevé d'avant avait écrit sans aboutir s'en va.
     */
    @Transaction
    open suspend fun commencer(bibliotheque: BibliothequeDuCatalogueEntity, tete: Long): BibliothequeDuCatalogueEntity {
        bibliotheque.brouillon?.let { retirerLeReleve(bibliotheque.compte, it) }
        val commencee = bibliotheque.sansBrouillon().copy(
            brouillon = (dernierReleve(bibliotheque.compte) ?: 0) + 1,
            tete = tete,
        )
        garder(commencee)
        return commencee
    }

    /** Abandonne le relevé en cours de [bibliotheque] ; sa copie, s'il y en a une, reste. */
    @Transaction
    open suspend fun abandonner(bibliotheque: BibliothequeDuCatalogueEntity) {
        bibliotheque.brouillon?.let { retirerLeReleve(bibliotheque.compte, it) }
        garder(bibliotheque.sansBrouillon())
    }

    /** Une page d'un relevé et la progression qu'elle donne, [avancee] (U15). */
    @Transaction
    open suspend fun ecrireLaPage(avancee: BibliothequeDuCatalogueEntity, lignes: LignesDuCatalogue) {
        ecrire(lignes)
        garder(avancee)
    }

    /**
     * Montre le relevé en cours de [bibliotheque] à la place de sa copie
     * d'avant, qui s'en va (C5). Les relèves partiront de la tête lue avant
     * lui.
     */
    @Transaction
    open suspend fun publier(bibliotheque: BibliothequeDuCatalogueEntity) {
        val brouillon = checkNotNull(bibliotheque.brouillon) { "Aucun relevé à publier" }
        decrocherLesAbsents(bibliotheque.compte, brouillon)
        nettoyer(bibliotheque.compte, brouillon)
        bibliotheque.copie?.let { retirerLeReleve(bibliotheque.compte, it) }
        garder(
            bibliotheque.sansBrouillon().copy(
                copie = brouillon,
                curseur = bibliotheque.tete,
                perimee = false,
            ),
        )
    }

    /**
     * Une page du flux et son curseur, que porte [avancee].
     *
     * @param derniere vrai à la dernière page : les albums sans titre et les
     *   artistes que rien ne cite sortent alors (C4). Avant, une page suivante
     *   peut encore leur rendre un titre.
     */
    @Transaction
    open suspend fun appliquer(
        avancee: BibliothequeDuCatalogueEntity,
        lignes: LignesDuCatalogue,
        retraits: RetraitsDuCatalogue,
        derniere: Boolean,
    ) {
        val compte = avancee.compte
        val copie = checkNotNull(avancee.copie) { "Aucune copie à mettre à jour" }
        ecrire(lignes)
        retraits.titres.chunked(IDENTIFIANTS_PAR_REQUETE).forEach { retirerLesTitres(compte, copie, it) }
        retraits.albums.chunked(IDENTIFIANTS_PAR_REQUETE).forEach { retirerLesAlbums(compte, copie, it) }
        retraits.artistes.chunked(IDENTIFIANTS_PAR_REQUETE).forEach { retirerLesArtistes(compte, copie, it) }
        decrocherLesAbsents(compte, copie)
        if (derniere) nettoyer(compte, copie)
        garder(avancee)
    }

    /** Toute la copie montrée de [compte], d'un seul instant. */
    @Transaction
    open suspend fun copie(compte: String): CopieDuCompte = CopieDuCompte(
        bibliotheques = bibliotheques(compte),
        lignes = LignesDuCatalogue(
            titres = titresMontres(compte),
            albums = albumsMontres(compte),
            artistes = artistesMontres(compte),
        ),
    )

    /** Ceux de [ids] que le relevé [releve] a déjà comme albums. */
    suspend fun albumsPresents(compte: String, releve: Long, ids: Collection<String>): Set<String> =
        ids.chunked(IDENTIFIANTS_PAR_REQUETE).flatMapTo(mutableSetOf()) { albumsParmi(compte, releve, it) }

    /** Ceux de [ids] que le relevé [releve] a déjà comme artistes. */
    suspend fun artistesPresents(compte: String, releve: Long, ids: Collection<String>): Set<String> =
        ids.chunked(IDENTIFIANTS_PAR_REQUETE).flatMapTo(mutableSetOf()) { artistesParmi(compte, releve, it) }

    /** Efface tout ce que [compte] a dans la copie (D8 bis de `docs/donnees-personnelles.md`). */
    @Transaction
    open suspend fun effacerLeCompte(compte: String) {
        effacerLesTitres(compte)
        effacerLesAlbums(compte)
        effacerLesArtistes(compte)
        effacerLesBibliotheques(compte)
    }

    private suspend fun ecrire(lignes: LignesDuCatalogue) {
        garderLesTitres(lignes.titres)
        garderLesAlbums(lignes.albums)
        garderLesArtistes(lignes.artistes)
    }

    /** Une ligne ne cite pas un album ou un artiste que la copie n'a pas ; son nom, lui, reste (C4). */
    private suspend fun decrocherLesAbsents(compte: String, releve: Long) {
        decrocherLesAlbumsAbsents(compte, releve)
        decrocherLesArtistesAbsentsDesTitres(compte, releve)
        decrocherLesArtistesAbsentsDesAlbums(compte, releve)
    }

    /** Retire les albums sans titre, puis les artistes que plus rien ne cite (C3, C4). */
    private suspend fun nettoyer(compte: String, releve: Long) {
        retirerLesAlbumsVides(compte, releve)
        val cites = artistesDesAlbums(compte, releve).flatMapTo(mutableSetOf(), ::identifiantsDe)
        creditsDesTitres(compte, releve).forEach {
            cites += identifiantsDe(it.artistes)
            cites += identifiantsDe(it.autresCredits)
        }
        artistesDuReleve(compte, releve).filterNot { it in cites }
            .chunked(IDENTIFIANTS_PAR_REQUETE)
            .forEach { retirerLesArtistes(compte, releve, it) }
    }

    private suspend fun retirerLeReleve(compte: String, releve: Long) {
        retirerLesTitresDuReleve(compte, releve)
        retirerLesAlbumsDuReleve(compte, releve)
        retirerLesArtistesDuReleve(compte, releve)
    }

    // Les requêtes élémentaires, que seules les transactions ci-dessus composent.

    @Query(
        "SELECT MAX(MAX(COALESCE(copie, 0), COALESCE(brouillon, 0))) FROM bibliotheques_du_catalogue " +
            "WHERE compte = :compte",
    )
    protected abstract suspend fun dernierReleve(compte: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun garderLesTitres(titres: List<TitreDuCatalogueEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun garderLesAlbums(albums: List<AlbumDuCatalogueEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun garderLesArtistes(artistes: List<ArtisteDuCatalogueEntity>)

    @Query(
        "SELECT t.* FROM titres_du_catalogue t JOIN bibliotheques_du_catalogue b " +
            "ON b.compte = t.compte AND b.copie = t.releve WHERE t.compte = :compte",
    )
    protected abstract suspend fun titresMontres(compte: String): List<TitreDuCatalogueEntity>

    @Query(
        "SELECT a.* FROM albums_du_catalogue a JOIN bibliotheques_du_catalogue b " +
            "ON b.compte = a.compte AND b.copie = a.releve WHERE a.compte = :compte",
    )
    protected abstract suspend fun albumsMontres(compte: String): List<AlbumDuCatalogueEntity>

    @Query(
        "SELECT a.* FROM artistes_du_catalogue a JOIN bibliotheques_du_catalogue b " +
            "ON b.compte = a.compte AND b.copie = a.releve WHERE a.compte = :compte",
    )
    protected abstract suspend fun artistesMontres(compte: String): List<ArtisteDuCatalogueEntity>

    @Query("SELECT id FROM albums_du_catalogue WHERE compte = :compte AND releve = :releve AND id IN (:ids)")
    protected abstract suspend fun albumsParmi(compte: String, releve: Long, ids: List<String>): List<String>

    @Query("SELECT id FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve AND id IN (:ids)")
    protected abstract suspend fun artistesParmi(compte: String, releve: Long, ids: List<String>): List<String>

    @Query("SELECT id FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve")
    protected abstract suspend fun artistesDuReleve(compte: String, releve: Long): List<String>

    @Query(
        "SELECT DISTINCT artistes FROM albums_du_catalogue " +
            "WHERE compte = :compte AND releve = :releve",
    )
    protected abstract suspend fun artistesDesAlbums(compte: String, releve: Long): List<String>

    @Query(
        "SELECT DISTINCT artistes, autres_credits FROM titres_du_catalogue " +
            "WHERE compte = :compte AND releve = :releve",
    )
    protected abstract suspend fun creditsDesTitres(compte: String, releve: Long): List<CreditsDUnTitre>

    @Query(
        "UPDATE titres_du_catalogue SET album_id = NULL " +
            "WHERE compte = :compte AND releve = :releve AND album_id IS NOT NULL AND album_id NOT IN " +
            "(SELECT id FROM albums_du_catalogue WHERE compte = :compte AND releve = :releve)",
    )
    protected abstract suspend fun decrocherLesAlbumsAbsents(compte: String, releve: Long)

    @Query(
        "UPDATE titres_du_catalogue SET artiste_id = NULL " +
            "WHERE compte = :compte AND releve = :releve AND artiste_id IS NOT NULL AND artiste_id NOT IN " +
            "(SELECT id FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve)",
    )
    protected abstract suspend fun decrocherLesArtistesAbsentsDesTitres(compte: String, releve: Long)

    @Query(
        "UPDATE albums_du_catalogue SET artiste_id = NULL " +
            "WHERE compte = :compte AND releve = :releve AND artiste_id IS NOT NULL AND artiste_id NOT IN " +
            "(SELECT id FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve)",
    )
    protected abstract suspend fun decrocherLesArtistesAbsentsDesAlbums(compte: String, releve: Long)

    @Query(
        "DELETE FROM albums_du_catalogue WHERE compte = :compte AND releve = :releve AND id NOT IN " +
            "(SELECT album_id FROM titres_du_catalogue " +
            "WHERE compte = :compte AND releve = :releve AND album_id IS NOT NULL)",
    )
    protected abstract suspend fun retirerLesAlbumsVides(compte: String, releve: Long)

    @Query("DELETE FROM titres_du_catalogue WHERE compte = :compte AND releve = :releve AND id IN (:ids)")
    protected abstract suspend fun retirerLesTitres(compte: String, releve: Long, ids: List<String>)

    @Query("DELETE FROM albums_du_catalogue WHERE compte = :compte AND releve = :releve AND id IN (:ids)")
    protected abstract suspend fun retirerLesAlbums(compte: String, releve: Long, ids: List<String>)

    @Query("DELETE FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve AND id IN (:ids)")
    protected abstract suspend fun retirerLesArtistes(compte: String, releve: Long, ids: List<String>)

    @Query("DELETE FROM titres_du_catalogue WHERE compte = :compte AND releve = :releve")
    protected abstract suspend fun retirerLesTitresDuReleve(compte: String, releve: Long)

    @Query("DELETE FROM albums_du_catalogue WHERE compte = :compte AND releve = :releve")
    protected abstract suspend fun retirerLesAlbumsDuReleve(compte: String, releve: Long)

    @Query("DELETE FROM artistes_du_catalogue WHERE compte = :compte AND releve = :releve")
    protected abstract suspend fun retirerLesArtistesDuReleve(compte: String, releve: Long)

    @Query("DELETE FROM bibliotheques_du_catalogue WHERE compte = :compte AND id = :id")
    protected abstract suspend fun retirerLaBibliotheque(compte: String, id: String)

    @Query("DELETE FROM titres_du_catalogue WHERE compte = :compte")
    protected abstract suspend fun effacerLesTitres(compte: String)

    @Query("DELETE FROM albums_du_catalogue WHERE compte = :compte")
    protected abstract suspend fun effacerLesAlbums(compte: String)

    @Query("DELETE FROM artistes_du_catalogue WHERE compte = :compte")
    protected abstract suspend fun effacerLesArtistes(compte: String)

    @Query("DELETE FROM bibliotheques_du_catalogue WHERE compte = :compte")
    protected abstract suspend fun effacerLesBibliotheques(compte: String)
}
