package app.waveflow.data

import android.content.ContentResolver
import android.content.ContentUris
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.net.toUri
import app.waveflow.model.Song
import app.waveflow.model.parTitre
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Implémentation locale de [MusicRepository] : interroge le MediaStore
 * (fichiers audio indexés par Android) en lecture seule.
 *
 * Un [ContentObserver] surveille la collection audio, si bien qu'un morceau
 * ajouté ou supprimé pendant que l'app tourne provoque une ré-émission
 * automatique — pas besoin d'un « pull to refresh ».
 */
class MediaStoreMusicRepository(
    private val contentResolver: ContentResolver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MusicRepository {

    override fun observeSongs(): Flow<List<Song>> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        contentResolver.registerContentObserver(COLLECTION, /* notifyForDescendants = */ true, observer)
        // Première émission : l'état courant de la bibliothèque.
        trySend(Unit)
        awaitClose { contentResolver.unregisterContentObserver(observer) }
    }
        // Une rafale de modifications MediaStore ne déclenche qu'une requête.
        .conflate()
        .map { querySongs() }
        .flowOn(ioDispatcher)

    private fun querySongs(): List<Song> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ARTIST_ID,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            ALBUM_ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.TRACK,
        )

        // Uniquement les vrais morceaux de musique (pas les sonneries/notifs).
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"

        val songs = mutableListOf<Song>()

        contentResolver.query(COLLECTION, projection, selection, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val artistIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST_ID)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val albumArtistCol = cursor.getColumnIndexOrThrow(ALBUM_ARTIST)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val displayNameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val albumId = cursor.getLong(albumIdCol)
                val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                    ?: cursor.getString(displayNameCol)
                    ?: "Sans titre"
                // Une colonne vide se lit zéro, comme un numéro absent.
                val track = cursor.getInt(trackCol)

                songs += Song(
                    id = id,
                    uri = ContentUris.withAppendedId(COLLECTION, id),
                    title = title,
                    artist = cursor.getString(artistCol),
                    artistId = cursor.getLong(artistIdCol),
                    album = cursor.getString(albumCol),
                    albumId = albumId,
                    albumArtist = cursor.getString(albumArtistCol),
                    durationMs = cursor.getLong(durationCol),
                    artworkUri = ContentUris.withAppendedId(ALBUM_ART_BASE, albumId),
                    // Le MediaStore date en secondes ; le reste de
                    // l'application compte en millisecondes.
                    addedAtMs = cursor.getLong(addedCol) * MILLIS_PAR_SECONDE,
                    discNumber = (track / PISTES_PAR_DISQUE).takeIf { it > 0 },
                    trackNumber = (track % PISTES_PAR_DISQUE).takeIf { it > 0 },
                )
            }
        }

        // Le tri commun, que SQLite ne sait pas faire : le `NOCASE` du
        // MediaStore ne replie que l'ASCII, et range « Émilie » après « Zoé ».
        return songs.parTitre()
    }

    private companion object {
        val COLLECTION: Uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        // URI de base des pochettes d'album (chemin historique mais toujours
        // fonctionnel sur les versions ciblées ; Coil affiche un placeholder si
        // rien ne résout).
        val ALBUM_ART_BASE: Uri = "content://media/external/audio/albumart".toUri()

        const val MILLIS_PAR_SECONDE = 1_000L

        /**
         * `TRACK` porte aussi le disque, dans ses milliers : 2003 est la
         * troisième piste du deuxième disque, 3 celle d'un album qui ne dit pas
         * son disque.
         */
        const val PISTES_PAR_DISQUE = 1_000

        /**
         * La colonne de l'artiste d'album, demandée par son nom. La constante
         * publique (`MediaStore.MediaColumns.ALBUM_ARTIST`) date d'Android 11 ;
         * avant, la même colonne de la vue audio était déjà déclarée, mais
         * cachée (`AudioColumns.ALBUM_ARTIST`, marquée `@hide`). Le nom évite
         * l'avertissement du lint sur une constante plus récente que
         * `minSdk`. Non éprouvé sous Android 8 à 10 : l'émulateur du dépôt
         * est en Android 17.
         */
        const val ALBUM_ARTIST = "album_artist"
    }
}
