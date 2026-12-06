package app.waveflow.ui.playlists

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Arithmétique du glisser-déposer.
 *
 * Le geste lui-même se pilote sur la page (`PlaylistDetailScreenTest`) ; le
 * calcul de destination et de décalage visuel s'éprouve ici, cas par cas.
 * C'est aussi la partie où une erreur se verrait le moins à la relecture.
 */
class DragStateTest {

    private val rowHeight = 100f

    private fun dragFrom(index: Int) = DragState(
        songId = 1L,
        fromIndex = index,
        toIndex = index,
        offset = 0f,
        rowHeight = rowHeight,
    )

    @Test
    fun `une hauteur de ligne nulle est refusee a la construction`() {
        // Elle rendrait le rang visé infini plutôt que borné.
        assertThrows(IllegalArgumentException::class.java) {
            DragState(songId = 1L, fromIndex = 0, toIndex = 0, offset = 0f, rowHeight = 0f)
        }
    }

    @Test
    fun `une hauteur de ligne negative est refusee a la construction`() {
        // Elle inverserait le sens du déplacement.
        assertThrows(IllegalArgumentException::class.java) {
            DragState(songId = 1L, fromIndex = 0, toIndex = 0, offset = 0f, rowHeight = -10f)
        }
    }

    @Test
    fun `un deplacement inferieur a la demi-hauteur ne change pas de rang`() {
        val state = dragFrom(2).advance(deltaY = 49f, lastIndex = 5)

        assertEquals(2, state.toIndex)
    }

    @Test
    fun `passe la demi-hauteur le rang suivant est vise`() {
        val state = dragFrom(2).advance(deltaY = 51f, lastIndex = 5)

        assertEquals(3, state.toIndex)
    }

    @Test
    fun `un deplacement vers le haut vise le rang precedent`() {
        val state = dragFrom(2).advance(deltaY = -51f, lastIndex = 5)

        assertEquals(1, state.toIndex)
    }

    @Test
    fun `les deltas s'accumulent sur la duree du geste`() {
        // Le doigt bouge par petits pas : aucun ne franchit seul la moitié
        // d'une ligne, leur somme si.
        val state = dragFrom(0)
            .advance(deltaY = 30f, lastIndex = 5)
            .advance(deltaY = 30f, lastIndex = 5)
            .advance(deltaY = 30f, lastIndex = 5)

        assertEquals(1, state.toIndex)
        assertEquals(90f, state.offset, 0.01f)
    }

    @Test
    fun `la destination est bornee par le haut de la liste`() {
        val state = dragFrom(1).advance(deltaY = -1_000f, lastIndex = 5)

        assertEquals(0, state.toIndex)
    }

    @Test
    fun `la destination est bornee par le bas de la liste`() {
        val state = dragFrom(1).advance(deltaY = 1_000f, lastIndex = 5)

        assertEquals(5, state.toIndex)
    }

    @Test
    fun `le decalage visuel retranche ce que le changement de rang a absorbe`() {
        // Une ligne pleine parcourue : la permutation a déjà déplacé la ligne
        // d'autant, il ne reste rien à décaler.
        val state = dragFrom(0).advance(deltaY = rowHeight, lastIndex = 5)

        assertEquals(1, state.toIndex)
        assertEquals(0f, state.translationFor(1L), 0.01f)
    }

    @Test
    fun `le decalage visuel suit le doigt entre deux rangs`() {
        val state = dragFrom(0).advance(deltaY = 60f, lastIndex = 5)

        // Rang déjà avancé de 1 (soit 100 px), doigt à 60 : la ligne doit
        // remonter de 40 pour rester sous lui.
        assertEquals(1, state.toIndex)
        assertEquals(-40f, state.translationFor(1L), 0.01f)
    }

    @Test
    fun `les autres lignes ne sont pas decalees`() {
        val state = dragFrom(0).advance(deltaY = 60f, lastIndex = 5)

        assertEquals(0f, state.translationFor(99L), 0.01f)
    }

    // --- Un pas du geste sur l'ordre affiché ---------------------------------
    // Les lignes sont ici leurs identifiants.

