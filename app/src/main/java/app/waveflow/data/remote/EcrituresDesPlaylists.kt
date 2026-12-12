package app.waveflow.data.remote

import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.LectureDesPlaylists
import app.waveflow.model.RemoteSong
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID

/*
 * Les écritures des playlists du serveur et de la file de lecture, et la
 * superposition des écritures en attente sur la projection des playlists.
 * Les règles sont dans `docs/playlists-du-serveur.md` (PL8 à PL13, PL25).
 */

/** Le préfixe de toutes les cibles des playlists : la lecture des écritures en attente s'y fie. */
const val PREFIXE_PLAYLIST = "playlist:"

/** La cible unique de la file de lecture : une file plus récente remplace celle qui n'est jamais partie (D17). */
const val CIBLE_DE_LA_FILE = "queue"

/** Le plus de titres d'une playlist ou d'une file que le serveur accepte. */
const val TITRES_MAX = 10_000

private const val CHEMIN_PLAYLISTS = "api/v2/playlists"
private const val CREATION = "creation"
private const val NOM = "nom"
private const val AJOUT = "ajout"
private const val RETRAIT = "retrait"
private const val DEPLACEMENT = "deplacement"
private const val SUPPRESSION = "suppression"

/** Le plus long nom que le serveur accepte. */
const val NOM_MAX = 200

/**
 * Un déplacement ou un retrait dans une playlist : le serveur le refuse par
 * un `409` `conflict` quand la piste n'est plus à la place dite (PL11).
 */
fun estGardee(chemin: String): Boolean =
    chemin.startsWith("$CHEMIN_PLAYLISTS/") && (chemin.endsWith("/move") || chemin.endsWith("/remove"))

private fun nomValide(nom: String): Boolean = nom.isNotBlank() && nom.length <= NOM_MAX

private fun cibleDe(playlistId: String, geste: String, unique: Boolean): String =
    if (unique) "$PREFIXE_PLAYLIST$playlistId:$geste:${UUID.randomUUID()}" else "$PREFIXE_PLAYLIST$playlistId:$geste"

/** Crée une playlist de [nom], avec [trackIds] (PL9) ; une création ne se fond jamais dans une autre. */
fun Ecriture.Companion.creationDePlaylist(nom: String, trackIds: List<String>): Ecriture? {
    val propre = nom.trim()
    if (!nomValide(propre) || trackIds.size > TITRES_MAX || !trackIds.all(Ecriture::estUnUuid)) return null
    val corps = buildJsonObject {
        put("name", propre)
        putJsonArray("track_ids") { trackIds.forEach { add(JsonPrimitive(it)) } }
    }
    return Ecriture(
        cible = "$PREFIXE_PLAYLIST$CREATION:${UUID.randomUUID()}",
        requete = RequeteDEcriture(MethodeDEcriture.POST, CHEMIN_PLAYLISTS, corps.toString()),
    )
}

/** Renomme [playlistId] ; un nouveau nom remplace celui qui n'est jamais parti (D17). */
fun Ecriture.Companion.renommage(playlistId: String, nom: String): Ecriture? {
    val propre = nom.trim()
    if (!estUnUuid(playlistId) || !nomValide(propre)) return null
    return Ecriture(
        cible = cibleDe(playlistId, NOM, unique = false),
        requete = RequeteDEcriture(
            MethodeDEcriture.PATCH,
            "$CHEMIN_PLAYLISTS/$playlistId",
            buildJsonObject { put("name", propre) }.toString(),
        ),
    )
}

/** Ajoute [trackId] à la fin de [playlistId]. */
fun Ecriture.Companion.ajout(playlistId: String, trackId: String): Ecriture? {
    if (!estUnUuid(playlistId) || !estUnUuid(trackId)) return null
    return Ecriture(
        cible = cibleDe(playlistId, AJOUT, unique = true),
        requete = RequeteDEcriture(
            MethodeDEcriture.PATCH,
            "$CHEMIN_PLAYLISTS/$playlistId",
            buildJsonObject { putJsonArray("add") { add(JsonPrimitive(trackId)) } }.toString(),
        ),
    )
}

