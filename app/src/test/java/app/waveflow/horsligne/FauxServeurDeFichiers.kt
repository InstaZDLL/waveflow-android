package app.waveflow.horsligne

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Le fichier d'une piste sur le faux serveur ; [annoncee] est la taille que dit sa fiche. */
data class FichierServi(val octets: ByteArray, val empreinte: String, val annoncee: Long = octets.size.toLong()) {
    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)
}

/**
 * Une demande de flux reçue : son ticket, sa piste, l'octet d'où elle part, et
 * le rendu et le décalage demandés, `null` pour l'original depuis le début. Le
 * faux serveur rend toujours l'original entier.
 */
data class FluxDemande(val ticket: String, val piste: String, val debut: Long, val rendu: String? = null)

/**
 * Un serveur WaveFlow réduit à ce que demande un téléchargement : la relecture
 * groupée, les tickets, les originaux, plages comprises, les pochettes et les
 * paroles. Un ticket ne vaut
 * que pour la piste et le jeton qui l'ont demandé.
 */
class FauxServeurDeFichiers {
    val web = MockWebServer()
    val fichiers = ConcurrentHashMap<String, FichierServi>()

    /** Ce qui est arrivé, dans l'ordre : `lookup`, `ticket <piste>` avec le jeton présenté. */
    val appels: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val flux: MutableList<FluxDemande> = Collections.synchronizedList(mutableListOf())

    /** Les images par empreinte, et les paroles (le corps de la réponse) par piste ; `404` sinon. */
    val pochettes = ConcurrentHashMap<String, ByteArray>()
    val paroles = ConcurrentHashMap<String, String>()

    /** La bibliothèque d'une piste, `b1` sinon. */
    val bibliotheques = ConcurrentHashMap<String, String>()

    /** La pochette de l'album commun, que montrent les fiches relues. */
    @Volatile
    var pochetteDeLAlbum = "image"

    /** Les pochettes et les paroles demandées, dans l'ordre : `pochette <empreinte>`, `paroles <piste>`. */
    val complements: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Remplace une réponse ; `null` pour la réponse ordinaire. */
    @Volatile
    var avant: (RecordedRequest) -> MockResponse? = { null }

    /** Retouche la réponse d'un flux. */
    @Volatile
    var surLeFlux: (FluxDemande, MockResponse) -> MockResponse = { _, reponse -> reponse }

    private val tickets = ConcurrentHashMap<String, String>()
    private val numero = AtomicInteger()

    val adresse: String get() = web.url("/").toString().trimEnd('/')

    fun demarrer() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val chemin = request.requestUrl!!.encodedPath.removePrefix("/api/v2/")
                val jeton = request.getHeader("Authorization")?.removePrefix("Bearer ")
                when {
                    chemin == "catalog/lookup" -> appels += "lookup $jeton"
                    chemin.endsWith("/stream-ticket") -> appels += "ticket ${chemin.split('/')[1]} $jeton"
                    chemin.startsWith("artwork/") -> complements += "pochette ${chemin.removePrefix("artwork/")}"
                    chemin.endsWith("/lyrics") -> complements += "paroles ${chemin.split('/')[1]}"
                }
                return avant(request) ?: when {
                    chemin == "catalog/lookup" -> relire(JSONObject(request.body.readUtf8()))
                    chemin.endsWith("/stream-ticket") -> ticket(chemin.split('/')[1])
                    chemin.startsWith("stream/") -> servir(
                        chemin.removePrefix("stream/"),
                        request.getHeader("Range"),
                        request.requestUrl!!.query,
                    )
                    chemin.startsWith("artwork/") -> pochette(chemin.removePrefix("artwork/"))
                    chemin.endsWith("/lyrics") -> paroles[chemin.split('/')[1]]
                        ?.let { MockResponse().setHeader("Content-Type", "application/json").setBody(it) }
                        ?: MockResponse().setResponseCode(404)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        web.start()
    }

    /** Un fichier de [taille] octets au hasard, mais toujours les mêmes pour une même empreinte. */
    fun poser(piste: String, taille: Int = 40_000, empreinte: String = "h-$piste"): ByteArray {
        val octets = Random(empreinte.hashCode()).nextBytes(taille)
        fichiers[piste] = FichierServi(octets, empreinte)
        return octets
    }

    private fun relire(demande: JSONObject): MockResponse {
        val pistes = demande.getJSONArray("tracks")
        val rendues = JSONArray()
        for (rang in 0 until pistes.length()) {
            val id = pistes.getString(rang)
            val fichier = fichiers[id] ?: continue
            rendues.put(
                JSONObject()
                    .put("id", id).put("library_id", bibliotheques[id] ?: "b1").put("title", "Titre $id")
                    .put("album", "Album").put("album_id", "a1").put("artist", "Artiste").put("artist_id", "p1")
                    .put("track", 3).put("disc", 2).put("duration_ms", 180_000)
                    .put("artwork_hash", pochetteDeLAlbum).put("replay_gain_track_gain", -6.5)
                    .put("size", fichier.annoncee).put("full_hash", fichier.empreinte),
            )
        }
        return json(JSONObject().put("tracks", rendues).put("albums", JSONArray()).put("artists", JSONArray()))
    }

    private fun ticket(piste: String): MockResponse {
        val ticket = "ticket-${numero.incrementAndGet()}"
        tickets[ticket] = piste
        return json(JSONObject().put("url", "/api/v2/stream/$ticket").put("expires_at", 0))
    }

    private fun servir(ticket: String, plage: String?, rendu: String?): MockResponse {
        val piste = tickets[ticket] ?: return MockResponse().setResponseCode(401)
        val octets = fichiers[piste]?.octets ?: return MockResponse().setResponseCode(404)
        val debut = plage?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
        val fin = plage?.substringAfter('-')?.toIntOrNull() ?: octets.lastIndex
        val demande = FluxDemande(ticket, piste, debut.toLong(), rendu).also { flux += it }
        val corps = Buffer().write(octets, debut, fin - debut + 1)
        val reponse = MockResponse().setHeader("Accept-Ranges", "bytes").setBody(corps)
        if (plage != null) {
            reponse.setResponseCode(206).setHeader("Content-Range", "bytes $debut-$fin/${octets.size}")
        }
        return surLeFlux(demande, reponse)
    }

    private fun pochette(empreinte: String): MockResponse {
        val image = pochettes[empreinte] ?: return MockResponse().setResponseCode(404)
        return MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(image))
    }

    private fun json(corps: JSONObject) =
        MockResponse().setHeader("Content-Type", "application/json").setBody(corps.toString())
}
