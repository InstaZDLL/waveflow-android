package app.waveflow.horsligne

import app.waveflow.model.Lyrics
import app.waveflow.model.SyncedLine
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Ce que le téléphone sait des paroles d'une piste gardée (HO27 de
 * `docs/hors-ligne.md`).
 *
 * @property paroles `null` quand le serveur a répondu qu'il n'y en a pas.
 */
data class ParolesGardees(val paroles: Lyrics?)

/** Les paroles telles qu'elles s'écrivent dans la base : un seul des deux champs est là. */
@Serializable
private data class ParolesEcrites(val lignes: List<LigneEcrite>? = null, val texte: List<String>? = null)

@Serializable
private data class LigneEcrite(val debutMs: Long, val texte: String)

private val json = Json { ignoreUnknownKeys = true }

internal fun Lyrics.enTexte(): String = json.encodeToString(
    ParolesEcrites.serializer(),
    when (this) {
        is Lyrics.Synced -> ParolesEcrites(lignes = lines.map { LigneEcrite(it.startMs, it.text) })
        is Lyrics.Plain -> ParolesEcrites(texte = lines)
    },
)

/** Les paroles qu'écrit [enTexte] ; `null` si [texte] ne se lit pas. */
internal fun parolesDe(texte: String): Lyrics? = try {
    val ecrites = json.decodeFromString(ParolesEcrites.serializer(), texte)
    ecrites.lignes?.takeIf { it.isNotEmpty() }
        ?.let { lignes -> Lyrics.Synced(lignes.map { SyncedLine(it.debutMs, it.texte) }) }
        ?: ecrites.texte?.takeIf { it.isNotEmpty() }?.let(Lyrics::Plain)
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
