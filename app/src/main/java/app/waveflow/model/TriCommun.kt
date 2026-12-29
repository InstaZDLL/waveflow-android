package app.waveflow.model

import java.text.Normalizer

/*
 * Le tri commun de la bibliothèque (`docs/bibliotheque-unifiee.md`, U8 à U10) :
 * les deux comparaisons du bureau, portées de `collation.rs` et de
 * `name_match.rs` (WaveFlow, `waveflow_core`).
 *
 * Le bureau compare deux chaînes ; ici, chaque chaîne devient d'abord une clé,
 * calculée une seule fois, et ce sont les clés qui se comparent. Elles ne
 * savent rien de l'élément rangé ni de sa source.
 */

/**
 * La clé `FOLD` d'un titre de morceau : casse et accents mis de côté, puis les
 * accents sans la casse (« Eric » avant « Éric »), puis le texte brut. Deux
 * textes différents ne sont jamais à égalité.
 */
internal class CleFold(private val brut: String) : Comparable<CleFold> {

    private val sansCasse: String = brut.sansCasse()

    /** Un texte ASCII n'a pas d'accent : sa forme repliée est sa forme sans casse. */
    private val replie: String = if (brut.estAscii()) sansCasse else brut.replie()

    override fun compareTo(other: CleFold): Int {
        val parPli = comparerParPoints(replie, other.replie)
        if (parPli != 0) return parPli
        val parAccent = comparerParPoints(sansCasse, other.sansCasse)
        return if (parAccent != 0) parAccent else comparerParPoints(brut, other.brut)
    }
}

/**
 * La clé `NAME` d'un nom d'album ou d'artiste : la clé canonique du bureau
 * ([cleCanonique]) privée de son article initial, puis la clé entière
 * (« Kills » avant « The Kills »). Deux graphies d'un même nom (« Björk »,
 * « bjork ») sont à égalité.
 */
internal class CleNom(nom: String) : Comparable<CleNom> {

    private val entiere: CleFold
    private val sansArticle: CleFold

    init {
        val canonique = cleCanonique(nom)
        val privee = sansArticle(canonique)
        entiere = CleFold(canonique)
        sansArticle = if (privee == canonique) entiere else CleFold(privee)
    }

    override fun compareTo(other: CleNom): Int {
        val parNom = sansArticle.compareTo(other.sansArticle)
        return if (parNom != 0) parNom else entiere.compareTo(other.entiere)
    }
}

/**
 * La liste rangée par [cle], une clé absente (`null`) en dernier (U9).
 *
 * Chaque clé se calcule une fois par élément, jamais dans une comparaison. Le
 * tri est stable : à clés égales, l'ordre de la liste reçue tient. C'est ainsi
 * que se départagent les égalités (U10) : la liste arrive déjà rangée par ce
 * qui départage, à commencer par l'identifiant.
 */
internal fun <T, K : Comparable<K>> List<T>.rangesPar(cle: (T) -> K?): List<T> =
    map { cle(it) to it }
        .sortedWith(compareBy(nullsLast<K>()) { it.first })
        .map { it.second }

/**
 * `normalize_name` du bureau : en minuscules, « & » devenu « and », les
 * accents courants repliés, la ponctuation et les blancs réduits à une seule
 * espace. « A-ha » devient « a ha ».
 *
 * Un nom fait de seule ponctuation (« ??? ») a une clé vide, comme sur le
 * bureau : il se range avant tous les autres.
 */
internal fun cleCanonique(nom: String): String = buildString(nom.length) {
    var limite = false
    nom.lowercase().replace("&", " and ").pourChaquePoint { point ->
        // Une marque combinante n'est pas une limite de mot : un « ö »
        // décomposé donne la même clé que le composé.
        if (estMarqueCombinante(point)) return@pourChaquePoint
        val lettre = sansDiacritique(point)
        if (estAlphanumerique(lettre)) {
            if (limite && isNotEmpty()) append(' ')
            limite = false
            appendCodePoint(lettre)
        } else {
            limite = true
        }
    }
}

/**
 * Les articles qu'un nom peut porter en tête. La liste est celle du bureau, à
 * garder alignée avec elle (`collation.rs`, `src/lib/sortName.ts`). Le « l »
 * est celui de « L'Impératrice », que la clé canonique écrit « l imperatrice ».
 * Le « de » néerlandais en est absent exprès : « De La Soul ».
 */