    private fun saisie(songId: Long, index: Int) = DragState(
        songId = songId,
        fromIndex = index,
        toIndex = index,
        offset = 0f,
        rowHeight = rowHeight,
    )

    @Test
    fun `un pas qui franchit la demi-hauteur permute la ligne saisie avec sa voisine`() {
        val affiche = listOf(1L, 2L, 3L)
        val pas = saisie(songId = 1L, index = 0).dragBy(deltaY = 60f, shown = affiche, expected = affiche)

        assertEquals(listOf(2L, 1L, 3L), pas?.order)
        assertEquals(1, pas?.state?.toIndex)
    }

    @Test
    fun `un pas sous la demi-hauteur garde l'ordre`() {
        val affiche = listOf(1L, 2L, 3L)
        val pas = saisie(songId = 1L, index = 0).dragBy(deltaY = 30f, shown = affiche, expected = affiche)

        assertEquals(listOf(1L, 2L, 3L), pas?.order)
        assertEquals(30f, pas?.state?.offset)
    }

    @Test
    fun `la liste raccourcie sous le doigt abandonne le geste au lieu de lever`() {
        // Charlie (3) saisi au rang 2 ; Bravo disparaît, la liste n'a plus que
        // deux lignes. Le rang 2 n'existe plus : permuter depuis lui lèverait.
        val pas = saisie(
            songId = 3L,
            index = 2,
        ).dragBy(deltaY = -10f, shown = listOf(1L, 3L), expected = listOf(1L, 2L, 3L))

        assertNull(pas)
    }

    @Test
    fun `l'ordre change sous le doigt abandonne le geste au lieu d'entrainer une autre ligne`() {
        // Alpha (1) saisi au rang 0 ; la base répond par Bravo, Alpha,
        // Charlie. Au rang 0 est désormais Bravo, que le pas emporterait.
        val pas = saisie(songId = 1L, index = 0).dragBy(
            deltaY = 60f,
            shown = listOf(2L, 1L, 3L),
            expected = listOf(1L, 2L, 3L),
        )

        assertNull(pas)
    }

    @Test
    fun `un ordre de meme contenu mais refait par la base abandonne aussi le geste`() {
        // Un premier geste a écrit cet ordre, et un second a commencé avant la
        // réponse. La base confirme : le même contenu, dans une nouvelle liste.
        // L'ordre stocké a changé, la page abandonnera donc le geste ; un pas
        // dans cette liste montrerait un ordre que personne n'écrira.
        val pas = saisie(songId = 1L, index = 0).dragBy(
            deltaY = 60f,
            shown = listOf(1L, 2L, 3L),
            expected = listOf(1L, 2L, 3L),
        )

        assertNull(pas)
    }

    @Test
    fun `l'ordre change sous le doigt abandonne le geste, meme si la ligne saisie garde son rang`() {
        // Alpha (1) saisi au rang 0 ; la base répond par Alpha, Charlie,
        // Bravo, Delta. Alpha est toujours au rang 0, mais un pas montrerait un
        // ordre que la page, abandonnant le geste juste après, n'écrirait pas.
        val pas = saisie(songId = 1L, index = 0).dragBy(
            deltaY = 60f,
            shown = listOf(1L, 3L, 2L, 4L),
            expected = listOf(1L, 2L, 3L, 4L),
        )

        assertNull(pas)
    }

    @Test
    fun `moved descend un element sans changer la taille`() {
        val moved = listOf("a", "b", "c", "d").moved(from = 0, to = 2)

        assertEquals(listOf("b", "c", "a", "d"), moved)
    }

    @Test
    fun `moved remonte un element`() {
        val moved = listOf("a", "b", "c", "d").moved(from = 3, to = 1)

        assertEquals(listOf("a", "d", "b", "c"), moved)
    }

    @Test
    fun `moved ne modifie pas la liste d'origine`() {
        val original = listOf("a", "b", "c")

        original.moved(from = 0, to = 2)

        assertEquals(listOf("a", "b", "c"), original)
    }
}
