package app.waveflow.model

import android.net.Uri

/**
 * Un morceau audio, indépendant de sa provenance (MediaStore aujourd'hui,
 * serveur WaveFlow demain).
 *
 * @property id identifiant stable de la source (MediaStore pour le local).
 * @property uri URI de contenu jouable, passé tel quel à ExoPlayer.
 * @property title titre affiché (retombe sur le nom de fichier si le tag manque).
 * @property artist artiste, `null` si le tag est absent.
 * @property artistId identifiant de l'artiste, utilisé pour regrouper.
 * @property album nom de l'album, `null` si absent.
 * @property albumId identifiant de l'album, utilisé pour regrouper.
 * @property albumArtist l'artiste d'album (tag `ALBUM_ARTIST`), `null` si le tag
 *   est absent. Il ne sert qu'à nommer l'album : le morceau reste rangé sous
 *   son propre [artist]. Voir [toAlbums].
 * @property discNumber numéro du disque dans l'album, `null` si le fichier ne
 *   le dit pas.
 * @property trackNumber numéro de la piste sur son disque, `null` si le fichier
 *   ne le dit pas. Il ne range que les pistes d'un album : voir
 *   [Library.songsOfAlbum].
 * @property durationMs durée en millisecondes (0 si inconnue).
 * @property artworkUri URI de la pochette d'album (peut ne rien résoudre), chargé par Coil.
 * @property addedAtMs date d'apparition du fichier sur l'appareil. Le MediaStore
 *   la compte en **secondes**, elle est ramenée ici en millisecondes comme tout
 *   le reste de l'application. Vaut `0` sur les fichiers que le MediaStore ne
 *   date pas, ce qui les range naturellement en fin de tri.
 */
data class Song(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String?,
    val artistId: Long,
    val album: String?,
    val albumId: Long,
    val durationMs: Long,
    val artworkUri: Uri?,
    val addedAtMs: Long = 0L,
    val albumArtist: String? = null,
    val discNumber: Int? = null,
    val trackNumber: Int? = null,
) {
    val displayArtist: String
        get() = artist.orUnknownArtist()

    val displayAlbum: String
        get() = album.orUnknownAlbum()
}

/** Nom d'artiste affichable : MediaStore écrit `<unknown>` quand le tag manque. */
internal fun String?.orUnknownArtist(): String = knownArtist() ?: "Artiste inconnu"

/**
 * Le nom d'artiste tel qu'il est tagué, `null` s'il ne dit rien : absent,
 * blanc, ou le `<unknown>` que le MediaStore écrit quand le tag manque.
 */
internal fun String?.knownArtist(): String? = tagConnu()

/** Nom d'album affichable, comme [orUnknownArtist]. */
internal fun String?.orUnknownAlbum(): String = knownAlbum() ?: "Album inconnu"

/** Le nom d'album tel qu'il est tagué, `null` s'il ne dit rien, comme [knownArtist]. */
internal fun String?.knownAlbum(): String? = tagConnu()

private fun String?.tagConnu(): String? = this?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }
