package app.waveflow.data.remote

import app.waveflow.data.local.AlbumDuCatalogueEntity
import app.waveflow.data.local.ArtisteDuCatalogueEntity
import app.waveflow.data.local.ListeDuCatalogue
import app.waveflow.data.local.TitreDuCatalogueEntity
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration.Companion.minutes

/** Une bibliothèque du compte, et la tête de son flux d'événements. */
@Serializable
internal data class BibliothequeRecue(
    val id: String,
    val name: String,
    @SerialName("events_cursor") val tete: Long,
)

@Serializable
private data class ArbreRecu(
    val folders: List<DossierRecu> = emptyList(),
    @SerialName("unfiled_track_count") val horsDossier: Long,
)

@Serializable
private data class DossierRecu(@SerialName("track_count") val titres: Long)

@Serializable
internal data class ArtisteCite(val id: String, val name: String = "")

@Serializable
internal data class ContributeurRecu(val artist: ArtisteCite)

/**
 * Un titre de `/api/v2/songs` ou de `/api/v2/catalog/lookup`, réduit à ce que
 * gardent la copie et la musique hors ligne ; [disc] et [size] ne servent qu'à
 * la seconde (HO7 de `docs/hors-ligne.md`).
 */
@Serializable
internal data class TitreRecu(
    val id: String,
    @SerialName("library_id") val bibliotheque: String,
    val title: String,
    val album: String? = null,
    @SerialName("album_id") val albumId: String? = null,
    val artist: String? = null,
    @SerialName("artist_id") val artistId: String? = null,
    val artists: List<ArtisteCite> = emptyList(),
    @SerialName("album_artist_id") val albumArtistId: String? = null,
    @SerialName("album_artists") val albumArtists: List<ArtisteCite> = emptyList(),
    val contributors: List<ContributeurRecu> = emptyList(),
    val track: Int? = null,
    val disc: Int? = null,
    @SerialName("duration_ms") val durationMs: Long,
    val size: Long? = null,
    @SerialName("created_at") val createdAt: Long? = null,
    @SerialName("full_hash") val fullHash: String? = null,
    @SerialName("artwork_hash") val artworkHash: String? = null,
    @SerialName("replay_gain_track_gain") val gainDePiste: Double? = null,
    @SerialName("replay_gain_track_peak") val picDePiste: Double? = null,
    @SerialName("replay_gain_album_gain") val gainDAlbum: Double? = null,
    @SerialName("replay_gain_album_peak") val picDAlbum: Double? = null,
    /** Le titre dont celui-ci est un autre fichier (RFC-036) ; nul pour le préféré. */
    @SerialName("version_of") val versionDe: String? = null,
) {
    /** Ses artistes, sans ses autres crédits (C3). */
    val artistes: Set<String> get() = setOfNotNull(artistId) + artists.map { it.id }

    /** Ses crédits qui ne sont pas d'artiste. */
    val autresCredits: Set<String>
        get() = setOfNotNull(albumArtistId) + albumArtists.map { it.id } + contributors.map { it.artist.id } - artistes

    fun pourLaCopie(compte: String, releve: Long) = TitreDuCatalogueEntity(
        compte = compte,
        releve = releve,
        id = id,
        titre = title,
        album = album,
        albumId = albumId,
        artiste = artist,
        artisteId = artistId,
        artistes = artistes.joinToString(" "),
        autresCredits = autresCredits.joinToString(" "),
        numero = track,
        dureeMs = durationMs,
        ajouteLeMs = createdAt,
        fullHash = fullHash,
        pochette = artworkHash,
        gainDePiste = gainDePiste,
        picDePiste = picDePiste,
        gainDAlbum = gainDAlbum,
        picDAlbum = picDAlbum,
    )
}

@Serializable
internal data class AlbumRecu(
    val id: String,
    @SerialName("library_id") val bibliotheque: String,
    val title: String,
    val artist: String? = null,
    @SerialName("artist_id") val artistId: String? = null,
    val artists: List<ArtisteCite> = emptyList(),
    val year: Int? = null,
    @SerialName("created_at") val createdAt: Long? = null,
    @SerialName("artwork_hash") val artworkHash: String? = null,
    /** Ses titres disponibles, sans leurs autres versions : ceux de sa page. */
    @SerialName("song_count") val nombreDeTitres: Int? = null,
) {
    val artistes: Set<String> get() = setOfNotNull(artistId) + artists.map { it.id }

    fun pourLaCopie(compte: String, releve: Long) = AlbumDuCatalogueEntity(
        compte = compte,
        releve = releve,
        id = id,
        titre = title,
        artiste = artist,
        artisteId = artistId,
        artistes = artistes.joinToString(" "),
        annee = year,
        ajouteLeMs = createdAt,
        pochette = artworkHash,
    )
}

@Serializable
internal data class ArtisteRecu(
    val id: String,
    @SerialName("library_id") val bibliotheque: String,
    val name: String,
    @SerialName("artwork_hash") val artworkHash: String? = null,
) {
    fun pourLaCopie(compte: String, releve: Long) =
        ArtisteDuCatalogueEntity(compte = compte, releve = releve, id = id, nom = name, pochette = artworkHash)
}

