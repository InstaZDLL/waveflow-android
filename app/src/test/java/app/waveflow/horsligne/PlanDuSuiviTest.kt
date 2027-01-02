package app.waveflow.horsligne

import app.waveflow.data.local.DepartDAlbumEntity
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.ListeDuJournalEntity
import app.waveflow.data.local.PhotoDesGestes
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.SuiviEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce qu'une relève donne à relire (HO3 de `docs/hors-ligne.md`). */
class PlanDuSuiviTest {

    private val album = GesteEntity(1, COMPTE, SorteDeGeste.ALBUM.name, "a1", faitLeMs = 0)
    private val playlist = GesteEntity(2, COMPTE, SorteDeGeste.PLAYLIST.name, "p1", faitLeMs = 0)

    private fun piste(id: String, bibliotheque: String = "b1") = PisteGardeeEntity(
        compte = COMPTE,
        pisteId = id,
        rendu = "raw",
        fiche = FicheGardee(titre = id, dureeMs = 1, bibliotheque = bibliotheque),
    )

    private fun photo(
        listes: Map<Long, ListeDuJournalEntity> = emptyMap(),
        departs: List<DepartDAlbumEntity> = emptyList(),
        pistes: List<PisteGardeeEntity> = listOf(piste("t1"), piste("t2"), piste("t3", "b2")),
        suivis: List<SuiviEntity> = listOf(SuiviEntity(COMPTE, "b1", 5, 0), SuiviEntity(COMPTE, "b2", 9, 0)),
        contenus: Map<Long, List<String>> = mapOf(1L to listOf("t1", "t2"), 2L to listOf("t3")),
    ) = PhotoDesGestes(
        compte = COMPTE,
        gestes = listOf(album, playlist),
        contenus = contenus,
        listes = listes,
        departs = departs,
        pistes = pistes,
        suivis = suivis.associateBy { it.bibliotheque },
    )

    private fun PlanDuSuivi.titres() = lots.flatMap { it.titres }.toSet()

    @Test
    fun `tant que les tetes n'ont pas bouge, rien ne se redemande`() {
        assertTrue(photo().aRelire(mapOf("b1" to 5L, "b2" to 9L), maintenant = 1).vide)
        assertTrue(photo().aRelire(tetes = null, maintenant = 1).vide)
    }

    @Test
    fun `seule la bibliotheque dont la tete a bouge se relit, avec l'album entier`() {
        val plan = photo().aRelire(mapOf("b1" to 6L, "b2" to 9L), maintenant = 1)

        assertEquals(listOf(LotDuSuivi(listOf("t1", "t2"), listOf("a1"))), plan.lots)
        assertEquals(listOf(SuiviEntity(COMPTE, "b1", 6, 1)), plan.suivis)
    }

    @Test
    fun `au bout d'un jour, ou quand l'horloge a saute, tout se relit`() {
        val jour = 24 * 3_600_000L
        val tetes = mapOf("b1" to 5L, "b2" to 9L)
        assertTrue(photo().aRelire(tetes, jour - 1).vide)
        assertEquals(setOf("t1", "t2", "t3"), photo().aRelire(tetes, jour).titres())
        assertEquals(setOf("t1", "t2", "t3"), photo().aRelire(tetes, -jour).titres())
    }

    @Test
    fun `une piste introuvable et un depart a confirmer se redemandent a chaque releve`() {
        val tetes = mapOf("b1" to 5L, "b2" to 9L)
        val introuvable = photo(pistes = listOf(piste("t1"), piste("t2"), piste("t3", "b2").copy(introuvable = true)))
        assertEquals(setOf("t3"), introuvable.aRelire(tetes, 1).titres())

        val quittee = photo(departs = listOf(DepartDAlbumEntity(1, "t1", 0, "a2")))
        assertEquals(listOf(LotDuSuivi(listOf("t1", "t2"), listOf("a1"))), quittee.aRelire(tetes, 1).lots)
    }

    @Test
    fun `le journal seul ne fait relire que ce que sa nouvelle liste change`() {
        val liste = ListeDuJournalEntity(2, pistes = "t4", vues = "t3 t4", auBout = true)

        val tetes = mapOf("b1" to 5L, "b2" to 9L)
        // Sans les têtes, un retrait ne se juge pas.
        assertEquals(setOf("t4"), photo(mapOf(2L to liste)).aRelire(null, 1).titres())
        assertEquals(setOf("t3", "t4"), photo(mapOf(2L to liste)).aRelire(tetes, 1).titres())
        // Jamais vue, ou le journal pas lu jusqu'au bout, t3 n'est pas à juger.
        assertEquals(setOf("t4"), photo(mapOf(2L to liste.copy(auBout = false))).aRelire(tetes, 1).titres())
        assertEquals(setOf("t4"), photo(mapOf(2L to liste.copy(vues = "t4"))).aRelire(tetes, 1).titres())
        // Ni quand rien ne dirait que le serveur vient d'une sauvegarde.
        val sansTete = photo(mapOf(2L to liste), suivis = listOf(SuiviEntity(COMPTE, "b1", 5, 0)))
        assertEquals(setOf("b1"), sansTete.aRelire(tetes, 1).suivies)
        assertTrue(photo(mapOf(2L to liste.copy(jugee = true))).aRelire(null, 1).vide)
        assertTrue(photo(mapOf(2L to liste.copy(pistes = null))).aRelire(null, 1).vide)
    }

