package app.waveflow.model

import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Une station demandée de la voix, à côté de la bibliothèque : R13 et R14 de
 * `docs/recherche-vocale.md`.
 *
 * La bibliothèque a un morceau dont le titre contient « fip » sans l'être, un
 * album « Nova » qui porte exactement le nom d'une station, et un album
 * « Radio Nostalgie Live » qui commence comme une autre.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceSearchStationsTest {

    private val library = Library(
        isLoading = false,
        songs = listOf(
            song(1L, "Fipsy Blues", artist = "Trio", artistId = 10L, album = "Blues", albumId = 100L),
            song(2L, "Nova", artist = "Comète", artistId = 20L, album = "Nova", albumId = 200L),
            song(3L, "Ondes", artist = "Live Band", artistId = 30L, album = "Radio Nostalgie Live", albumId = 300L),
        ),
    )

    private val stations = listOf(
        station("1", "Radio Nova"),
        station("2", "FIP"),
        station("3", "Fip Jazz"),
        station("4", "Nova"),
        station("5", "Radio Nostalgie"),
    )

    private fun station(id: String, nom: String) =
        RadioStation(id = id, name = nom, streamUrl = "http://radio.example/$id", artworkUri = null)

    private fun choix(query: String, focus: VoiceFocus = VoiceFocus.Unspecified) =
        library.voiceSearch(VoiceRequest(query, focus), stations)

    private fun stationJouee(query: String, focus: VoiceFocus = VoiceFocus.Unspecified): String? =
        (choix(query, focus) as? VoiceChoice.Station)?.station?.id

    @Test
    fun `R13 sous le focus radio, la station nommee exactement`() {
        // « Fip Jazz » commence aussi par « fip » : le nom exact passe devant.
        assertEquals("2", stationJouee("fip", VoiceFocus.Radio))
    }

    @Test
    fun `R13 sous le focus radio, a defaut la premiere qui commence par la phrase, puis qui la contient`() {
        assertEquals("3", stationJouee("fip ja", VoiceFocus.Radio))
        assertEquals("5", stationJouee("nostalgie", VoiceFocus.Radio))
    }

    @Test
    fun `R13 sous le focus radio, sans station qui convienne, la bibliotheque repond`() {
        assertEquals(VoiceChoice.Songs(listOf(library.songs[2])), choix("Ondes", VoiceFocus.Radio))
    }

    @Test
    fun `R14 sans focus, la station nommee passe devant un morceau qui ne fait que la contenir`() {
        // « Fipsy Blues » commence par « fip » : sans R14, le moteur le jouerait.
        assertEquals("2", stationJouee("FIP"))
    }

    @Test
    fun `R14 sans focus, un nom exact de la bibliotheque passe devant la station du meme nom`() {
        assertEquals(VoiceChoice.Songs(listOf(library.songs[1])), choix("Nova"))
    }

    @Test
    fun `R14 sans focus, un nom de la bibliotheque qui commence par la phrase passe devant une station`() {
        // L'album « Radio Nostalgie Live » commence par la phrase ; la station
        // « Radio Nostalgie » aussi, sans l'être.
        assertEquals(VoiceChoice.Songs(listOf(library.songs[2])), choix("Radio Nost"))
    }

    @Test
    fun `R14 sans focus, une station qui ressemble quand la bibliotheque ne trouve rien`() {
        assertEquals("3", stationJouee("jazz"))
    }

    @Test
    fun `sans station, rien de change`() {
        assertEquals(
            VoiceChoice.Songs(library.voiceSearch(VoiceRequest("Fip"))),
            library.voiceSearch(VoiceRequest("Fip"), emptyList()),
        )
    }

    @Test
    fun `les stations ne se lisent que si la bibliotheque ne repond pas exactement`() {
        assertFalse("un album nommé exactement", library.voiceSearchNeedsStations(VoiceRequest("Nova")))
        assertFalse("mets de la musique", library.voiceSearchNeedsStations(VoiceRequest("")))
        assertFalse(
            "un focus de la bibliothèque satisfait",
            library.voiceSearchNeedsStations(VoiceRequest("x", VoiceFocus.Album, album = "Blues")),
        )
        assertTrue("un nom inexact", library.voiceSearchNeedsStations(VoiceRequest("FIP")))
        assertTrue("le focus radio", library.voiceSearchNeedsStations(VoiceRequest("Nova", VoiceFocus.Radio)))
    }
}
