package app.waveflow.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.StreamRendering
import app.waveflow.model.knownAlbum
import app.waveflow.model.knownArtist
import app.waveflow.playback.audio.ExtrasAudio

/**
 * Traduction des morceaux vers [MediaItem], et retour.
 *
 * Le `mediaId` est préfixé par sa source. C'est le seul lien entre ce que joue
 * Media3 et le modèle de l'application ; le préfixe évite qu'un identifiant
 * MediaStore et un UUID distant se confondent, et permet de reconnaître une
 * piste locale sans consulter la bibliothèque.
 *
 * La session publie ces métadonnées à tout le système : la voiture, le volet,
 * l'écran verrouillé. Un artiste ou un album sans tag y est donc **absent**, et
 * non le `<unknown>` du MediaStore ; ni « Artiste inconnu », libellé d'écran
 * que l'application pose elle-même là où elle l'affiche.
 */
fun Song.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist.knownArtist())
                .setAlbumTitle(album.knownAlbum())
                .setArtworkUri(artworkUri)
                // L'album, pour savoir si l'on écoute un disque en entier
                // (G7 de `docs/audio-avance.md`).
                .setExtras(ExtrasAudio.de(album = "$LOCAL_PREFIX$albumId"))
                .build(),
        )
        .build()

/**
 * Piste distante, dont l'URI n'est **pas** joignable telle quelle.
 *
 * Le schéma `waveflow` est un marqueur : [RemoteStreamResolver] l'échange
 * contre une URL de diffusion au moment où le lecteur ouvre la piste. Frapper
 * le serveur ici, à la construction de la file, périmerait les tickets des
 * derniers morceaux avant qu'on ne les atteigne.
 *
 * Le marqueur ne dit pas encore sous quel compte ni dans quel rendu la piste se
 * joue : les deux se posent à l'entrée en file ([pourLaFile]).
 *
 * La durée du catalogue suit la piste : un transcodage en direct n'en annonce
 * aucune, et c'est elle que la timeline logique expose à sa place.
 */
fun RemoteSong.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId("$REMOTE_PREFIX$id")
        .setUri("$REMOTE_SCHEME://track/$id".toUri())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artworkUri)
                .setDurationMs(durationMs.takeIf { it > 0L })
                // L'album pour l'écoute, et le gain que publie le serveur, qui
                // ne l'applique à aucun flux (G2 et G7 de `docs/audio-avance.md`).
                .setExtras(
                    ExtrasAudio.de(
                        album = albumId?.let { "$REMOTE_PREFIX$it" },
                        gainTitreDb = replayGain.trackGainDb,
                        picTitre = replayGain.trackPeak,
                        gainAlbumDb = replayGain.albumGainDb,
                        picAlbum = replayGain.albumPeak,
                    ),
                )
                .build(),
        )
        .build()

/** Ce que le lecteur donne à voir de sa piste courante. */
fun MediaItem.toPlayingTrack(): PlayingTrack = PlayingTrack(
    mediaId = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString(),
    album = mediaMetadata.albumTitle?.toString(),
    artworkUri = mediaMetadata.artworkUri,
    localSongId = localSongId,
    source = when {
        mediaId.startsWith(REMOTE_PREFIX) -> TrackSource.Remote
        estUneRadio -> TrackSource.Radio
        estUnEpisode(mediaId) -> TrackSource.Episode
        else -> TrackSource.Local
    },
    occurrence = occurrence,
)

/**
 * Identité de cette piste distante dans la file de lecture.
 *
 * Permet à un écran de reconnaître la ligne en cours sans construire de
 * [MediaItem] : c'est la même clé que [PlayingTrack.mediaId].
 */
val RemoteSong.mediaId: String
    get() = "$REMOTE_PREFIX$id"

/** Identité de ce morceau local, sans passer par [toMediaItem]. */
val Song.mediaId: String
    get() = "$LOCAL_PREFIX$id"

/** Identifiant MediaStore porté par ce [MediaItem], ou `null` s'il vient d'ailleurs. */
val MediaItem.localSongId: Long?
    get() = localSongIdOf(mediaId)

/**
 * Identifiant MediaStore que porte ce `mediaId`, ou `null` s'il vient d'ailleurs.
 *
 * La même lecture que [MediaItem.localSongId], mais sur la chaîne seule : un
 * hôte extérieur redemande une piste par son identifiant, sans le [MediaItem]
 * qui l'accompagnait. Retrouver le morceau en reconstruisant un [MediaItem] par
 * candidat coûterait un balayage de la bibliothèque là où un index suffit.
 */
internal fun localSongIdOf(mediaId: String): Long? =
    mediaId.takeIf { it.startsWith(LOCAL_PREFIX) }?.removePrefix(LOCAL_PREFIX)?.toLongOrNull()

