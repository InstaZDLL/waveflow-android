package app.waveflow.ui.player

import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ce que le lecteur plein écran et le panneau de lecture disent de la
 * lecture : son état, la place du morceau, ce qui vient ensuite.
 */
class PlaybackRulesTest {

    private fun piste(id: String, album: String? = "Album") = PlayingTrack(
        mediaId = id,
        title = id,
        artist = "Artiste",
        album = album,
        artworkUri = null,
        localSongId = null,
        source = TrackSource.Local,
    )

    private val file = (0 until 3).map { piste("m$it") }

    @Test
    fun `le libelle du lecteur dit l'etat reel`() {
        val seul = PlayerUiState(track = file[0], queue = file.take(1), queueIndex = 0, durationMs = 200_000L)

        assertEquals("EN LECTURE", playbackLabel(seul.copy(isPlaying = true)))
        assertEquals(
            "EN LECTURE",
            playbackLabel(seul.copy(isBuffering = true, playWhenReady = true, showsPlay = false)),
        )
        // Suspendu (le focus pris par un appel), il ne joue pas : le bouton
        // propose « Lecture », et le libellé le suit.
        assertEquals("EN PAUSE", playbackLabel(seul.copy(isBuffering = true, playWhenReady = true, showsPlay = true)))
        // Un déplacement en pause charge sans rien jouer.
        assertEquals("EN PAUSE", playbackLabel(seul.copy(isBuffering = true)))
        assertEquals("EN PAUSE", playbackLabel(seul.copy(positionMs = 30_000L)))
        // Une pause dans la dernière seconde n'est pas une fin (#122) : seul le
        // lecteur arrivé au bout de la file l'est.
        assertEquals("EN PAUSE", playbackLabel(seul.copy(positionMs = 199_500L)))
        assertEquals("TERMINÉ", playbackLabel(seul.copy(positionMs = 200_000L, isEnded = true)))
    }

    @Test
    fun `au bout d'une file qui reboucle, la lecture n'est pas terminee`() {
        val bout = PlayerUiState(
            track = file[2],
            queue = file,
            queueIndex = 2,
            positionMs = 200_000L,
            durationMs = 200_000L,
            isEnded = true,
        )

        assertEquals("TERMINÉ", playbackLabel(bout))
        assertEquals("EN PAUSE", playbackLabel(bout.copy(repeatMode = RepeatMode.All)))
    }

    @Test
    fun `une file videe n'est pas une ecoute terminee`() {
        // Le dernier morceau retiré : le lecteur est à l'arrêt, sans morceau.
        val vide = PlayerUiState(track = file[0], queue = emptyList(), queueIndex = -1, isEnded = true)

        assertEquals(false, playbackFinished(vide))
        assertEquals(false, playbackFinished(vide.copy(shuffleEnabled = true)))
    }

    @Test
    fun `en aleatoire sans tirage qui couvre la file la fin ne se conclut pas`() {
        // Le dernier de la file, joué jusqu'au bout, en aléatoire.
        val bout = PlayerUiState(
            track = file[2],
            queue = file,
            queueIndex = 2,
            shuffleEnabled = true,
            positionMs = 200_000L,
            durationMs = 200_000L,
            isEnded = true,
        )

        // Sans tirage, ou avec un tirage qui ne décrit plus la file : en pause.
        assertEquals("EN PAUSE", playbackLabel(bout))
        assertEquals("EN PAUSE", playbackLabel(bout.copy(playOrder = listOf(2, 0))))
        // Le tirage dit qu'il reste deux morceaux après lui : en pause aussi.
        assertEquals("EN PAUSE", playbackLabel(bout.copy(playOrder = listOf(2, 0, 1))))
        // Le tirage le met en dernier : terminé.
        assertEquals("TERMINÉ", playbackLabel(bout.copy(playOrder = listOf(0, 1, 2))))
        // Dans l'ordre de la file, la fin se conclut sans tirage.
        assertEquals("TERMINÉ", playbackLabel(bout.copy(shuffleEnabled = false)))
    }