/** Retire l'entrée affichée à [position], gardée par [trackId] (PL10, PL11). */
fun Ecriture.Companion.retrait(playlistId: String, position: Int, trackId: String): Ecriture? {
    if (!estUnUuid(playlistId) || !estUnUuid(trackId) || position < 0) return null
    return Ecriture(
        cible = cibleDe(playlistId, RETRAIT, unique = true),
        requete = RequeteDEcriture(
            MethodeDEcriture.POST,
            "$CHEMIN_PLAYLISTS/$playlistId/remove",
            buildJsonObject {
                put("position", position)
                put("track_id", trackId)
            }.toString(),
        ),
    )
}

/** Déplace l'entrée affichée à [depuis] pour qu'elle s'affiche à [vers], gardée par [trackId] (PL10, PL11). */
fun Ecriture.Companion.deplacement(playlistId: String, depuis: Int, vers: Int, trackId: String): Ecriture? {
    val positionsValides = depuis >= 0 && vers >= 0 && depuis != vers
    if (!estUnUuid(playlistId) || !estUnUuid(trackId) || !positionsValides) return null
    return Ecriture(
        cible = cibleDe(playlistId, DEPLACEMENT, unique = true),
        requete = RequeteDEcriture(
            MethodeDEcriture.POST,
            "$CHEMIN_PLAYLISTS/$playlistId/move",
            buildJsonObject {
                put("from", depuis)
                put("to", vers)
                put("track_id", trackId)
            }.toString(),
        ),
    )
}

/** Supprime [playlistId]. */
fun Ecriture.Companion.suppression(playlistId: String): Ecriture? {
    if (!estUnUuid(playlistId)) return null
    return Ecriture(
        cible = cibleDe(playlistId, SUPPRESSION, unique = false),
        requete = RequeteDEcriture(MethodeDEcriture.DELETE, "$CHEMIN_PLAYLISTS/$playlistId"),
    )
}

/**
 * La file de lecture du téléphone, telle que le serveur la garde (PL25) :
 * [trackIds] dans l'ordre du lecteur, [courante] et sa position ; vide, elle
 * efface celle du serveur, et seulement si une file de ce téléphone y est
 * partie ([Ecriture.defaitSeulement]). `null` si elle n'est pas faite que de
 * titres du serveur, ou trop longue.
 */
fun Ecriture.Companion.fileDeLecture(
    trackIds: List<String>,
    courante: String?,
    positionMs: Long,
    client: String,
): Ecriture? {
    if (trackIds.size > TITRES_MAX || !trackIds.all(Ecriture::estUnUuid)) return null
    val corps = buildJsonObject {
        putJsonArray("track_ids") { trackIds.forEach { add(JsonPrimitive(it)) } }
        if (courante != null && courante in trackIds) put("current", courante)
        put("position_ms", positionMs.coerceAtLeast(0))
        if (client.isNotBlank()) put("client", client)
    }
    return Ecriture(
        cible = CIBLE_DE_LA_FILE,
        requete = RequeteDEcriture(MethodeDEcriture.PUT, "api/v2/queue", corps.toString()),
        defaitSeulement = trackIds.isEmpty(),
    )
}

/**
 * Une playlist du serveur telle qu'elle s'affiche : la projection, et par
 * dessus les écritures en attente (PL13).
 *
 * @property id celui du serveur, ou la cible de la création en attente.
 * @property enAttente une création que le serveur n'a pas encore ramenée :
 *   elle ne s'ouvre pas et ne se modifie pas.
 */
data class PlaylistAffichee(
    val id: String,
    val nom: String,
    val pistes: List<RemoteSong>,
    val majLeMs: Long,
    val enAttente: Boolean = false,
)

/** Les titres que les écritures en attente ajoutent : leurs fiches s'affichent avec elles. */
fun titresEnAttente(ecritures: List<EcritureEnAttenteEntity>): List<String> = ecritures.flatMap { ecriture ->
    val geste = gesteDe(ecriture.cible)
    when (geste?.second) {
        CREATION -> lireCorps(ecriture.corps)?.titres("track_ids").orEmpty()
        AJOUT -> lireCorps(ecriture.corps)?.titres("add").orEmpty()
        else -> emptyList()
    }
}.distinct()

/**
 * Les playlists de [lecture] avec ses écritures en attente par dessus, dans
 * l'ordre où elles ont été faites (PL13) : les créations en attente d'abord,
 * puis les playlists, la plus récemment modifiée en tête.
 */
