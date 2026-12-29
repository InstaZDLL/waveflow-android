package app.waveflow.ui.library

import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.testing.SESSION_DE_TEST
import app.waveflow.testing.albumCopie
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.navigation.LibraryTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que la bibliothèque montre selon la session, le filtre, la permission et
 * la copie (`docs/bibliotheque-unifiee.md`, U4 à U7, U13 et U16).
 */
@RunWith(RobolectricTestRunner::class)
class VueDeLaBibliothequeTest {

    private val lue = Library(isLoading = false, songs = listOf(song(1L, "Aube"), song(2L, "Brume")))
    private val copie = copieDe(titres = listOf(titreCopie("s1", "Ciel")))
    private val copiee = EtatDuCatalogue(SESSION_DE_TEST, listOf(BibliothequeDuCompte("b1", "Rock", true, false)))
    private val neuve = EtatDuCatalogue(
        SESSION_DE_TEST,
        listOf(BibliothequeDuCompte("b1", "Rock", copiee = false, releveDu = true)),
        Liaison.FACTUREE,
    )

    private fun etat(
        filtre: FiltreDeSource,
        appareil: Library = lue,
        contenu: ContenuDuCatalogue.Pret? = copie,
        catalogue: EtatDuCatalogue = copiee,
        lecture: LectureDeLaCopie = LectureDeLaCopie.PRETE,
        session: SessionDesignee? = SESSION_DE_TEST,
    ) = EtatDeLaBibliotheque(session, filtre, ListesMelees(appareil, contenu), lecture, catalogue)

    private fun vue(etat: EtatDeLaBibliotheque, tab: LibraryTab = LibraryTab.Songs, sansPermission: Boolean = false) =
        vueDe(etat, tab, sortOrderOf(tab, null), sansPermission)

    @Test
    fun `sans session, l'appareil seul, sans filtre ni marque`() {
        // La valeur « Serveur » d'un compte fermé ne s'applique pas (U5).
        val vue = vue(EtatDeLaBibliotheque(filtre = FiltreDeSource.Serveur, listes = ListesMelees(lue)))

        assertNull(vue.session)
        assertEquals(2, vue.nombre)
        assertFalse(vue.marques)
        assertNull(vue.message)
    }

    @Test
    fun `le filtre montre sa source, et la marque ne vaut que sous tout`() {
        assertEquals(3, vue(etat(FiltreDeSource.Tout)).nombre)
        assertTrue(vue(etat(FiltreDeSource.Tout)).marques)
        assertEquals(2, vue(etat(FiltreDeSource.Appareil)).nombre)
        assertFalse(vue(etat(FiltreDeSource.Appareil)).marques)
        assertEquals(1, vue(etat(FiltreDeSource.Serveur)).nombre)
        assertFalse(vue(etat(FiltreDeSource.Serveur)).marques)
    }

    @Test
    fun `une liste que le filtre vide le dit, garde son filtre et propose de revenir a tout`() {
        // La copie n'a que des titres : ni album, ni artiste.
        val serveur = vue(etat(FiltreDeSource.Serveur), LibraryTab.Albums)
        assertEquals("Aucun album sur le serveur.", serveur.message?.titre)
        assertEquals(ActionDuMessage.TOUT_MONTRER, serveur.message?.action)
        assertNotNull("le filtre reste", serveur.session)

        val vide = Library(isLoading = false)
        for ((tab, titre) in listOf(
            LibraryTab.Albums to "Aucun album sur l'appareil.",
            LibraryTab.Artists to "Aucun artiste sur l'appareil.",
            LibraryTab.Songs to "Aucun titre sur l'appareil.",
        )) {
            val appareil = vue(etat(FiltreDeSource.Appareil, appareil = vide), tab)
            assertEquals(titre, appareil.message?.titre)
            assertEquals(ActionDuMessage.TOUT_MONTRER, appareil.message?.action)
        }
    }

    @Test
    fun `sous tout, un appareil vide laisse parler le serveur`() {
        val vide = Library(isLoading = false)

        assertNull(vue(etat(FiltreDeSource.Tout, appareil = vide)).message)
        val rien = vue(etat(FiltreDeSource.Tout, appareil = vide, contenu = null))
        assertEquals("Aucun morceau sur l'appareil.", rien.message?.titre)
        assertNull(rien.message?.action)
        // La copie n'a que des titres ; l'appareil a tout, mais rien ici.
        assertNull(vue(etat(FiltreDeSource.Tout), LibraryTab.Albums).message)
    }

    @Test
    fun `un appareil illisible ne cache pas le serveur sous tout`() {
        val enEchec = Library(isLoading = false, errorMessage = "Accès refusé", songs = lue.songs)

        val tout = vue(etat(FiltreDeSource.Tout, appareil = enEchec))
        assertEquals("La bibliothèque n'a pas pu être lue.", tout.message?.titre)
        assertEquals(ActionDuMessage.RELIRE_L_APPAREIL, tout.message?.action)
        assertEquals("le seul titre du serveur", 1, tout.nombre)
        assertTrue(tout.marques)

        val appareil = vue(etat(FiltreDeSource.Appareil, appareil = enEchec))
        assertEquals("La bibliothèque n'a pas pu être lue.", appareil.message?.titre)
        assertEquals(0, appareil.nombre)
        assertNull("sous Serveur, l'appareil n'a rien à dire", vue(etat(FiltreDeSource.Serveur, enEchec)).message)
    }

