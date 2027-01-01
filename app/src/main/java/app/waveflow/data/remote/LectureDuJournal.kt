package app.waveflow.data.remote

import app.waveflow.data.local.ChangementPerso
import app.waveflow.data.local.EcouteDuServeurEntity
import app.waveflow.data.local.FavoriEntity
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.InstantanePerso
import app.waveflow.data.local.NoteEntity
import app.waveflow.data.local.PisteDePlaylistEntity
import app.waveflow.data.local.PlaylistDuServeurEntity
import app.waveflow.data.local.PlaylistRecue
import app.waveflow.data.local.SignetEntity
import app.waveflow.model.RemoteSong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Ce que la relève fait d'un changement du journal (D4). */
sealed interface LectureDuJournal {

    /** Il se comprend, et s'applique à la projection. */
    data class Lu(val changement: ChangementPerso) : LectureDuJournal

    /**
     * Une sorte ou une action que ce client ne garde pas (D9), ou qu'il ne
     * connaît pas encore : il passe, et le curseur avance au-delà.
     */
    data object Ignore : LectureDuJournal

    /**
     * Une sorte connue dont le corps manque de ce qu'il faut : la projection
     * ne peut plus être sûre, elle se reprend d'un instantané (D4).
     */
    data object Illisible : LectureDuJournal

    /**
     * Une playlist a changé : la relève la relit avant d'écrire la page
     * (`docs/playlists-du-serveur.md`, PL5). Le corps du journal donne sa
     * liste gardée, pistes invisibles comprises et sans fiches : ses
     * positions ne sont pas celles que le serveur comprend.
     *
     * @property trackIds cette liste, qui ne sert qu'à la musique gardée (HO4
     *   de `docs/hors-ligne.md`) ; `null` si elle manque ou ne se lit pas.
     */
    data class PlaylistARelire(val id: String, val trackIds: List<String>? = null) : LectureDuJournal
}

/** La sorte d'entité d'une piste, la seule que portent l'historique et les signets. */
const val SORTE_PISTE = "track"

/** La sorte d'entité d'un album. */
const val SORTE_ALBUM = "album"

/** La sorte d'entité d'un artiste. */
const val SORTE_ARTISTE = "artist"

/** Les sortes d'entités qu'un favori ou une note peut viser (D23). */
val SORTES_D_ENTITES = setOf(SORTE_PISTE, SORTE_ALBUM, SORTE_ARTISTE)

/** La plus haute note ; 0 efface. */
const val NOTE_MAX = 5

/** Lit [brut] comme le journal le décrit (`docs/donnees-personnelles.md`, contrat). */
fun lireChangement(brut: ChangementBrut): LectureDuJournal = when (brut.sorte) {
    "favorite" -> lireFavori(brut)
    "rating" -> lireNote(brut)
    "scrobble" -> lireEcoute(brut)
    "bookmark" -> lireSignet(brut)
    "playlist" -> lirePlaylist(brut)
    // Les partages et la file s'ignorent (PL7 de `docs/playlists-du-serveur.md`).
    else -> LectureDuJournal.Ignore
}

/** Seul compte l'identifiant de la playlist (PL5) : un `upsert` la fait relire, un `delete` la retire. */
private fun lirePlaylist(brut: ChangementBrut): LectureDuJournal = when (brut.action) {
    UPSERT -> LectureDuJournal.PlaylistARelire(brut.entiteId, brut.corps.textes("track_ids"))
    DELETE -> LectureDuJournal.Lu(ChangementPerso.PlaylistSupprimee(brut.entiteId))
    else -> LectureDuJournal.Ignore
}

/** La sorte et l'identifiant que vise un favori ou une note ; `null` si la sorte manque. */
private fun ChangementBrut.entiteVisee(): EntiteDuServeur? =
    corps.texte("entity_type")?.let { EntiteDuServeur(it, corps.texte("entity_id") ?: entiteId) }

private fun lireFavori(brut: ChangementBrut): LectureDuJournal {
    val entite = brut.entiteVisee()
    return when {
        brut.action != UPSERT && brut.action != DELETE -> LectureDuJournal.Ignore
        entite == null -> LectureDuJournal.Illisible
        // Un favori d'une sorte que ce client n'affiche pas (D23) n'est pas
        // illisible : il ne le garde pas, c'est tout.
        entite.sorte !in SORTES_D_ENTITES -> LectureDuJournal.Ignore
        brut.action == UPSERT ->
            LectureDuJournal.Lu(ChangementPerso.FavoriPose(entite.sorte, entite.id, poseLeMs = brut.changeLeMs))
        else -> LectureDuJournal.Lu(ChangementPerso.FavoriRetire(entite.sorte, entite.id))
    }
}

private fun lireNote(brut: ChangementBrut): LectureDuJournal {
    val entite = brut.entiteVisee()
    // Un retrait efface la note, quel que soit son corps ; `rating: 0` aussi.
    val note = if (brut.action == DELETE) 0 else brut.corps.entier("rating")
    return when {
        brut.action != UPSERT && brut.action != DELETE -> LectureDuJournal.Ignore
        entite == null -> LectureDuJournal.Illisible
        entite.sorte !in SORTES_D_ENTITES -> LectureDuJournal.Ignore
        note == 0 -> LectureDuJournal.Lu(ChangementPerso.NoteEffacee(entite.sorte, entite.id))
        note != null && note in 1..NOTE_MAX ->
            LectureDuJournal.Lu(ChangementPerso.NotePosee(entite.sorte, entite.id, note))
        else -> LectureDuJournal.Illisible
    }
}

