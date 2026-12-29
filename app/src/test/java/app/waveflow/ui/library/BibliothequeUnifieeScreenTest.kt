package app.waveflow.ui.library

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.MesuresDuCatalogue
import app.waveflow.data.remote.PoidsDesListes
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.ThemeChoice
import app.waveflow.testing.SESSION_DE_TEST
import app.waveflow.testing.albumCopie
import app.waveflow.testing.artisteCopie
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.texteEntier
import app.waveflow.testing.titreCopie
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La bibliothèque avec un compte ouvert, telle qu'on la voit et qu'on la
 * touche : le filtre, le nuage, la page et la file de chaque source, l'avis et
 * la confirmation (`docs/bibliotheque-unifiee.md`, U4, U6, U13, U14, U16 à U18).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class BibliothequeUnifieeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val gestes = mutableListOf<String>()

    private val appareil = Library(
        isLoading = false,
        songs = listOf(
            song(1L, "Aube", artist = "Zoé", artistId = 1L, album = "Mer", albumId = 10L),
            song(2L, "Ciel", artist = "Zoé", artistId = 1L, album = "Mer", albumId = 10L),
        ),
    )
    private val copie = copieDe(
        titres = listOf(titreCopie("s2", "Dune", "Alba"), titreCopie("s1", "Brume", "Alba")),
        albums = listOf(albumCopie("a1", "Nevermind", "Nirvana")),
        artistes = listOf(artisteCopie("p1", "Alba")),
    )
    private val copiee = EtatDuCatalogue(SESSION_DE_TEST, listOf(BibliothequeDuCompte("b1", "Rock", true, false)))
    private val neuve = EtatDuCatalogue(
        SESSION_DE_TEST,
        listOf(BibliothequeDuCompte("b1", "Rock", copiee = false, releveDu = true)),
        Liaison.FACTUREE,
    )

    private fun poser(
        tab: LibraryTab,
        filtre: FiltreDeSource = FiltreDeSource.Tout,
        catalogue: EtatDuCatalogue = copiee,
        listes: ListesMelees = ListesMelees(appareil, copie),
        sansPermission: Boolean = false,
        enCours: String? = null,
    ) = compose.setContent {
        WaveFlowTheme(theme = ThemeChoice.Dark) {
            LibraryScreen(
                etat = EtatDeLaBibliotheque(SESSION_DE_TEST, filtre, listes, LectureDeLaCopie.PRETE, catalogue),
                tab = tab,
                nowPlayingMediaId = enCours,
                inviteDeLAppareil = if (sansPermission) ({ Text("Invite") }) else null,
                actions = LibraryActions(
                    onSelectTab = {},
                    onPlay = { file, song -> gestes += "appareil ${file.map { it.title }} depuis ${song.title}" },
                    onOpenAlbum = { gestes += "album ${it.id}" },
                    onOpenArtist = { gestes += "artiste ${it.id}" },
                    songMenu = SongMenu({}, null, null),
                    onRetry = {},
                    onPlayRemote = { file, song -> gestes += "serveur ${file.map { it.title }} depuis ${song.title}" },
                    onOpenRemoteAlbum = { gestes += "album du serveur ${it.id}" },
                    onOpenRemoteArtist = { gestes += "artiste du serveur ${it.id}" },
                    onFiltrer = { session, choix -> gestes += "${session.compte} $choix" },
                    onReleverMaintenant = { gestes += "relever" },
                    onReessayerLeCatalogue = { gestes += "réessayer" },
                    onAccepter = { gestes += "accepter" },
                    onRefuser = { gestes += "refuser" },
                ),
            )
        }
    }

    /** L'appareil et le serveur ont chacun un titre numéro 1. */
    private val memeNumero = ListesMelees(appareil, copieDe(titres = listOf(titreCopie("1", "Brume"))))

    private val enCours = hasStateDescription("Morceau courant")

    private val nuage = hasContentDescription("Sur le serveur", substring = true)

    @Test
    fun `sous tout, seuls les elements du serveur portent le nuage`() {
        poser(LibraryTab.Songs)

        compose.onNode(hasText("Brume") and nuage).assertIsDisplayed()
        compose.onNode(hasText("Dune") and nuage).assertIsDisplayed()
        compose.onNode(hasText("Aube") and nuage).assertDoesNotExist()
    }

    /** L'écran sur [depart]. @return de quoi lui montrer l'état suivant. */
    private fun suivre(depart: EtatDeLaBibliotheque): (EtatDeLaBibliotheque) -> Unit {
        var etat by mutableStateOf(depart)
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                LibraryScreen(
                    etat = etat,
                    tab = LibraryTab.Songs,
                    nowPlayingMediaId = null,
                    actions = LibraryActions({}, { _, _ -> }, {}, {}, SongMenu({}, null, null), {}),
                )
            }
        }
        return { suivant ->
            compose.runOnIdle { etat = suivant }
            compose.waitForIdle()
        }
    }

    private val beaucoup = List(80) { song(it + 1L, "Titre %02d".format(it)) }

    /** Défile loin. @return la place de « Titre 60 », à retrouver au pixel près : visible ne suffit pas. */
    private fun defiler(): Float {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToIndex(60)
        return placeDuTitre()
    }

    private fun placeDuTitre(): Float =
        compose.onNodeWithText("Titre 60").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y

    @Test
    fun `la session qui se ferme ne fait pas perdre la position de l'appareil`() {
        val ouverte = EtatDeLaBibliotheque(
            SESSION_DE_TEST,
            FiltreDeSource.Appareil,
            ListesMelees(Library(isLoading = false, songs = beaucoup), copie),
            LectureDeLaCopie.PRETE,
            copiee,
        )
        val montrer = suivre(ouverte)
        val place = defiler()

        montrer(ouverte.sous(null))
        assertEquals(place, placeDuTitre(), 0f)
        // Puis l'état que le ViewModel calcule sans session.
        montrer(EtatDeLaBibliotheque(listes = ListesMelees(ouverte.listes.appareil)))
        assertEquals(place, placeDuTitre(), 0f)
    }

    @Test
    fun `sous tout, la session qui se ferme garde la ligne de l'appareil en tete de l'ecran`() {
        val ouverte = EtatDeLaBibliotheque(
            SESSION_DE_TEST,
            FiltreDeSource.Tout,
            // « Brume » et « Dune », du serveur, sont au-dessus : les retirer décale les rangs.
            ListesMelees(Library(isLoading = false, songs = beaucoup), copie),
            LectureDeLaCopie.PRETE,
            copiee,
        )
        val montrer = suivre(ouverte)
        val place = defiler()

        montrer(ouverte.sous(null))
        assertEquals(place, placeDuTitre(), 0f)
    }

    @Test
    fun `reessayer l'appareil garde la position dans les lignes du serveur`() {
        val longue = copieDe(titres = List(80) { titreCopie("s%02d".format(it), "Titre %02d".format(it)) })
        fun etat(appareil: Library) = EtatDeLaBibliotheque(
            SESSION_DE_TEST,
            FiltreDeSource.Tout,
            ListesMelees(appareil, longue),
            LectureDeLaCopie.PRETE,
            copiee,
        )
        val montrer = suivre(etat(Library(isLoading = false, errorMessage = "Accès refusé")))
        val place = defiler()

        montrer(etat(Library(isLoading = true, relecture = true)))
        assertEquals(place, placeDuTitre(), 0f)
        montrer(etat(appareil))
        assertEquals(place, placeDuTitre(), 0f)
    }

    @Test
    fun `une tuile et un artiste du serveur portent aussi le nuage, sous tout`() {
        poser(LibraryTab.Albums)

        compose.onNode(hasText("Nevermind") and nuage).assertIsDisplayed()
        compose.onNode(hasText("Mer") and nuage).assertDoesNotExist()
    }

    @Test
    fun `sous serveur, aucune marque`() {
        poser(LibraryTab.Artists, FiltreDeSource.Serveur)

        compose.onNodeWithText("Alba").assertIsDisplayed()
        compose.onNodeWithText("Zoé").assertDoesNotExist()
        assertEquals(0, compose.onAllNodesWithContentDescription("Sur le serveur").fetchSemanticsNodes().size)
    }

    @Test
    fun `un artiste ouvre la page de sa source`() {
        poser(LibraryTab.Artists)

        compose.onNode(hasText("Alba") and nuage).performClick()
        compose.onNodeWithText("Zoé").performClick()

        assertEquals(listOf("artiste du serveur p1", "artiste 1"), gestes)
    }

    @Test
    fun `un album ouvre la page de sa source`() {
        poser(LibraryTab.Albums)

        compose.onNodeWithText("Nevermind").performClick()
        compose.onNodeWithText("Mer").performClick()

        assertEquals(listOf("album du serveur a1", "album 10"), gestes)
    }

    @Test
    fun `un titre lance la file de sa seule source, dans l'ordre affiche`() {
        poser(LibraryTab.Songs)

        compose.onNodeWithText("Dune").performClick()
        compose.onNodeWithText("Aube").performClick()

        assertEquals(
            listOf("serveur [Brume, Dune] depuis Dune", "appareil [Aube, Ciel] depuis Aube"),
            gestes,
        )
    }

    @Test
    fun `le menu de la source dit le filtre choisi et en change pour le compte montre`() {
        poser(LibraryTab.Songs)

        compose.onNode(hasContentDescription("Source") and hasText("Tout") and hasClickAction()).performClick()
        compose.onNode(hasText("Tout") and hasClickAction() and !hasContentDescription("Source")).assertIsSelected()
        compose.onNode(hasText("Serveur") and hasClickAction() and hasAnyAncestor(isPopup()))
            .performClick()

        assertEquals(listOf("${SESSION_DE_TEST.compte} Serveur"), gestes)
    }

    @Test
    fun `une liste que le filtre vide garde le menu de la source et ramene a tout`() {
        poser(LibraryTab.Albums, FiltreDeSource.Serveur, listes = ListesMelees(appareil, copieDe(copie.titres)))

        compose.onNodeWithText("Aucun album sur le serveur.", substring = true).assertIsDisplayed()
        compose.onNode(hasContentDescription("Source") and hasText("Serveur")).assertIsDisplayed()
        compose.onNodeWithText("Revenir à « Tout »").performClick()

        assertEquals(listOf("${SESSION_DE_TEST.compte} Tout"), gestes)
    }

    @Test
    fun `sans permission, l'invite puis la copie, sans filtre ni marque`() {
        poser(LibraryTab.Songs, FiltreDeSource.Appareil, sansPermission = true)

        compose.onNodeWithText("Invite").assertIsDisplayed()
        compose.onNodeWithText("Brume").assertIsDisplayed()
        compose.onNodeWithText("Aube").assertDoesNotExist()
        compose.onNode(hasContentDescription("Source")).assertDoesNotExist()
        compose.onNode(nuage).assertDoesNotExist()
    }

    @Test
    fun `l'avis se pose au-dessus de la liste et relance ce qu'il propose`() {
        poser(LibraryTab.Songs, catalogue = neuve, listes = ListesMelees(appareil))

        compose.onNodeWithText("Le catalogue du serveur se lira", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Aube").assertIsDisplayed()
        compose.onNodeWithText("Relever maintenant").performClick()

        assertEquals(listOf("relever"), gestes)
    }

    private fun demande() = DemandeDAccord(
        titres = 12_412,
        volume = 7_500_000,
        plafond = 11_250_000,
        dejaRecu = 0,
        bibliotheques = setOf("b1"),
        mesures = MesuresDuCatalogue(emptyMap(), PoidsDesListes()),
    )

    @Test
    fun `une demande s'ouvre en confirmation, et l'accord se donne`() {
        poser(LibraryTab.Songs, catalogue = neuve.copy(demande = demande()))

        compose.onNodeWithText("environ 8 Mo", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Relever").performClick()

        assertEquals(listOf("accepter"), gestes)
    }

    @Test
    fun `annuler la confirmation la refuse`() {
        poser(LibraryTab.Albums, catalogue = neuve.copy(demande = demande()))

        compose.onNodeWithText("Annuler").performClick()

        assertEquals(listOf("refuser"), gestes)
    }

    @Test
    fun `le titre du serveur en cours se dit, pas celui de l'appareil au meme numero`() {
        poser(LibraryTab.Songs, listes = memeNumero, enCours = "remote:1")

        compose.onNode(hasText("Brume") and enCours).assertIsDisplayed()
        compose.onNode(hasText("Aube") and enCours).assertDoesNotExist()
    }

    @Test
    fun `le titre de l'appareil en cours se dit, pas celui du serveur au meme numero`() {
        poser(LibraryTab.Songs, listes = memeNumero, enCours = "local:1")

        compose.onNode(hasText("Aube") and enCours).assertIsDisplayed()
        compose.onNode(hasText("Brume") and enCours).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2.0f)
    fun `sur un petit ecran a police doublee, le filtre et le tri se lisent entiers`() {
        poser(LibraryTab.Artists, FiltreDeSource.Appareil)
        compose.onNode(hasText("Nom") and hasClickAction()).performClick()
        compose.onNodeWithText("Nombre de titres").performClick()

        for (texte in listOf("Appareil", "Nombre de titres")) {
            val noeud = compose.onNode(hasText(texte) and !hasClickAction(), useUnmergedTree = true)
            noeud.assertIsDisplayed()
            assertTrue("« $texte » coupé", noeud.texteEntier())
        }
    }
}
