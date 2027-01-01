package app.waveflow.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import app.waveflow.data.remote.ServerException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/** Un réseau qui se tait ne fait pas attendre quatre fois son délai (HO28 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
class PatienceDUnePisteTest {

    private val media3 = DefaultLoadErrorHandlingPolicy()
    private val patience = PatienceDUnePiste(media3)
    private val tolerance get() = patience.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)

    private val panne = IOException("ticket", ServerException.Unreachable("muet"))

    private val source = SourceEcoutee()
    private var dejaRendus = 0L

    /**
     * Un échec du chargement. [octets] est ce que le réseau lui a rendu en tout,
     * [duCache] ce qu'il a lu sur le disque : Media3 compte les deux ensemble.
     */
    private fun echec(
        numero: Int,
        depuisMs: Long,
        erreur: IOException = panne,
        octets: Long = 0L,
        duCache: Long = 0L,
        patience: PatienceDUnePiste = this.patience,
    ): LoadErrorInfo {
        if (source.ecouteur == null) {
            val _ = patience.ecouter { source }.createDataSource()
        }
        if (numero == 1) dejaRendus = 0L
        source.rendre(octets - dejaRendus, duReseau = true)
        source.rendre(duCache, duReseau = false)
        dejaRendus = octets
        return LoadErrorInfo(
            LoadEventInfo.Builder(0L, SPEC, 0L)
                .setLoadDurationMs(depuisMs)
                .setBytesLoaded(octets + duCache)
                .build(),
            MediaLoadData(C.DATA_TYPE_MEDIA),
            erreur,
            numero,
        ).also(patience::getRetryDelayMsFor)
    }

    private class SourceEcoutee : DataSource {
        var ecouteur: TransferListener? = null

        fun rendre(octets: Long, duReseau: Boolean) {
            if (octets > 0L) ecouteur!!.onBytesTransferred(this, SPEC, duReseau, octets.toInt())
        }

        override fun addTransferListener(transferListener: TransferListener) {
            ecouteur = transferListener
        }

        override fun open(dataSpec: DataSpec) = 0L
        override fun read(buffer: ByteArray, offset: Int, length: Int) = C.RESULT_END_OF_INPUT
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }

    private companion object {
        val SPEC = DataSpec(Uri.parse("waveflow://track/t"))
    }

    @Test
    fun `des echecs immediats gardent les relances de Media3`() {
        listOf(100L, 200L, 1_300L).forEachIndexed { rang, duree -> val _ = echec(rang + 1, duree) }

        assertEquals(DefaultLoadErrorHandlingPolicy.DEFAULT_MIN_LOADABLE_RETRY_COUNT, tolerance)
    }

    @Test
    fun `passe dix secondes sans rien, l'echec suivant suffit`() {
        val _ = echec(1, 7_000L)
        assertEquals(3, tolerance)

        val _ = echec(2, 14_000L)
        assertEquals(0, tolerance)
    }

    @Test
    fun `une panne de reseau n'est jamais definitive`() {
        listOf(7_000L, 14_000L, 22_000L, 31_000L, 41_000L, 52_000L).forEachIndexed { rang, duree ->
            val echec = echec(rang + 1, duree)
            assertEquals(media3.getRetryDelayMsFor(echec), patience.getRetryDelayMsFor(echec))
        }
    }

    @Test
    fun `le temps passe a recevoir n'est pas de l'attente`() {
        val _ = echec(1, 60_000L, octets = 1_000_000L)
        assertEquals(3, tolerance)

        val _ = echec(2, 67_000L, octets = 1_000_000L)
        assertEquals(3, tolerance)

        val _ = echec(3, 75_000L, octets = 1_000_000L)
        assertEquals(0, tolerance)
    }

    @Test
    fun `une coupure apres un progres repart de zero, quel que soit le compte de Media3`() {
        val _ = echec(1, 60_000L, octets = 1_000_000L)

        // Reprise, puis deux minutes d'écoute : le compte est remis à un, pas à zéro.
        val _ = echec(2, 180_000L, octets = 5_000_000L)
        assertEquals(3, tolerance)

        val _ = echec(3, 191_000L, octets = 5_000_000L)
        assertEquals(0, tolerance)
    }

    @Test
    fun `ce que chaque essai relit du cache n'est pas une reponse`() {
        val _ = echec(1, 7_000L, duCache = 1_000L)
        assertEquals(3, tolerance)

        val _ = echec(2, 14_000L, duCache = 2_000L)
        assertEquals(3, tolerance)

        val _ = echec(3, 22_000L, duCache = 3_000L)
        assertEquals(0, tolerance)
    }

    @Test
    fun `le long delai demande par un refus n'est pas de l'attente`() {
        val longue = PatienceDUnePiste(
            object : DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo) = 12_000L
            },
        )
        val refus = IOException("refus", ServerException.Rejected("Trop de demandes.", 429))

        val _ = echec(1, 1_000L, refus, patience = longue)
        val _ = echec(2, 14_000L, patience = longue)

        assertEquals(3, longue.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))
    }

    @Test
    fun `une panne que la politique commune juge definitive le reste`() {
        val definitive = PatienceDUnePiste(
            object : DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo) = C.TIME_UNSET
            },
        )

        val echec = echec(1, 14_000L, patience = definitive)

        assertEquals(C.TIME_UNSET, definitive.getRetryDelayMsFor(echec))
    }

    @Test
    fun `un premier ticket rate ne pese pas sur la suite`() {
        val _ = echec(1, 7_000L)

        val _ = echec(2, 180_000L, octets = 5_000_000L)
        assertEquals(3, tolerance)
    }

    @Test
    fun `un refus du serveur garde ses propres delais`() {
        val refus = IOException("refus", ServerException.Rejected("Trop de demandes.", 429))
        val _ = echec(1, 20_000L, refus)
        assertEquals(3, tolerance)

        // Le délai qu'il a demandé n'est pas du silence.
        val _ = echec(2, 27_000L)
        assertEquals(3, tolerance)
    }

    @Test
    fun `ce qu'un chargement a recu ne compte pas pour le suivant`() {
        // Autant d'octets que le précédent : un progrès, pour celui-ci.
        val _ = echec(1, 60_000L, octets = 1_000_000L)
        val _ = echec(1, 20_000L, octets = 1_000_000L)
        assertEquals(3, tolerance)
        val _ = echec(2, 31_000L, octets = 1_000_000L)
        assertEquals(0, tolerance)

        // Et aucun octet n'en est pas un.
        val _ = echec(1, 14_000L)
        assertEquals(0, tolerance)
    }

    @Test
    fun `un nouveau chargement repart de zero`() {
        val _ = echec(1, 14_000L)
        assertEquals(0, tolerance)

        val _ = echec(1, 100L)
        assertEquals(3, tolerance)
    }
}
