package app.waveflow.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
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

    private fun echec(numero: Int, depuisMs: Long, erreur: IOException = panne, octets: Long = 0L) = LoadErrorInfo(
        LoadEventInfo.Builder(0L, DataSpec(Uri.parse("waveflow://track/t")), 0L)
            .setLoadDurationMs(depuisMs)
            .setBytesLoaded(octets)
            .build(),
        MediaLoadData(C.DATA_TYPE_MEDIA),
        erreur,
        numero,
    ).also(patience::getRetryDelayMsFor)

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
    fun `un refus du serveur garde ses propres delais`() {
        val _ = echec(1, 20_000L, IOException("refus", ServerException.Rejected("Trop de demandes.", 429)))

        assertEquals(3, tolerance)
    }

    @Test
    fun `un nouveau chargement repart de zero`() {
        val _ = echec(1, 14_000L)
        assertEquals(0, tolerance)

        val _ = echec(1, 100L)
        assertEquals(3, tolerance)
    }
}
