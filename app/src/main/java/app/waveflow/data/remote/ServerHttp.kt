package app.waveflow.data.remote

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Le tuyau commun à tous les appels du serveur WaveFlow.
 *
 * Extrait de [HttpServerApi] quand le catalogue est arrivé : la construction
 * d'URL et surtout le classement des erreurs doivent rester en un seul endroit,
 * sinon deux clients répondent différemment à la même panne.
 */
class ServerHttp(
    private val client: OkHttpClient = defaultClient(),
    private val attenteDesEnTetes: Duration? = null,
) {

    /**
     * Tolérant aux champs inconnus : le serveur en ajoutera, et une réponse
     * enrichie ne doit pas casser une version déjà installée.
     */
    val json = Json { ignoreUnknownKeys = true }

    /**
     * Le même tuyau, qui rend une redirection au lieu de la suivre : elle
     * arrive en [ServerException.Redirected], une [ServerException.Unexpected]
     * qui garde son code. Suivie, une
     * redirection `301`, `302` ou `303` change un `POST` en `GET` sans
     * corps : la page d'arrivée répond `200` sans que le serveur ait rien reçu.
     */
    fun sansRedirection(): ServerHttp = ServerHttp(client.newBuilder().followRedirects(false).build())

    /**
     * Le même tuyau, avec un plafond d'appel de [delai] au lieu de
     * `CALL_TIMEOUT` : l'instantané des données personnelles arrive en une
     * seule réponse, que de grandes playlists alourdissent.
     */
    fun avecUnPlafondDe(delai: Duration): ServerHttp =
        ServerHttp(client.newBuilder().callTimeout(delai.toJavaDuration()).build())

    /**
     * Le même tuyau, dont [observateur] voit les réponses telles qu'elles
     * passent sur le réseau, encore compressées. Les connexions restent
     * partagées : en tirer un par requête ne coûte rien.
     */
    fun observePar(observateur: Interceptor): ServerHttp =
        ServerHttp(client.newBuilder().addNetworkInterceptor(observateur).build())

    /**
     * @param headers ajoutés à la requête tels quels : l'identifiant d'une
     *   opération qu'on pourra rejouer, par exemple.
     */
    suspend fun post(
        serverUrl: String,
        path: String,
        body: String,
        accessToken: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): String = execute(serverUrl, path, accessToken) {
        headers.forEach { (name, value) -> header(name, value) }
        post(body.toRequestBody(JSON_MEDIA_TYPE))
    }

    /**
     * Un `POST` qui ne part qu'une fois. OkHttp reprend de lui-même certaines
     * réponses, un `408`, ou un `503` qui demande de reprendre sans délai, et
     * une connexion tombée pendant l'envoi : un corps qui ne se rejoue pas
     * l'en empêche, et la réponse revient telle quelle à l'appelant.
     *
     * @param accessToken `null` pour un appel qui n'en a pas encore : l'échange
     *   du code d'une connexion.
     */
    suspend fun postUneFois(
        serverUrl: String,
        path: String,
        body: String,
        accessToken: String? = null,
    ): String = execute(serverUrl, path, accessToken) {
        post(body.toRequestBody(JSON_MEDIA_TYPE).nonRejouable())
    }

    /**
     * Un `DELETE` qui ne part qu'une fois, comme [postUneFois] : son corps
     * vide ne se rejoue pas.
     */
    suspend fun supprimerUneFois(
        serverUrl: String,
        path: String,
        accessToken: String,
    ): String = execute(serverUrl, path, accessToken) {
        delete(ByteArray(0).toRequestBody().nonRejouable())
    }

    /**
     * Une écriture des données personnelles : `PUT`, `DELETE`, et le `POST` et
     * le `PATCH` des playlists du serveur (`docs/playlists-du-serveur.md`).
     *
     * @param headers ajoutés tels quels, comme pour [post].
     */
    suspend fun ecrire(
        serverUrl: String,
        requete: RequeteDEcriture,
        accessToken: String,
        headers: Map<String, String> = emptyMap(),
    ): String = execute(serverUrl, requete.chemin, accessToken) {
        headers.forEach { (name, value) -> header(name, value) }
        val corps = requete.corps.orEmpty().toRequestBody(JSON_MEDIA_TYPE)
        when (requete.methode) {
            MethodeDEcriture.PUT -> put(corps)
            MethodeDEcriture.DELETE -> delete()
            MethodeDEcriture.POST -> post(corps)
            MethodeDEcriture.PATCH -> patch(corps)
        }
    }

    // `execute` prend son `method` en dernier pour la syntaxe de lambda finale ;
    // les paramètres facultatifs qui le précèdent gardent leurs valeurs par
    // défaut pour les appels qui n'en ont pas besoin.

    /**
     * @param pathSegment ajouté tel quel après [path], et encodé. Un
     *   identifiant n'a pas à être interpolé dans le chemin : il viendrait
     *   d'une réponse serveur ou d'un argument de navigation, et un `/` qui s'y
     *   glisserait désignerait un autre point d'API.
     */
    suspend fun get(
        serverUrl: String,
        path: String,
        pathSegment: String? = null,
        query: Map<String, String> = emptyMap(),
        accessToken: String? = null,
    ): String = execute(serverUrl, path, accessToken, pathSegment, query) { get() }

    /**
     * Les octets d'une image, [auPlus] au plus.
     *
     * Une réponse qui ne se dit pas une image est refusée : un portail
     * d'hôtel répond `200` avec sa page, qu'on garderait pour une pochette.
     */
    suspend fun image(
        serverUrl: String,
        path: String,
        pathSegment: String,
        accessToken: String,
        auPlus: Long,
    ): ByteArray = recevoir(serverUrl.toApiUrl(path, pathSegment, emptyMap()), serverUrl, accessToken, { get() }) {
        if (it.body.contentType()?.type != "image") throw ServerException.Unexpected("Réponse sans image.")
        val source = it.body.source()
        if (source.request(auPlus + 1)) throw ServerException.Unexpected("Image trop lourde.")
        source.readByteArray()
    }

    private suspend fun execute(
        serverUrl: String,
        path: String,
        accessToken: String?,
        pathSegment: String? = null,
        query: Map<String, String> = emptyMap(),
        method: Request.Builder.() -> Request.Builder,
    ): String = recevoir(serverUrl.toApiUrl(path, pathSegment, query), serverUrl, accessToken, method) {
        it.body.string()
    }

    /** @param lire lit une réponse réussie ; le corps se ferme après elle. */
    private suspend fun <T> recevoir(
        url: HttpUrl,
        serverUrl: String,
        accessToken: String?,
        method: Request.Builder.() -> Request.Builder,
        lire: (Response) -> T,
    ): T {
        val request = Request.Builder()
            .url(url)
            .method()
            .apply { accessToken?.let { header("Authorization", "Bearer $it") } }
            .build()

        // La lecture du corps est bloquante et lit sur le réseau : elle doit
        // rester sous le dispatcher IO, au même titre que l'appel lui-même.
        return withContext(Dispatchers.IO) {
            try {
                val appel = client.newCall(request)
                repondre(appel).use {
                    if (it.isSuccessful) appel.pendant { lire(it) } else throw it.toException(serverUrl, appel)
                }
            } catch (broken: IOException) {
                // Une coupure pendant la lecture du corps lève ici, et non dans
                // le rappel d'échec de l'appel : sans cette conversion, une
                // IOException nue traverserait toute la pile jusqu'à un
                // `viewModelScope` qui ne la rattrape pas.
                //
                // OkHttp signale aussi l'annulation par une IOException. La
                // reconvertir en « serveur injoignable » masquerait l'abandon
                // de l'écran, d'où la vérification préalable.
                currentCoroutineContext().ensureActive()
                throw ServerException.Unreachable(
                    broken.message ?: "Connexion interrompue.",
                    broken,
                )
            }
        }
    }

    /**
     * La réponse de [appel], dès ses en-têtes. Passé [attenteDesEnTetes], l'appel
     * s'abandonne sans attendre qu'il rende la main. Une réponse arrivée à cet
     * instant même se prend : la jeter laisserait son corps ouvert.
     */
    private suspend fun repondre(appel: Call): Response {
        if (attenteDesEnTetes == null) return appel.await()
        var arrivee: Response? = null
        try {
            val _ = withTimeoutOrNull(attenteDesEnTetes) { arrivee = appel.await() }
        } catch (abandon: CancellationException) {
            // L'appelant est parti juste après la remise : `await` ne la ferme plus.
            arrivee?.close()
            throw abandon
        }
        return arrivee ?: throw ServerException.Unreachable("Le serveur ne répond pas.")
    }

    /**
     * Construit l'URL d'un point d'API à partir de ce qu'a saisi l'utilisateur.
     *
     * L'adresse est reprise telle quelle, sauf le schéma : `192.168.1.10:4533`
     * seul n'est pas une URL pour OkHttp alors que c'est ce qu'on tape. Un
     * chemin déjà présent est conservé — le serveur peut vivre derrière un
     * proxy qui le préfixe.
     */
    private fun String.toApiUrl(
        path: String,
        pathSegment: String?,
        query: Map<String, String>,
    ): HttpUrl {
        val base = parseBase(this)

        return base.newBuilder()
            .addPathSegments(path)
            .apply { pathSegment?.let { addPathSegment(it) } }
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
    }

    /**
     * Résout un chemin rendu par le serveur contre l'adresse de celui-ci.
     *
     * Le ticket de diffusion arrive sous la forme `/api/v2/stream/<ticket>`.
     * Le passer à `resolve` écraserait le chemin de base : un serveur derrière
     * un proxy qui le préfixe verrait son préfixe disparaître. Il est donc
     * traité comme n'importe quel chemin d'API, par la même construction que
     * les appels — qui, elle, conserve le préfixe.
     *
     * Seul un chemin absolu du serveur est accepté. Une URL complète ou une
     * référence réseau (`//hôte/…`) désignerait un autre hôte que celui où
     * l'utilisateur s'est authentifié.
     *
     * @param pathSegment ajouté après [path], et encodé — un identifiant ou un
     *   hachage venu d'une réponse n'a pas à être interpolé dans le chemin.
     * @param query ajoutée encodée, pour la même raison.
     */
    fun absoluteUrl(
        serverUrl: String,
        path: String,
        pathSegment: String? = null,
        query: Map<String, String> = emptyMap(),
    ): String {
        if (!path.startsWith("/") || path.startsWith("//")) {
            throw ServerException.Unexpected("Chemin de diffusion inattendu : $path")
        }

        return serverUrl
            .toApiUrl(path = path.removePrefix("/"), pathSegment = pathSegment, query = query)
            .toString()
    }

    /** @param serverUrl l'adresse saisie, d'où part [adresseHttps]. */
    private suspend fun Response.toException(serverUrl: String, appel: Call): ServerException {
        // Le serveur répond `{code, message}` sur ses erreurs métier, mais un
        // corps mal formé lui fait renvoyer du texte brut : lire le message
        // sans supposer du JSON.
        //
        // Le statut est arrivé avant le corps, et c'est lui qui classe : un
        // `404` dont le corps se coupe en route reste un `404`, et non un
        // serveur injoignable. La coupure en devient la cause. L'annulation,
        // qu'OkHttp signale aussi par une IOException, repart telle quelle.
        var coupure: IOException? = null
        val raw = try {
            appel.pendant { body.string() }
        } catch (coupe: IOException) {
            currentCoroutineContext().ensureActive()
            coupure = coupe
            ""
        }
        val erreur = runCatching { json.decodeFromString<ErrorBody>(raw) }.getOrNull()
        val message = erreur?.message ?: raw.ifBlank { "Erreur $code" }

        return when (code) {
            in DEPLACEMENTS -> ServerException.Redirected(
                message,
                code,
                adresseHttps(serverUrl, depart = request.url, location = header("Location")),
                coupure,
            )
            401, 403 -> ServerException.Unauthorized(message, coupure, httpCode = code, code = erreur?.code)
            in 400..499 -> ServerException.Rejected(
                message,
                httpCode = code,
                cause = coupure,
                code = erreur?.code,
            )
            else -> ServerException.Unexpected(message, coupure, httpCode = code)
        }
    }

    companion object {
        /**
         * Normalise l'adresse saisie par l'utilisateur.
         *
         * Le schéma est le seul ajout : `192.168.1.10:4533` seul n'est pas une
         * URL pour OkHttp alors que c'est ce qu'on tape. Exposée pour que la
         * signature des requêtes d'images compare le même hôte que les appels.
         */
        fun parseBase(serverUrl: String): HttpUrl {
            val trimmed = serverUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) throw ServerException.Rejected("Adresse du serveur vide.")

            val absolute = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            return absolute.toHttpUrlOrNull()
                ?: throw ServerException.Rejected("Adresse du serveur invalide : $serverUrl")
        }

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Les statuts qui désignent une adresse à joindre à la place de
         * celle-ci. Un `304` dit de reprendre une copie en cache, un `300`
         * propose un choix et un `305` est abandonné par HTTP : ils restent
         * des réponses inattendues.
         */
        private val DEPLACEMENTS = setOf(301, 302, 303, 307, 308)

        /**
         * L'adresse saisie, passée en HTTPS, quand une redirection ne fait que
         * ce passage : de `http` vers `https`, sur le même hôte, au même chemin,
         * avec la même requête et sur le même port. Seul le passage du port par
         * défaut de HTTP à celui de HTTPS (de 80 à 443) est admis. C'est le cas
         * d'une adresse saisie en `http://` devant un relais qui pousse vers
         * HTTPS.
         *
         * `null` dans tout autre cas : l'adresse d'un autre hôte, d'un autre
         * port ou d'une autre page viendrait du relais, et ne se propose pas.
         * L'identifiant et le mot de passe qu'une adresse saisie porterait sont
         * retirés, puisque la proposition s'affiche.
         *
         * @param serverUrl l'adresse saisie.
         * @param depart l'URL de la requête redirigée.
         * @param location l'en-tête `Location` de la réponse, relatif ou non.
         */
        internal fun adresseHttps(serverUrl: String, depart: HttpUrl, location: String?): String? {
            val cible = location?.let(depart::resolve) ?: return null
            val passageAuPortHttps =
                depart.port == HttpUrl.defaultPort("http") && cible.port == HttpUrl.defaultPort("https")
            val portAdmis = cible.port == depart.port || passageAuPortHttps
            val seulementHttps = depart.scheme == "http" &&
                cible.scheme == "https" &&
                cible.host == depart.host &&
                portAdmis &&
                cible.encodedPath == depart.encodedPath &&
                cible.encodedQuery == depart.encodedQuery
            if (!seulementHttps) return null
            val proposee = parseBase(serverUrl).newBuilder()
                .scheme("https")
                .port(cible.port)
                .username("")
                .password("")
                .fragment(null)
                .build()
            // Le « / » final ne s'ôte que s'il termine le chemin : dans une
            // requête saisie, il part avec chaque appel, et la proposition doit
            // le garder.
            return if (proposee.encodedQuery == null) proposee.toString().trimEnd('/') else proposee.toString()
        }

        /**
         * Les délais par défaut d'OkHttp portent sur chaque étape prise à part ;
         * aucun ne borne l'appel entier. Un serveur qui répond au compte-gouttes
         * laisserait donc l'écran sur son indicateur indéfiniment.
         */
        private val CALL_TIMEOUT = 30.seconds.toJavaDuration()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT)
            .build()

        /**
         * [http], pour un appel que quelqu'un attend : [attente] au plus jusqu'aux
         * en-têtes, puis le même plafond pour l'appel entier.
         *
         * Il en faut deux. Le plafond d'OkHttp garde son code à un refus dont le
         * corps se tait, mais ne court pas tant que l'appel attend sa place, et
         * ne rend pas la main pendant la recherche d'un nom, qui ne s'interrompt
         * pas. L'abandon, lui, perdrait ce code. Les deux courent ensemble, sauf
         * derrière une file pleine : la borne est alors de deux fois [attente].
         *
         * Une file à part, parce qu'un appel abandonné garde sa place jusqu'à la
         * fin de cette recherche. OkHttp n'en a que cinq par hôte : celles des
         * autres écrans, prises avant le retour du réseau, retiendraient après
         * lui un appel qui aboutirait. Les connexions restent partagées.
         */
        fun presse(http: ServerHttp, attente: Duration): ServerHttp = ServerHttp(
            http.client.newBuilder().callTimeout(attente.toJavaDuration()).dispatcher(Dispatcher()).build(),
            attenteDesEnTetes = attente,
        )

        /**
         * Le client des pochettes, muni du même plafond que les appels d'API.
         *
         * Coil construit son propre client : sans passer par ici, il repartirait
         * sur les délais par étape d'OkHttp, dont aucun ne borne l'appel entier.
         * Une pochette qui n'arrive jamais retiendrait alors son fil de bout en
         * bout. Le plafond se décide à un seul endroit, celui-ci.
         */
        fun imageClient(auth: Interceptor): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT)
            .addInterceptor(auth)
            .build()
    }
}