    @Test
    fun `une playlist sans liste se relit une fois, puis quand le catalogue bouge`() {
        val tetes = mapOf("b1" to 5L, "b2" to 9L)
        val perdue = ListeDuJournalEntity(2, pistes = null, vues = "")

        assertEquals(listOf(playlist), photo(mapOf(2L to perdue)).aRelire(tetes, 1).playlists)
        val relue = photo(mapOf(2L to perdue.copy(jugee = true)))
        assertTrue(relue.aRelire(tetes, 1).vide)
        assertTrue(
            "Une bibliothèque dont rien n'est gardé n'y change rien",
            relue.aRelire(tetes + ("b3" to 1L), 1).vide,
        )
        // Un titre dont le disque était démonté y est peut-être à présent.
        assertEquals(listOf(playlist), relue.aRelire(tetes + ("b2" to 10L), 1).playlists)
    }

    @Test
    fun `une playlist sans liste et vide de ses pistes se relit encore`() {
        val relue = ListeDuJournalEntity(2, pistes = null, vues = "", jugee = true)
        val vide = photo(listes = mapOf(2L to relue), contenus = mapOf(1L to listOf("t1", "t2")))

        assertEquals(listOf(playlist), vide.aRelire(mapOf("b1" to 5L, "b2" to 9L), 1).playlists)
    }

    @Test
    fun `un album vide de ses pistes se redemande encore`() {
        val vide = photo(contenus = mapOf(2L to listOf("t3")))

        assertEquals(listOf(album), vide.aRelire(mapOf("b1" to 5L, "b2" to 9L), 1).albums)
    }

    @Test
    fun `une piste sans fiche se redemande, avec son album`() {
        val neuve = photo(pistes = listOf(piste("t1").copy(fiche = null), piste("t2"), piste("t3", "b2")))

        val plan = neuve.aRelire(mapOf("b1" to 5L, "b2" to 9L), maintenant = 1)

        assertEquals(listOf(LotDuSuivi(listOf("t1", "t2"), listOf("a1"))), plan.lots)
    }

    @Test
    fun `une tete plus basse que celle deja suivie dit le serveur restaure`() {
        assertEquals(listOf(SuiviEntity(COMPTE, "b1", 4, 0)), photo().reculs(mapOf("b1" to 4L, "b2" to 9L)))
        assertTrue(photo().reculs(mapOf("b1" to 5L, "b2" to 10L)).isEmpty())
        assertTrue("Une bibliothèque retirée n'en dit rien", photo().reculs(mapOf("b1" to 5L)).isEmpty())
    }

    @Test
    fun `des milliers de pistes tiennent dans des lots de cinq cents, chaque album avec les siennes`() {
        val grand = List(1_200) { "g$it" }.toSet()
        val lots = enLots(setOf("seule"), mapOf("grand" to grand, "petit" to setOf("p1"), "vide" to emptySet()))

        assertTrue(lots.all { it.titres.size <= 500 && it.albums.size <= 500 })
        assertEquals((grand + "seule" + "p1").sorted(), lots.flatMap { it.titres }.sorted())
        assertTrue(lots.filter { lot -> lot.titres.any { it in grand } }.all { "grand" in it.albums })
        assertTrue(lots.single { "p1" in it.titres }.albums.contains("petit"))
        assertTrue(lots.any { "vide" in it.albums })
    }

    @Test
    fun `mille deux cents albums d'un titre tiennent aussi dans les bornes`() {
        val albums = List(1_200) { "a$it" to setOf("t$it") }.toMap()
        val lots = enLots(emptySet(), albums)

        assertEquals(3, lots.size)
        assertTrue(lots.all { lot -> lot.albums.size == lot.titres.size && lot.albums.size <= 500 })
        assertEquals(albums.keys.sorted(), lots.flatMap { it.albums }.sorted())
        assertEquals(albums.values.flatten().sorted(), lots.flatMap { it.titres }.sorted())
    }

    @Test
    fun `le contenu prend l'ordre du serveur, et ce qui reste garde sa place`() {
        assertEquals(listOf("b", "a", "c"), fusionner(listOf("a", "b"), listOf("b", "a", "c"), emptySet()))
        assertEquals(
            "Doublons compris",
            listOf("a", "b", "a"),
            fusionner(listOf("a"), listOf("a", "b", "a"), emptySet()),
        )
        assertEquals(listOf("x", "a", "y", "b"), fusionner(listOf("x", "a", "y", "b"), listOf("a", "b"), emptySet()))
        assertEquals(listOf("a", "y", "b"), fusionner(listOf("x", "a", "y", "b"), listOf("a", "b"), setOf("x")))
        assertEquals(listOf("a", "x", "x", "b"), fusionner(listOf("a", "x", "x", "b"), listOf("a", "b"), emptySet()))
        val entreDeux = listOf("a", "x", "a", "y")
        assertEquals("Entre deux fois le même", entreDeux, fusionner(entreDeux, listOf("a", "a"), emptySet()))
        assertEquals("Un doublon en moins", listOf("a", "x", "y"), fusionner(entreDeux, listOf("a"), emptySet()))
        assertEquals(emptyList<String>(), fusionner(listOf("x"), emptyList(), setOf("x")))
    }

    private companion object {
        const val COMPTE = "https://musique.test#alice"
    }
}
