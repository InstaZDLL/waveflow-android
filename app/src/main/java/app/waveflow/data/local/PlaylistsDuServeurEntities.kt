package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity

/*
 * Les playlists du serveur d'un compte, telles que la relève les projette
 * (`docs/playlists-du-serveur.md`, PL3). Chaque table porte le compte en tête
 * de sa clé, comme le reste des données personnelles (D1).
 */

/**
 * Une playlist du serveur, au compte.
 *
 * @property majLeMs `updated_at` : la plus récemment modifiée se montre
 *   d'abord, comme le serveur les range (PL2).
 */
@Entity(
    tableName = "playlists_du_serveur",
    primaryKeys = ["compte", "id"],
)
data class PlaylistDuServeurEntity(
    val compte: String,
    val id: String,
    val nom: String,
    val commentaire: String?,
    val publique: Boolean,
    @ColumnInfo(name = "maj_le") val majLeMs: Long,
)

/**
 * Une entrée d'une playlist du serveur. [rang] est sa position dans la liste
 * que le serveur affiche, celle que comprennent ses déplacements et ses
 * retraits (PL5, PL12). Une piste peut y revenir à plusieurs rangs.
 */
@Entity(
    tableName = "pistes_des_playlists_du_serveur",
    primaryKeys = ["compte", "playlist_id", "rang"],
)
data class PisteDePlaylistEntity(
    val compte: String,
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    val rang: Int,
    @ColumnInfo(name = "track_id") val trackId: String,
)

/**
 * Une playlist telle que le serveur l'a rendue, prête à remplacer celle de la
 * projection : ses entrées dans l'ordre, et les fiches de ses pistes (PL3).
 */
data class PlaylistRecue(
    val playlist: PlaylistDuServeurEntity,
    val pistes: List<PisteDePlaylistEntity>,
    val fiches: List<FicheEntity>,
)

/**
 * Ce que montrent les playlists du serveur d'un compte, lu d'un seul coup
 * (PL13) : la projection, la file d'écritures de playlist du compte, et les
 * fiches de leurs pistes.
 */
data class LectureDesPlaylists(
    val playlists: List<PlaylistDuServeurEntity>,
    val pistes: List<PisteDePlaylistEntity>,
    val ecritures: List<EcritureEnAttenteEntity>,
    val fiches: List<FicheEntity>,
)