/** Le même corps, qu'OkHttp ne renverra pas de lui-même ([ServerHttp.postUneFois]). */
private fun RequestBody.nonRejouable(): RequestBody {
    val corps = this
    return object : RequestBody() {
        override fun contentType() = corps.contentType()

        override fun contentLength() = corps.contentLength()

        override fun writeTo(sink: BufferedSink) = corps.writeTo(sink)

        override fun isOneShot() = true
    }
}

/**
 * Fait d'un appel OkHttp une suspension annulable.
 *
 * L'annulation de la coroutine annule l'appel : sans ça, un écran quitté
 * laisserait la requête vivre jusqu'à son délai d'expiration.
 */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            // Une annulation entre l'arrivée de la réponse et sa remise laisse
            // le corps ouvert, donc la connexion retenue : c'est à cette
            // variante de `resume` de le refermer.
            continuation.resume(response) { _, delivered, _ ->
                val _ = runCatching { delivered.close() }
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeIfActive(
                ServerException.Unreachable(e.message ?: "Serveur injoignable.", e),
            )
        }
    })
    continuation.invokeOnCancellation { cancel() }
}

/**
 * Fait [lecture], qui bloque ce fil sur le corps d'une réponse. Annulée ou à
 * bout de délai, la coroutine coupe l'appel : la lecture échoue aussitôt, au
 * lieu d'attendre un corps qui tarde.
 */
