package app.waveflow.data.remote

import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Ce que coûte le réseau du moment. */
enum class Liaison {
    /** Aucun réseau que l'application puisse utiliser. */
    ABSENTE,

    /** Un réseau facturé au volume, ou dont on ne sait pas s'il l'est. */
    FACTUREE,

    /** Un réseau non facturé (`NET_CAPABILITY_NOT_METERED`). */
    LIBRE,
}

/**
 * Le réseau du moment. [reseau] le désigne : d'un Wi-Fi à un autre, la
 * [liaison] est la même, mais pas le réseau, et une panne s'y retente (C7 de
 * `docs/bibliotheque-unifiee.md`).
 */
data class EtatDeLiaison(val liaison: Liaison, val reseau: Long? = null)

/** Les octets reçus sur un réseau facturé, d'une requête à l'autre. */
internal class Transfert {
    private val octets = AtomicLong()

    /** Le total, compressé, corps des réponses seulement (U14). */
    val factures: Long get() = octets.get()

    fun ajouter(recus: Long) {
        val _ = octets.addAndGet(recus)
    }
}

/** Pourquoi une requête a été coupée par sa propre mesure. */
internal enum class Coupure { BUDGET, RESEAU_FACTURE }

/**
 * Mesure une requête du catalogue, et la coupe s'il le faut.
 *
 * Posée en intercepteur **réseau**, elle voit les corps avant qu'OkHttp ne les
 * décompresse : ses octets sont ceux du forfait (U14).
 *
 * @param transfert reçoit les octets arrivés pendant que le réseau est facturé.
 * @param liaison le réseau du moment, relu à chaque lecture : il peut changer
 *   au milieu d'une réponse.
 * @param budget le plus que [transfert] puisse atteindre (Q14) ; la requête se
 *   coupe à l'octet qui le passe. `null` : rien ne la coupe.
 * @param sansFacture coupe la requête dès que le réseau devient facturé : un
 *   relevé sans accord n'y continue pas (U14).
 */
internal class MesureDeRequete(
    private val transfert: Transfert,
    private val liaison: () -> Liaison,
    private val budget: Long? = null,
    private val sansFacture: Boolean = false,
) : Interceptor {

    /** Les octets reçus par cette requête, compressés, sur tout réseau. */
    @Volatile
    var recus: Long = 0
        private set

    /** Pourquoi elle s'est coupée ; `null` si elle ne l'a pas fait. */
    @Volatile
    var coupure: Coupure? = null
        private set

    override fun intercept(chain: Interceptor.Chain): Response {
        verifierLeReseau(chain.call())
        val reponse = chain.proceed(chain.request())
        return reponse.newBuilder().body(CorpsMesure(reponse.body, chain.call())).build()
    }

    private fun verifierLeReseau(appel: Call) {
        if (sansFacture && liaison() == Liaison.FACTUREE) couper(Coupure.RESEAU_FACTURE, appel)
    }

    /**
     * Annule l'appel, et ne fait pas que refermer sa réponse : OkHttp lirait
     * sinon la suite un moment, sans nous, pour garder la connexion.
     */
    private fun couper(raison: Coupure, appel: Call): Nothing {
        coupure = raison
        appel.cancel()
        throw IOException("Lecture du catalogue coupée")
    }

    private inner class CorpsMesure(private val corps: ResponseBody, private val appel: Call) : ResponseBody() {

        private val mesuree: BufferedSource by lazy { Lecture(corps.source(), appel).buffer() }

        override fun contentType(): MediaType? = corps.contentType()

        override fun contentLength(): Long = corps.contentLength()

        override fun source(): BufferedSource = mesuree
    }

    private inner class Lecture(source: Source, private val appel: Call) : ForwardingSource(source) {

        override fun read(sink: Buffer, byteCount: Long): Long {
            verifierLeReseau(appel)
            // Un octet de plus que le budget suffit à savoir qu'il est passé :
            // une réponse qui s'arrête juste dessus est entière.
            val permis = budget?.let { minOf(byteCount, it - transfert.factures + 1).coerceAtLeast(1) } ?: byteCount
            val lus = super.read(sink, permis)
            if (lus > 0) {
                recus += lus
                if (liaison() == Liaison.FACTUREE) transfert.ajouter(lus)
                if (budget != null && transfert.factures > budget) couper(Coupure.BUDGET, appel)
            }
            return lus
        }
    }
}
