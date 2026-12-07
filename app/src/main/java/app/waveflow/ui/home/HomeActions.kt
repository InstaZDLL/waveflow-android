package app.waveflow.ui.home

import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.ui.navigation.LibraryTab

/** Ce que l'accueil sait faire : tout passe par le lecteur et la bibliothèque réels. */
data class HomeActions(
    /** Jouer [song] dans la file [queue]. */
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    /** Tout jouer au hasard. */
    val onShuffle: (List<Song>) -> Unit,
    val onOpenAlbum: (Long) -> Unit,
    /** Ouvrir un onglet de la bibliothèque, depuis son étagère. */
    val onOpenCategory: (LibraryTab) -> Unit,
    /** « Autre suggestion » : un nouveau tirage (S11). */
    val onAnotherSuggestion: () -> Unit,
    /** Ouvrir le lecteur sur le morceau chargé. */
    val onExpandPlayer: () -> Unit,
    /**
     * Jouer une piste du serveur, seule (S24 de `docs/suggestion-du-jour.md`).
     * Obligatoire : une suggestion du serveur tirée et épinglée qu'un écran ne
     * saurait pas lancer cacherait la bande, et « Autre suggestion » avec elle,
     * toute la journée.
     */
    val onPlayRemote: (RemoteSong) -> Unit,
    /** Relire la bibliothèque, quand elle n'a pas pu être lue ; nul sans relance possible. */
    val onRetry: (() -> Unit)? = null,
    /** Ouvrir les réglages, depuis le salut ; nul quand le rail porte leur entrée. */
    val onSettings: (() -> Unit)? = null,
)
