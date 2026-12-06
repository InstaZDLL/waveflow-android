package app.waveflow.ui.player

import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Les règles de la file, sur l'ordre réel de lecture : ce qui est passé, ce qui
 * joue, ce qui vient, et le morceau à nommer ensuite.
 *
 * L'ordre vient ici d'un état posé à la main ; qu'il soit bien celui que joue
 * Media3 s'éprouve sur la vraie chaîne, dans `Media3PlaybackControllerTest`.
 */
class QueueSectionsTest {

    private val pistes = (1..5).map { piste("p$it") }

    // ------------------------------------------------------------------
    // Les sections
    // ------------------------------------------------------------------

    @Test
    fun `en aleatoire la file se decoupe dans l'ordre tire et non dans celui de la liste`() {
        // Le lecteur a tiré 3, 0, 4, 1, 2 et joue le rang 4.
        val etat = etat(queueIndex = 4, playOrder = listOf(3, 0, 4, 1, 2), shuffle = true)

        assertEquals(QueueSections(previous = listOf(3, 0), current = 4, upcoming = listOf(1, 2)), queueSections(etat))
    }

    @Test
    fun `sans aleatoire la file se decoupe dans son ordre`() {
        val etat = etat(queueIndex = 2, playOrder = listOf(0, 1, 2, 3, 4))

        assertEquals(QueueSections(previous = listOf(0, 1), current = 2, upcoming = listOf(3, 4)), queueSections(etat))
    }

    @Test
    fun `le premier joue n'a rien derriere lui et le dernier rien devant`() {
        val ordre = listOf(2, 4, 0, 3, 1)

        assertEquals(
            QueueSections(previous = emptyList(), current = 2, upcoming = listOf(4, 0, 3, 1)),
            queueSections(etat(queueIndex = 2, playOrder = ordre, shuffle = true)),
        )
        assertEquals(
            QueueSections(previous = listOf(2, 4, 0, 3), current = 1, upcoming = emptyList()),
            queueSections(etat(queueIndex = 1, playOrder = ordre, shuffle = true)),
        )
    }

    @Test
    fun `une file vide n'a ni passe ni courant ni suite`() {
        val vide = PlayerUiState()

        assertEquals(QueueSections(previous = emptyList(), current = -1, upcoming = emptyList()), queueSections(vide))
    }

    @Test
    fun `sans morceau courant tout l'ordre est a venir`() {
        // Le rang -1 est celui d'une file vide ; s'il accompagnait un ordre, rien
        // ne serait passé.
        val etat = etat(queueIndex = -1, playOrder = listOf(1, 0, 2, 4, 3))

        assertEquals(
            QueueSections(previous = emptyList(), current = -1, upcoming = listOf(1, 0, 2, 4, 3)),
            queueSections(etat),
        )
    }

    // ------------------------------------------------------------------
    // Le suivant à nommer
    // ------------------------------------------------------------------

    @Test
    fun `sans repetition le suivant est le prochain de l'ordre de lecture`() {
        val etat = etat(queueIndex = 4, playOrder = listOf(3, 0, 4, 1, 2), shuffle = true)

        // Le rang 1, et non le rang 0 qui suit 4 dans la liste… ni rien : 4
        // est le dernier de la liste, pas de l'ordre.
        assertEquals(1, nextUp(etat))
    }

    @Test
    fun `sans repetition rien ne suit le dernier de l'ordre`() {
        val etat = etat(queueIndex = 2, playOrder = listOf(3, 0, 4, 1, 2), shuffle = true)

        assertNull(nextUp(etat))
    }

    @Test
    fun `en repetition de la file le dernier de l'ordre est suivi du premier de l'ordre`() {
        val etat = etat(queueIndex = 2, playOrder = listOf(3, 0, 4, 1, 2), shuffle = true, repeat = RepeatMode.All)

        // Le rang 3, premier tiré — et non le rang 0, premier de la liste.
        assertEquals(3, nextUp(etat))
    }

    @Test
    fun `en repetition de la file un morceau seul se suit lui-meme`() {
        val seul = PlayerUiState(
            track = pistes[0],
            queue = listOf(pistes[0]),
            queueIndex = 0,
            playOrder = listOf(0),
            repeatMode = RepeatMode.All,
        )

        assertEquals(0, nextUp(seul))
    }

    @Test
    fun `en repetition d'un titre la file n'a pas de suivant a nommer`() {
        val etat = etat(queueIndex = 4, playOrder = listOf(3, 0, 4, 1, 2), shuffle = true, repeat = RepeatMode.One)

        assertNull(nextUp(etat))
    }

    @Test
    fun `une file vide n'a de suivant dans aucun mode`() {
        RepeatMode.entries.forEach { mode ->
            assertNull("mode $mode", nextUp(PlayerUiState(repeatMode = mode)))
        }
    }

    // ------------------------------------------------------------------
    // Échafaudage
    // ------------------------------------------------------------------

    private fun etat(
        queueIndex: Int,
        playOrder: List<Int>,
        shuffle: Boolean = false,
        repeat: RepeatMode = RepeatMode.Off,
    ) = PlayerUiState(
        track = pistes.getOrNull(queueIndex),
        queue = pistes,
        queueIndex = queueIndex,
        playOrder = playOrder,
        shuffleEnabled = shuffle,
        repeatMode = repeat,
    )

    private fun piste(id: String) = PlayingTrack(
        mediaId = "local:$id",
        title = "Titre $id",
        artist = null,
        album = null,
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Local,
    )
}