    @Test
    fun `le lecteur dit la place dans la file, ou a defaut l'album`() {
        val pistes = (1..7).map { piste("p$it", album = "Doughnut") }
        assertEquals(
            "Piste 2 sur 7",
            playbackContext(
                PlayerUiState(track = pistes[1], queue = pistes, playOrder = pistes.indices.toList(), queueIndex = 1),
                pistes[1],
            ),
        )
        // Un morceau seul n'a pas de place à dire : son album.
        val seul = piste("s", album = "Ditto")
        assertEquals("Ditto", playbackContext(PlayerUiState(track = seul, queue = listOf(seul), queueIndex = 0), seul))
        // Sans album, d'où il vient.
        val anonyme = piste("a", album = null)
        assertEquals(
            TrackSource.Local.label,
            playbackContext(PlayerUiState(track = anonyme, queue = listOf(anonyme), queueIndex = 0), anonyme),
        )
    }

    @Test
    fun `en aleatoire la place annoncee est celle de la lecture`() {
        val pistes = (1..7).map { piste("p$it", album = "Doughnut") }
        val etat = PlayerUiState(track = pistes[5], queue = pistes, queueIndex = 5, shuffleEnabled = true)

        // Sans l'ordre tiré : la place dans la liste ne dirait rien, l'album.
        assertEquals("Doughnut", playbackContext(etat, pistes[5]))
        // Avec lui : le rang 5 est le deuxième joué.
        assertEquals("Piste 2 sur 7", playbackContext(etat.copy(playOrder = listOf(2, 5, 0, 1, 3, 4, 6)), pistes[5]))
    }

    @Test
    fun `en aleatoire un ordre de la bonne taille mais qui oublie un rang ne dit pas la place`() {
        val pistes = (1..3).map { piste("p$it", album = "Doughnut") }
        val etat = PlayerUiState(track = pistes[1], queue = pistes, queueIndex = 1, shuffleEnabled = true)

        // Le rang 0 manque, le 1 paraît deux fois : l'ordre ne décrit pas la file.
        assertEquals("Doughnut", playbackContext(etat.copy(playOrder = listOf(1, 1, 2)), pistes[1]))
    }

    @Test
    fun `a suivre dit ce que l'aleatoire et la repetition changent`() {
        assertEquals("3 morceaux", upcomingNote(PlayerUiState(), 3))
        assertEquals("1 morceau · ordre aléatoire", upcomingNote(PlayerUiState(shuffleEnabled = true), 1))
        assertEquals("0 morceau · ce titre se répète", upcomingNote(PlayerUiState(repeatMode = RepeatMode.One), 0))
        assertEquals("2 morceaux · puis la file reprend", upcomingNote(PlayerUiState(repeatMode = RepeatMode.All), 2))
    }

    @Test
    fun `l'en-tete de la file compte tous ses titres puis ceux a suivre`() {
        assertEquals("7 titres · 2 à suivre", queueHeaderCount(7, 2))
        assertEquals("1 titre · 0 à suivre", queueHeaderCount(1, 0))
    }

    @Test
    fun `le bouton de la file dit que la file reprend quand le passage est fini`() {
        assertEquals("Voir la file — 2 morceaux ensuite ; ensuite : B", queueButtonDescription(2, "B"))
        assertEquals("Voir la file — 0 morceau ensuite", queueButtonDescription(0, null))
        // RepeatMode.All, B joue en dernier de [A, B] : rien ne suit dans ce
        // passage, et A revient.
        assertEquals("Voir la file — la file reprend avec A", queueButtonDescription(0, "A"))
    }

    @Test
    fun `la fin de la file dit ce qui vient selon la repetition`() {
        assertEquals("Fin de la file.", queueEndNote(RepeatMode.Off))
        assertEquals("La file reprend ensuite au début.", queueEndNote(RepeatMode.All))
        assertEquals("Ce titre se répète ensuite.", queueEndNote(RepeatMode.One))
    }

    @Test
    fun `les comptes suivent le pluriel francais`() {
        assertEquals("0 morceau", countOf(0, "morceau", "morceaux"))
        assertEquals("1 morceau", countOf(1, "morceau", "morceaux"))
        assertEquals("2 morceaux", countOf(2, "morceau", "morceaux"))
    }
}
