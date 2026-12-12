package app.waveflow.data.remote

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/*
 * La révision dans le corps d'une file de lecture en file d'écritures
 * (`docs/playlists-du-serveur.md`, PL29 à PL32) : la file d'écritures l'y
 * pose au premier envoi, puis la relit à la remise.
 */

/** Le champ du corps d'une file de lecture qui nomme la révision qu'elle remplace (PL29). */
private const val REVISION = "revision"

/** Vrai si [corps] est celui d'une file de lecture vidée : elle ne fait qu'effacer (PL30). */
internal fun estUnVidageDeLaFile(corps: String?): Boolean =
    (lire(corps)?.get("track_ids") as? JsonArray)?.isEmpty() == true

/** La révision que nomme le corps d'une file de lecture ; `null` s'il n'en nomme aucune (PL32). */
internal fun revisionNommee(corps: String?): Long? = (lire(corps)?.get(REVISION) as? JsonPrimitive)?.longOrNull

/** [corps], une file de lecture, qui nomme maintenant [revision] (PL31). */
internal fun corpsAvecLaRevision(corps: String, revision: Long): String {
    val lu = lire(corps) ?: return corps
    return JsonObject(lu + (REVISION to JsonPrimitive(revision))).toString()
}

private fun lire(corps: String?): JsonObject? = try {
    corps?.let { Json.parseToJsonElement(it).jsonObject }
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
