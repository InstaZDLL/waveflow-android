package app.waveflow.ui.library

import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.parTitre
import app.waveflow.testing.albumCopie
import app.waveflow.testing.artisteCopie
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.navigation.LibraryTab
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les listes qui mêlent l'appareil et la copie du serveur : leur ordre, leurs
 * égalités, et ce que chaque filtre en garde (`docs/bibliotheque-unifiee.md`,
 * U9 à U11, U18, U22 et C3).
 */
@RunWith(RobolectricTestRunner::class)
class ListesMeleesTest {

    private val appareil = Library(
        isLoading = false,
        songs = listOf(
            song(1L, "Émilie", artist = "Zoé", artistId = 1L, album = "Mer", albumId = 10L, addedAtMs = 20L),
            song(2L, "Aube", artist = "Björk", artistId = 2L, album = "The Wall", albumId = 20L, addedAtMs = 40L),
            song(3L, "Nuit", artist = null, artistId = 3L, album = null, albumId = 30L, addedAtMs = 60L),
        ).parTitre(),
    )

    private val serveur = copieDe(
        titres = listOf(
            titreCopie("s3", "Zeste", artiste = null, ajouteLeMs = null),
            titreCopie("s1", "Brume", artiste = "The Beatles", ajouteLeMs = 30L),
            titreCopie("s2", "Foudre", artiste = "Abba", ajouteLeMs = 50L),
        ),
        albums = listOf(
            albumCopie("a2", "Nevermind", artiste = "Nirvana", ajouteLeMs = null),
            albumCopie("a1", "Abbey Road", artiste = "The Beatles", ajouteLeMs = 50L),
        ),
        artistes = listOf(
            artisteCopie("p2", "Les Rita Mitsouko", titres = 5),
            artisteCopie("p1", "Abba", titres = 1),
        ),
    )

    private val listes = ListesMelees(appareil, serveur)

    private fun <A, S> Rangee<A, S>.noms(
        filtre: FiltreDeSource = FiltreDeSource.Tout,
        appareil: (A) -> String,
        serveur: (S) -> String,
    ) = sous(filtre).map {
        when (it) {
            is ElementDeListe.DeLAppareil -> appareil(it.element)
            is ElementDeListe.DuServeur -> "☁" + serveur(it.element)
        }
    }

    private fun titres(ordre: SortOrder, filtre: FiltreDeSource = FiltreDeSource.Tout, de: ListesMelees = listes) =
        de.titres(ordre).noms(filtre, { it.title }, { it.titre.title })

    private fun albums(ordre: SortOrder, filtre: FiltreDeSource = FiltreDeSource.Tout, de: ListesMelees = listes) =
        de.albums(ordre).noms(filtre, { it.title }, { it.album.title })

    private fun artistes(ordre: SortOrder, filtre: FiltreDeSource = FiltreDeSource.Tout, de: ListesMelees = listes) =
        de.artistes(ordre).noms(filtre, { it.name }, { it.artiste.name })

    @Test
    fun `les titres des deux sources suivent une seule regle dans chaque ordre`() {
        assertEquals(listOf("Aube", "☁Brume", "Émilie", "☁Foudre", "Nuit", "☁Zeste"), titres(SortOrder.Titre))
        // Sans artiste, après tous les artistes nommés (U9).
        assertEquals(listOf("☁Foudre", "☁Brume", "Aube", "Émilie", "Nuit", "☁Zeste"), titres(SortOrder.Artiste))
        // Un ajout que le serveur ne dit pas, en dernier.
        assertEquals(listOf("Nuit", "☁Foudre", "Aube", "☁Brume", "Émilie", "☁Zeste"), titres(SortOrder.Ajout))
    }

    @Test
    fun `les albums des deux sources suivent une seule regle dans chaque ordre`() {
        assertEquals(listOf("☁Abbey Road", "Mer", "☁Nevermind", "The Wall", "Album inconnu"), albums(SortOrder.Titre))
        assertEquals(listOf("☁Abbey Road", "The Wall", "☁Nevermind", "Mer", "Album inconnu"), albums(SortOrder.Artiste))
        assertEquals(listOf("Album inconnu", "☁Abbey Road", "The Wall", "Mer", "☁Nevermind"), albums(SortOrder.Ajout))
    }

