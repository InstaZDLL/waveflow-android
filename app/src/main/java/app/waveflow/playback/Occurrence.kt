package app.waveflow.playback

import android.os.Bundle
import androidx.media3.common.MediaItem

/**
 * L'identité de cette entrée de la file (#137), que pose l'enveloppe à son
 * entrée ; `null` pour un élément qui n'y est pas encore.
 *
 * Elle vit dans les compléments de la requête, que Media3 transmet aux
 * contrôleurs avec l'élément et que ni la notification ni Android Auto ne
 * lisent. Le `mediaId` reste l'identité du titre, que l'un et l'autre
 * redemandent.
 *
 * `MediaItem.equals` ne compare pas ces compléments, seulement leur présence :
 * deux occurrences d'un même titre restent des éléments égaux. Ce qui doit les
 * distinguer lit [occurrence].
 */
internal val MediaItem.occurrence: String?
    get() = requestMetadata.extras?.getString(EXTRA_OCCURRENCE)

/** Cet élément, portant l'identité d'occurrence [identite] ; le reste de la requête est gardé. */
internal fun MediaItem.withOccurrence(identite: String): MediaItem {
    val extras = Bundle(requestMetadata.extras ?: Bundle.EMPTY).apply { putString(EXTRA_OCCURRENCE, identite) }
    return buildUpon().setRequestMetadata(requestMetadata.buildUpon().setExtras(extras).build()).build()
}

private const val EXTRA_OCCURRENCE = "app.waveflow.occurrence"
