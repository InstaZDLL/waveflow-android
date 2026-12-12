package app.waveflow.playback

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/*
 * Les stations dont l'adresse est une liste `.pls` ou `.m3u`, et non le flux
 * lui-même (`docs/radios.md`, D18).
 */

/**
 * Vrai si [uri] désigne une liste : son chemin finit par `.pls` ou `.m3u`,
 * sans tenir compte de la casse. Aucune requête : une adresse sans ce suffixe
 * n'est jamais sondée (D14).
 */
internal fun estUneListe(uri: Uri?): Boolean {
    val chemin = uri?.path?.lowercase() ?: return false
    return SUFFIXES_DES_LISTES.any(chemin::endsWith)
}

/**
 * La station, son adresse remplacée par la première adresse jouable de sa
 * liste ; elle-même si ce n'est pas une liste, ou si la liste ne mène à rien
 * (D18). Une liste qui est elle-même une liste de lecture HLS se joue en HLS,
 * sous sa propre adresse, avec le type MIME du HLS que son suffixe ne dit pas
 * (D24). Le `mediaId`, le nom et l'image ne changent pas.
 *
 * Bloquant : à appeler hors du fil de la session.
 *
 * @param sources la source du flux des radios ([fluxDesRadios]), sans jeton ni
 *   cookie, qui suit les redirections d'un protocole à l'autre (D5, D7).
 * @param delaiMs le temps de lecture accordé à chaque liste : une liste qui
 *   arrive au goutte-à-goutte est abandonnée, comme une liste injoignable.
 */
internal fun MediaItem.depuisSaListe(
    sources: DataSource.Factory,
    delaiMs: Long = DELAI_D_UNE_LISTE_MS,
): MediaItem {
    var adresse = localConfiguration?.uri
    var hls = false
    var listes = 0
    while (adresse != null && estUneListe(adresse) && listes < LISTES_AU_PLUS) {
        val lue = lireLaListe(adresse, sources, delaiMs)
        adresse = lue?.adresse
        listes++
        // Une liste de lecture HLS se joue elle-même : rien de plus à lire.
        hls = lue?.hls == true
        if (hls) break
    }
    return when {
        // Une liste qui ne mène à rien, ou encore une liste après la dernière
        // permise : la station telle quelle.
        listes == 0 || adresse == null -> this
        hls -> buildUpon().setUri(adresse).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        estUneListe(adresse) -> this
        else -> buildUpon().setUri(adresse).build()
    }
}

/**
 * Ce qu'une liste donne : la première adresse jouable, ou la liste elle-même
 * quand [hls] dit qu'elle est une liste de lecture HLS.
 */
private class ListeLue(val adresse: Uri, val hls: Boolean)

/**
 * La première adresse jouable de la liste [uri], ou [uri] elle-même si c'est une
 * liste de lecture HLS ; `null` si elle est injoignable, illisible ou ne
 * contient aucune adresse.
 */
private fun lireLaListe(uri: Uri, sources: DataSource.Factory, delaiMs: Long): ListeLue? {
    val echeance = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delaiMs)
    val source = sources.createDataSource()
    return try {
        source.open(DataSpec(uri))
        val lue = source.lireAuPlus(TAILLE_MAX_D_UNE_LISTE, echeance)
        // L'adresse après les redirections : une entrée relative s'y rapporte.
        val base = source.uri ?: uri
        source.close()
        val texte = lue.texteEntier()
        if (estDuHls(texte)) {
            ListeLue(uri, hls = true)
        } else {
            premiereAdresseDe(texte, base)?.let { ListeLue(it, hls = false) }
        }
    } catch (echec: Exception) {
        // Toute erreur, pas seulement d'entrée-sortie : lue dans une coroutine du
        // service, elle le ferait tomber. La station se joue alors telle quelle.
        Log.w(TAG, "Liste de la station illisible", echec)
        fermer(source)
        null
    }
}

/** Ferme [source] après un échec, qui est déjà dit : un second n'apprendrait rien. */
private fun fermer(source: DataSource) {
    try {
        source.close()
    } catch (ignoree: IOException) {
        // La liaison est déjà perdue ; la station se jouera telle quelle.
    }
}

/** Les octets lus d'une liste, et s'ils sont toute la liste ([complete]) ou s'arrêtent à la limite. */
private class OctetsLus(val octets: ByteArray, val complete: Boolean) {

