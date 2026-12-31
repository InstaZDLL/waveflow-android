package app.waveflow.playback

import android.net.Uri
import app.waveflow.data.remote.compteHache
import app.waveflow.model.StreamRendering

// Le marqueur d'une piste du serveur, `waveflow://track/<id>?…`, et la clé sous
// laquelle ses octets se rangent. Il dit tout de la lecture — le compte, puis la
// copie gardée ou le rendu et le décalage — et ne contient ni adresse ni ticket.

/** Schéma interne : aucune pile réseau ne sait le résoudre, et c'est voulu. */
internal const val REMOTE_SCHEME = "waveflow"

/** Identifiant de piste serveur, ou `null` si la piste est locale. */
internal fun trackIdOfRemoteUri(uri: Uri): String? =
    uri.lastPathSegment?.takeIf { uri.scheme == REMOTE_SCHEME }

/** Le marqueur de cette piste sous ce compte, avec ce que [suite] y ajoute. */
internal fun Uri.marqueur(compte: String?, suite: Uri.Builder.() -> Unit): Uri =
    buildUpon().clearQuery().apply {
        compte?.let { appendQueryParameter(PARAM_COMPTE, it) }
        suite()
    }.build()

/** Le rendu à demander, à partir de cet instant ; rien pour l'original. */
internal fun Uri.Builder.rendu(rendering: StreamRendering, offsetMs: Long) {
    if (rendering.isOriginal) return
    appendQueryParameter(PARAM_FORMAT, rendering.format)
    rendering.bitrate?.let { appendQueryParameter(PARAM_BITRATE, it.toString()) }
    if (offsetMs > 0L) appendQueryParameter(PARAM_OFFSET, offsetMs.toString())
}

/**
 * Le compte, haché, sous lequel cette piste est entrée en file (HO35 de
 * `docs/hors-ligne.md`) ; `null` si aucune session n'était ouverte.
 */
internal fun compteOfRemoteUri(uri: Uri): String? =
    uri.takeIf { trackIdOfRemoteUri(it) != null }?.getQueryParameter(PARAM_COMPTE)

/** La clé de la copie gardée que ce marqueur fait jouer (HO25) ; `null` si la piste vient du serveur. */
internal fun copieOfRemoteUri(uri: Uri): String? =
    uri.takeIf { trackIdOfRemoteUri(it) != null }?.getQueryParameter(PARAM_COPIE)

/** Le rendu que porte le marqueur d'une piste distante ; l'original s'il n'en dit rien. */
internal fun renderingOfRemoteUri(uri: Uri): StreamRendering {
    val format = uri.getQueryParameter(PARAM_FORMAT) ?: return StreamRendering.ORIGINAL
    return StreamRendering(format, uri.getQueryParameter(PARAM_BITRATE)?.toIntOrNull())
}

/** L'instant du morceau où commence le flux de ce marqueur ; `0` hors segment. */
internal fun streamOffsetOfRemoteUri(uri: Uri): Long {
    if (trackIdOfRemoteUri(uri) == null) return 0L
    return uri.getQueryParameter(PARAM_OFFSET)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
}

private const val PARAM_COMPTE = "compte"
internal const val PARAM_COPIE = "copie"
private const val PARAM_FORMAT = "format"
private const val PARAM_BITRATE = "bitrate"
private const val PARAM_OFFSET = "offset_ms"

/**
 * Clé de cache d'une piste distante.
 *
 * Explicite plutôt que déduite de l'URL : celle-ci porte un ticket qui change à
 * chaque ouverture, et ne coïnciderait donc jamais avec elle-même.
 *
 * Le **rendu** entier fait partie de la clé, format et débit : le serveur sert
 * la même piste en plusieurs versions, et les confondre rendrait un Opus à
 * 64 kbit/s à qui demande l'original. C'est d'ailleurs ainsi que le serveur
 * nomme ses propres entrées de cache.
 *
 * Le **compte** aussi, haché comme dans la clé d'une copie gardée (HO35 de
 * `docs/hors-ligne.md`) : ce cache passe avant le résolveur de tickets, et une
 * piste entière s'y lit sans rien demander au serveur. Deux comptes, ou deux
 * serveurs, ne se partagent donc aucun octet, même sous le même identifiant.
 *
 * Tout est posé ensemble par [withRendering], jamais séparément.
 *
 * @param compte haché, voir [compteHache].
 * @param bitrate omis de la clé quand il ne décrit aucun rendu — absent, nul ou
 *   négatif — pour que le cas courant reste lisible : `remote:<compte>:<id>:raw`. Aucun
 *   appelant ne passe zéro aujourd'hui, mais un réglage qui coderait ainsi
 *   « qualité d'origine » ouvrirait sinon une seconde entrée de cache pour le
 *   même rendu.
 */
internal fun cacheKeyOf(
    compte: String,
    trackId: String,
    format: String = DEFAULT_FORMAT,
    bitrate: Int? = null,
): String = buildString {
    append(REMOTE_PREFIX).append(compte).append(':').append(trackId).append(':').append(format)
    bitrate?.takeIf { it > 0 }?.let { append(':').append(it) }
}

/** Le défaut du serveur : le fichier tel quel, sans transcodage. */
internal const val DEFAULT_FORMAT = StreamRendering.FORMAT_ORIGINAL
