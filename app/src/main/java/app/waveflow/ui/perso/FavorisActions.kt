package app.waveflow.ui.perso

import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.model.RemoteSong
import app.waveflow.ui.navigation.LibraryTab

/** Ce que touchent les lignes de la page des favoris. */
data class FavorisActions(
    val onSelectTab: (LibraryTab) -> Unit,
    /** Lance la file [queue] à [song], comme le catalogue du serveur. */
    val onPlay: (queue: List<RemoteSong>, song: RemoteSong) -> Unit,
    val onOpenAlbum: (String) -> Unit,
    val onOpenArtist: (String) -> Unit,
    /** Demande la fiche d'une ligne composée ; annulée quand elle sort (D27). */
    val onDemanderFiche: suspend (EntiteDuServeur) -> Unit,
    /** La page s'ouvre : une relève part (D10). */
    val onOuvrir: () -> Unit,
)
