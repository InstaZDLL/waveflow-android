package app.waveflow.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import app.waveflow.model.RadioStation

/*
 * Ce qui distingue une radio d'une piste, du `mediaId` à ce que la session en
 * montre. Les règles sont dans `docs/radios.md` ; les renvois D1 à D17
 * ci-dessous y pointent.
 */

/**
 * La station, prête pour le lecteur : son adresse telle quelle, sans marqueur
 * ni ticket (D4). Aucune durée, aucune clé de cache : le flux ne passe pas par
 * le cache (D6).
 *
 * Le nom est le titre de l'élément, et l'artiste de la session y ajoute le nom
 * de la station sous le titre diffusé (D13, voir [duDirect]). Un flux HLS en
 * `.m3u8` n'a pas besoin de son type MIME : Media3 le reconnaît à son suffixe
 * (D24).
 */
fun RadioStation.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId("$RADIO_PREFIX$id")
        .setUri(streamUrl.toUri())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(name)
                .setStation(name)
                .setArtworkUri(artworkUri)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build(),
        )
        .build()

/** Identité de cette station dans la file, sans construire de [MediaItem]. */
val RadioStation.mediaId: String
    get() = "$RADIO_PREFIX$id"

/**
 * Vrai si [mediaId] désigne une radio (D4). Le préfixe suffit, sans consulter
 * aucune liste : c'est par lui qu'une radio s'exclut des écoutes, de
 * l'historique et des signets (D8, D9).
 */
fun estUneRadio(mediaId: String?): Boolean = mediaId?.startsWith(RADIO_PREFIX) == true

/** Voir [estUneRadio]. */
internal val MediaItem.estUneRadio: Boolean
    get() = estUneRadio(mediaId)

/**
 * Ce que le flux annonce de son titre dans [metadata] : le `StreamTitle` d'un
 * bloc ICY, ou le titre (`TIT2`) d'un cadre ID3, que porte un flux HLS (D13).
 *
 * - `null` : rien sur le titre — aucune annonce, ou une annonce ICY sans
 *   `StreamTitle` (une `StreamUrl` seule). Le titre retenu reste.
 * - `""` : un titre vide annoncé (`StreamTitle=''`), que le décodeur de Media3
 *   rend tel quel. Plus rien ne passe : le titre retenu s'efface, et la
 *   station montre de nouveau son nom (D13).
 * - le titre annoncé, sans les blancs qui l'entourent.
 */
internal fun titreDiffuseDe(metadata: Metadata): String? =
    (0 until metadata.length())
        .map { metadata.get(it) }
        .filter { it is IcyInfo || (it is TextInformationFrame && it.id == CADRE_DU_TITRE) }
        .lastOrNull()
        ?.let { annonce ->
            when (annonce) {
                is IcyInfo -> annonce.title
                is TextInformationFrame -> annonce.values.firstOrNull()
                else -> null
            }
        }
        ?.trim()

/**
 * Ce que la session montre d'une radio (D13) : le titre diffusé s'il y en a
 * un, le nom de la station sinon, et le nom de la station en sous-titre.
 *
 * ExoPlayer fait passer les métadonnées de l'élément avant celles du flux : le
 * titre diffusé, qu'il reçoit, ne se verrait jamais sans cette composition.
 *
 * @param element les métadonnées de l'élément, celles de [toMediaItem].
 */
internal fun MediaMetadata.duDirect(element: MediaMetadata, titreDiffuse: String?): MediaMetadata {
    val station = element.station ?: element.title
    return buildUpon()
        .setTitle(titreDiffuse ?: station)
        .setArtist(station)
        .setStation(station)
        .build()
}

/**
 * Les commandes d'une radio : aucun déplacement, ni dans le flux ni vers une
 * autre piste (D11). Retirées même quand le format du flux se prêterait à un
 * déplacement, comme un WAV qui annonce sa taille : la notification et
 * Android Auto n'ont alors pas de barre à montrer.
 *
 * Le déplacement avec rang (`seekTo(rang, position)`) en est aussi : un
 * contrôleur s'en servirait pour se déplacer dans la station même. Reste le
 * retour à la position par défaut, sans rang : il ne choisit aucune position,
 * et la session s'en sert pour relancer, d'un appui sur Lecture, un flux que
 * la station a terminé.
 *
 * La répétition non plus ne se règle pas pendant le direct (D12) : suspendue
 * par [RepetitionHorsDuDirect], elle revient telle qu'elle était avec la piste
 * suivante, et une demande faite entre-temps ne laisserait aucune trace — le
 * mode valant déjà « aucune », le lecteur n'annoncerait aucun changement.
 */
internal fun Player.Commands.duDirect(): Player.Commands =
    COMMANDES_SANS_DIRECT.fold(buildUpon()) { commandes, commande -> commandes.remove(commande) }.build()

private val COMMANDES_SANS_DIRECT = listOf(
    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_MEDIA_ITEM,
    Player.COMMAND_SEEK_BACK,
    Player.COMMAND_SEEK_FORWARD,
    Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_NEXT,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
    Player.COMMAND_SET_REPEAT_MODE,
)

internal const val RADIO_PREFIX = "radio:"

/** Le cadre ID3 du titre. */
private const val CADRE_DU_TITRE = "TIT2"

/** La vitesse d'une radio, quel que soit le réglage (D12). */
internal const val VITESSE_DU_DIRECT = 1f

/**
 * Vrai si [uri] est le flux d'une radio, et non une piste du serveur ou de
 * l'appareil (D6). Une adresse `http` ou `https` qui entre dans la chaîne de
 * lecture ne vient jamais du serveur, dont les pistes y entrent sous leur
 * marqueur `waveflow://` ; celles de l'appareil sont en `content://` ou
 * `file://`.
 */
internal fun estUnFluxDeRadio(uri: android.net.Uri): Boolean =
    uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)
