package app.waveflow.testing

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Un titre que le faux serveur sert ; [lest] alourdit sa ligne. */
data class TitreServi(
    val id: String,
    val bibliotheque: String = "b1",
    val album: String? = "a1",
    val artistes: List<String> = listOf("p1"),
    val contributeurs: List<String> = emptyList(),
    val versionDe: String? = null,
    val lest: String = "",
)

data class AlbumServi(val id: String, val bibliotheque: String = "b1", val artiste: String? = "p1")

data class ArtisteServi(val id: String, val bibliotheque: String = "b1")

/** Une réponse envoyée : la requête, et la taille de son corps sur le réseau. */
data class Envoi(val chemin: String, val octets: Long)

/**
 * Un serveur WaveFlow réduit à son catalogue : listes paginées par `offset`,
 * flux d'événements, relecture groupée, compte par dossiers. Il suit les
 * règles lues dans `waveflow-server` au commit `61c2441a` : les listes taisent
 * un titre qui est une version d'un autre, la relecture le rend ; un curseur
 * d'avant l'élagage reçoit un `409`.
 */
class FauxServeurDuCatalogue {

    val web = MockWebServer()
    val bibliotheques: MutableMap<String, Long> = Collections.synchronizedMap(linkedMapOf("b1" to 10L))
    val titres: MutableList<TitreServi> = Collections.synchronizedList(mutableListOf())
    val albums: MutableList<AlbumServi> = Collections.synchronizedList(mutableListOf())
    val artistes: MutableList<ArtisteServi> = Collections.synchronizedList(mutableListOf())
    private val evenements = Collections.synchronizedList(mutableListOf<Evenement>())

    /** L'élagage du flux, par bibliothèque. */
    val elague: MutableMap<String, Long> = Collections.synchronizedMap(mutableMapOf())

    /** Les réponses envoyées, dans l'ordre. */
    val envois: MutableList<Envoi> = Collections.synchronizedList(mutableListOf())

    /** Remplace la réponse à une requête, ou agit avant elle ; `null` pour la réponse ordinaire. */
    @Volatile
    var avant: (RecordedRequest) -> MockResponse? = { null }

    /** Retouche une réponse ordinaire. */
    @Volatile
    var retouche: (RecordedRequest, MockResponse) -> MockResponse = { _, reponse -> reponse }

    /** Le plus grand nombre de requêtes servies ensemble. */
    val ensemble = AtomicInteger()
    private val enCours = AtomicInteger()

    val adresse: String get() = web.url("/").toString().trimEnd('/')