/** Seule une écoute terminée entre dans l'historique ; le signal « en cours » passe (D7). */
private fun lireEcoute(brut: ChangementBrut): LectureDuJournal {
    val joueLe = brut.corps.long("played_at")
    val terminee = brut.corps.booleen("submission")
    return when {
        brut.action != APPEND || terminee == false -> LectureDuJournal.Ignore
        // Sans `submission`, rien ne dit que l'écoute est terminée (D7).
        terminee == null || joueLe == null -> LectureDuJournal.Illisible
        else -> LectureDuJournal.Lu(
            ChangementPerso.EcouteTerminee(brut.corps.texte("track_id") ?: brut.entiteId, joueLe),
        )
    }
}

private fun lireSignet(brut: ChangementBrut): LectureDuJournal {
    val piste = brut.corps.texte("track_id") ?: brut.entiteId
    return when (brut.action) {
        DELETE -> LectureDuJournal.Lu(ChangementPerso.SignetEfface(piste))
        UPSERT -> {
            val position = brut.corps.long("position_ms")?.takeIf { it >= 0 } ?: return LectureDuJournal.Illisible
            LectureDuJournal.Lu(
                ChangementPerso.SignetPose(
                    trackId = piste,
                    positionMs = position,
                    commentaire = brut.corps.texte("comment"),
                    majLeMs = brut.changeLeMs,
                ),
            )
        }
        else -> LectureDuJournal.Ignore
    }
}

/**
 * [instantane], prêt à remplacer la projection de [compte] (D2) : ce que ce
 * client ne garde pas en est retiré comme [lireChangement] l'ignore — les
 * sortes inconnues, les notes hors bornes, les signaux « en cours » (D7).
 */
fun InstantaneDuServeur.pourLeCompte(compte: String): InstantanePerso = InstantanePerso(
    curseur = curseur,
    favoris = favoris
        .filter { it.sorte in SORTES_D_ENTITES }
        .map { FavoriEntity(compte, it.sorte, it.entiteId, it.poseLeMs) },
    notes = notes
        .filter { it.sorte in SORTES_D_ENTITES && it.note in 1..NOTE_MAX }
        .map { NoteEntity(compte, it.sorte, it.entiteId, it.note) },
    historique = historique
        .filter { it.terminee }
        .map { EcouteDuServeurEntity(compte, it.trackId, it.joueLeMs) },
    signets = signets.map {
        SignetEntity(compte, it.piste.id, it.positionMs.coerceAtLeast(0L), it.commentaire, it.majLeMs)
    },
    fiches = signets.map { it.piste.ficheDe(compte) },
    playlists = playlists.map { it.pourLeCompte(compte) },
)

/**
 * [this], prête à remplacer celle de la projection de [compte] : ses entrées
 * dans l'ordre affiché, et les fiches de ses pistes
 * (`docs/playlists-du-serveur.md`, PL3).
 */
fun PlaylistDuServeur.pourLeCompte(compte: String): PlaylistRecue = PlaylistRecue(
    playlist = PlaylistDuServeurEntity(compte, id, nom, commentaire, publique, majLeMs),
    pistes = pistes.mapIndexed { rang, piste -> PisteDePlaylistEntity(compte, id, rang, piste.id) },
    fiches = pistes.distinctBy { it.id }.map { it.ficheDe(compte) },
)

/** La fiche de cette piste, rangée sous [compte] (D27). */
fun RemoteSong.ficheDe(compte: String): FicheEntity = FicheEntity(
    compte = compte,
    sorte = SORTE_PISTE,
    entiteId = id,
    titre = title,
    artiste = artist,
    artisteId = artistId,
    album = album,
    albumId = albumId,
    numero = trackNumber,
    dureeMs = durationMs,
    pochette = artworkUri?.toString(),
    gainPisteDb = replayGain.trackGainDb,
    cretePiste = replayGain.trackPeak,
    gainAlbumDb = replayGain.albumGainDb,
    creteAlbum = replayGain.albumPeak,
)

private const val UPSERT = "upsert"
private const val DELETE = "delete"
private const val APPEND = "append"

private fun JsonObject.primitive(cle: String): JsonPrimitive? = this[cle] as? JsonPrimitive

private fun JsonObject.texte(cle: String): String? =
    primitive(cle)?.takeIf { it.isString }?.contentOrNull

/** La liste [cle], si chacun de ses éléments est un texte. */
private fun JsonObject.textes(cle: String): List<String>? {
    val liste = this[cle] as? JsonArray ?: return null
    return liste.map { element ->
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    }
}

private fun JsonObject.long(cle: String): Long? = primitive(cle)?.takeIf { !it.isString }?.longOrNull

private fun JsonObject.entier(cle: String): Int? = primitive(cle)?.takeIf { !it.isString }?.intOrNull

private fun JsonObject.booleen(cle: String): Boolean? = primitive(cle)?.takeIf { !it.isString }?.booleanOrNull
