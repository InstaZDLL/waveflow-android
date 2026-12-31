package app.waveflow.playback

import app.waveflow.data.remote.compteHache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que le lecteur sait des copies gardées quand une file se pose (HO25 de `docs/hors-ligne.md`). */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CopiesDuLecteurTest {

    private val relue = MutableStateFlow(true)
    private val session = MutableStateFlow<String?>(ALICE)
    private val parCompte = mapOf(
        ALICE to MutableSharedFlow<Map<String, String>>(replay = 1),
        BOB to MutableSharedFlow(replay = 1),
    )

    /** Ce que dit la session à l'instant : elle change avant que ses flux ne le disent. */
    private var ouvert: String? = ALICE

    private fun TestScope.copies(portee: CoroutineScope = backgroundScope) = CopiesDuLecteur(
        sessionRelue = relue,
        sessions = session,
        compteOuvert = { ouvert },
        copiesDe = parCompte::getValue,
        portee = portee,
    ).also { backgroundScope.launch { it.tourner() } }

    @Test
    fun `une file posee avant la fin du controle l'attend, puis prend ses copies`() = runTest {
        val copies = copies()
        val file = copies.aLEntree()
        runCurrent()
        assertFalse("rien n'est bloqué, rien n'est inventé", file.isDone)

        parCompte.getValue(ALICE).emit(mapOf("a" to "copie-a"))
        runCurrent()

        assertEquals(CopiesGardees(compteHache(ALICE), mapOf("a" to "copie-a")), file.get())
        assertTrue("ensuite, aussitôt", copies.aLEntree().isDone)
    }

    @Test
    fun `un controle trop long laisse la file partir depuis le serveur, sous son compte`() = runTest {
        val file = copies().aLEntree()

        advanceTimeBy(3_001L)

        assertEquals(CopiesGardees(compteHache(ALICE)), file.get())
    }

    @Test
    fun `les copies d'un compte ne se donnent jamais sous un autre`() = runTest {
        val copies = copies()
        parCompte.getValue(ALICE).emit(mapOf("a" to "copie-a"))
        runCurrent()

        ouvert = BOB
        assertEquals(CopiesGardees(compteHache(BOB)), copies.aPresent())
        val file = copies.aLEntree()
        assertFalse("celles de bob ne sont pas encore connues", file.isDone)

        session.value = BOB
        parCompte.getValue(BOB).emit(mapOf("a" to "copie-de-bob"))
        runCurrent()
        assertEquals(CopiesGardees(compteHache(BOB), mapOf("a" to "copie-de-bob")), file.get())
    }

    @Test
    fun `sans session, aucune attente et aucune copie`() = runTest {
        ouvert = null
        session.value = null
        val copies = copies()
        runCurrent()

        assertEquals(CopiesGardees(compte = null), copies.aLEntree().get())
    }

    @Test
    fun `une session pas encore relue n'est pas une session fermee`() = runTest {
        relue.value = false
        ouvert = null
        session.value = null
        val copies = copies()
        runCurrent()

        assertEquals("inconnues, pas absentes", null, copies.copies.value)
        val file = copies.aLEntree()
        advanceTimeBy(10_000L)
        assertFalse("sans compte, la file ne prendrait jamais ses copies", file.isDone)

        ouvert = ALICE
        session.value = ALICE
        parCompte.getValue(ALICE).emit(mapOf("a" to "copie-a"))
        relue.value = true
        runCurrent()
        assertEquals(CopiesGardees(compteHache(ALICE), mapOf("a" to "copie-a")), file.get())
    }

    @Test
    fun `un service detruit ne laisse pas la file en suspens`() = runTest {
        val portee = CoroutineScope(coroutineContext + Job())
        portee.cancel()

        val file = copies(portee).aLEntree()
        runCurrent()

        assertTrue(file.isDone)
    }

    private companion object {
        const val ALICE = "https://musique.test#alice"
        const val BOB = "https://musique.test#bob"
    }
}