    fun demarrer() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val simultanees = enCours.incrementAndGet()
                ensemble.updateAndGet { maxOf(it, simultanees) }
                try {
                    val reponse = avant(request) ?: retouche(request, repondre(request))
                    envois += Envoi(request.path!!, reponse.getBody()?.size ?: 0)
                    return reponse
                } finally {
                    enCours.decrementAndGet()
                }
            }
        }
        web.start()
    }

    /** Les chemins demandés depuis le dernier appel. */
    fun demandes(): List<String> = synchronized(envois) { envois.map { it.chemin }.also { envois.clear() } }

    /** Un événement du flux de [bibliotheque], dont il avance la tête. */
    fun annoncer(sorte: String, id: String, action: String = "upsert", bibliotheque: String = "b1") {
        val curseur = bibliotheques.getValue(bibliotheque) + 1
        bibliotheques[bibliotheque] = curseur
        evenements += Evenement(bibliotheque, curseur, sorte, id, action)
    }

    /** [nombre] titres, chacun de l'album « a1 » et de l'artiste « p1 ». */
    fun remplir(nombre: Int, bibliotheque: String = "b1", lest: (Int) -> String = { "" }) {
        albums += AlbumServi("a-$bibliotheque", bibliotheque, artiste = "p-$bibliotheque")
        artistes += ArtisteServi("p-$bibliotheque", bibliotheque)
        titres += (0 until nombre).map {
            TitreServi(
                id = "$bibliotheque-t%05d".format(it),
                bibliotheque = bibliotheque,
                album = "a-$bibliotheque",
                artistes = listOf("p-$bibliotheque"),
                lest = lest(it),
            )
        }
    }

    private fun repondre(requete: RecordedRequest): MockResponse {
        val url = requete.requestUrl!!
        val chemin = url.encodedPath.removePrefix("/api/v2/")
        val morceaux = chemin.split('/')
        return when {
            chemin == "libraries" -> json(
                tableau(bibliotheques.entries.toList()) { (id, tete) ->
                    bibliotheque(id, tete)
                },
            )
            chemin == "songs" -> page(requete, titres.filter { it.versionDe == null }, { it.bibliotheque }, ::titre)
            chemin == "albums" -> page(requete, albums, { it.bibliotheque }, ::album)
            chemin == "artists" -> page(requete, artistes, { it.bibliotheque }, ::artiste)
            chemin == "search" -> chercher(requete)
            chemin == "catalog/lookup" -> relire(JSONObject(requete.body.readUtf8()))
            morceaux.size == 2 && morceaux[0] == "albums" -> detailDeLAlbum(morceaux[1])
            morceaux.size == 2 && morceaux[0] == "artists" -> detailDeLArtiste(morceaux[1])
            morceaux.first() != "libraries" || morceaux[1] !in bibliotheques -> MockResponse().setResponseCode(404)
            morceaux.last() == "folders" -> dossiers(morceaux[1])
            else -> flux(morceaux[1], url.queryParameter("after")!!.toLong(), url.queryParameter("limit")!!.toInt())
        }
    }

    private fun <T> page(
        requete: RecordedRequest,
        lignes: List<T>,
        bibliothequeDe: (T) -> String,
        enJson: (T) -> JSONObject,
    ): MockResponse {
        val url = requete.requestUrl!!
        val filtre = url.queryParameter("library_id")
        val limite = url.queryParameter("limit")!!.toInt()
        if (limite !in 1..500) return MockResponse().setResponseCode(422)
        return json(
            tableau(
                lignes.filter { filtre == null || bibliothequeDe(it) == filtre }
                    .drop(url.queryParameter("offset")!!.toInt()).take(limite),
                enJson,
            ),
        )
    }

    /** Comme `src/services/search.rs` : une page par sorte, rangée par nom puis identifiant. */
    private fun chercher(requete: RecordedRequest): MockResponse {
        val url = requete.requestUrl!!
        val texte = url.queryParameter("q")!!
        val filtre = url.queryParameter("library_id")
        val limite = url.queryParameter("limit")!!.toInt()
        fun <T> trouver(sorte: String, lignes: List<T>, id: (T) -> String, de: (T) -> String, json: (T) -> JSONObject) =
            lignes.filter { (filtre == null || de(it) == filtre) && id(it).contains(texte) }
                // Les noms servis sont ceux des identifiants, tous en ASCII : même ordre `COLLATE NOCASE`.
                .sortedWith(compareBy({ id(it).lowercase() }, id))
                .drop(url.queryParameter("${sorte}_offset")!!.toInt())
                .take(limite)
                .let { JSONArray(tableau(it, json)) }
        val simples = titres.filter { it.versionDe == null }
        return json(
            JSONObject()
                .put("songs", trouver("song", simples, { it.id }, { it.bibliotheque }, ::titre))
                .put("albums", trouver("album", albums, { it.id }, { it.bibliotheque }, ::album))
                .put("artists", trouver("artist", artistes, { it.id }, { it.bibliotheque }, ::artiste))
                .toString(),
        )
    }

    /** Un album et ses titres, d'un seul tenant. */
    private fun detailDeLAlbum(id: String): MockResponse {
        val servi = albums.find { it.id == id } ?: return MockResponse().setResponseCode(404)
        val siens = titres.filter { it.album == id && it.versionDe == null }
        return json(album(servi).put("songs", JSONArray(tableau(siens, ::titre))).toString())
    }

    private fun detailDeLArtiste(id: String): MockResponse {
        val servi = artistes.find { it.id == id } ?: return MockResponse().setResponseCode(404)
        val siens = albums.filter { it.artiste == id }
        return json(artiste(servi).put("albums", JSONArray(tableau(siens, ::album))).toString())
    }

    private fun relire(demande: JSONObject): MockResponse {
        fun ids(
            cle: String,
        ) = demande.optJSONArray(cle)?.let { ids -> List(ids.length()) { ids.getString(it) } }.orEmpty()
        val (pistes, disques, noms) = listOf("tracks", "albums", "artists").map(::ids)
        if (maxOf(pistes.size, disques.size, noms.size) > 500) return MockResponse().setResponseCode(422)
        return json(
            JSONObject()
                .put("tracks", JSONArray(tableau(titres.filter { it.id in pistes }, ::titre)))
                .put("albums", JSONArray(tableau(albums.filter { it.id in disques }, ::album)))
                .put("artists", JSONArray(tableau(artistes.filter { it.id in noms }, ::artiste)))
                .toString(),
        )
    }

    private fun dossiers(bibliotheque: String): MockResponse {
        val comptes = titres.count { it.bibliotheque == bibliotheque && it.versionDe == null }
        val range = JSONObject().put("id", "d1").put("name", "Rangés").put("track_count", comptes / 2)
        return json(
            JSONObject().put(
                "folders",
                JSONArray().put(range),
            ).put("unfiled_track_count", comptes - comptes / 2).toString(),
        )
    }

    private fun flux(bibliotheque: String, apres: Long, limite: Int): MockResponse {
        if (apres < (elague[bibliotheque] ?: 0)) {
            return json("""{"code":"conflict","message":"cursor expired"}""").setResponseCode(409)
        }
        val restants = evenements.filter { it.bibliotheque == bibliotheque && it.curseur > apres }
        val page = restants.take(limite)
        return json(
            JSONObject()
                .put(
                    "events",
                    JSONArray(
                        tableau(page) {
                            JSONObject().put("cursor", it.curseur).put("entity_type", it.sorte).put("entity_id", it.id)
                                .put("action", it.action).put("payload", JSONObject()).put("changed_at", 1)
                        },
                    ),
                )
                .put("next_cursor", page.lastOrNull()?.curseur ?: apres)
                .put("has_more", restants.size > page.size)
                .put("purged_through", elague[bibliotheque] ?: 0)
                .toString(),
        )
    }

    private fun bibliotheque(id: String, tete: Long) =
        JSONObject().put("id", id).put("name", "Bibliothèque $id").put("events_cursor", tete)

    private fun titre(servi: TitreServi) = JSONObject()
        .put("id", servi.id)
        .put("library_id", servi.bibliotheque)
        .put("title", "Titre ${servi.id}")
        .put("album_id", servi.album ?: JSONObject.NULL)
        .put("album", servi.album?.let { "Album $it" } ?: JSONObject.NULL)
        .put("artist_id", servi.artistes.firstOrNull() ?: JSONObject.NULL)
        .put("artist", servi.artistes.firstOrNull()?.let { "Artiste $it" } ?: JSONObject.NULL)
        .put("artists", JSONArray(tableau(servi.artistes) { JSONObject().put("id", it).put("name", "Artiste $it") }))
        .put(
            "contributors",
            JSONArray(
                tableau(servi.contributeurs) {
                    JSONObject().put("role", "composer").put("artist", JSONObject().put("id", it).put("name", it))
                },
            ),
        )
        .put("track", 1)
        .put("duration_ms", 180_000)
        .put("created_at", 1_700_000_000_000)
        .put("full_hash", "empreinte-${servi.id}")
        .put("version_of", servi.versionDe ?: JSONObject.NULL)
        .put("lest", servi.lest)

    private fun album(servi: AlbumServi) = JSONObject()
        .put("id", servi.id)
        .put("library_id", servi.bibliotheque)
        .put("title", "Album ${servi.id}")
        .put("artist_id", servi.artiste ?: JSONObject.NULL)
        .put("artist", servi.artiste?.let { "Artiste $it" } ?: JSONObject.NULL)
        .put("year", 1999)
        .put("created_at", 1_700_000_000_000)
        .put("artwork_hash", "pochette-${servi.id}")

    private fun artiste(servi: ArtisteServi) =
        JSONObject().put("id", servi.id).put("library_id", servi.bibliotheque).put("name", "Artiste ${servi.id}")

    private fun <T> tableau(lignes: List<T>, enJson: (T) -> JSONObject): String =
        synchronized(lignes) { lignes.joinToString(",", "[", "]") { enJson(it).toString() } }

    private data class Evenement(
        val bibliotheque: String,
        val curseur: Long,
        val sorte: String,
        val id: String,
        val action: String,
    )

    companion object {
        /** Une réponse JSON compressée, comme `CompressionLayer` les envoie : `getBody().size` est son poids réel. */
        fun json(corps: String): MockResponse {
            val compresse = Buffer()
            GzipSink(compresse).buffer().use { it.writeUtf8(corps) }
            return MockResponse()
                .setHeader("Content-Type", "application/json")
                .setHeader("Content-Encoding", "gzip")
                .setBody(compresse)
        }
    }
}
