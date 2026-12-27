package app.waveflow.data.remote

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Le nom sous lequel l'application se présente au serveur ; il n'a pas de registre des clients. */
internal const val CLIENT_ID = "waveflow-android"

/**
 * L'adresse où le navigateur revient (`docs/connexion-navigateur.md`, D2). Le
 * serveur la compare caractère par caractère à l'échange ; son schéma est
 * celui du filtre de `RetourDeConnexionActivity`.
 */
internal const val REDIRECTION = "app.waveflow:/connexion"

/**
 * Une connexion demandée au navigateur, en attente de son retour (C1, C2).
 *
 * @property verificateur le secret PKCE : seul qui le tient peut échanger le
 *   code. Il ne quitte l'application que pour l'échange (E1).
 * @property state le secret que le retour doit rapporter pour agir (D4).
 * @property creeeA l'heure de sa création, qui borne sa vie ([expiree]).
 * @property choix les choix de l'écran quand elle est partie : un échec y
 *   ramène, même si le processus est mort entre-temps.
 */
@Serializable
data class DemandeDeConnexion(
    val serverUrl: String,
    val verificateur: String,
    val state: String,
    val creeeA: Long,
    val choix: ChoixDeConnexion,
) {
    /** Passée sa durée de vie, ou créée dans le futur : l'horloge a reculé (C5). */
    fun expiree(maintenant: Long): Boolean = maintenant - creeeA !in 0 until DUREE_DE_VIE_MS

    /** Trop vieille pour qu'on rouvre sa page : il lui reste moins de vingt minutes (C7). */
    fun aRenouveler(maintenant: Long): Boolean = maintenant - creeeA !in 0..DUREE_DE_VIE_MS - RESTE_POUR_ROUVRIR_MS

    /** Sans ses secrets (E2). */
    override fun toString(): String = "DemandeDeConnexion(serverUrl=$serverUrl, creeeA=$creeeA, secrets masqués)"

    companion object {
        private const val DUREE_DE_VIE_MS = 30 * 60_000L
        private const val RESTE_POUR_ROUVRIR_MS = 20 * 60_000L

        fun nouvelle(serverUrl: String, choix: ChoixDeConnexion, maintenant: Long) = DemandeDeConnexion(
            serverUrl = serverUrl,
            verificateur = secret(),
            state = secret(),
            creeeA = maintenant,
            choix = choix,
        )

        /** 32 octets en base64url : 43 caractères, ce que recommande la RFC 7636, § 4.1. */
        private fun secret(): String = base64Url(ByteArray(size = 32).also(hasard::nextBytes))

        private val hasard = SecureRandom()
    }
}