private suspend fun <T> Call.pendant(lecture: () -> T): T = suspendCancellableCoroutine { suite ->
    suite.invokeOnCancellation { cancel() }
    suite.resumeWith(runCatching(lecture))
}

/**
 * Un appel annulé rapporte quand même son échec ; le reprendre alors ferait
 * lever `IllegalStateException` à la place de l'annulation attendue.
 */
private fun CancellableContinuation<Response>.resumeIfActive(error: Throwable) {
    if (isActive) resumeWithException(error)
}

/** Les méthodes des écritures vers le serveur ([ServerHttp.ecrire]). */
enum class MethodeDEcriture { PUT, DELETE, POST, PATCH }

/**
 * Une écriture vers le serveur, telle qu'elle part.
 *
 * @property chemin relatif à l'adresse du serveur, sans « / » en tête :
 *   `api/v2/favorites/track/<id>`. Ses segments sont des valeurs déjà
 *   vérifiées (un type connu, un UUID), jamais une saisie.
 * @property corps celui d'un `PUT`, d'un `POST` ou d'un `PATCH`, `null` s'il n'en a pas ; un `DELETE`
 *   part sans corps.
 */
data class RequeteDEcriture(
    val methode: MethodeDEcriture,
    val chemin: String,
    val corps: String? = null,
)
