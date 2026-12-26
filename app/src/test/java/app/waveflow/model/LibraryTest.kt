package app.waveflow.model

import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L'ordre des pistes d'un album local.
 *
 * La bibliothèque est donnée dans l'ordre du MediaStore, par titre : c'est ce
 * qui rend observable un classement qui le corrige.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryTest {

    private fun bibliotheque(vararg songs: Song) = Library(isLoading = false, songs = songs.toList())

    private fun piste(id: Long, title: String, disque: Int? = null, numero: Int? = null) =
        song(id, title, albumId = 10L, artistId = 100L, discNumber = disque, trackNumber = numero)

    @Test
    fun `un album se range par disque, puis par numero`() {
        val library = bibliotheque(
            piste(1L, "Allée", disque = 2, numero = 1),
            piste(2L, "Balade", disque = 1, numero = 10),
            piste(3L, "Chemin", disque = 1, numero = 2),
            piste(4L, "Détour", disque = 2, numero = 3),
        )

        assertEquals(listOf(3L, 2L, 1L, 4L), library.songsOfAlbum(10L).map { it.id })
    }

    @Test
    fun `les pistes sans numero viennent apres les autres, par titre`() {
        // La première a un disque sans numéro : elle ne passe pas pour autant
        // devant une piste numérotée du deuxième disque.
        val library = bibliotheque(
            piste(1L, "Allée", disque = 1),
            piste(2L, "balade"),
            piste(3L, "Chemin"),
            piste(4L, "Détour", disque = 2, numero = 1),
        )

        assertEquals(listOf(4L, 1L, 2L, 3L), library.songsOfAlbum(10L).map { it.id })
    }

    @Test
    fun `une piste qui ne dit pas son disque est du premier`() {
        val library = bibliotheque(
            piste(1L, "Allée", numero = 3),
            piste(2L, "Balade", disque = 1, numero = 2),
            piste(3L, "Chemin", disque = 2, numero = 1),
            piste(4L, "Détour", disque = 1, numero = 4),
        )

        assertEquals(listOf(2L, 1L, 4L, 3L), library.songsOfAlbum(10L).map { it.id })
    }

    @Test
    fun `la bibliotheque et l'artiste gardent l'ordre des titres`() {
        val library = bibliotheque(
            piste(1L, "Allée", numero = 2),
            piste(2L, "Balade", numero = 1),
        )

        assertEquals(listOf(1L, 2L), library.songs.map { it.id })
        assertEquals(listOf(1L, 2L), library.songsOfArtist(100L).map { it.id })
    }
}
