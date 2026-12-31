package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.waveflow.model.PodcastEpisode

/*
 * Ce qui distingue un épisode de podcast d'une piste du serveur. Les règles
 * sont dans `docs/podcasts.md` ; les renvois P1 à P13 y pointent.
 */

/**
 * L'épisode, prêt pour le lecteur (P5) : son identité `episode:<id>`, et le
 * marqueur des pistes du serveur pour URI. Il suit ainsi toute leur chaîne —
 * ticket demandé à l'ouverture, cache, qualité, déplacement dans un
 * transcodage — puisque le serveur sert un épisode téléchargé par les mêmes
 * routes qu'une piste.
 *
 * Comme pour une piste, le compte et le rendu se posent à l'entrée en file, et
 * la clé de cache porte les deux ([pourLaFile]).
 *
 * La durée est celle du flux : c'est elle que lisent les seuils des signets
 * (P8), et la timeline logique d'un transcodage.
 */
fun PodcastEpisode.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri("$REMOTE_SCHEME://track/$id".toUri())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(channelTitle)
                .setAlbumTitle(channelTitle)
                .setArtworkUri(artworkUri)
                .setDurationMs(durationMs)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build(),
        )
        .build()

/** Identité de cet épisode dans la file, sans construire de [MediaItem]. */
val PodcastEpisode.mediaId: String
    get() = "$EPISODE_PREFIX$id"

/**
 * Vrai si [mediaId] désigne un épisode (P5). Le préfixe suffit : c'est par
 * lui qu'un épisode s'exclut des écoutes et de l'historique (P7), et que ses
 * signets vont à leur propre magasin (P9).
 */
fun estUnEpisode(mediaId: String?): Boolean = mediaId?.startsWith(EPISODE_PREFIX) == true

/** L'identifiant de l'épisode que désigne [mediaId], ou `null` si ce n'en est pas un. */
fun episodeDe(mediaId: String): String? =
    mediaId.takeIf(::estUnEpisode)?.removePrefix(EPISODE_PREFIX)?.takeIf { it.isNotEmpty() }

internal const val EPISODE_PREFIX = "episode:"
