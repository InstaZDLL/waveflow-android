package app.waveflow.suggestion

import app.waveflow.data.PlayHistoryEntry
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.suggestion.SorteDeSuggestion.DansLEsprit
import app.waveflow.suggestion.SorteDeSuggestion.JamaisEcoutee
import app.waveflow.suggestion.SorteDeSuggestion.Oubliee
import app.waveflow.testing.FauxServeurDeSuggestion
import app.waveflow.testing.SERVEUR_DE_TEST
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La suggestion du jour tirée du serveur, sur un faux serveur : S18 à S23 de
 * `docs/suggestion-du-jour.md`.
 *
 * Plusieurs tests tirent sur vingt jours de suite : le rang tiré change avec le
 * jour (S3), et une piste qui ne devait pas être candidate finit par sortir.
 * Un seul jour pourrait tomber sur la bonne par hasard.
 *
 * Robolectric parce que les morceaux de test portent une `Uri`, et qu'un échec
 * du serveur est noté au journal.
 */
@RunWith(RobolectricTestRunner::class)
class SuggestionDuServeurTest {

    private fun bibliotheque(vararg pistes: Song) = Library(isLoading = false, songs = pistes.toList())

    private fun distante(id: String, joursAvant: Long, ecoutes: Int = 1) =
        PlayHistoryEntry("remote:$id", MAINTENANT - joursAvant * JOUR_MS, ecoutes)

    private fun locale(id: Long, joursAvant: Long) = PlayHistoryEntry("local:$id", MAINTENANT - joursAvant * JOUR_MS, 1)

    private fun tirer(
        faux: FauxServeurDeSuggestion,
        historique: List<PlayHistoryEntry> = emptyList(),
        lib: Library = bibliotheque(),
        jour: Long = JOUR,
        epinglee: SuggestionEpinglee? = null,
        adresse: String = SERVEUR_DE_TEST,
        retirees: Set<String> = emptySet(),
    ): Tiree = runBlocking {
        suggestionDuJour(
            TirageDuJour(jour, 0, epinglee),
            lib,
            historique,
            MAINTENANT,
            ServeurDuTirage(adresse, faux, retirees),
        )
    }

    /**
     * Les pistes du serveur tirées sur vingt jours de suite ; chaque jour doit
     * en donner une, sans quoi un jour perdu passerait inaperçu.
     */
    private fun tireesSurVingtJours(faux: FauxServeurDeSuggestion, historique: List<PlayHistoryEntry>): Set<String> =
        (JOUR until JOUR + 20).mapTo(HashSet()) { jour ->
            val piste = tirer(faux, historique, jour = jour).suggestion?.piste
            checkNotNull((piste as? PisteDuServeur)?.song?.id) { "jour $jour : pas de piste du serveur, mais $piste" }
        }

