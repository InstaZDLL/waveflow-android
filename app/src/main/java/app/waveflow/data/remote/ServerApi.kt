package app.waveflow.data.remote

/**
 * Les appels d'authentification du serveur WaveFlow.
 *
 * Interface plutôt qu'implémentation directe : les tests de session doivent
 * pouvoir simuler un refus ou une panne réseau sans serveur en face.
 *
 * Aucun de ces appels ne suit une redirection : elle arrive en
 * [ServerException.Redirected] avec son code (voir [HttpServerApi]).
 */
interface ServerApi {

    /** `POST /api/v2/auth/login`. */
    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        deviceName: String,
    ): AuthTokens

    /**
     * `GET /api/v2/web/auth/methods` : par quoi ce serveur laisse entrer. Un
     * serveur antérieur à la v2.4.0 répond `404`
     * (`docs/connexion-navigateur.md`, A1 et A2).
     */
    suspend fun methodes(serverUrl: String): MethodesDuServeur

    /**
     * `POST /api/v2/oauth/token` : échange le [code] rendu par le navigateur
     * contre une session. Le serveur le dépense à la première présentation :
     * l'appel ne part qu'une fois (E1). Ni le code, ni [verificateur], ni le
     * corps de la réponse ne passent dans l'exception d'un échec (E2).
     */
    suspend fun echanger(serverUrl: String, code: String, verificateur: String): AuthTokens

    /**
     * `POST /api/v2/auth/refresh`.
     *
     * Le serveur invalide [refreshToken] dès qu'il répond : la réponse perdue
     * est une session perdue, d'où la sérialisation côté appelant.
     */
    suspend fun refresh(serverUrl: String, refreshToken: String): AuthTokens

    /**
     * `POST /api/v2/auth/logout`.
     *
     * Révoque la session côté serveur. L'échec n'est pas fatal : l'appelant
     * oublie ses jetons de toute façon. Seule une réponse en `2xx` du serveur
     * lui-même vaut révocation : une redirection est un échec.
     */
    suspend fun logout(serverUrl: String, accessToken: String)
}

/**
 * Ce que le serveur dit de ses connexions.
 *
 * @property fournisseur le nom du fournisseur d'identité, tel que le serveur
 *   l'écrit ; `null` s'il n'en a pas, ou s'il ne s'offre pas à cette adresse.
 * @property emetteurAnnonce si le retour du navigateur nommera le serveur qui
 *   l'a émis (`iss`, RFC 9207).
 */
data class MethodesDuServeur(
    val motDePasse: Boolean,
    val fournisseur: String?,
    val emetteurAnnonce: Boolean = false,
)

/** Jetons renvoyés par une connexion ou un renouvellement. */
data class AuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val username: String,
    val deviceId: String,
    /** Durée de vie de [accessToken], en secondes, à compter de la réception. */
    val expiresInSeconds: Long,
) {
    /** Sans les jetons : ce texte peut finir dans un journal (E2 de `docs/connexion-navigateur.md`). */
    override fun toString(): String = "AuthTokens(username=$username, deviceId=$deviceId, jetons masqués)"
}

/**
 * Un appel qui n'a pas abouti.
 *
 * Distingue ce sur quoi l'utilisateur peut agir de ce qui relève de la panne :
 * l'écran ne propose de ressaisir un mot de passe que pour [Unauthorized].
 */
sealed class ServerException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /**
     * Identifiants refusés, ou jeton de rafraîchissement périmé.
     *
     * Un `401` et un `403` se traitent partout de même, sauf à la connexion :
     * elle les distingue par [httpCode] et [code]
     * (`docs/connexion-navigateur.md`, F1 et F3).
     *
     * @property httpCode le code de la réponse, `null` pour un refus du client
     *   lui-même.
     * @property code le `code` du corps d'erreur du serveur, quand il en a
     *   rendu un.
     */
    class Unauthorized(
        message: String,
        cause: Throwable? = null,
        val httpCode: Int? = null,
        val code: String? = null,
    ) : ServerException(message, cause)

    /**
     * Requête rejetée : adresse mal formée, nom d'appareil vide.
     *
     * @property httpCode le code de la réponse quand le serveur en a rendu
     *   une, `null` pour un refus du client lui-même. Un `404` (ressource
     *   inconnue) ne se traite pas comme un `429` (réessayer plus tard).
     * @property code le `code` du corps d'erreur du serveur, quand il en a
     *   rendu un. Deux `409` s'y distinguent : `cursor_expired` demande un
     *   nouvel instantané, `conflict` un nouvel identifiant d'opération
     *   (`docs/donnees-personnelles.md`, D5 et D20).
     */
    class Rejected(
        message: String,
        val httpCode: Int? = null,
        cause: Throwable? = null,
        val code: String? = null,
    ) : ServerException(message, cause)

    /** Serveur injoignable, TLS invalide, coupure en cours de route. */
    class Unreachable(message: String, cause: Throwable? = null) :
        ServerException(message, cause)

    /**
     * Panne côté serveur, ou réponse que le client ne sait pas lire.
     *
     * @property httpCode le code de la réponse quand il y en a une : un `503`
     *   d'un relais qui ne joint pas le serveur ne se traite pas comme un
     *   `500` du serveur lui-même.
     */
    open class Unexpected(message: String, cause: Throwable? = null, val httpCode: Int? = null) :
        ServerException(message, cause)

    /**
     * Une redirection rendue telle quelle par un client qui ne les suit pas
     * ([ServerHttp.sansRedirection]).
     *
     * Une panne comme une autre pour qui ne regarde que [Unexpected] : l'envoi
     * des écoutes la traite ainsi. L'écran de connexion, lui, demande de
     * vérifier l'adresse saisie.
     *
     * @property adresseHttps l'adresse saisie, passée en HTTPS, quand la
     *   redirection ne fait que ce passage : même hôte, même chemin. `null` dans
     *   tout autre cas. L'adresse d'un autre hôte viendrait du relais : elle ne
     *   se montre pas.
     */
    class Redirected(
        message: String,
        httpCode: Int,
        val adresseHttps: String? = null,
        cause: Throwable? = null,
    ) : Unexpected(message, cause, httpCode)
}