    @Test
    fun `les artistes se rangent par nom ou par titres, l'inconnu toujours en dernier`() {
        assertEquals(
            listOf("☁Abba", "Björk", "☁Les Rita Mitsouko", "Zoé", "Artiste inconnu"),
            artistes(SortOrder.Nom),
        )
        assertEquals(
            listOf("☁Les Rita Mitsouko", "☁Abba", "Björk", "Zoé", "Artiste inconnu"),
            artistes(SortOrder.Pistes),
        )
        val fourni = Library(isLoading = false, songs = (1L..9L).map { song(it, artist = null, artistId = 1L) })
        assertEquals(
            listOf("☁Les Rita Mitsouko", "☁Abba", "Artiste inconnu"),
            artistes(SortOrder.Pistes, de = ListesMelees(fourni, serveur)),
        )
    }

    @Test
    fun `une egalite entiere montre l'appareil d'abord, puis suit l'identifiant`() {
        // Les deux sources arrivent à rebours de leurs identifiants.
        val egaux = ListesMelees(
            Library(
                isLoading = false,
                songs = listOf(8L, 7L).map { song(it, "Aube", artist = "A$it", album = "Mer", albumId = it) },
            ),
            copieDe(
                titres = listOf("s9", "s1").map { titreCopie(it, "Aube") },
                albums = listOf("a9", "a1").map { albumCopie(it, "Mer") },
                artistes = listOf("p9", "p1").map { artisteCopie(it, "A7") },
            ),
        )

        assertEquals(
            listOf("7", "8", "☁s1", "☁s9"),
            egaux.titres(SortOrder.Titre).noms(appareil = { "${it.id}" }, serveur = { it.titre.id }),
        )
        assertEquals(
            listOf("7", "8", "☁a1", "☁a9"),
            egaux.albums(SortOrder.Titre).noms(appareil = { "${it.id}" }, serveur = { it.album.id }),
        )
        assertEquals(
            listOf("7", "☁p1", "☁p9", "8"),
            egaux.artistes(SortOrder.Nom).noms(appareil = { "${it.id}" }, serveur = { it.artiste.id }),
        )
    }

    @Test
    fun `une egalite d'artiste, d'ajout ou de compte garde l'ordre des titres ou des noms`() {
        val egaux = ListesMelees(
            Library(
                isLoading = false,
                songs = listOf(song(1L, "Zeste", artist = "Zoé", album = "Zut", addedAtMs = 5L)),
            ),
            copieDe(
                titres = listOf(titreCopie("s1", "Aube", artiste = "Zoé", ajouteLeMs = 5L)),
                albums = listOf(albumCopie("a1", "Mer", artiste = "Zoé", ajouteLeMs = 5L)),
                artistes = listOf(artisteCopie("p1", "Abba", titres = 1)),
            ),
        )

        for (ordre in listOf(SortOrder.Artiste, SortOrder.Ajout)) {
            assertEquals(ordre.label, listOf("☁Aube", "Zeste"), titres(ordre, de = egaux))
            assertEquals(ordre.label, listOf("☁Mer", "Zut"), albums(ordre, de = egaux))
        }
        assertEquals(listOf("☁Abba", "Zoé"), artistes(SortOrder.Pistes, de = egaux))
    }

    @Test
    fun `chaque source garde sous son filtre l'ordre qu'elle a sous tout`() {
        val seul = ListesMelees(appareil)
        val lus = buildList<(FiltreDeSource, ListesMelees) -> List<String>> {
            for (ordre in sortOrdersFor(LibraryTab.Songs)) {
                add { filtre, de -> titres(ordre, filtre, de) }
                add { filtre, de -> albums(ordre, filtre, de) }
            }
            for (ordre in sortOrdersFor(LibraryTab.Artists)) add { filtre, de -> artistes(ordre, filtre, de) }
        }

        for (lire in lus) {
            val tout = lire(FiltreDeSource.Tout, listes)
            assertEquals(tout.filterNot { it.startsWith("☁") }, lire(FiltreDeSource.Appareil, listes))
            assertEquals(tout.filter { it.startsWith("☁") }, lire(FiltreDeSource.Serveur, listes))
            // Et l'appareil sans session se range comme avec elle.
            assertEquals(lire(FiltreDeSource.Appareil, listes), lire(FiltreDeSource.Tout, seul))
        }
    }