    @Test
    fun `l'appareil qui se relit apres un echec laisse les lignes du serveur sous tout`() {
        val seRelit = Library(isLoading = true, relecture = true)
        val tout = vue(etat(FiltreDeSource.Tout, appareil = seRelit))
        assertFalse(tout.enLecture)
        assertEquals("le seul titre du serveur", 1, tout.nombre)
        assertEquals("Lecture de la bibliothèque…", tout.message?.titre)
        assertNull(tout.message?.action)

        // Ses anciens morceaux restent cachés, comme pendant l'échec.
        assertEquals(1, vue(etat(FiltreDeSource.Tout, appareil = seRelit.copy(songs = lue.songs))).nombre)
        // Seul, il n'a rien à montrer d'autre que sa lecture.
        assertTrue(vue(etat(FiltreDeSource.Appareil, appareil = seRelit)).enLecture)
        assertTrue("la première retient la grille", vue(etat(FiltreDeSource.Tout, Library(isLoading = true))).enLecture)
    }

    @Test
    fun `avant le premier releve, tout montre l'appareil, et sous serveur l'avis tient lieu de liste`() {
        val tout = vue(etat(FiltreDeSource.Tout, contenu = copieDe(), catalogue = neuve))
        assertEquals(2, tout.nombre)
        assertEquals(ActionDeLAvis.RELEVER, tout.avis?.action)

        val serveur = vue(etat(FiltreDeSource.Serveur, contenu = copieDe(), catalogue = neuve))
        assertNotNull(serveur.avis)
        assertNull("l'avis suffit", serveur.message)
    }

    @Test
    fun `l'appareil n'attend pas la copie, ni la copie l'appareil`() {
        val copieEnLecture = etat(FiltreDeSource.Tout, contenu = null, lecture = LectureDeLaCopie.EN_COURS)
        assertFalse(vue(copieEnLecture).enLecture)
        assertEquals(2, vue(copieEnLecture).nombre)

        val scan = Library(isLoading = true)
        assertFalse(vue(etat(FiltreDeSource.Serveur, appareil = scan)).enLecture)
        assertTrue(vue(etat(FiltreDeSource.Tout, appareil = scan)).enLecture)
        assertTrue(vue(etat(FiltreDeSource.Serveur, contenu = null, lecture = LectureDeLaCopie.EN_COURS)).enLecture)
    }

    @Test
    fun `un appareil sans musique attend la copie avant de se dire vide`() {
        val vide = Library(isLoading = false)
        val enLecture = etat(FiltreDeSource.Tout, vide, contenu = null, lecture = LectureDeLaCopie.EN_COURS)

        assertEquals(FiltreDeSource.Serveur, vue(enLecture).attendue)
        // Sans compte, rien d'autre ne viendra.
        val sansCompte = vue(EtatDeLaBibliotheque(listes = ListesMelees(vide)))
        assertNull(sansCompte.attendue)
        assertEquals("Aucun morceau sur l'appareil.", sansCompte.message?.titre)
    }

    @Test
    fun `sans permission, la copie seule, sans filtre ni marque, quel que soit le filtre garde`() {
        val scan = Library(isLoading = true)
        for (filtre in FiltreDeSource.entries) {
            val vue = vue(etat(filtre, appareil = scan), sansPermission = true)
            assertEquals(1, vue.nombre)
            assertNull(vue.session)
            assertFalse(vue.marques)
            assertFalse(vue.enLecture)
        }
        val vide = vue(etat(FiltreDeSource.Tout, appareil = scan), LibraryTab.Albums, sansPermission = true)
        assertEquals("Aucun album sur le serveur.", vide.message?.titre)
        assertNull("il n'y a pas de « Tout » où revenir", vide.message?.action)

        val attente = vue(etat(FiltreDeSource.Tout, scan, copieDe(), neuve), sansPermission = true)
        assertNotNull(attente.avis)
        assertNull(attente.message)
    }

    @Test
    fun `un etat ne se montre que sous sa session`() {
        val alice = etat(FiltreDeSource.Serveur, contenu = copieDe(albums = listOf(albumCopie("a1", "Mer"))))
        val rouverte = SESSION_DE_TEST.copy(ouvertures = 2)

        assertSame(alice, alice.sous(SESSION_DE_TEST))
        for (autre in listOf(null, rouverte, SessionDesignee("https://musique.test#bruno", 1))) {
            val montre = alice.sous(autre)
            assertEquals(autre, montre.session)
            assertEquals(FiltreDeSource.Tout, montre.filtre)
            assertNull(montre.catalogue)
            assertTrue(montre.listes.albums(null).fileDuServeur().isEmpty())
            // L'appareil déjà lu reste, à la place où il était.
            assertFalse(vue(montre).enLecture)
            assertEquals(2, vue(montre).nombre)
        }
        // L'appareil seul reste montré pendant que la session qui s'ouvre se lit.
        val appareil = EtatDeLaBibliotheque(listes = ListesMelees(lue))
        assertSame(appareil, appareil.sous(SESSION_DE_TEST))
    }
}
