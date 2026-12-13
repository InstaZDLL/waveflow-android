package app.waveflow.data.remote

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

/**
 * La file de lecture d'un compte telle que `waveflow-server` la garde depuis
 * waveflow-server#520 (`docs/playlists-du-serveur.md`, PL29 à PL35), lue dans
 * `PlaybackService::save_queue_with_context` : chaque écriture avance la
 * révision d'un cran ; une écriture qui en nomme une autre que la gardée
 * reçoit un `412` `queue_revision_moved`, sans rien écrire ni enregistrer son
 * identifiant d'opération ; un identifiant déjà servi répond `204` pour le
 * même corps (le rejeu passe avant la précondition), `409` `conflict` pour un
 * autre.
 *
 * Sans [avecRevision], c'est un serveur d'avant la révision : le `GET` ne la
 * donne pas, et le `PUT` ignore le champ.
 */
internal class ServeurDeLaFile(@Volatile var avecRevision: Boolean = true) : Dispatcher() {

    /** Une requête reçue, son corps lu, et le statut rendu. */
    data class Envoi(
        val methode: String,
        val corps: String,
        val operation: String?,
        val statut: Int,
        val jeton: String? = null,
    ) {
        val json: JSONObject get() = JSONObject(corps)
        val pistes: String get() = json.getJSONArray("track_ids").toString()
        val revision: Long? get() = if (json.has("revision")) json.getLong("revision") else null
    }

    val envois: MutableList<Envoi> = Collections.synchronizedList(mutableListOf())

    /** La révision gardée : 0 tant qu'aucune file n'a été écrite. */
    @Volatile
    var revision = 0L
        private set

    @Volatile
    var pistes: List<String> = emptyList()
        private set

    /** Les identifiants d'opération enregistrés, avec le corps qu'ils ont porté. */
    private val operations = mutableMapOf<String, String>()

    /** Le prochain `PUT` n'atteint pas le serveur : le relais répond `504`, rien n'est appliqué. */
    @Volatile
    var couperLeProchain = false

    /** Le prochain `PUT` est appliqué, mais sa réponse se perd : le relais répond `504`. */
    @Volatile
    var perdreLaProchaineReponse = false

    /** Le prochain `PUT` répond `409` `conflict`, comme un identifiant servi ailleurs. */
    @Volatile
    var conflitAuProchain = false

    /** Appelé quand un `PUT` est appliqué, avant sa réponse : ce que le téléphone fait pendant l'envoi. */
    @Volatile
    var pendantLEnvoi: () -> Unit = {}

    /** Appelé quand un `PUT` est refusé par `412`, avant sa réponse : ce que le téléphone fait pendant l'envoi. */
    @Volatile
    var pendantLeRefus: () -> Unit = {}

    /** Appelé après qu'un `GET` a lu la file, avant sa réponse : ce qui arrive entre la lecture et l'envoi. */
    @Volatile
    var apresLaLecture: () -> Unit = {}

    /** Les en-têtes `Authorization` que le serveur accepte ; les autres reçoivent `401`, comme un jeton révoqué. */
    @Volatile
    var jetonAccepte: (String?) -> Boolean = { true }

    /** Le statut que rendent les `GET` ; `null` : la file, normalement. */
    @Volatile
    var statutDesLectures: Int? = null

    /** Un autre appareil enregistre sa file. */
    fun autreAppareil(vararg titres: String) = synchronized(this) { appliquer(titres.toList()) }

    override fun dispatch(request: RecordedRequest): MockResponse = synchronized(this) {
        val corps = request.body.readUtf8()
        val operation = request.getHeader("X-WaveFlow-Operation-Id")
        val jeton = request.getHeader("Authorization")
        val reponse = when {
            !jetonAccepte(jeton) -> refus(401, "unauthorized")
            request.method == "GET" -> lire().also { apresLaLecture() }
            // Une autre écriture que la file (un signet) : reçue.
            request.method == "PUT" -> if (request.path ==
                "/api/v2/queue"
            ) {
                ecrire(corps, operation)
            } else {
                MockResponse().setResponseCode(204)
            }
            else -> MockResponse().setResponseCode(405)
        }
        envois += Envoi(request.method.orEmpty(), corps, operation, reponse.status.split(' ')[1].toInt(), jeton)
        reponse
    }

    private fun lire(): MockResponse {
        statutDesLectures?.let { return refus(it, "indisponible") }
        if (revision == 0L) return json("null")
        val file = JSONObject()
            .put("current", JSONObject.NULL)
            .put("position_ms", 0)
            .put("changed_by", "Bureau")
            .put("updated_at", 0)
            .put("songs", JSONArray())
        if (avecRevision) file.put("revision", revision)
        return json(file.toString())
    }

    private fun ecrire(corps: String, operation: String?): MockResponse {
        val demande = JSONObject(corps)
        val deja = operation?.let(operations::get)
        return when {
            couperLeProchain -> refus(504, "relais").also { couperLeProchain = false }
            conflitAuProchain -> refus(409, "conflict").also { conflitAuProchain = false }
            // Le rejeu passe avant la précondition.
            deja != null -> if (deja == corps) MockResponse().setResponseCode(204) else refus(409, "conflict")
            avecRevision && demande.has("revision") && demande.getLong("revision") != revision ->
                refus(412, "queue_revision_moved").also { pendantLeRefus() }
            else -> {
                val titres = demande.getJSONArray("track_ids")
                appliquer((0 until titres.length()).map(titres::getString))
                if (operation != null) operations[operation] = corps
                pendantLEnvoi()
                if (perdreLaProchaineReponse) {
                    perdreLaProchaineReponse = false
                    refus(504, "relais")
                } else {
                    MockResponse().setResponseCode(204)
                }
            }
        }
    }

    private fun appliquer(titres: List<String>) {
        pistes = titres
        revision += 1
    }

    private fun json(corps: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(corps)

    private fun refus(statut: Int, code: String) =
        MockResponse().setResponseCode(statut).setHeader("Content-Type", "application/json")
            .setBody("""{"code":"$code","message":"Réponse $statut"}""")
}
