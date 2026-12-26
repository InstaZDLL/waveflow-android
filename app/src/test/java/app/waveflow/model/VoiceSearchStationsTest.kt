package app.waveflow.model

import android.os.Bundle
import android.provider.MediaStore
import app.waveflow.playback.voiceRequestOf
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

    // --- Une station mal entendue (R14, dernière étape) ---

    private val premiere = station("9", "RTS La Première")

    private fun malEntendue(query: String, vararg stations: RadioStation, focus: VoiceFocus = VoiceFocus.Unspecified) =
        library.voiceSearch(VoiceRequest(query, focus), stations.toList())

    private val rien = VoiceChoice.Songs(emptyList())

    @Test
    fun `R14 la phrase relevee au micro de la voiture joue la station`() {
        // Telle que l'Assistant l'a envoyée le 25/12 : une lettre fausse, « la
        // radio » retirée, et un focus qui ne dit rien.
        val extras = Bundle().apply {
            putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putString("user_query_language", "fr-FR")
        }

        val choix = library.voiceSearch(voiceRequestOf("RTL La Première", extras), listOf(premiere))

        assertEquals(VoiceChoice.Station(premiere), choix)
    }

    @Test
    fun `R14 une lettre changee, ajoutee ou retiree, pas deux`() {
        listOf("RTL La Première", "RTSS La Première", "RT La Première", "RTS La Premièr", "ARTS La Première").forEach {
            assertEquals(it, VoiceChoice.Station(premiere), malEntendue(it, premiere))
        }
        listOf("RTL La Dernière", "RTL La Premièr", "La Première RTL", "RST La Première").forEach {
            assertEquals(it, rien, malEntendue(it, premiere))
        }
    }

    @Test
    fun `R13 sous le focus radio aussi, une lettre d'ecart joue la station`() {
        assertEquals(
            VoiceChoice.Station(premiere),
            malEntendue("RTL La Première", premiere, focus = VoiceFocus.Radio),
        )
    }

    @Test
    fun `R14 un nom court ne souffre aucune faute`() {
        assertEquals(rien, malEntendue("RTL 2", station("1", "RTS 2")))
        assertEquals(rien, malEntendue("RTL Info", station("1", "RTS Info")))
        // Neuf lettres, puis dix : la limite, de part et d'autre.
        assertEquals(rien, malEntendue("Radio Mova", station("1", "Radio Nova")))
        val dix = station("2", "Radio Novas")
        assertEquals(VoiceChoice.Station(dix), malEntendue("Radio Movas", dix))
    }

    @Test
    fun `R14 un chiffre n'est pas une faute`() {
        assertEquals(rien, malEntendue("France Bleu 1", station("1", "France Bleu 2")))
        assertEquals(rien, malEntendue("France Bleue 12", station("1", "France Bleue 1")))
    }

    @Test
    fun `R14 deux stations a une lettre ne se departagent pas`() {
        assertEquals(rien, malEntendue("RTL La Première", premiere, station("8", "RTB La Première")))
    }

    @Test
    fun `R14 ce qui repond deja passe devant une station a une lettre`() {
        // Un morceau, un artiste et un album qui ne font que contenir la
        // phrase, puis une station qui la contient.
        val phrase = "RTL La Première"
        listOf(
            song(1L, "Hymne de RTL La Première", artist = "Trio", album = "Blues"),
            song(1L, "Hymne", artist = "Les Amis de RTL La Première", album = "Blues"),
            song(1L, "Hymne", artist = "Trio", album = "Vive RTL La Première"),
        ).forEach { morceau ->
            assertEquals(
                VoiceChoice.Songs(listOf(morceau)),
                Library(isLoading = false, songs = listOf(morceau))
                    .voiceSearch(VoiceRequest(phrase), listOf(premiere)),
            )
        }
        val contient = station("8", "Radio RTL La Première")
        assertEquals(VoiceChoice.Station(contient), malEntendue(phrase, premiere, contient))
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
