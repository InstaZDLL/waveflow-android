package app.waveflow.playback

import app.waveflow.model.RadioStation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les stations du compte ouvert telles que la voiture et la voix les lisent
 * (`docs/radios.md`, D20) : une lecture ne vaut que pour le compte qui l'a
 * faite. Sous Robolectric : un échec se journalise par `android.util.Log`.
 */
@RunWith(RobolectricTestRunner::class)
class RadiosDuServeurTest {

    private var compte: String? = ALICE

    /** Les lectures en attente de leur réponse, dans l'ordre où elles sont parties. */
    private val enAttente = ArrayDeque<CompletableDeferred<Pair<String, List<RadioStation>>>>()

    // `Unconfined` : chaque lecture part et reprend dans le fil du test, sans
    // ordonnanceur à faire avancer.
    private val radios = RadiosDuServeur(
        compteOuvert = { compte },
        lire = { CompletableDeferred<Pair<String, List<RadioStation>>>().also(enAttente::addLast).await() },
        portee = CoroutineScope(Dispatchers.Unconfined),
    )

    @Test
    fun `une lecture finie sous un autre compte est refaite pour le compte ouvert`() {
        val futur = radios.relire()
        compte = BOB

        enAttente.removeFirst().complete(ALICE to listOf(DU_PREMIER))

        assertFalse("les stations du compte fermé ne se rendent pas", futur.isDone)
        enAttente.removeFirst().complete(BOB to listOf(DU_SECOND))
        assertEquals(RadiosDuServeur.Lecture.Stations(listOf(DU_SECOND)), futur.get())
        assertEquals(listOf(DU_SECOND), radios.dejaLues())
    }

    @Test
    fun `une reponse d'un autre compte n'est pas rangee sous le compte rouvert`() {
        // Alice, puis Bob le temps de l'appel, puis Alice de nouveau : la
        // réponse vient de Bob, et la garde sur le compte ouvert ne le voit pas.
        val futur = radios.relire()

        enAttente.removeFirst().complete(BOB to listOf(DU_SECOND))

        assertFalse("les stations de Bob ne se rendent pas à Alice", futur.isDone)
        assertEquals(null, radios.dejaLues())
        enAttente.removeFirst().complete(ALICE to listOf(DU_PREMIER))
        assertEquals(RadiosDuServeur.Lecture.Stations(listOf(DU_PREMIER)), futur.get())
    }

    @Test
    fun `une lecture qui leve autre chose qu'un refus du serveur echoue sans tomber`() {
        // Une réponse indécodable, par exemple : elle ne sort pas de la portée.
        val enPanne = RadiosDuServeur(
            compteOuvert = { compte },
            lire = { error("réponse indécodable") },
            portee = CoroutineScope(Dispatchers.Unconfined),
        )

        assertEquals(RadiosDuServeur.Lecture.Echec(RadiosDuServeur.Raison.Refus), enPanne.relire().get())
    }

    private companion object {
        const val ALICE = "alice@serveur"
        const val BOB = "bob@serveur"
        val DU_PREMIER = RadioStation("1", "Du premier compte", "http://radio.example/1", artworkUri = null)
        val DU_SECOND = RadioStation("2", "Du second compte", "http://radio.example/2", artworkUri = null)
    }
}
