package app.waveflow.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Quand part le signal « en cours d'écoute » (`docs/ecoutes-vers-le-serveur.md`,
 * N14, N17 et N18), sur un envoi qui ne répond jamais : seul compte ce que le
 * signal lance et annule. La vraie chaîne est éprouvée dans
 * `PlaybackServiceEcoutesTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignalEnCoursTest {

    /** Ce qui arrive aux envois, dans l'ordre. */
    private val journal = mutableListOf<String>()

    @Test
    fun `une piste qui commence annule le signal de la precedente avant de lancer le sien`() = runTest {
        val signal = signal()

        signal.pisteCommencee("remote:a", COMPTE, enLecture = true)
        runCurrent()
        signal.pisteCommencee("remote:b", COMPTE, enLecture = true)
        advanceTimeBy(ANNULATION_MS + 1)
        runCurrent()

        // L'annulation de a prend du temps (voir [signal]) : b l'attend.
        assertEquals(listOf("début remote:a", "fin remote:a", "début remote:b"), journal)
    }

    @Test
    fun `trois pistes de suite attendent l'annulation de la premiere`() = runTest {
        val signal = signal()

        signal.pisteCommencee("remote:a", COMPTE, enLecture = true)
        runCurrent()
        // b attend la fin de l'annulation de a, puis c annule b pendant cette
        // attente : b finit aussitôt, sans rien envoyer, mais a tourne encore.
        signal.pisteCommencee("remote:b", COMPTE, enLecture = true)
        runCurrent()
        signal.pisteCommencee("remote:c", COMPTE, enLecture = true)
        runCurrent()
        advanceTimeBy(ANNULATION_MS + 1)
        runCurrent()

        assertEquals(listOf("début remote:a", "fin remote:a", "début remote:c"), journal)
    }

    @Test
    fun `une piste sautee avant d'avoir joue n'est pas signalee`() = runTest {
        val signal = signal()

        signal.pisteCommencee("remote:a", COMPTE, enLecture = false)
        // Le temps d'un envoi : lancé à tort, celui de a partirait ici.
        runCurrent()
        signal.pisteCommencee("remote:b", COMPTE, enLecture = false)
        signal.lectureChangee(enLecture = true)
        runCurrent()

        assertEquals(listOf("début remote:b"), journal)
    }

    @Test
    fun `la reprise apres une pause ne signale pas de nouveau la piste`() = runTest {
        // N17 : seul un changement de piste signale.
        val signal = signal()

        signal.pisteCommencee("remote:a", COMPTE, enLecture = true)
        runCurrent()
        signal.lectureChangee(enLecture = false)
        signal.lectureChangee(enLecture = true)
        // Le temps qu'un second envoi, lancé à tort, attende l'annulation du premier.
        advanceTimeBy(ANNULATION_MS + 1)
        runCurrent()

        assertEquals(listOf("début remote:a"), journal)
    }

    /**
     * Un envoi qui ne répond jamais, et dont l'annulation prend
     * [ANNULATION_MS], comme une connexion qui se ferme : sans l'attendre, le
     * signal suivant partirait avant qu'elle ne soit faite.
     */
    private fun TestScope.signal() = SignalEnCours(scope = backgroundScope) { mediaId, _ ->
        journal += "début $mediaId"
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { delay(ANNULATION_MS) }
            journal += "fin $mediaId"
        }
    }

    private companion object {
        const val COMPTE = "https://musique.test#alice"

        /** Le temps que prend l'annulation d'un envoi : voir [signal]. */
        const val ANNULATION_MS = 1L
    }
}