fun superposerLesPlaylists(lecture: LectureDesPlaylists): List<PlaylistAffichee> {
    val fiches = lecture.fiches.associateBy { it.entiteId }
    val pisteDe = { trackId: String -> fiches[trackId]?.versPiste() ?: pisteInconnue(trackId) }
    val entrees = lecture.pistes.groupBy { it.playlistId }
    val playlists = LinkedHashMap<String, Brouillon>()
    lecture.playlists.forEach { p ->
        playlists[p.id] =
            Brouillon(p.nom, entrees[p.id].orEmpty().sortedBy { it.rang }.map { it.trackId }.toMutableList(), p.majLeMs)
    }
    val creations = mutableListOf<PlaylistAffichee>()
    lecture.ecritures.forEach { ecriture ->
        val (playlistId, geste) = gesteDe(ecriture.cible) ?: return@forEach
        val corps = lireCorps(ecriture.corps)
        if (geste == CREATION) {
            val nom = corps?.texte("name") ?: return@forEach
            creations += PlaylistAffichee(
                id = ecriture.cible,
                nom = nom,
                pistes = corps.titres("track_ids").map(pisteDe),
                majLeMs = Long.MAX_VALUE,
                enAttente = true,
            )
            return@forEach
        }
        val brouillon = playlists[playlistId] ?: return@forEach
        appliquer(geste, corps, brouillon, playlists, playlistId)
    }
    return creations.asReversed() + playlists.map { (id, b) ->
        PlaylistAffichee(id = id, nom = b.nom, pistes = b.titres.map(pisteDe), majLeMs = b.majLeMs)
    }
}

private class Brouillon(var nom: String, val titres: MutableList<String>, val majLeMs: Long)

private fun appliquer(
    geste: String,
    corps: JsonObject?,
    brouillon: Brouillon,
    playlists: MutableMap<String, Brouillon>,
    playlistId: String,
) {
    when (geste) {
        NOM -> corps?.texte("name")?.let { brouillon.nom = it }
        SUPPRESSION -> playlists.remove(playlistId)
        AJOUT -> brouillon.titres += corps?.titres("add").orEmpty()
        RETRAIT -> {
            val position = corps?.entier("position") ?: return
            // La garde du serveur : une entrée qui n'est plus là ne se retire pas (PL11).
            if (brouillon.titres.getOrNull(position) == corps.texte("track_id")) brouillon.titres.removeAt(position)
        }
        DEPLACEMENT -> {
            val depuis = corps?.entier("from") ?: return
            val vers = corps.entier("to") ?: return
            val gardee = brouillon.titres.getOrNull(depuis) == corps.texte("track_id")
            if (gardee &&
                vers in brouillon.titres.indices
            ) {
                brouillon.titres.add(vers, brouillon.titres.removeAt(depuis))
            }
        }
    }
}

/**
 * La playlist et le geste d'une cible des playlists : `playlist:<id>:<geste>…`,
 * ou `playlist:creation:<aléa>` (la playlist n'a pas encore d'identifiant).
 */
private fun gesteDe(cible: String): Pair<String, String>? {
    if (!cible.startsWith(PREFIXE_PLAYLIST)) return null
    val morceaux = cible.removePrefix(PREFIXE_PLAYLIST).split(':')
    return when {
        morceaux.size >= 2 && morceaux[0] == CREATION -> cible to CREATION
        morceaux.size >= 2 -> morceaux[0] to morceaux[1]
        else -> null
    }
}

private fun lireCorps(corps: String?): JsonObject? = try {
    corps?.let { Json.parseToJsonElement(it).jsonObject }
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun JsonObject.texte(cle: String): String? = (this[cle] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.entier(cle: String): Int? = (this[cle] as? JsonPrimitive)?.intOrNull

private fun JsonObject.titres(cle: String): List<String> =
    (this[cle] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

/**
 * Un titre sans fiche : il garde sa place, sans quoi les positions affichées
 * ne seraient plus celles du serveur (PL10).
 */
private fun pisteInconnue(trackId: String) = RemoteSong(
    id = trackId,
    title = "",
    album = null,
    albumId = null,
    artist = null,
    trackNumber = null,
    durationMs = 0L,
    artworkUri = null,
)
