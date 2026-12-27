package app.waveflow.model

import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Un artiste et ce qu'il joue dans la même phrase : R17 de
 * `docs/recherche-vocale.md`.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceSearchPartageTest {

    /** Dans l'ordre de la bibliothèque, par titre : « Magical » d'une autre vient avant celui de TWICE. */
    private val library = Library(
        isLoading = false,
        songs = listOf(
            song(1L, "Come As You Are", artist = "Nirvana", artistId = 10L, album = "Nevermind", albumId = 100L),
            song(2L, "Keeper", artist = "TWICE", artistId = 20L, album = "Strategy", albumId = 200L, trackNumber = 2),
            song(3L, "Magical", artist = "Autre", artistId = 30L, album = "Tours", albumId = 300L),
            song(4L, "Magical", artist = "TWICE", artistId = 20L, album = "Strategy", albumId = 200L, trackNumber = 1),
            song(5L, "Magical Night", artist = "Autre", artistId = 30L, album = "Tours", albumId = 300L),
            song(6L, "So Magical", artist = "TWICE", artistId = 20L, album = "Dive", albumId = 400L),
            song(7L, "What Is Love? (Live)", artist = "TWICE", artistId = 20L, album = "Dive", albumId = 400L),
        ),
    )

    private fun Library.joue(query: String, focus: VoiceFocus = VoiceFocus.Unspecified): List<Long> =
        voiceSearch(VoiceRequest(query, focus)).map { it.id }

    private fun de(vararg songs: Song) = Library(isLoading = false, songs = songs.toList())

    /** Le titre de l'artiste, ses autres morceaux que « Magical » trouve, puis ceux des autres. */
    private val magicalDeTwice = listOf(4L, 6L, 3L, 5L)

    @Test
    fun `R17 un artiste et un titre, dans les deux ordres`() {
        assertEquals(magicalDeTwice, library.joue("TWICE Magical"))
        assertEquals(magicalDeTwice, library.joue("Magical TWICE"))
        assertEquals(magicalDeTwice, library.joue("twice mágical"))
    }

    @Test
    fun `R17 un titre propre a plusieurs artistes joue celui de l'artiste nomme`() {
        assertEquals(3L, library.joue("Magical Autre").first())
        assertEquals(4L, library.joue("Magical TWICE").first())
    }

    @Test
    fun `R17 un artiste et un album jouent l'album dans l'ordre du disque`() {
        assertEquals(listOf(1L), library.joue("Nevermind Nirvana"))
        assertEquals(listOf(4L, 2L), library.joue("TWICE Strategy"))
    }

    @Test
    fun `R17 un album de meme nom passe avant le titre, un titre exact avant un album qui commence pareil`() {
        val eponyme = de(
            song(1L, "Dive", artist = "TWICE", artistId = 20L, album = "Singles", albumId = 1L),
            song(2L, "Hare", artist = "TWICE", artistId = 20L, album = "Dive", albumId = 2L),
        )
        assertEquals(listOf(2L), eponyme.joue("TWICE Dive"))

        val commence = de(
            song(1L, "Dive", artist = "TWICE", artistId = 20L, album = "Singles", albumId = 1L),
            song(2L, "Hare", artist = "TWICE", artistId = 20L, album = "Dive Deluxe", albumId = 2L),
        )
        assertEquals(1L, commence.joue("TWICE Dive").first())
        assertEquals(listOf(2L), commence.joue("TWICE Dive Deluxe"))
    }

    @Test
    fun `R17 le debut du titre suffit, par mots entiers`() {
        assertEquals(listOf(7L), library.joue("TWICE What Is Love"))
        assertEquals(listOf(7L), library.joue("What is TWICE"))
        assertEquals(listOf(1L), library.joue("Nirvana come as you"))
        // Un album qui commence par le reste passe avant un morceau.
        val album = de(
            song(1L, "Dive In", artist = "TWICE", artistId = 20L, album = "Singles", albumId = 1L),
            song(2L, "Hare", artist = "TWICE", artistId = 20L, album = "Dive Deluxe", albumId = 2L),
        )
        assertEquals(listOf(2L), album.joue("TWICE Dive"))
    }

    @Test
    fun `R17 toute la phrase doit s'expliquer, et par des mots entiers`() {
        listOf(
            "TWICE bonjour",
            "bonjour TWICE",
            "TWICE Magical bonjour",
            "bonjour Magical TWICE",
            "TWICE Mag",
            "TWICE agical",
            "TWICEMagical",
            "TWIC Magical",
            "Nirvana Magical",
            "Magical Nevermind",
            "TWICE TWICE",
            // Un mot du milieu du titre n'en est pas le début.
            "TWICE Love",
        ).forEach { assertEquals(it, emptyList<Long>(), library.joue(it)) }
    }

    @Test
    fun `R17 un mot de liaison peut preceder l'artiste, et lui seul`() {
        listOf("de", "du", "des", "par", "by").forEach {
            assertEquals(it, magicalDeTwice, library.joue("Magical $it TWICE"))
        }
        assertEquals(listOf(1L), library.joue("Nevermind de Nirvana"))
        val indochine = de(song(1L, "L'Aventurier", artist = "Indochine", album = "Péril"))
        assertEquals(listOf(1L), indochine.joue("L’aventurier d’Indochine"))

        listOf("TWICE de Magical", "Magical et TWICE", "de TWICE", "Magical de").forEach {
            assertEquals(it, emptyList<Long>(), library.joue(it))
        }
    }

    @Test
    fun `R17 un nom qui contient un mot de liaison reste entier`() {
        val standBy = song(1L, "Stand", artist = "Oasis", artistId = 1L, album = "A", albumId = 1L)
        val entier = song(2L, "Stand By", artist = "Oasis", artistId = 1L, album = "B", albumId = 2L)
        assertEquals(2L, de(standBy, entier).joue("Stand By Oasis").first())
        assertEquals(listOf(1L), de(standBy).joue("Stand By Oasis"))

        // « De Palmas » est l'artiste, pas « de » puis « Palmas ».
        val palmas = song(3L, "Sur la route", artist = "Palmas", artistId = 3L, album = "C", albumId = 3L)
        val dePalmas = song(4L, "Sur la route", artist = "De Palmas", artistId = 4L, album = "D", albumId = 4L)
        assertEquals(4L, de(palmas, dePalmas).joue("Sur la route De Palmas").first())
    }

    @Test
    fun `R17 un nom entier passe avant l'album qu'on trouverait en otant la liaison`() {
        val album = song(1L, "Rockin' Chair", artist = "Oasis", artistId = 1L, album = "Stand", albumId = 1L)
        val entier = song(2L, "Stand By", artist = "Oasis", artistId = 1L, album = "B", albumId = 2L)
        assertEquals(2L, de(album, entier).joue("Stand By Oasis").first())

        val palmas = song(3L, "Autre", artist = "Palmas", artistId = 3L, album = "Sur la route", albumId = 3L)
        val dePalmas = song(4L, "Sur la route", artist = "De Palmas", artistId = 4L, album = "D", albumId = 4L)
        assertEquals(4L, de(palmas, dePalmas).joue("Sur la route De Palmas").first())
    }

    @Test
    fun `R17 de deux artistes de meme longueur, celui qui ouvre la phrase`() {
        val deux = de(
            song(1L, "Magical", artist = "TWICE", artistId = 1L, album = "A", albumId = 1L),
            song(2L, "Twice", artist = "Magical", artistId = 2L, album = "B", albumId = 2L),
        )

        assertEquals(1L, deux.joue("TWICE Magical").first())
        assertEquals(2L, deux.joue("Magical TWICE").first())
    }

    @Test
    fun `R17 un titre exact passe avant un debut de titre, meme d'un artiste plus long`() {
        val deux = de(
            song(1L, "Route Six", artist = "De Palmas", artistId = 1L, album = "A", albumId = 1L),
            song(2L, "Route", artist = "Palmas", artistId = 2L, album = "B", albumId = 2L),
        )

        assertEquals(2L, deux.joue("Route de Palmas").first())
    }

    @Test
    fun `R17 un album sans tag n'a pas de nom`() {
        val sansAlbum = de(song(1L, "Keeper", artist = "TWICE", album = "<unknown>"))

        assertEquals(emptyList<Long>(), sansAlbum.joue("TWICE album"))
        assertEquals(emptyList<Long>(), sansAlbum.joue("TWICE album inconnu"))
    }

    @Test
    fun `R17 un signe porte par une lettre ne coupe pas le mot`() {
        // Décomposé, « ガ » est « カ » suivi de son signe.
        val japonais = de(song(1L, "ガラス", artist = "TWICE", album = "A"))

        assertEquals(listOf(1L), japonais.joue("TWICE ガラス"))
        assertEquals(emptyList<Long>(), japonais.joue("TWICE カ"))
    }

    @Test
    fun `R17 un emoji n'est pas un mot`() {
        // « ❤️ » est un symbole suivi d'un signe, sans lettre pour le porter.
        val emoji = de(song(1L, "Hello ❤️ World", artist = "Nova ❤️", album = "A"))

        assertEquals(listOf(1L), emoji.joue("Nova Hello World"))
    }

    @Test
    fun `R17 la ponctuation des tags ne compte pas`() {
        val acdc = de(
            song(1L, "Don’t Stop!", artist = "AC/DC", artistId = 1L, album = "A", albumId = 1L),
            song(2L, "Other", artist = "???", artistId = 2L, album = "B", albumId = 2L),
        )

        assertEquals(listOf(1L), acdc.joue("AC DC don't stop"))
        // Un nom sans aucun mot n'est nommé par aucune phrase, et un artiste
        // seul ne laisse rien à chercher.
        assertEquals(emptyList<Long>(), acdc.joue("other,"))
        assertEquals(emptyList<Long>(), acdc.joue("AC DC"))
    }

    @Test
    fun `R17 l'artiste d'album nomme aussi le morceau`() {
        val invitee = de(
            song(
                1L,
                "Strategy",
                artist = "TWICE, Megan Thee Stallion",
                album = "Mini",
                albumArtist = "TWICE",
            ),
        )

        assertEquals(listOf(1L), invitee.joue("TWICE Strategy"))
    }

    @Test
    fun `R17 un artiste inconnu n'est pas un nom`() {
        val sansTag = de(song(1L, "Magical", artist = "<unknown>", album = "A"))

        assertEquals(emptyList<Long>(), sansTag.joue("Magical unknown"))
        assertEquals(emptyList<Long>(), sansTag.joue("Magical artiste inconnu"))
    }

    @Test
    fun `R17 un focus sans complement, ou que ses complements ne satisfont pas, y retombe`() {
        listOf(VoiceFocus.Song, VoiceFocus.Artist, VoiceFocus.Album, VoiceFocus.Radio).forEach { focus ->
            assertEquals("$focus", magicalDeTwice, library.joue("TWICE Magical", focus))
        }
        val malDecoupee = VoiceRequest("TWICE Magical", VoiceFocus.Song, artist = "Magical", title = "TWICE Magical")
        assertEquals(magicalDeTwice, library.voiceSearch(malDecoupee).map { it.id })
    }

    @Test
    fun `R17 ce que la phrase entiere trouve deja passe devant`() {
        // Un titre, un album et un artiste qui ne font que contenir la phrase.
        listOf(
            song(9L, "Le TWICE Magical", artist = "Autre", artistId = 30L, album = "Tours", albumId = 300L),
            song(9L, "Zut", artist = "Autre", artistId = 30L, album = "Le TWICE Magical", albumId = 900L),
            song(9L, "Zut", artist = "Le TWICE Magical", artistId = 90L, album = "Zut", albumId = 900L),
        ).forEach { deja ->
            assertEquals(listOf(9L), Library(isLoading = false, songs = library.songs + deja).joue("TWICE Magical"))
        }
    }

    @Test
    fun `R17 une tres longue phrase se partage comme une courte`() {
        val titre = List(LONGUE_PHRASE) { "mot$it" }.joinToString(" ")
        val longue = Library(isLoading = false, songs = library.songs + song(8L, titre, artist = "TWICE"))

        assertEquals(listOf(8L), longue.joue("TWICE $titre"))
        assertEquals(listOf(8L), longue.joue("$titre de TWICE"))
        assertEquals(emptyList<Long>(), longue.joue("TWICE $titre bonjour"))
    }

    @Test
    fun `R17 un artiste ne se cherche pas au-dela du plus long nom de la bibliotheque`() {
        // La borne du coût, sans horloge : deux tailles, quelle que soit la phrase.
        val artistes = listOf(listOf("twice"), listOf("de", "palmas"))

        assertEquals(listOf(2, 1), taillesDArtiste(LONGUE_PHRASE, artistes).toList())
        assertEquals("il reste un mot pour le nom", listOf(1), taillesDArtiste(2, artistes).toList())
        assertEquals(emptyList<Int>(), taillesDArtiste(1, artistes).toList())
        assertEquals(emptyList<Int>(), taillesDArtiste(0, artistes).toList())
        assertEquals("sans artiste", emptyList<Int>(), taillesDArtiste(LONGUE_PHRASE, emptyList()).toList())
    }

    // --- À côté des stations (R14) ---

    private fun station(nom: String) =
        RadioStation(id = "9", name = nom, streamUrl = "http://radio.example/9", artworkUri = null)

    @Test
    fun `R14 une station qui contient la phrase passe avant le partage`() {
        listOf("TWICE Magical", "TWICE Magical Radio", "Radio TWICE Magical").map(::station).forEach {
            assertEquals(
                VoiceChoice.Station(it),
                library.voiceSearch(VoiceRequest("TWICE Magical"), listOf(it)),
            )
        }
    }

    @Test
    fun `R14 le partage passe avant une station mal entendue`() {
        val choix = library.voiceSearch(VoiceRequest("TWICE Magical"), listOf(station("TWICE Magicat")))

        assertEquals(magicalDeTwice, (choix as VoiceChoice.Songs).songs.map { it.id })
    }

    @Test
    fun `R14 une phrase que le partage explique lit quand meme les stations`() {
        assertTrue(library.voiceSearchNeedsStations(VoiceRequest("TWICE Magical")))
    }

    private companion object {
        /** En mots. */
        const val LONGUE_PHRASE = 5_000
    }
}