    @Test
    fun `la file ne tient que les titres de sa source, dans l'ordre affiche`() {
        val parArtiste = listes.titres(SortOrder.Artiste)

        assertEquals(listOf("Aube", "Émilie", "Nuit"), parArtiste.fileDeLAppareil().map { it.title })
        assertEquals(listOf("Foudre", "Brume", "Zeste"), parArtiste.fileDuServeur().map { it.titre.title })
    }

    @Test
    fun `apres une relecture, tout garde les lignes du serveur, et l'appareil se montre deja`() {
        val appareil = Library(isLoading = false, songs = listOf(song(1L, "Aube")))
        val montrees = ListesMelees(Library(isLoading = false), copieDe(titres = listOf(titreCopie("s1", "Ciel"))))

        val etape = ListesMelees(appareil, enAttendant = montrees, apresRelecture = true).titres(null)
        assertEquals(etape.sous(FiltreDeSource.Serveur), etape.sous(FiltreDeSource.Tout))
        assertEquals(1, etape.fileDuServeur().size)
        assertEquals(1, etape.sous(FiltreDeSource.Appareil).size)

        // Sans ligne du serveur à garder, l'appareil n'a rien à attendre.
        val vides = ListesMelees(Library(isLoading = false), copieDe())
        val seul = ListesMelees(appareil, enAttendant = vides, apresRelecture = true).titres(null)
        assertEquals(1, seul.sous(FiltreDeSource.Tout).size)
    }

    @Test
    fun `preparer range les trois listes d'avance`() {
        // Un élément lu après coup dirait un tri fait pendant une composition.
        var lectures = 0
        fun <T> espionnee(elements: List<T>) = object : AbstractList<T>() {
            override val size get() = elements.size
            override fun get(index: Int) = elements[index].also { lectures++ }
        }
        val espion = ListesMelees(
            appareil,
            copieDe(espionnee(serveur.titres), espionnee(serveur.albums), espionnee(serveur.artistes)),
        ).preparer()
        lectures = 0

        for (ordre in SortOrder.entries) {
            albums(ordre, de = espion)
            artistes(ordre, de = espion)
            titres(ordre, de = espion)
        }
        assertEquals(0, lectures)
    }

    @Test
    fun `rien ne se fusionne, ni entre les sources ni entre deux bibliotheques`() {
        val doubles = ListesMelees(
            Library(isLoading = false, songs = listOf(song(1L, "Aube", artist = "Zoé", album = "Mer"))),
            copieDe(
                titres = listOf(titreCopie("s1", "Aube", artiste = "Zoé")),
                albums = listOf(albumCopie("a1", "Mer", artiste = "Zoé")),
                artistes = listOf(artisteCopie("p1", "Zoé"), artisteCopie("p2", "Zoé", bibliotheque = "b2")),
            ),
        )

        assertEquals(listOf("Aube", "☁Aube"), titres(SortOrder.Titre, de = doubles))
        assertEquals(listOf("Mer", "☁Mer"), albums(SortOrder.Titre, de = doubles))
        assertEquals(listOf("Zoé", "☁Zoé", "☁Zoé"), artistes(SortOrder.Nom, de = doubles))
    }

    @Test
    fun `un artiste du serveur sans aucun titre a lui ne se montre pas`() {
        val copie = copieDe(artistes = listOf(artisteCopie("p1", "Compositeur", titres = 0), artisteCopie("p2", "Zoé")))

        assertEquals(listOf("☁Zoé"), artistes(SortOrder.Nom, de = ListesMelees(Library(isLoading = false), copie)))
    }

    @Test
    fun `les listes disent les bibliotheques qu'elles montrent, celles d'avant pendant le melange`() {
        val vide = Library(isLoading = false)
        val montrees = ListesMelees(vide, copieDe(bibliotheques = setOf("b1", "b2")))

        assertEquals(setOf("b1", "b2"), montrees.copiees)
        assertEquals(setOf("b1", "b2"), ListesMelees(vide, enAttendant = montrees).copiees)
        assertEquals(emptySet<String>(), montrees.appareilSeul.copiees)
    }
}