private fun base64Url(octets: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(octets)

/** Le défi S256 d'un vérificateur (RFC 7636, § 4.2). */
internal fun defiDe(verificateur: String): String =
    base64Url(MessageDigest.getInstance("SHA-256").digest(verificateur.toByteArray(Charsets.US_ASCII)))

/**
 * [serverUrl] telle que le navigateur peut l'ouvrir, ou `null` si elle porte
 * un identifiant, une requête ou un fragment (B4) : le secret irait dans
 * l'historique, les paramètres se mêleraient aux nôtres.
 *
 * @throws ServerException.Rejected si ce n'est pas une adresse.
 */
private fun adressePourLeNavigateur(serverUrl: String): HttpUrl? = ServerHttp.parseBase(serverUrl).takeIf {
    it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
}

/** Vrai si [serverUrl] peut s'ouvrir dans le navigateur ([adressePourLeNavigateur]). */
internal fun ouvrableAuNavigateur(serverUrl: String): Boolean = try {
    adressePourLeNavigateur(serverUrl) != null
} catch (_: ServerException) {
    false
}

/** La page de consentement du serveur, avec les paramètres de [demande] (B4). */
internal fun pageDeConsentement(demande: DemandeDeConnexion, appareil: String): String =
    requireNotNull(adressePourLeNavigateur(demande.serverUrl)) { "Adresse impropre au navigateur" }
        .newBuilder()
        .addPathSegment("authorize")
        .addQueryParameter("client_id", CLIENT_ID)
        .addQueryParameter("redirect_uri", REDIRECTION)
        .addQueryParameter("code_challenge", defiDe(demande.verificateur))
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("state", demande.state)
        .addQueryParameter("device_name", nomDAppareil(appareil))
        .build()
        .toString()

/** Le serveur refuse un nom d'appareil vide, ou de plus de 120 octets. */
private const val APPAREIL_MAX_OCTETS = 120

/** [brut], coupé à ce que le serveur accepte sans casser un caractère (B4). */
internal fun nomDAppareil(brut: String): String {
    val nom = StringBuilder()
    var octets = 0
    for (point in brut.trim().codePoints()) {
        val caractere = String(Character.toChars(point))
        octets += caractere.toByteArray().size
        if (octets > APPAREIL_MAX_OCTETS) break
        nom.append(caractere)
    }
    return nom.toString().trim().ifEmpty { "Android" }
}

/**
 * L'hôte de [serverUrl] tel qu'il s'annonce avant d'ouvrir la page (B3), avec
 * le port s'il n'est pas celui par défaut. Un nom accentué y reste sous sa
 * forme `xn--…`, où deux lettres qui se ressemblent se distinguent.
 */
fun hoteAnnonce(serverUrl: String): String = try {
    val url = ServerHttp.parseBase(serverUrl)
    val hote = if (':' in url.host) "[${url.host}]" else url.host
    if (url.port == HttpUrl.defaultPort(url.scheme)) hote else "$hote:${url.port}"
} catch (_: ServerException) {
    serverUrl
}

/**
 * Ce que le navigateur rapporte, une fois lu ([lireLeRetour]).
 *
 * @property emetteurs chaque `iss` reçu, tel quel ([DemandeDeConnexion.confirmeePar]).
 * @property issue `null` si `code` et `error` n'ont pas la forme attendue (D3).
 */
internal class RetourDuNavigateur(val state: String?, val emetteurs: List<String>, val issue: Issue?) {

    sealed interface Issue {
        class Code(val code: String) : Issue

        /** `error=access_denied` : « Annuler », sur la page de consentement. */
        data object Refus : Issue

        data object AutreErreur : Issue
    }

    override fun toString(): String = "RetourDuNavigateur(masqué)"
}

private const val RETOUR_MAX = 2_048
private const val CODE_MAX = 512

/**
 * Lit l'adresse de retour, que n'importe quelle page ou application a pu
 * forger : `null` si elle n'a pas exactement la forme attendue (D2, D3). Un
 * `code` ou un `error` mal formés laissent seulement l'issue vide : l'émetteur
 * se juge avant eux (D8).
 *
 * Le texte est jugé avant toute analyse : la lecture des paramètres lève sur
 * une adresse opaque, et un filtre d'intention ne restreint pas le chemin.
 */
internal fun lireLeRetour(adresse: String?): RetourDuNavigateur? {
    val uri = adresse?.takeIf {
        it.length <= RETOUR_MAX && '#' !in it && it.substringBefore('?') == REDIRECTION
    }?.toUri() ?: return null
    val states = uri.getQueryParameters("state")
    if (states.size > 1) return null
    return RetourDuNavigateur(states.singleOrNull(), uri.getQueryParameters("iss"), lireLIssue(uri))
}

private fun lireLIssue(uri: Uri): RetourDuNavigateur.Issue? {
    val codes = uri.getQueryParameters("code")
    val erreurs = uri.getQueryParameters("error")
    // Un seul des deux, une seule fois.
    if (codes.size + erreurs.size != 1) return null
    return when (val code = codes.singleOrNull()) {
        null -> if (erreurs.single() == "access_denied") {
            RetourDuNavigateur.Issue.Refus
        } else {
            RetourDuNavigateur.Issue.AutreErreur
        }
        else -> RetourDuNavigateur.Issue.Code(code).takeIf { code.isNotBlank() && code.length <= CODE_MAX }
    }
}

/**
 * Vrai si les [emetteurs] d'un retour, c'est-à-dire ses `iss`, permettent de
 * l'attribuer au serveur de cette demande (D8, RFC 9207) : un seul, de même
 * origine que l'adresse ouverte dans le navigateur ; ou aucun, si le serveur
 * n'en avait pas annoncé. Répété, il est refusé, même à valeurs égales.
 */
internal fun DemandeDeConnexion.confirmeePar(emetteurs: List<String>): Boolean = when (emetteurs.size) {
    0 -> !choix.emetteurAnnonce
    1 -> origineLue(emetteurs.single())?.memeOrigineQue(ServerHttp.parseBase(serverUrl)) == true
    else -> false
}

/** Une origine et rien d'autre : ni chemin, requête, fragment, identifiant, blanc, port vide ou caractère encodé. */
private val ORIGINE = Regex("https?://[^/\\\\?#@%\\s]*[^/\\\\?#@%\\s:]", RegexOption.IGNORE_CASE)

/** [texte] lu comme une origine, `null` s'il n'en a pas la forme : l'analyse d'OkHttp, seule, en corrigerait. */
private fun origineLue(texte: String): HttpUrl? = texte.takeIf(ORIGINE::matches)?.toHttpUrlOrNull()

/** Compare après analyse : casse, port par défaut, IPv6 et noms accentués y ont déjà une seule forme. */
private fun HttpUrl.memeOrigineQue(autre: HttpUrl): Boolean =
    scheme == autre.scheme && host == autre.host && port == autre.port

/** Compare deux secrets sans que la durée dise où ils diffèrent. */
internal fun memeSecret(attendu: String, recu: String?): Boolean =
    recu != null && MessageDigest.isEqual(attendu.toByteArray(), recu.toByteArray())
