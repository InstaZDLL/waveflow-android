package app.waveflow.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ce qui sépare une écoute d'un survol, mesuré sur la position du lecteur.
 *
 * Le lecteur est un faux qui se comporte comme le vrai : sa position avance
 * avec l'horloge de l'ordonnanceur, à sa vitesse, tant qu'il joue, et ne bouge
 * pas sinon. Le compteur, lui, n'apprend la lecture, la pause ou le saut que
 * quand on le lui **annonce** — et l'annonce peut venir en retard, comme sur
 * une boucle principale encombrée : c'est l'écart que mesurer la position
 * referme (#102).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListeningCounterTest {

    private val comptees = mutableListOf<String>()

    /** Un lecteur dont la position avance avec l'horloge de test. */
    private class Lecteur(private val maintenant: () -> Long) {
        private var joue = false
        private var base = 0L
        private var depuis = 0L

        /** La vitesse ; la changer ne déplace pas la position déjà atteinte. */
        var vitesse = 1f
            set(nouvelle) {
                base = positionMs
                depuis = maintenant()
                field = nouvelle
            }

        val positionMs: Long
            get() = if (joue) base + ((maintenant() - depuis) * vitesse).toLong() else base

        fun jouer(oui: Boolean) {
            base = positionMs
            depuis = maintenant()
            joue = oui
        }

        fun allerA(ms: Long) {
            base = ms
            depuis = maintenant()
        }
    }

    private lateinit var lecteur: Lecteur

    private fun TestScope.compteur(): ListeningCounter {
        lecteur = Lecteur { testScheduler.currentTime }
        return ListeningCounter(
            scope = this,
            thresholdMs = SEUIL,
            positionMs = { lecteur.positionMs },
            speed = { lecteur.vitesse },
            onListened = { comptees += it },
        )
    }

    /** Le lecteur joue, et le compteur l'apprend aussitôt. */
    private fun ListeningCounter.jouer(oui: Boolean = true) {
        lecteur.jouer(oui)
        playingChanged(oui)
    }

    @Test
    fun `une piste jouee jusqu'au seuil est comptee`() = runTest {
        // À vitesse normale, vingt secondes du morceau en font vingt entendues.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL - 1)
        assertEquals(emptyList<String>(), comptees)

        advanceTimeBy(2)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `une piste seulement preparee n'est jamais comptee`() = runTest {
        // Android Auto prépare une file sans la lancer ; l'hôte peut aussi
        // charger une piste et attendre. Rien n'a été entendu.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        advanceTimeBy(SEUIL * 10)

        assertEquals(emptyList<String>(), comptees)
    }

    @Test
    fun `une pause avant le seuil suspend le compte`() = runTest {
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL / 2)
        compteur.jouer(false)
        // Le temps continue de passer, mais plus rien ne joue.
        advanceTimeBy(SEUIL * 10)

        assertEquals(emptyList<String>(), comptees)
    }

    @Test
    fun `reprendre ne redemande que le temps qui restait`() = runTest {
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL - 5_000)
        compteur.jouer(false)
        advanceTimeBy(SEUIL * 10)
        compteur.jouer()

        // Quatre secondes de plus : il en manque encore une.
        advanceTimeBy(4_000)
        assertEquals(emptyList<String>(), comptees)

        advanceTimeBy(1_001)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `changer de piste remet le compte a zero`() = runTest {
        // Sans cette remise à zéro, dix-neuf secondes sur un titre plus une
        // seconde sur le suivant compteraient le suivant.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL - 1_000)
        val fin = lecteur.positionMs
        lecteur.allerA(0L)
        compteur.jumped(fin, 0L)
        compteur.trackChanged("local:2", 0L)
        advanceTimeBy(2_000)

        assertEquals(emptyList<String>(), comptees)
    }

    @Test
    fun `enchainer les pistes ne compte que celle ou l'on s'arrete`() = runTest {
        val compteur = compteur()
        compteur.jouer()

        // On parcourt un album : chaque titre est quitté avant le seuil.
        repeat(5) { index ->
            compteur.trackChanged("local:$index", 0L)
            advanceTimeBy(2_000)
            val ici = lecteur.positionMs
            lecteur.allerA(0L)
            compteur.jumped(ici, 0L)
        }
        compteur.trackChanged("local:reste", 0L)
        advanceTimeBy(SEUIL + 1)

        assertEquals(listOf("local:reste"), comptees)
    }

    @Test
    fun `revenir en arriere dans une piste ne la compte pas deux fois`() = runTest {
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL + 1)
        // Retour au début, et on laisse tourner : l'écoute est déjà comptée.
        val ici = lecteur.positionMs
        lecteur.allerA(0L)
        compteur.jumped(ici, 0L)
        advanceTimeBy(SEUIL * 10)

        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `avancer dans le morceau n'est pas l'avoir ecoute`() = runTest {
        // Cinq secondes jouées, un saut d'une minute, dix secondes encore :
        // quinze secondes entendues, pas soixante-quinze.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(5_000)
        lecteur.allerA(65_000L)
        compteur.jumped(5_000L, 65_000L)
        advanceTimeBy(10_000)
        compteur.jouer(false)
        assertEquals(emptyList<String>(), comptees)

        compteur.jouer()
        advanceTimeBy(5_001)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `une lecture annoncee en retard ne perd pas les secondes deja jouees`() = runTest {
        // #102, démarrage à froid : la boucle retenue trois secondes annonce la
        // lecture en retard. Vingt-deux secondes jouées, puis la pause : le
        // temps mesuré entre les annonces n'en voyait que dix-neuf.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        lecteur.jouer(true)
        advanceTimeBy(3_000)
        compteur.playingChanged(true)
        advanceTimeBy(19_000)
        compteur.jouer(false)
        runCurrent()

        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `un enchainement annonce en retard ne compte pas une piste courte`() = runTest {
        // #102 : une piste de quinze secondes s'achève, la suivante commence,
        // et l'enchaînement n'est annoncé que six secondes plus tard. La piste
        // quittée a été parcourue quinze secondes, pas vingt et une.
        val compteur = compteur()

        compteur.trackChanged("local:court", 0L)
        compteur.jouer()
        advanceTimeBy(15_000)
        lecteur.allerA(0L)
        advanceTimeBy(6_000)
        compteur.jumped(15_000L, 0L)
        compteur.trackChanged("local:2", 0L)
        runCurrent()

        assertEquals(emptyList<String>(), comptees)
    }

    @Test
    fun `a double vitesse, vingt secondes du morceau s'entendent en dix`() = runTest {
        val compteur = compteur()
        lecteur.vitesse = 2f

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(9_999)
        assertEquals(emptyList<String>(), comptees)

        advanceTimeBy(2)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `a demi-vitesse, vingt secondes du morceau s'entendent en quarante`() = runTest {
        // Vingt secondes entendues n'en font que dix du morceau.
        val compteur = compteur()
        lecteur.vitesse = 0.5f

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(39_999)
        assertEquals(emptyList<String>(), comptees)

        advanceTimeBy(2)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `changer de vitesse en pleine lecture recale le reveil`() = runTest {
        // Une seconde à ×1, puis ×2 : le seuil tombe neuf secondes et demie
        // plus tard, pas dix-neuf.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(1_000)
        lecteur.vitesse = 2f
        compteur.speedChanged()
        advanceTimeBy(9_499)
        assertEquals(emptyList<String>(), comptees)

        advanceTimeBy(2)
        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `quitter une piste apres le seuil la compte meme avant le minuteur`() = runTest {
        // #99 : le changement de piste, traité deux secondes après le seuil,
        // passe devant le minuteur. La boucle a deux secondes de retard sur le
        // lecteur : l'horloge du test n'est pas au seuil, mais l'ancienne
        // position que porte le saut dit où la piste s'est arrêtée, au-delà.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL - 1_000)
        compteur.jumped(SEUIL + 1_000, 0L)
        compteur.trackChanged("local:2", 0L)
        runCurrent()

        assertEquals(listOf("local:1"), comptees)
    }

    @Test
    fun `une pause traitee apres le seuil compte la piste une seule fois`() = runTest {
        // Même retard, par la pause : le lecteur est au-delà du seuil quand la
        // boucle la traite. La reprise qui suit ne compte pas la piste une
        // seconde fois.
        val compteur = compteur()

        compteur.trackChanged("local:1", 0L)
        compteur.jouer()
        advanceTimeBy(SEUIL - 1_000)
        lecteur.allerA(SEUIL + 1_000)
        compteur.jouer(false)
        compteur.jouer()
        advanceTimeBy(SEUIL * 10)

        assertEquals(listOf("local:1"), comptees)
    }

    private companion object {
        const val SEUIL = 20_000L
    }
}
