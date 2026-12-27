package app.waveflow.data.remote

import app.waveflow.data.local.ListeDuCatalogue
import app.waveflow.data.local.ListeDuCatalogue.ALBUMS
import app.waveflow.data.local.ListeDuCatalogue.ARTISTES
import app.waveflow.data.local.ListeDuCatalogue.TITRES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Les calculs de l'accord (Q10, Q13, Q14 de `docs/bibliotheque-unifiee.md`). */
class VolumeDuReleveTest {

    @Test
    fun `la page se taille pour peser la moitie de ce qui reste`() {
        assertEquals(250, VolumeDuReleve.tailleDePage(reste = 500_000, reference = 1_000.0))
        assertEquals(500, VolumeDuReleve.tailleDePage(reste = 5_000_000, reference = 1_000.0))
        // Arrondie au-dessous.
        assertEquals(2, VolumeDuReleve.tailleDePage(reste = 5_999, reference = 1_000.0))
    }

    @Test
    fun `la page ne descend pas sous une ligne, et s'en tient a une sans poids connu`() {
        assertEquals(1, VolumeDuReleve.tailleDePage(reste = 1_500, reference = 1_000.0))
        assertEquals(1, VolumeDuReleve.tailleDePage(reste = 5_000_000, reference = null))
    }

    @Test
    fun `le plafond vaut une fois et demie l'estimation, et jamais moins de cinq Mo`() {
        assertEquals(12_000_000L, VolumeDuReleve.plafond(8_000_000))
        assertEquals(5_000_000L, VolumeDuReleve.plafond(2_000_000))
        assertEquals(5_000_000L, VolumeDuReleve.plafond(null))
    }

    @Test
    fun `une page pese ce que le reseau en a porte, ligne par ligne`() {
        // Dix mille octets de JSON reçus en mille : une ligne de 4 000 en a pesé 400.
        val page = PoidsDePage.de(tailles = listOf(1_000, 4_000), corps = 10_000, recus = 1_000)

        assertEquals(PoidsDePage(lignes = 2, total = 500.0, plusLourde = 400.0), page)
    }

    @Test
    fun `le poids de reference ne fait que monter, liste par liste`() {
        val poids = PoidsDesListes()
        assertNull(poids.reference(TITRES))
        poids.echantillonner(TITRES, PoidsDePage(20, 2_000.0, 300.0))
        poids.observer(TITRES, PoidsDePage(500, 5_000.0, 50.0))
        poids.observer(ARTISTES, PoidsDePage(10, 100.0, 10.0))

        assertEquals(300.0, poids.reference(TITRES))
        assertEquals(10.0, poids.reference(ARTISTES))
        poids.observer(TITRES, PoidsDePage(1, 900.0, 900.0))
        assertEquals(900.0, poids.reference(TITRES))
        // La moyenne reste celle de l'estimation.
        assertEquals(100.0, poids.moyenne(TITRES))
    }

    @Test
    fun `le reste compte les listes qui restent, chacune a son poids`() {
        val poids = PoidsDesListes().apply {
            echantillonner(TITRES, PoidsDePage(20, 20_000.0, 1_000.0))
            echantillonner(ALBUMS, PoidsDePage(20, 2_000.0, 100.0))
        }

        assertEquals(50_000L + 10_000L, reste(poids, titres = 50, albums = 100, artistes = 0))
        // Une liste finie ne demande pas de poids ; une liste qui reste, si.
        assertNull(reste(poids, titres = 0, albums = 0, artistes = 1))
        assertNull(reste(poids, titres = null, albums = 0, artistes = 0))
    }

    @Test
    fun `une liste vide ne pese rien, et n'a pas de reference`() {
        val poids = PoidsDesListes().apply { echantillonner(TITRES, PoidsDePage(0, 0.0, 0.0)) }

        assertEquals(0.0, poids.moyenne(TITRES))
        assertNull(poids.reference(TITRES))
    }

    @Test
    fun `une confirmation arrondit au Mo superieur`() {
        assertEquals(8L, enMoSuperieurs(7_000_001))
        assertEquals(7L, enMoSuperieurs(7_000_000))
        assertEquals(0L, enMoSuperieurs(0))
    }

    private fun reste(poids: PoidsDesListes, titres: Long?, albums: Long?, artistes: Long?): Long? =
        VolumeDuReleve.reste(
            mapOf<ListeDuCatalogue, Long?>(TITRES to titres, ALBUMS to albums, ARTISTES to artistes),
            poids,
        )
}
