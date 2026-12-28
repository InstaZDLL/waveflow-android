package app.waveflow.model

/**
 * La bibliothèque locale, telle que chargée à un instant donné.
 *
 * Une seule source : [songs], que le dépôt donne par titre ([parTitre]).
 * Albums, artistes et index sont des vues dérivées, calculées à la première
 * lecture puis mémorisées — le lecteur retrouve le morceau courant en temps
 * constant plutôt qu'en parcourant la liste à chaque tic de position.
 *
 * Les vues rangées par un nom calculent une clé par élément : trop pour le fil
 * principal sur une grande bibliothèque. [preparer] les calcule d'avance.
 *
 * @property relecture vrai pendant une lecture qui en suit une autre, aboutie
 *   ou en échec : l'écran a déjà montré quelque chose.
 * @property sansAcces vrai après une lecture faite sans la permission audio.
 *   Elle ne dit rien de l'appareil : pour l'écran, la lecture reste à faire
 *   ([isLoading]), et l'accord la relance.
 */
data class Library(
    val isLoading: Boolean = true,
    val songs: List<Song> = emptyList(),
    val errorMessage: String? = null,
    val relecture: Boolean = false,
    val sansAcces: Boolean = false,
) {
    val albums: List<Album> by lazy { songs.toAlbums() }

    val artists: List<Artist> by lazy { songs.toArtists() }

    /** Les albums par artiste, ceux d'un même artiste par titre. */
    val albumsByArtist: List<Album> by lazy { albums.rangesPar { it.artist.knownArtist()?.let(::CleNom) } }

    /** Les morceaux par artiste, ceux d'un même artiste par titre. */
    val songsByArtist: List<Song> by lazy { songs.rangesPar { it.artist.knownArtist()?.let(::CleNom) } }

    val songsById: Map<Long, Song> by lazy { songs.associateBy { it.id } }

    /** Bibliothèque vide alors que le chargement s'est bien terminé. */
    val isEmpty: Boolean
        get() = !isLoading && errorMessage == null && songs.isEmpty()

    /**
     * Calcule les vues rangées par un nom, et se rend elle-même. À appeler
     * hors du fil principal, avant de publier la bibliothèque : l'écran qui
     * les lit pendant sa composition les trouve prêtes.
     */
    fun preparer(): Library = apply {
        val _ = albumsByArtist
        val _ = artists
        val _ = songsByArtist
    }

    fun album(albumId: Long): Album? = albums.firstOrNull { it.id == albumId }

    fun artist(artistId: Long): Artist? = artists.firstOrNull { it.id == artistId }

    /**
     * Morceaux d'un album, dans l'ordre du disque : par disque, puis par numéro
     * de piste. Ceux qui n'ont pas de numéro viennent après tous les autres,
     * comme pour un album du serveur. À égalité, le tri garde l'ordre de la
     * bibliothèque : par titre.
     */
    fun songsOfAlbum(albumId: Long): List<Song> = songs.filter { it.albumId == albumId }.sortedWith(ORDRE_DU_DISQUE)

    fun songsOfArtist(artistId: Long): List<Song> = songs.filter { it.artistId == artistId }

    private companion object {
        /**
         * Un disque que le fichier ne dit pas est le premier : dans un album où
         * seule une partie des pistes le porte, le numéro continue de décider.
         */
        val ORDRE_DU_DISQUE = compareBy<Song>(
            { it.trackNumber == null },
            { it.discNumber ?: 1 },
            { it.trackNumber },
        )
    }
}
