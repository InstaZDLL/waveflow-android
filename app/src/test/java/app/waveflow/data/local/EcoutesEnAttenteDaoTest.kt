package app.waveflow.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Les bornes de la file des écoutes (`docs/ecoutes-vers-le-serveur.md`, N7 et N9). */
@RunWith(RobolectricTestRunner::class)
class EcoutesEnAttenteDaoTest {

    private lateinit var database: WaveFlowDatabase
    private lateinit var dao: EcoutesEnAttenteDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            WaveFlowDatabase::class.java,
        ).build()
        dao = database.ecoutesEnAttenteDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun ecoute(n: Int) =
        EcouteEnAttenteEntity(operationId = "op-$n", compte = "compte", trackId = "piste-$n", playedAtMs = n.toLong())

    @Test
    fun `une file pleine fait sortir la plus ancienne`() = runTest {
        (1..4).forEach { dao.ajouter(ecoute(it), plafond = 3) }

        assertEquals(listOf("op-2", "op-3", "op-4"), dao.toutes().map { it.operationId })
    }

    @Test
    fun `une file sous son plafond garde tout`() = runTest {
        (1..3).forEach { dao.ajouter(ecoute(it), plafond = 3) }

        assertEquals(3, dao.toutes().size)
    }

    @Test
    fun `la premiere ecoute d'un compte est la plus ancienne de ce compte`() = runTest {
        dao.ajouter(ecoute(1).copy(compte = "autre"), plafond = 10)
        dao.ajouter(ecoute(2), plafond = 10)
        dao.ajouter(ecoute(3), plafond = 10)

        assertEquals("op-2", dao.premiere("compte")?.operationId)
    }

    @Test
    fun `l'ecoute qui atteint le plafond d'essais est abandonnee`() = runTest {
        dao.ajouter(ecoute(1), plafond = 10)
        val id = dao.toutes().single().id

        assertFalse(dao.compterUnEchec(id, plafond = 2))
        assertEquals(1, dao.toutes().single().essais)
        assertTrue(dao.compterUnEchec(id, plafond = 2))
        assertEquals(emptyList<EcouteEnAttenteEntity>(), dao.toutes())
    }
}