/**
 * Pose sur une piste distante le rendu à demander au serveur.
 *
 * L'URI **et** la clé de cache sont réécrites ensemble, depuis le même rendu.
 * Le cache calcule sa clé avant que [RemoteStreamResolver] ne construise l'URL :
 * deux lectures du réglage, une à chaque bout, laisseraient un changement
 * s'intercaler entre elles. Une version Opus se rangerait alors sous le nom de
 * l'original, et serait resservie à qui demande l'original.
 *
 * Le compte du marqueur reste, et entre dans la clé. Sans compte, la piste n'a
 * pas de clé, et ne passe pas par le cache ([AiguillageDesPistes]).
 *
 * Une piste locale est rendue telle quelle : elle ne passe pas par le serveur.
 * Une copie gardée aussi : elle se joue telle qu'elle est, quelle que soit la
 * qualité choisie (HO25 de `docs/hors-ligne.md`).
 * Un décalage déjà posé est effacé : une piste qui entre dans la file part du
 * début.
 */
internal fun MediaItem.withRendering(rendering: StreamRendering): MediaItem {
    val uri = localConfiguration?.uri ?: return this
    if (copieOfRemoteUri(uri) != null) return this
    return depuisLeServeur(compteOfRemoteUri(uri), rendering)
}

/**
 * La piste telle qu'elle entre dans la file (HO25 et HO35 de
 * `docs/hors-ligne.md`) : sous le compte de la session, haché, et depuis sa
 * copie gardée si ce compte en a une, sinon depuis le serveur, dans ce rendu.
 *
 * Ce que portait déjà le marqueur ne compte pas : un contrôleur peut renvoyer
 * une piste lue dans la file, entrée sous un autre compte ou quand sa copie
 * était encore là.
 *
 * Une piste locale ou une radio est rendue telle quelle.
 */
internal fun MediaItem.pourLaFile(rendering: StreamRendering, copies: CopiesGardees): MediaItem {
    val trackId = localConfiguration?.uri?.let(::trackIdOfRemoteUri) ?: return this
    val cle = copies.cles[trackId]
    return if (cle != null) depuisLaCopie(copies.compte, cle) else depuisLeServeur(copies.compte, rendering)
}

/** Cette piste du serveur, jouée depuis sa copie [cle], du compte haché [compte]. */
internal fun MediaItem.depuisLaCopie(compte: String?, cle: String): MediaItem {
    val uri = localConfiguration?.uri ?: return this
    return buildUpon()
        .setUri(uri.marqueur(compte) { appendQueryParameter(PARAM_COPIE, cle) })
        .setCustomCacheKey(cle)
        .build()
}

/** Cette piste du serveur, demandée au serveur dans ce rendu, depuis le début. */
internal fun MediaItem.depuisLeServeur(compte: String?, rendering: StreamRendering): MediaItem {
    val uri = localConfiguration?.uri ?: return this
    val trackId = trackIdOfRemoteUri(uri) ?: return this
    return buildUpon()
        .setUri(uri.marqueur(compte) { rendu(rendering, offsetMs = 0L) })
        .setCustomCacheKey(compte?.let { cacheKeyOf(it, trackId, rendering.format, rendering.bitrate) })
        .build()
}

/**
 * Pose sur une piste distante transcodée l'instant où son flux doit commencer.
 *
 * Le décalage voyage dans le marqueur, comme le rendu : [RemoteStreamResolver]
 * le relit, et la chaîne de lecture aiguille un segment hors du cache d'après ce
 * même marqueur. Aucun état partagé ne s'intercale entre les deux. Voir
 * `docs/deplacement-dans-un-transcodage.md`, R10 et R11.
 *
 * La clé de cache ne change pas, et `0` rend exactement le marqueur que
 * [withRendering] avait posé : la piste revenue au début retrouve son cache.
 *
 * Sans effet sur une piste locale, ni sur l'original : le serveur refuse un
 * décalage sur `raw` (R8), et l'original se déplace par plages. Une copie gardée
 * est un original : elle non plus ne porte jamais de décalage.
 */
internal fun MediaItem.withStreamOffset(offsetMs: Long): MediaItem {
    val uri = localConfiguration?.uri ?: return this
    if (trackIdOfRemoteUri(uri) == null || copieOfRemoteUri(uri) != null) return this

    val marqueur = uri.marqueur(compteOfRemoteUri(uri)) { rendu(renderingOfRemoteUri(uri), offsetMs) }
    return buildUpon().setUri(marqueur).build()
}

/** Vrai d'une piste ou d'un épisode du serveur ; faux d'une radio, qui se joint sans lui. */
internal val MediaItem.estUnePisteDuServeur: Boolean
    get() = localConfiguration?.uri?.let(::trackIdOfRemoteUri) != null

private const val LOCAL_PREFIX = "local:"
internal const val REMOTE_PREFIX = "remote:"