/** Des fiches du catalogue : une page d'une liste, ou la réponse d'une relecture. */
@Serializable
internal data class FichesRecues(
    @SerialName("tracks") val titres: List<TitreRecu> = emptyList(),
    @SerialName("albums") val albums: List<AlbumRecu> = emptyList(),
    @SerialName("artists") val artistes: List<ArtisteRecu> = emptyList(),
)

/**
 * La réponse d'une relecture dont une absence veut dire quelque chose (HO4 de
 * `docs/hors-ligne.md`) : sans ses deux listes, elle ne se lit pas.
 */
@Serializable
internal data class FichesEntieres(
    @SerialName("tracks") val titres: List<TitreRecu>,
    @SerialName("albums") val albums: List<AlbumRecu>,
)

/** Les titres d'un album ou d'une playlist, dans leur ordre. */
@Serializable
private data class ContenuRecu(
    val id: String,
    val songs: List<TitreCite>,
    @SerialName("updated_at") val majLeMs: Long? = null,
)

@Serializable
private data class TitreCite(val id: String)

/** Les titres que le serveur montre d'une playlist, et la date qu'il en donne ([majLeMs]), s'il la dit. */
internal data class PlaylistRelue(val titres: List<String>, val majLeMs: Long?)

/** Une page d'une liste. [nombre] compte les lignes reçues, et avance l'`offset`. */
internal data class PageDeListe(val fiches: FichesRecues, val nombre: Int, val poids: PoidsDePage)

/** Une page du flux d'événements d'une bibliothèque (RFC-007). */
@Serializable
internal data class PageDuFlux(
    val events: List<EvenementRecu> = emptyList(),
    @SerialName("next_cursor") val suivant: Long,
    @SerialName("has_more") val encore: Boolean = false,
)

@Serializable
internal data class EvenementRecu(
    @SerialName("entity_type") val sorte: String,
    @SerialName("entity_id") val id: String,
    val action: String,
)

/** Les identifiants d'une relecture, 500 au plus par sorte. */
@Serializable
internal data class FichesDemandees(
    @SerialName("tracks") val titres: List<String> = emptyList(),
    @SerialName("albums") val albums: List<String> = emptyList(),
    @SerialName("artists") val artistes: List<String> = emptyList(),
) {
    val vide: Boolean get() = titres.isEmpty() && albums.isEmpty() && artistes.isEmpty()
}

/**
 * Les requêtes de la copie du catalogue (`docs/bibliotheque-unifiee.md`, « Ce
 * que le serveur offre »). Chacune se compte par la [MesureDeRequete] qu'on
 * lui donne.
 *
 * Une redirection n'est pas suivie : elle mènerait le jeton ailleurs. Une page
 * de 500 titres peut être longue à venir sur un réseau lent, d'où le délai.
 */
internal class ClientDuCatalogue(http: ServerHttp) {

    private val http = http.sansRedirection().avecUnPlafondDe(DELAI)

    suspend fun bibliotheques(appel: AuthorizedCall, mesure: MesureDeRequete): List<BibliothequeRecue> =
        lire(ListSerializer(BibliothequeRecue.serializer()), obtenir(appel, BIBLIOTHEQUES, mesure))

    /** Le nombre exact de titres que rendra `/api/v2/songs` pour [bibliotheque]. */
    suspend fun nombreDeTitres(appel: AuthorizedCall, bibliotheque: String, mesure: MesureDeRequete): Long {
        val chemin = "$BIBLIOTHEQUES/${segment(bibliotheque)}/folders"
        val arbre = lire(ArbreRecu.serializer(), obtenir(appel, chemin, mesure))
        return arbre.horsDossier + arbre.folders.sumOf { it.titres }
    }

    /** @param bibliotheque `null` pour toutes celles du compte : l'échantillon de l'estimation. */
    suspend fun page(
        appel: AuthorizedCall,
        liste: ListeDuCatalogue,
        bibliotheque: String?,
        tranche: Tranche,
        mesure: MesureDeRequete,
    ): PageDeListe {
        val parametres = mapOf("offset" to "${tranche.offset}", "limit" to "${tranche.limit}")
        val corps = obtenir(
            appel,
            CHEMINS.getValue(liste),
            mesure,
            if (bibliotheque == null) parametres else parametres + ("library_id" to bibliotheque),
        )
        val lignes = lire(JsonArray.serializer(), corps)
        val fiches = when (liste) {
            ListeDuCatalogue.TITRES -> FichesRecues(titres = lignes(TitreRecu.serializer(), lignes))
            ListeDuCatalogue.ALBUMS -> FichesRecues(albums = lignes(AlbumRecu.serializer(), lignes))
            ListeDuCatalogue.ARTISTES -> FichesRecues(artistes = lignes(ArtisteRecu.serializer(), lignes))
        }
        val poids = PoidsDePage.de(
            tailles = lignes.map { it.toString().encodeToByteArray().size },
            corps = corps.encodeToByteArray().size,
            recus = mesure.recus,
        )
        return PageDeListe(fiches, lignes.size, poids)
    }

