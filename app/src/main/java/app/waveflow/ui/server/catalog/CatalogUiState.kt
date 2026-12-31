package app.waveflow.ui.server.catalog

import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtistDetail

/**
 * Les radios du compte (`docs/radios.md`, D2), que le serveur rend en un seul
 * tableau.
 *
 * @property lues vrai dès qu'une lecture a abouti. Faux, la liste n'a jamais
 *   été lue, et son vide ne veut pas encore dire « aucune radio ».
 * @property errorMessage l'échec de la dernière lecture ; il n'efface pas les
 *   [stations] déjà lues.
 */
data class RadiosState(
    val stations: List<RadioStation> = emptyList(),
    val lues: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Un détail chargé à la demande : album ou artiste.
 *
 * Le ViewModel n'en tient qu'un par sorte : ouvrir l'album B depuis la page
 * d'un artiste remplace celui de l'album A, toujours dans la pile. [id] dit
 * pour quelle page vaut l'état ; une page qui n'est pas la sienne attend son
 * propre chargement au lieu de montrer l'album d'une autre.
 *
 * @property id l'identifiant demandé ; nul tant que rien ne l'a été.
 */
data class DetailState<T>(
    val id: String? = null,
    val value: T? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

typealias AlbumDetailState = DetailState<RemoteAlbumDetail>

typealias ArtistDetailState = DetailState<RemoteArtistDetail>