    /**
     * Le texte de la liste, sans la ligne que la limite a coupée : un début
     * d'adresse (`…/flux` pour `…/flux.mp3`) serait une autre adresse valide.
     * Les lignes reçues en entier restent, et la dernière ligne aussi quand la
     * liste finit vraiment là.
     */
    fun texteEntier(): String {
        val texte = String(octets, Charsets.UTF_8)
        // Une fin de ligne en \r seul compte aussi : `lines()` la reconnaît.
        return if (complete) texte else texte.take(texte.lastIndexOfAny(charArrayOf('\n', '\r')).coerceAtLeast(0))
    }
}

/**
 * Les [limite] premiers octets de la source ouverte, ou moins si elle finit
 * avant. Passé [echeance] (`System.nanoTime`), la lecture échoue : vérifiée
 * entre deux lectures, que le délai de lecture de la source borne déjà. La
 * limite atteinte, un octet de plus dit si la liste finissait là.
 */
private fun DataSource.lireAuPlus(limite: Int, echeance: Long): OctetsLus {
    val lus = ByteArrayOutputStream()
    val tampon = ByteArray(TAILLE_DU_TAMPON)
    while (lus.size() < limite) {
        if (System.nanoTime() > echeance) throw IOException("Liste trop lente")
        val n = read(tampon, 0, minOf(tampon.size, limite - lus.size()))
        if (n == C.RESULT_END_OF_INPUT) return OctetsLus(lus.toByteArray(), complete = true)
        lus.write(tampon, 0, n)
    }
    val complete = read(tampon, 0, 1) == C.RESULT_END_OF_INPUT
    return OctetsLus(lus.toByteArray(), complete)
}

/**
 * La première entrée `http` ou `https` de la liste [texte], sous la forme
 * qu'OkHttp en écrit (D4), `null` s'il n'y en a aucune.
 *
 * Un texte qui commence par `[playlist]` est un PLS : ses entrées `FileN=`, dans
 * l'ordre de leur numéro. Tout autre est un M3U : ses lignes non vides qui ne
 * commencent pas par `#`, dans l'ordre. Une entrée relative se lit par rapport
 * à [base].
 */
internal fun premiereAdresseDe(texte: String, base: Uri): Uri? {
    val lignes = texte.removePrefix(BOM).lines().map(String::trim).filter(String::isNotEmpty)
    val entrees = if (lignes.firstOrNull()?.equals(EN_TETE_PLS, ignoreCase = true) == true) {
        lignes.mapNotNull(::entreePls).sortedBy { it.first }.map { it.second }
    } else {
        lignes.filterNot { it.startsWith('#') }
    }
    val depart = base.toString().toHttpUrlOrNull()
    // `resolve` rend `null` pour un autre schéma que `http` ou `https`.
    return entrees.firstNotNullOfOrNull { entree -> depart?.resolve(entree)?.toString()?.toUri() }
}

/**
 * Vrai si la liste [texte] est une liste de lecture HLS : une de ses lignes
 * commence par `#EXT-X-`, que seul le HLS emploie (RFC 8216). Ses entrées sont
 * des segments ou des variantes, qui ne se jouent pas seuls.
 */
internal fun estDuHls(texte: String): Boolean = texte.lineSequence().any { it.trim().startsWith(BALISE_HLS) }

/** `FileN=adresse` : le numéro et l'adresse ; `null` pour toute autre ligne. */
private fun entreePls(ligne: String): Pair<Int, String>? {
    val cle = ligne.substringBefore('=', missingDelimiterValue = "")
    val numero = cle.takeIf { it.startsWith(CLE_PLS, ignoreCase = true) }?.substring(CLE_PLS.length)?.toIntOrNull()
    // `File1=` sans adresse : `resolve("")` rendrait l'adresse de la liste.
    val entree = ligne.substringAfter('=').trim().takeIf(String::isNotEmpty)
    return numero?.let { n -> entree?.let { n to it } }
}

private val SUFFIXES_DES_LISTES = listOf(".pls", ".m3u")
private const val EN_TETE_PLS = "[playlist]"
private const val CLE_PLS = "File"
private const val BOM = "\uFEFF"
private const val BALISE_HLS = "#EXT-X-"

/** Une liste qui renverrait à elle-même ne fait pas tourner la session. */
private const val LISTES_AU_PLUS = 3

/** 64 Kio : une adresse en `.m3u` qui serait un flux sans fin ne fait pas attendre. */
private const val TAILLE_MAX_D_UNE_LISTE = 64 * 1024
private const val TAILLE_DU_TAMPON = 8 * 1024

/** Dix secondes de lecture par liste, en plus des délais de connexion et de lecture de la source. */
private const val DELAI_D_UNE_LISTE_MS = 10_000L
private const val TAG = "ListesDesStations"
