package app.waveflow.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import java.io.FileNotFoundException
import java.io.IOException

/**
 * D'où viennent les octets d'une piste : sa copie gardée, le cache de lecture,
 * ou le serveur sans passer par le cache.
 *
 * L'aiguillage se décide à l'ouverture, sur le marqueur même que le résolveur
 * relira : aucun état partagé ne s'intercale entre les deux.
 *
 * - **Une copie gardée** ne se lit que dans son magasin, sans rien derrière :
 *   elle ne demande jamais ni ticket ni octet (HO25 de `docs/hors-ligne.md`).
 * - **Un segment** — un flux demandé à partir d'un instant, `offset_ms` — n'est
 *   pas le morceau : ses octets ne commencent pas là où commencent ceux du
 *   morceau. Or le cache est posé **avant** le résolveur. Un segment qui s'y
 *   présenterait se verrait servir le morceau déjà en cache, depuis 0:00,
 *   pendant que l'écran afficherait l'instant demandé ; ou il y rangerait son
 *   reste sous un nom qui n'est pas le sien. Il va donc droit au résolveur, ni
 *   lu ni écrit. Voir `docs/deplacement-dans-un-transcodage.md`, R11.
 * - **Une piste sans compte**, entrée en file sans session ouverte, n'a pas de
 *   nom sous lequel se ranger : elle va droit au résolveur aussi.
 *
 * Aucune ne s'ouvre quand la session est celle d'un **autre compte** que celui
 * du marqueur (HO35). Sans session ouverte, ce qui est déjà sur le téléphone se
 * lit encore : la piste en cours finit.
 *
 * @param compteOuvert le compte de la session, haché ; `null` sans session.
 */
internal class AiguillageDesPistes(
    private val copie: DataSource,
    private val cached: DataSource,
    private val direct: DataSource,
    private val compteOuvert: () -> String?,
) : DataSource {

    private var ouverte: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        copie.addTransferListener(transferListener)
        cached.addTransferListener(transferListener)
        direct.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = sourceDe(dataSpec.uri)
        ouverte = source
        return source.open(dataSpec)
    }

    private fun sourceDe(uri: Uri): DataSource {
        // Ce qui n'est pas une piste du serveur garde le cache.
        if (trackIdOfRemoteUri(uri) == null) return cached
        val compte = compteOfRemoteUri(uri)
        val ouvert = compteOuvert()
        if (compte != null && ouvert != null && compte != ouvert) throw PisteDUnAutreCompte()
        return when {
            copieOfRemoteUri(uri) != null -> copie
            compte == null || streamOffsetOfRemoteUri(uri) > 0L -> direct
            else -> cached
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(ouverte) { "lecture d'une source fermée" }.read(buffer, offset, length)

    override fun getUri(): Uri? = ouverte?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = ouverte?.responseHeaders.orEmpty()

    override fun close() {
        try {
            ouverte?.close()
        } finally {
            ouverte = null
        }
    }
}

/**
 * Lit une copie gardée dans le cache de Media3, sans réseau derrière.
 *
 * @param octets le magasin du moteur hors ligne, demandé à chaque ouverture : il
 *   n'existe pas tant que le contrôle du démarrage n'est pas fini.
 */
internal class SourceDesCopies(private val octets: () -> Cache?) : DataSource {

    private val ecouteurs = mutableListOf<TransferListener>()
    private var ouverte: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        ecouteurs += transferListener
    }

    override fun open(dataSpec: DataSpec): Long = enCopieIllisible {
        val cache = octets() ?: throw IOException("Musique gardée non ouverte")
        val source = CacheDataSource.Factory().setCache(cache).setCacheWriteDataSinkFactory(null).createDataSource()
        ecouteurs.forEach(source::addTransferListener)
        ouverte = source
        source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = enCopieIllisible {
        checkNotNull(ouverte) { "lecture d'une source fermée" }.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = ouverte?.uri

    override fun close() {
        try {
            ouverte?.close()
        } finally {
            ouverte = null
        }
    }

    /** Un saut au-delà de la fin n'accuse pas la copie : Media3 le reconnaît à sa cause. */
    private inline fun <T> enCopieIllisible(lecture: () -> T): T = try {
        lecture()
    } catch (panne: IOException) {
        if (DataSourceException.isCausedByPositionOutOfRange(panne)) throw panne
        throw CopieIllisible(panne)
    }
}

/**
 * Une copie gardée ne se lit pas : retirée, incomplète, ou le disque refuse.
 *
 * Une [FileNotFoundException] parce que Media3 ne la retente pas : relire les
 * mêmes octets n'y changerait rien, et la piste repasse au serveur aussitôt.
 */
internal class CopieIllisible(panne: IOException) : FileNotFoundException("Copie gardée illisible") {
    init {
        val _ = initCause(panne)
    }
}

/** La session est celle d'un autre compte que la piste. Pas retentée, comme [CopieIllisible]. */
internal class PisteDUnAutreCompte : FileNotFoundException("Piste d'un autre compte")