    @Test
    fun `le serveur passe d'abord quand on y ecoute davantage`() {
        // S18 : deux pistes du serveur ce mois-ci, aucune de l'appareil. Le jour
        // essaie d'abord Jamais écoutée, que l'appareil aurait aussi.
        assertEquals(JamaisEcoutee, ordreDesSortes(JOUR, 0).first())
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))

        val tiree = tirer(faux, listOf(distante("x", 1), distante("y", 2)), bibliotheque(song(1)))

        assertEquals("n1", (tiree.suggestion?.piste as? PisteDuServeur)?.song?.id)
    }

    @Test
    fun `a egalite l'appareil passe d'abord, sans rien demander au serveur`() {
        // S18 : une écoute de chaque côté ce mois-ci.
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))

        val tiree = tirer(faux, listOf(locale(2, 1), distante("x", 1)), bibliotheque(song(1), song(2)))

        assertEquals(1L, tiree.suggestion?.song?.id)
        assertTrue(faux.demandesJamais.isEmpty())
    }

    @Test
    fun `une jamais ecoutee du serveur n'a pas ete entendue sur le telephone`() {
        // S19 : le serveur ne sait rien des écoutes d'Android ; « a », écoutée
        // ici il y a longtemps, lui paraît jamais écoutée.
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("a"), remoteSong("b", addedAtMs = 5L)))
        val historique = listOf(distante("a", joursAvant = 100))

        assertEquals(setOf("b"), tireesSurVingtJours(faux, historique))
        assertEquals(5L, tirer(faux, historique).suggestion?.raison?.ajouteeMs)
    }

    @Test
    fun `une jamais ecoutee du serveur n'en prend qu'une par artiste`() {
        // S19 et S4 : la première du serveur pour chaque artiste.
        val faux = FauxServeurDeSuggestion(
            jamais = listOf(remoteSong("a1", artistId = "x"), remoteSong("a2", artistId = "x")),
        )

        assertEquals(setOf("a1"), tireesSurVingtJours(faux, emptyList()))
    }

    @Test
    fun `dans l'esprit part des voisines de la derniere piste du serveur ecoutee`() {
        // S20 : l'ancre est celle d'il y a deux jours ; « entendue » l'a été il
        // y a dix jours, trop récemment pour revenir.
        val faux = FauxServeurDeSuggestion(
            voisinesDe = mapOf("ancre" to listOf(remoteSong("ancre"), remoteSong("entendue"), remoteSong("v1"))),
        )
        val historique = listOf(distante("ancre", 2), distante("entendue", 10), distante("vieille", 20))

        assertEquals(setOf("v1"), tireesSurVingtJours(faux, historique))
        assertEquals(setOf("ancre"), faux.demandesDeVoisines.toSet())
        assertEquals(DansLEsprit, tirer(faux, historique).suggestion?.sorte)
    }

    @Test
    fun `une oubliee que le serveur ne connait plus fait tirer la suivante`() {
        // S21 : « perdue » est tirée certains jours ; le serveur ne la connaît
        // plus, et c'est « gardee » qui vient.
        val faux = FauxServeurDeSuggestion(pistes = mapOf("gardee" to remoteSong("gardee")))
        val historique = listOf(distante("perdue", 90, ecoutes = 5), distante("gardee", 90, ecoutes = 4))

        assertEquals(setOf("gardee"), tireesSurVingtJours(faux, historique))
        assertTrue("perdue" in faux.demandesDePiste)
        val tiree = tirer(faux, historique).suggestion
        assertEquals(Oubliee, tiree?.sorte)
        assertEquals(4, tiree?.raison?.ecoutes)
    }

    @Test
    fun `un serveur injoignable laisse l'appareil repondre, et le tirage ne s'epinglera pas`() {
        // S22 : le serveur passe d'abord, mais ne répond pas.
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")), panne = true)

        val tiree = tirer(faux, listOf(distante("x", 1)), bibliotheque(song(1)))

        assertEquals(1L, tiree.suggestion?.song?.id)
        assertFalse(tiree.complet)
    }

    @Test
    fun `une bibliotheque illisible laisse le serveur repondre, et le tirage ne s'epinglera pas`() {
        // S26 : une relecture en échec garde la dernière liste lue, qui ne dit
        // plus ce que l'appareil contient. Ni l'épinglée de l'appareil ni ses
        // morceaux ne passent ; à égalité, l'appareil passerait d'abord (S18).
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
        val epinglee = SuggestionEpinglee(Oubliee, 1L, Raison(ecoutes = 3, derniereEcouteMs = 1L))
        val lue = bibliotheque(song(1), song(2))
        val illisible = lue.copy(errorMessage = "Accès refusé")

        val tiree = tirer(faux, lib = illisible, epinglee = epinglee)
        assertEquals("n1", (tiree.suggestion?.piste as? PisteDuServeur)?.song?.id)
        assertFalse(tiree.complet)

        val sansEpinglee = tirer(faux, lib = illisible)
        assertEquals("n1", (sansEpinglee.suggestion?.piste as? PisteDuServeur)?.song?.id)

        // Lue, la même bibliothèque rend son épinglée, et tire sur l'appareil.
        assertEquals(1L, tirer(faux, lib = lue, epinglee = epinglee).suggestion?.song?.id)
        assertEquals(PisteDeLAppareil::class, tirer(faux, lib = lue).suggestion?.piste?.let { it::class })
    }

    @Test
    fun `l'epinglee du serveur revient sans requete, pour son serveur seulement`() {
        // S23.
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
        val piste = PisteDuServeur(SERVEUR_DE_TEST, remoteSong("p"))
        val epinglee = SuggestionEpinglee(Oubliee, piste, Raison(ecoutes = 3, derniereEcouteMs = 1L))

        val revenue = tirer(faux, epinglee = epinglee)
        assertEquals(Suggestion(Oubliee, piste, epinglee.raison), revenue.suggestion)
        assertTrue(revenue.deLEpinglee)
        assertTrue(faux.demandesJamais.isEmpty() && faux.demandesDePiste.isEmpty())

        val ailleurs = tirer(faux, epinglee = epinglee, adresse = "https://autre.example")
        assertNotEquals(piste, ailleurs.suggestion?.piste)
    }

    @Test
    fun `une epinglee que le serveur a retiree fait tirer de nouveau`() {
        // S23 : la vérification a reçu une 404.
        val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
        val epinglee = SuggestionEpinglee(Oubliee, PisteDuServeur(SERVEUR_DE_TEST, remoteSong("p")), Raison())

        val tiree = tirer(faux, epinglee = epinglee, retirees = setOf("p"))

        assertEquals("n1", (tiree.suggestion?.piste as? PisteDuServeur)?.song?.id)
        assertFalse(tiree.deLEpinglee)
    }

    private companion object {
        const val JOUR = 20_000L

        /** Midi, le jour [JOUR]. */
        const val MAINTENANT = JOUR * JOUR_MS + JOUR_MS / 2
    }
}
