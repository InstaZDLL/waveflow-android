package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity

/** Les trois listes que lit un relevé complet, dans l'ordre où il les lit. */
enum class ListeDuCatalogue { TITRES, ALBUMS, ARTISTES }

/**
 * Où en est la lecture d'une liste par un relevé (U15 de
 * `docs/bibliotheque-unifiee.md`).
 *
 * @property lus l'`offset` de la première ligne pas encore écrite.
 * @property finie vrai quand le serveur a rendu une page plus courte que demandée.
 */
data class Avancement(
    @ColumnInfo(name = "lus") val lus: Int = 0,
    @ColumnInfo(name = "finie") val finie: Boolean = false,
)

/**
 * Une bibliothèque du compte, sa copie et son relevé en cours.
 *
 * Les lignes de la copie portent un numéro de relevé, propre à une
 * bibliothèque du compte. Celles qui se montrent portent [copie] ; celles du
 * relevé en cours, [brouillon], et rien ne les lit avant la publication (C5).
 *
 * @property curseur le curseur du flux jusqu'où la copie est à jour.
 * @property copie le numéro du relevé montré ; `null` tant qu'aucun n'a abouti.
 * @property perimee vrai si le flux ne peut plus rattraper la copie (`409`, C6).
 * @property brouillon le numéro du relevé en cours ou interrompu, s'il y en a un.
 * @property tete la tête du flux lue avant la première page de ce relevé.
 */
@Entity(tableName = "bibliotheques_du_catalogue", primaryKeys = ["compte", "id"])
data class BibliothequeDuCatalogueEntity(
    @ColumnInfo(name = "compte") val compte: String,
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "nom") val nom: String,
    @ColumnInfo(name = "curseur") val curseur: Long? = null,
    @ColumnInfo(name = "copie") val copie: Long? = null,
    @ColumnInfo(name = "perimee") val perimee: Boolean = false,
    @ColumnInfo(name = "brouillon") val brouillon: Long? = null,
    @ColumnInfo(name = "tete") val tete: Long? = null,
    @Embedded(prefix = "titres_") val titres: Avancement = Avancement(),
    @Embedded(prefix = "albums_") val albums: Avancement = Avancement(),
    @Embedded(prefix = "artistes_") val artistes: Avancement = Avancement(),
) {
    /** Vrai si seul un relevé complet peut donner ou redonner une copie juste (U14). */
    val releveDu: Boolean get() = copie == null || perimee

    /** Où en est le relevé en cours dans [liste]. */
    fun avancement(liste: ListeDuCatalogue): Avancement = when (liste) {
        ListeDuCatalogue.TITRES -> titres
        ListeDuCatalogue.ALBUMS -> albums
        ListeDuCatalogue.ARTISTES -> artistes
    }

    /** La même, [liste] avancée à [avancement]. */
    fun avancee(liste: ListeDuCatalogue, avancement: Avancement): BibliothequeDuCatalogueEntity = when (liste) {
        ListeDuCatalogue.TITRES -> copy(titres = avancement)
        ListeDuCatalogue.ALBUMS -> copy(albums = avancement)
        ListeDuCatalogue.ARTISTES -> copy(artistes = avancement)
    }

    /** La même, sans relevé en cours. */
    fun sansBrouillon(): BibliothequeDuCatalogueEntity = copy(
        brouillon = null,
        tete = null,
        titres = Avancement(),
        albums = Avancement(),
        artistes = Avancement(),
    )
}

/**
 * Un titre du serveur, avec les seuls champs qu'Android montre ou trie.
 *
 * @property artistes les identifiants de tous ses artistes, [artisteId]
 *   compris, séparés par une espace : ce que compte « Nombre de titres » (C3).
 * @property autresCredits ceux de ses autres crédits (artistes d'album,
 *   compositeurs, producteurs…), qui gardent un artiste dans la copie sans
 *   compter pour lui.
 * @property fullHash l'empreinte du fichier préféré, pour la RFC-006 (C2).
 */
@Entity(tableName = "titres_du_catalogue", primaryKeys = ["compte", "releve", "id"])
data class TitreDuCatalogueEntity(
    @ColumnInfo(name = "compte") val compte: String,
    @ColumnInfo(name = "releve") val releve: Long,
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "titre") val titre: String,
    @ColumnInfo(name = "album") val album: String?,
    @ColumnInfo(name = "album_id") val albumId: String?,
    @ColumnInfo(name = "artiste") val artiste: String?,
    @ColumnInfo(name = "artiste_id") val artisteId: String?,
    @ColumnInfo(name = "artistes") val artistes: String,
    @ColumnInfo(name = "autres_credits") val autresCredits: String,
    @ColumnInfo(name = "numero") val numero: Int?,
    @ColumnInfo(name = "duree_ms") val dureeMs: Long,
    @ColumnInfo(name = "ajoute_le") val ajouteLeMs: Long?,
    @ColumnInfo(name = "full_hash") val fullHash: String?,
    @ColumnInfo(name = "pochette") val pochette: String?,
    @ColumnInfo(name = "gain_piste") val gainDePiste: Double?,
    @ColumnInfo(name = "pic_piste") val picDePiste: Double?,
    @ColumnInfo(name = "gain_album") val gainDAlbum: Double?,
    @ColumnInfo(name = "pic_album") val picDAlbum: Double?,
)

/**
 * Un album du serveur ; ses titres se comptent dans la copie.
 *
 * @property artistes les identifiants de tous ses artistes, comme pour un titre.
 */
@Entity(tableName = "albums_du_catalogue", primaryKeys = ["compte", "releve", "id"])
data class AlbumDuCatalogueEntity(
    @ColumnInfo(name = "compte") val compte: String,
    @ColumnInfo(name = "releve") val releve: Long,
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "titre") val titre: String,
    @ColumnInfo(name = "artiste") val artiste: String?,
    @ColumnInfo(name = "artiste_id") val artisteId: String?,
    @ColumnInfo(name = "artistes") val artistes: String,
    @ColumnInfo(name = "annee") val annee: Int?,
    @ColumnInfo(name = "ajoute_le") val ajouteLeMs: Long?,
    @ColumnInfo(name = "pochette") val pochette: String?,
)

/** Un artiste du serveur ; ses albums et ses titres se comptent dans la copie. */
@Entity(tableName = "artistes_du_catalogue", primaryKeys = ["compte", "releve", "id"])
data class ArtisteDuCatalogueEntity(
    @ColumnInfo(name = "compte") val compte: String,
    @ColumnInfo(name = "releve") val releve: Long,
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "nom") val nom: String,
    @ColumnInfo(name = "pochette") val pochette: String?,
)

/** Des lignes à écrire ensemble. */
data class LignesDuCatalogue(
    val titres: List<TitreDuCatalogueEntity> = emptyList(),
    val albums: List<AlbumDuCatalogueEntity> = emptyList(),
    val artistes: List<ArtisteDuCatalogueEntity> = emptyList(),
)

/** Des lignes à retirer ensemble, par leurs identifiants. */
data class RetraitsDuCatalogue(
    val titres: List<String> = emptyList(),
    val albums: List<String> = emptyList(),
    val artistes: List<String> = emptyList(),
)

/** Toute la copie montrée d'un compte, lue en une transaction. */
data class CopieDuCompte(
    val bibliotheques: List<BibliothequeDuCatalogueEntity>,
    val lignes: LignesDuCatalogue,
)

/** Les identifiants d'une colonne qui en porte plusieurs. */
internal fun identifiantsDe(colonne: String): List<String> = colonne.split(' ').filter { it.isNotEmpty() }