private val ARTICLES = setOf(
    "the", "a", "an", "le", "la", "les", "l", "der", "die", "das", "het", "el", "los", "las", "il", "lo", "gli",
)

/**
 * [cle] sans son article initial, un seul au plus (« the the » devient
 * « the »). Une clé qui n'est qu'un article reste entière. Vaut pour une clé
 * canonique, dont les mots sont séparés par une espace et une seule.
 */
private fun sansArticle(cle: String): String {
    val espace = cle.indexOf(' ')
    return if (espace > 0 && cle.substring(0, espace) in ARTICLES) cle.substring(espace + 1) else cle
}

/** Décomposé (NFD), privé de ses marques, en minuscules, puis les lettres que NFD laisse entières. */
private fun String.replie(): String {
    val decompose = Normalizer.normalize(this, Normalizer.Form.NFD)
    return buildString(decompose.length) {
        decompose.pourChaquePoint { point ->
            if (!estMarqueCombinante(point)) {
                appendCodePoint(sansBarre(sansDiacritique(Character.toLowerCase(point))))
            }
        }
    }
}

/**
 * En minuscules, lettre par lettre comme le fait le bureau : `lowercase()`
 * regarde le contexte, et écrit « ς » le sigma qui finit un mot.
 */
private fun String.sansCasse(): String = if (estAscii()) {
    lowercase()
} else {
    buildString(length) {
        this@sansCasse.pourChaquePoint { point ->
            // La seule lettre dont la minuscule en compte deux.
            if (point == I_POINTE) append("i\u0307") else appendCodePoint(Character.toLowerCase(point))
        }
    }
}

private fun String.estAscii(): Boolean = all { it.code < FIN_ASCII }

private inline fun String.pourChaquePoint(action: (Int) -> Unit) {
    var i = 0
    while (i < length) {
        val point = codePointAt(i)
        i += Character.charCount(point)
        action(point)
    }
}

/**
 * Compare point de code par point de code, comme Rust. `String.compareTo`
 * compare des unités UTF-16, et rangerait un caractère hors du plan de base
 * avant les derniers de ce plan.
 */
internal fun comparerParPoints(a: String, b: String): Int {
    val commun = minOf(a.length, b.length)
    for (i in 0 until commun) {
        val x = a[i]
        val y = b[i]
        if (x == y) continue
        val horsDuPlan = x.isSurrogate()
        return if (horsDuPlan == y.isSurrogate()) x.compareTo(y) else horsDuPlan.compareTo(y.isSurrogate())
    }
    return a.length.compareTo(b.length)
}

/** `is_alphanumeric` de Rust : les lettres, et tous les nombres (« ² », « Ⅳ »), pas les seuls chiffres. */
private fun estAlphanumerique(point: Int): Boolean =
    Character.isAlphabetic(point) || when (Character.getType(point).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

/** Les blocs de marques combinantes que le bureau retire (`is_combining_mark`). */
private fun estMarqueCombinante(point: Int): Boolean = when (point) {
    in 0x0300..0x036F, in 0x1AB0..0x1AFF, in 0x1DC0..0x1DFF, in 0x20D0..0x20FF, in 0xFE20..0xFE2F -> true
    else -> false
}

/** `fold_diacritic` : les accents courants d'une minuscule latine. */
private fun sansDiacritique(point: Int): Int =
    if (point < FIN_ASCII) point else DIACRITIQUES[point] ?: point

/** `fold_stroke` : les lettres dont la barre ou l'absence de point fait partie du dessin. */
private fun sansBarre(point: Int): Int = if (point < FIN_ASCII) point else BARREES[point] ?: point

private val DIACRITIQUES: Map<Int, Int> = tableDe(
    'a' to "áàâäãåāą",
    'c' to "çćč",
    'e' to "éèêëēęě",
    'i' to "íìîïī",
    'n' to "ñń",
    'o' to "óòôöõøō",
    's' to "śš",
    'u' to "úùûüū",
    'y' to "ýÿ",
    'z' to "źżž",
)

private val BARREES: Map<Int, Int> = tableDe('l' to "ł", 'd' to "đ", 'h' to "ħ", 'i' to "ı", 't' to "ŧ")

private fun tableDe(vararg lettres: Pair<Char, String>): Map<Int, Int> =
    lettres.flatMap { (base, variantes) -> variantes.map { it.code to base.code } }.toMap()

private const val FIN_ASCII = 0x80

/** « İ », le I majuscule pointé du turc. */
private const val I_POINTE = 0x0130