    suspend fun flux(appel: AuthorizedCall, bibliotheque: String, apres: Long, mesure: MesureDeRequete): PageDuFlux {
        val chemin = "$BIBLIOTHEQUES/${segment(bibliotheque)}/events"
        val parametres = mapOf("after" to "$apres", "limit" to "${VolumeDuReleve.PAGE}")
        return lire(PageDuFlux.serializer(), obtenir(appel, chemin, mesure, parametres))
    }

    /** Les fiches de [demande] ; une fiche que le compte ne voit pas manque à la réponse. */
    suspend fun fiches(appel: AuthorizedCall, demande: FichesDemandees, mesure: MesureDeRequete): FichesRecues =
        lire(FichesRecues.serializer(), relire(appel, demande, mesure))

    /** Comme [fiches], mais une réponse où une liste manque est une panne. */
    suspend fun fichesEntieres(
        appel: AuthorizedCall,
        demande: FichesDemandees,
        mesure: MesureDeRequete,
    ): FichesEntieres = lire(FichesEntieres.serializer(), relire(appel, demande, mesure))

    /** Les titres que montre la page de l'album [id], dans son ordre ; `null` s'il n'est plus au compte. */
    suspend fun titresDeLAlbum(appel: AuthorizedCall, id: String, mesure: MesureDeRequete): List<String>? =
        contenu(appel, "$ALBUMS/${segment(id)}", id, mesure)?.titres()

    /** Les titres que le serveur montre de la playlist [id] ; `null` si elle n'est plus au compte. */
    suspend fun playlist(appel: AuthorizedCall, id: String, mesure: MesureDeRequete): PlaylistRelue? =
        contenu(appel, "$PLAYLISTS/${segment(id)}", id, mesure)?.let { PlaylistRelue(it.titres(), it.majLeMs) }

    private fun ContenuRecu.titres(): List<String> = songs.map { it.id }

    private suspend fun contenu(
        appel: AuthorizedCall,
        chemin: String,
        id: String,
        mesure: MesureDeRequete,
    ): ContenuRecu? {
        val recu = try {
            lire(ContenuRecu.serializer(), obtenir(appel, chemin, mesure))
        } catch (refus: ServerException.Rejected) {
            if (refus.httpCode != INTROUVABLE) throw refus
            return null
        }
        if (recu.id != id) throw ServerException.Unexpected("Réponse illisible du serveur.")
        return recu
    }

    private suspend fun relire(appel: AuthorizedCall, demande: FichesDemandees, mesure: MesureDeRequete): String =
        http.observePar(mesure).post(
            serverUrl = appel.serverUrl,
            path = RELECTURE,
            body = http.json.encodeToString(FichesDemandees.serializer(), demande),
            accessToken = appel.accessToken,
        )

    private suspend fun obtenir(
        appel: AuthorizedCall,
        chemin: String,
        mesure: MesureDeRequete,
        parametres: Map<String, String> = emptyMap(),
    ): String = http.observePar(mesure).get(
        serverUrl = appel.serverUrl,
        path = chemin,
        query = parametres,
        accessToken = appel.accessToken,
    )

    /** L'identifiant entre au milieu d'un chemin : il ne doit désigner aucune autre route. */
    private fun segment(id: String): String =
        if (id.matches(IDENTIFIANT)) id else throw ServerException.Unexpected("Identifiant illisible.")

    private fun <T> lignes(lecteur: DeserializationStrategy<T>, lignes: List<JsonElement>): List<T> =
        lisible { lignes.map { http.json.decodeFromJsonElement(lecteur, it) } }

    private fun <T> lire(lecteur: DeserializationStrategy<T>, corps: String): T =
        lisible { http.json.decodeFromString(lecteur, corps) }

    /**
     * Ni le message de l'analyseur, ni lui en cause : il cite le corps autour
     * de la faute, et l'échec se journalise.
     */
    private fun <T> lisible(lecture: () -> T): T = try {
        lecture()
    } catch (_: SerializationException) {
        throw ServerException.Unexpected("Réponse illisible du serveur.")
    } catch (_: IllegalArgumentException) {
        throw ServerException.Unexpected("Réponse illisible du serveur.")
    }

    private companion object {
        const val BIBLIOTHEQUES = "api/v2/libraries"
        const val RELECTURE = "api/v2/catalog/lookup"
        const val ALBUMS = "api/v2/albums"
        const val PLAYLISTS = "api/v2/playlists"
        const val INTROUVABLE = 404
        val CHEMINS = mapOf(
            ListeDuCatalogue.TITRES to "api/v2/songs",
            ListeDuCatalogue.ALBUMS to ALBUMS,
            ListeDuCatalogue.ARTISTES to "api/v2/artists",
        )
        val DELAI = 2.minutes
        val IDENTIFIANT = Regex("[A-Za-z0-9-]+")
    }
}

/** Les lignes à demander d'une liste. */
internal data class Tranche(val offset: Int, val limit: Int)
