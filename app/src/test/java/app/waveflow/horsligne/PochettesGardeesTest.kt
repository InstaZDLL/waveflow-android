package app.waveflow.horsligne

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
internal class PochettesGardeesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val pochettes = PochettesGardees(context)

    @Test
    fun `ce que le disque refuse d'effacer compte encore`() {
        pochettes.ranger("alice", "voulue", ByteArray(100))
        pochettes.ranger("alice", "orpheline", ByteArray(50))
        // Un dossier plein ne s'efface pas : le refus est le même partout.
        val tenace = File(pochettes.fichier("alice", "voulue")!!.parentFile, "tenace")
        assertTrue(tenace.mkdirs())
        File(tenace, "reste").writeBytes(ByteArray(30))

        pochettes.nettoyer(listOf("alice" to "voulue"))

        assertEquals(130L, pochettes.octetsPris)
    }
}
