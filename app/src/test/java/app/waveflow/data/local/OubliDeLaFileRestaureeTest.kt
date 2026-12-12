package app.waveflow.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Une file d'écritures restaurée ne part pas (`docs/donnees-personnelles.md`,
 * D21 bis) : la vraie base, ouverte par [WaveFlowDatabase.build], deux fois.
 * Entre les deux, une restauration ramène la base sans la marque, que la
 * sauvegarde n'emporte pas.
 */
@RunWith(RobolectricTestRunner::class)
class OubliDeLaFileRestaureeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val marque: File get() = File(context.noBackupFilesDir, OubliDeLaFileRestauree.MARQUE)

    @Before
    fun setUp() = effacerLaBase()

    @After
    fun tearDown() = effacerLaBase()

    @Test
    fun `une base revenue d'une sauvegarde oublie sa file a l'ouverture`() = runTest {
        mettreDeuxEcrituresEnFile()
        // Restaurée sur une autre installation : la base revient, pas la marque.
        marque.delete()

        val restauree = WaveFlowDatabase.build(context)
        val file = restauree.ecrituresEnAttenteDao().toutes()
        restauree.close()

        assertTrue(file.isEmpty())
        assertTrue(marque.exists())
    }

    @Test
    fun `une base revenue d'une sauvegarde oublie la revision de la file qu'elle tenait`() = runTest {
        val base = WaveFlowDatabase.build(context)
        base.ecrituresEnAttenteDao().retenirLaRevision(RevisionDeLaFileEntity(COMPTE, 5L))
        base.close()
        marque.delete()

        val restauree = WaveFlowDatabase.build(context)
        val revision = restauree.ecrituresEnAttenteDao().revisionDeLaFile(COMPTE)
        restauree.close()

        // Elle disait la file du téléphone sauvegardé (PL36).
        assertNull(revision)
    }

    @Test
    fun `la meme installation garde sa file d'une ouverture a l'autre`() = runTest {
        mettreDeuxEcrituresEnFile()

        val rouverte = WaveFlowDatabase.build(context)
        val file = rouverte.ecrituresEnAttenteDao().toutes()
        rouverte.close()

        assertEquals(listOf("a", "b"), file.map { it.cible })
    }

    @Test
    fun `une marque qui ne se pose pas ferme la file sans fermer la base`() = runTest {
        // Un dossier à la place de la marque : elle ne peut pas se poser.
        marque.mkdirs()
        val base = WaveFlowDatabase.build(context)

        val fermee = base.fileDEcrituresOuverte()
        base.playHistoryDao().record("piste", playedAtMs = 1L)
        val historique = base.playHistoryDao().observeRecent(limit = 10).first()
        // La place libérée, la marque se pose au premier essai suivant.
        marque.delete()
        val rouverte = base.fileDEcrituresOuverte()
        base.close()

        assertFalse(fermee)
        assertEquals(listOf("piste"), historique.map { it.mediaId })
        assertTrue(rouverte)
        assertTrue(marque.isFile)
    }

    private suspend fun mettreDeuxEcrituresEnFile() {
        val base = WaveFlowDatabase.build(context)
        listOf("a", "b").forEach { cible ->
            base.ecrituresEnAttenteDao().inserer(
                EcritureEnAttenteEntity(
                    compte = COMPTE,
                    operationId = "op-$cible",
                    methode = "PUT",
                    chemin = "/api/v2/favorites/track/$cible",
                    corps = null,
                    cible = cible,
                ),
            )
        }
        base.close()
    }

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    private companion object {
        const val COMPTE = "https://musique.example#admin"
    }
}
