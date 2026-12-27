package app.waveflow.data.remote

import app.waveflow.data.local.ListeDuCatalogue
import kotlin.math.ceil

/** Un Mo, comme les opérateurs le comptent. */
const val OCTETS_PAR_MO = 1_000_000L

/** [octets] en Mo, arrondi au supérieur : ce que montre une confirmation (U14). */
fun enMoSuperieurs(octets: Long): Long = (octets + OCTETS_PAR_MO - 1) / OCTETS_PAR_MO

/**
 * Le poids compressé des lignes d'une page, estimé (Q13) : la taille de chaque
 * ligne dans le JSON, multipliée par le taux de compression de la page.
 *
 * @property lignes le nombre de lignes de la page.
 * @property total le poids de toutes ses lignes, en octets.
 * @property plusLourde celui de sa ligne la plus lourde.
 */
data class PoidsDePage(val lignes: Int, val total: Double, val plusLourde: Double) {

    companion object {
        /**
         * @param tailles la taille de chaque ligne, en octets de JSON.
         * @param corps celle de la réponse entière, décompressée.
         * @param recus celle de la réponse, telle qu'elle est passée sur le réseau.
         */
        fun de(tailles: List<Int>, corps: Int, recus: Long): PoidsDePage {
            val taux = if (corps == 0) 1.0 else recus.toDouble() / corps
            return PoidsDePage(
                lignes = tailles.size,
                total = tailles.sumOf { it.toLong() } * taux,
                plusLourde = (tailles.maxOrNull() ?: 0) * taux,
            )
        }
    }
}

/**
 * Ce qu'un relevé sait du poids des lignes, liste par liste (U14).
 *
 * Tenu par la seule boucle de la relève.
 */
internal class PoidsDesListes {

    private val echantillons = mutableMapOf<ListeDuCatalogue, Double>()
    private val references = mutableMapOf<ListeDuCatalogue, Double>()
    private val vus = mutableMapOf<ListeDuCatalogue, PoidsDePage>()

    /** Le poids de référence de [liste] : la ligne la plus lourde déjà vue ; `null` avant la première. */
    fun reference(liste: ListeDuCatalogue): Double? = references[liste]

    /** Le poids moyen d'une ligne de [liste] : celui de l'estimation, sinon celui des pages reçues. */
    fun moyenne(liste: ListeDuCatalogue): Double? =
        echantillons[liste] ?: vus[liste]?.takeIf { it.lignes > 0 }?.let { it.total / it.lignes }

    /** L'échantillon de l'estimation. Vide, il dit une liste vide : elle ne pèse rien. */
    fun echantillonner(liste: ListeDuCatalogue, page: PoidsDePage) {
        echantillons[liste] = if (page.lignes == 0) 0.0 else page.total / page.lignes
        observer(liste, page)
    }

    /** Une page reçue. La référence ne fait que monter. */
    fun observer(liste: ListeDuCatalogue, page: PoidsDePage) {
        if (page.lignes == 0) return
        references[liste] = maxOf(references[liste] ?: 0.0, page.plusLourde)
        vus[liste] = vus[liste]?.let {
            PoidsDePage(it.lignes + page.lignes, it.total + page.total, maxOf(it.plusLourde, page.plusLourde))
        } ?: page
    }
}

/** Les calculs de l'accord, sans état (U14). */
internal object VolumeDuReleve {

    /** La plus grande page que le serveur accepte. */
    const val PAGE = 500

    /** Les lignes de l'échantillon de l'estimation. */
    const val ECHANTILLON = 20

    /** Ce que l'estimation peut recevoir sur un réseau facturé (Q14). */
    const val BUDGET_DE_L_ESTIMATION = OCTETS_PAR_MO

    /** Le plus petit plafond (Q10). */
    const val PLANCHER = 5 * OCTETS_PAR_MO

    private const val MARGE_DU_PLAFOND = 1.5
    private const val MARGE_DE_LA_PAGE = 2

    /**
     * La taille de la page à demander sur un réseau facturé (Q13) :
     * `min(500, max(1, ⌊R / (2 × P)⌋))`.
     *
     * @param reste ce qui reste du plafond, en octets.
     * @param reference le poids de référence de la liste ; `null` tant qu'aucune
     *   de ses lignes n'est arrivée, et la page n'en demande alors qu'une.
     */
    fun tailleDePage(reste: Long, reference: Double?): Int = when {
        reference == null -> 1
        reference <= 0.0 -> PAGE
        else -> (reste / (MARGE_DE_LA_PAGE * reference)).coerceIn(1.0, PAGE.toDouble()).toInt()
    }

    /** Une fois et demie [estimation], et jamais moins que le plancher ; le plancher quand on ne sait pas. */
    fun plafond(estimation: Long?): Long =
        if (estimation == null) PLANCHER else maxOf(PLANCHER, ceil(estimation * MARGE_DU_PLAFOND).toLong())

    /**
     * Ce qu'il reste à recevoir, liste par liste : chaque titre compte pour
     * une ligne de chacune.
     *
     * @param lignes les lignes restantes de chaque liste ; `null` si le nombre
     *   de titres n'est pas connu.
     * @return `null` si une liste qui reste a un nombre ou un poids inconnu.
     */
    fun reste(lignes: Map<ListeDuCatalogue, Long?>, poids: PoidsDesListes): Long? {
        var total = 0.0
        for ((liste, nombre) in lignes) {
            if (nombre == 0L) continue
            val moyenne = poids.moyenne(liste)
            if (nombre == null || moyenne == null) return null
            total += nombre * moyenne
        }
        return ceil(total).toLong()
    }
}
