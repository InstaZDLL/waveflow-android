package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Les données personnelles d'un compte du serveur, telles que la relève les
 * projette (`docs/donnees-personnelles.md`). Chaque table porte le compte en
 * tête de sa clé (D1) : `cleDuCompte`, l'adresse canonique du serveur, « # »,
 * puis le nom d'utilisateur.
 */

/**
 * Le curseur où la relève d'un compte s'est arrêtée (D2, D3). Un compte sans
 * curseur n'a jamais été relevé : sa prochaine relève prend un instantané.
 */
@Entity(tableName = "synchro_curseurs")
data class CurseurDeSynchroEntity(
    @PrimaryKey val compte: String,
    val curseur: Long,
)

/**
 * Un favori du serveur.
 *
 * @property sorte `track`, `album` ou `artist`, le type du serveur.
 * @property poseLeMs `starred_at`, ou l'instant du changement qui l'a posé.
 */
@Entity(
    tableName = "favoris_du_serveur",
    primaryKeys = ["compte", "sorte", "entite_id"],
)
data class FavoriEntity(
    val compte: String,
    val sorte: String,
    @ColumnInfo(name = "entite_id") val entiteId: String,
    @ColumnInfo(name = "pose_le") val poseLeMs: Long,
)

/** Une note du serveur, de 1 à 5 : une note effacée n'a pas de ligne. */
@Entity(
    tableName = "notes_du_serveur",
    primaryKeys = ["compte", "sorte", "entite_id"],
)
data class NoteEntity(
    val compte: String,
    val sorte: String,
    @ColumnInfo(name = "entite_id") val entiteId: String,
    val note: Int,
)

/**
 * Une écoute terminée, dans l'historique du serveur (D7). La clé entière la
 * rend idempotente : la même écoute reçue deux fois ne fait qu'une ligne.
 */
@Entity(
    tableName = "historique_du_serveur",
    primaryKeys = ["compte", "track_id", "joue_le"],
)
data class EcouteDuServeurEntity(
    val compte: String,
    @ColumnInfo(name = "track_id") val trackId: String,
    @ColumnInfo(name = "joue_le") val joueLeMs: Long,
)

/** Le signet d'une piste, un par piste et par compte (D8). */
@Entity(
    tableName = "signets_du_serveur",
    primaryKeys = ["compte", "track_id"],
)
data class SignetEntity(
    val compte: String,
    @ColumnInfo(name = "track_id") val trackId: String,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    val commentaire: String?,
    @ColumnInfo(name = "maj_le") val majLeMs: Long,
)

/**
 * La fiche d'une piste, d'un album ou d'un artiste du serveur : ce qu'il faut
 * pour l'afficher, et pour jouer une piste (D27).
 *
 * @property titre le titre d'une piste ou d'un album, le nom d'un artiste.
 * @property artiste l'artiste d'une piste ou d'un album.
 * @property pochette l'adresse de la pochette, construite sur le serveur du
 *   compte.
 * @property absente le serveur a répondu `404` : la fiche ne s'affiche pas, et
 *   ne se redemande qu'après la prochaine relève.
 */
@Entity(
    tableName = "fiches_du_serveur",
    primaryKeys = ["compte", "sorte", "entite_id"],
)
data class FicheEntity(
    val compte: String,
    val sorte: String,
    @ColumnInfo(name = "entite_id") val entiteId: String,
    val titre: String = "",
    val artiste: String? = null,
    @ColumnInfo(name = "artiste_id") val artisteId: String? = null,
    val album: String? = null,
    @ColumnInfo(name = "album_id") val albumId: String? = null,
    val numero: Int? = null,
    val annee: Int? = null,
    @ColumnInfo(name = "duree_ms") val dureeMs: Long = 0L,
    val pochette: String? = null,
    @ColumnInfo(name = "gain_piste") val gainPisteDb: Double? = null,
    @ColumnInfo(name = "crete_piste") val cretePiste: Double? = null,
    @ColumnInfo(name = "gain_album") val gainAlbumDb: Double? = null,
    @ColumnInfo(name = "crete_album") val creteAlbum: Double? = null,
    val absente: Boolean = false,
)

/**
 * Une écriture vers le serveur, faite sur le téléphone et pas encore remise
 * (D14).
 *
 * Elle garde tout ce que son envoi doit répéter à l'identique : la même
 * opération ([operationId]), la même méthode, le même chemin, le même corps
 * (D15).
 *
 * @property id l'ordre d'arrivée : la plus ancienne part la première (D19).
 * @property cible ce qu'elle change (`favorite:track:<id>`,
 *   `rating:album:<id>`, `bookmark:<id>`) : l'affichage la pose sur la
 *   projection (D16), et une écriture plus récente sur la même cible la
 *   remplace tant qu'elle n'a pas été essayée (D17).
 * @property essayee elle est partie au moins une fois : le serveur a pu
 *   l'appliquer, elle ne se remplace plus.
 * @property essais les réponses qui ont compté comme un échec (D21).
 * @property remise le serveur l'a reçue : elle ne part plus, mais reste posée
 *   sur l'affichage jusqu'à la relève qui la ramène (D16).
 */
@Entity(
    tableName = "ecritures_en_attente",
    indices = [
        Index(value = ["operation_id"], unique = true),
        Index(value = ["compte", "cible"]),
    ],
)
data class EcritureEnAttenteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val compte: String,
    @ColumnInfo(name = "operation_id") val operationId: String,
    val methode: String,
    val chemin: String,
    val corps: String?,
    val cible: String,
    val essayee: Boolean = false,
    val essais: Int = 0,
    val remise: Boolean = false,
)

/**
 * La révision de la file de lecture que ce téléphone tient pour [compte]
 * (`docs/playlists-du-serveur.md`, PL29 à PL36) : celle que la dernière file
 * qu'il a remise au serveur y a laissée, la révision nommée plus un. Sans
 * ligne, il n'en tient aucune.
 */
@Entity(tableName = "revisions_de_la_file")
data class RevisionDeLaFileEntity(
    @PrimaryKey val compte: String,
    val revision: Long,
)
