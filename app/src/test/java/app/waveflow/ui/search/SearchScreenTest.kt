package app.waveflow.ui.search

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.ThemeChoice
import app.waveflow.playback.mediaId
import app.waveflow.testing.SESSION_DE_TEST
import app.waveflow.testing.albumCopie
import app.waveflow.testing.artisteCopie
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LectureDeLaCopie
import app.waveflow.ui.library.LibraryActions
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La recherche, telle que l'utilisateur et le lecteur d'écran la voient :
 * l'appareil et la copie dans une même liste, le serveur dans sa partie
 * (`docs/bibliotheque-unifiee.md`, U6, U16 à U21).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SearchScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val gestes = mutableListOf<String>()
    private val appareil = Library(
        isLoading = false,
        songs = listOf(
            song(1L, "Nuit blanche", artist = "Zoé", artistId = 10L, album = "Été", albumId = 100L),
            song(2L, "Nuit noire", artist = "Alba", artistId = 20L, album = "Mer", albumId = 200L),
            song(3L, "Aube", artist = "Alba", artistId = 20L, album = "Mer", albumId = 200L),
        ),
    )
    private val copie = copieDe(
        titres = listOf(titreCopie("1", "Nuit d'hiver", "Nox"), titreCopie("2", "Nuit rouge", "Nox")),
        albums = listOf(albumCopie("a1", "Nuitamment", "Nox")),
        artistes = listOf(artisteCopie("p1", "Nuit et Jour")),
    )

    private var requete by mutableStateOf("")
    private var reponse by mutableStateOf<ReponseDuServeur?>(null)

    private fun etat(
        filtre: FiltreDeSource = FiltreDeSource.Tout,
        contenu: ContenuDuCatalogue.Pret? = copie,
        session: Boolean = true,
    ) = EtatDeLaBibliotheque(
        SESSION_DE_TEST.takeIf { session },
        filtre,
        ListesMelees(appareil, contenu),
        LectureDeLaCopie.PRETE,
        EtatDuCatalogue(SESSION_DE_TEST, listOf(BibliothequeDuCompte("b1", "Rock", copiee = true, releveDu = false))),
    )

    /** L'écran sur [etat], la requête et la réponse tenues comme le fait `SearchViewModel`. */
    private fun poser(
        depart: String,
        etat: EtatDeLaBibliotheque = etat(session = false, contenu = null),
        sansPermission: Boolean = false,
        enCours: String? = null,
    ) {
        requete = depart
        compose.setContent {
            val source = sourceCherchee(etat, sansPermission)
            val trouves = IndexDeRecherche(etat.listes, source).chercher(requete)
            val trouvaille = Trouvaille(requete.trim(), Fonds(etat.session, source, etat.listes), trouves)
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                SearchScreen(
                    query = requete,
                    vue = vueDeLaRecherche(requete, etat, trouvaille, reponse, sansPermission),
                    nowPlayingMediaId = enCours,
                    onQueryChange = { requete = it },
                    actions = actions,
                    serveur = ActionsDuServeurCherche(
                        onChercher = { gestes += "chercher ${it.requete}" },
                        onSuite = { gestes += "suite" },
                    ),
                    inviteDeLAppareil = if (sansPermission) ({ Text("Invite") }) else null,
                )
            }
        }
    }

    private val actions = LibraryActions(
        onSelectTab = {},
        onPlay = { file, song -> gestes += "appareil ${file.map { it.id }} depuis ${song.id}" },
        onOpenAlbum = { gestes += "album ${it.id}" },
        onOpenArtist = { gestes += "artiste ${it.id}" },
        songMenu = SongMenu({}, null, null),
        onRetry = { gestes += "relire" },
        onPlayRemote = { file, song -> gestes += "serveur ${file.map { it.id }} depuis ${song.id}" },
        onOpenRemoteAlbum = { gestes += "album du serveur ${it.id}" },
        onOpenRemoteArtist = { gestes += "artiste du serveur ${it.id}" },
        onFiltrer = { session, choix -> gestes += "${session.ouvertures} $choix" },
    )

    private fun amener(texte: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToNodeAction() and !hasAnyAncestor(hasScrollToNodeAction()))
            .performScrollToNode(hasText(texte))
        return compose.onNodeWithText(texte)
    }

    private val nuage = hasContentDescription("Sur le serveur", substring = true)

    @Test
    fun `arrive sur une recherche vide, le champ prend la frappe`() {
        poser("")

        compose.onNode(hasText("Recherche") and isHeading()).assertExists()
        compose.onNodeWithContentDescription("Rechercher").assert(isFocused())
        compose.onNodeWithText("Cherchez un titre, un album ou un artiste.", substring = true).assertExists()
    }

    @Test
    fun `une recherche deja tapee ne reprend pas le clavier`() {
        poser("nuit")

        compose.onNodeWithContentDescription("Rechercher").assert(isFocused().not())
    }

    @Test
    fun `sans session, l'appareil seul, sans filtre ni bouton`() {
        poser("")

        compose.onNodeWithContentDescription("Rechercher").performTextInput("nuit")

        compose.onNode(hasText("Titres · 2") and isHeading()).assertExists()
        compose.onNodeWithText("Tout").assertDoesNotExist()
        compose.onNodeWithText("Chercher sur le serveur").assertDoesNotExist()
        compose.onNodeWithText("Nuit noire").performClick()
        assertEquals(listOf("appareil [1, 2] depuis 2"), gestes)
    }

    @Test
    fun `effacer vide la requete et ramene l'invite`() {
        poser("nuit")

        compose.onNodeWithContentDescription("Effacer la recherche").performClick()

        compose.onNodeWithText("Cherchez un titre, un album ou un artiste.", substring = true).assertExists()
    }

    @Test
    fun `une seule liste, le nuage au serveur, chaque titre dans la file de sa source`() {
        poser("nuit", etat())

        compose.onNode(hasText("Titres · 4") and isHeading()).assertExists()
        compose.onNode(hasText("Nuit rouge") and nuage).assertIsDisplayed()
        compose.onNode(hasText("Nuit noire") and nuage).assertDoesNotExist()
        compose.onNodeWithText("Chercher sur le serveur").assertDoesNotExist()

        compose.onNodeWithText("Nuit rouge").performClick()
        compose.onNodeWithText("Nuit noire").performClick()
        amener("Nuitamment").performClick()
        amener("Nuit et Jour").performClick()
        assertEquals(
            listOf(
                "serveur [1, 2] depuis 2",
                "appareil [1, 2] depuis 2",
                "album du serveur a1",
                "artiste du serveur p1",
            ),
            gestes,
        )
    }

    @Test
    fun `sous serveur, pas de nuage, et le filtre se change d'ici`() {
        poser("nuit", etat(FiltreDeSource.Serveur))

        compose.onNodeWithText("Nuit rouge").assertIsDisplayed()
        compose.onNodeWithText("Nuit noire").assertDoesNotExist()
        compose.onNode(hasText("Nuit rouge") and nuage).assertDoesNotExist()

        compose.onNode(hasText("Serveur") and hasClickAction()).performClick()
        compose.onNode(hasText("Appareil") and hasAnyAncestor(isPopup())).performClick()
        assertEquals(listOf("${SESSION_DE_TEST.ouvertures} Appareil"), gestes)
    }

    @Test
    fun `un filtre qui vide la recherche se quitte d'un appui`() {
        poser("zzz", etat(FiltreDeSource.Appareil))

        compose.onNodeWithText("Revenir à « Tout »").performClick()

        assertEquals(listOf("${SESSION_DE_TEST.ouvertures} Tout"), gestes)
    }

    @Test
    fun `sans permission, l'invite au-dessus de ce que le serveur a trouve`() {
        poser("nuit", etat(), sansPermission = true)

        val invite = compose.onNodeWithText("Invite").fetchSemanticsNode().positionInRoot.y
        val titre = compose.onNodeWithText("Nuit rouge").fetchSemanticsNode().positionInRoot.y
        assert(invite < titre)
        compose.onNodeWithText("Nuit noire").assertDoesNotExist()
        compose.onNodeWithText("Tout").assertDoesNotExist()
        compose.onNode(hasText("Nuit rouge") and nuage).assertDoesNotExist()
    }

    @Test
    fun `sans copie, le bouton reste sous la liste qui repond, et porte la requete`() {
        poser("nuit", etat(contenu = null))

        compose.onNodeWithText("Nuit noire").assertIsDisplayed()
        amener("Chercher sur le serveur").performClick()

        assertEquals(listOf("chercher nuit"), gestes)
    }

    private fun repondre(etat: EtatDeLaBibliotheque, erreur: String? = null, enCours: Boolean = false) {
        reponse = ReponseDuServeur(
            demandeAuServeur(etat, "nuit", sansPermission = false)!!,
            TrouveSurLeServeur(
                RemoteSearchResults(
                    songs = listOf(titreCopie("1", "Distant un").titre, titreCopie("2", "Distant deux").titre),
                    albums = listOf(albumCopie("a1", "Disque distant").album),
                    artists = listOf(RemoteArtist("p1", "Voix distante", albumCount = 3, artworkUri = null)),
                ),
                encoreDesTitres = true,
            ),
            enCours = enCours,
            erreur = erreur,
        )
    }

    @Test
    fun `la partie du serveur est a part, avec sa file, ses pages et sa suite`() {
        val etat = etat(contenu = null)
        repondre(etat)
        poser("nuit", etat)

        amener("Sur le serveur").assert(isHeading())
        compose.onNodeWithText("Chercher sur le serveur").assertDoesNotExist()
        amener("Titres · 2+").assert(isHeading())
        amener("Distant deux").performClick()
        amener("Plus de titres").performClick()
        amener("Disque distant").performClick()
        amener("Voix distante").performClick()
        compose.onNodeWithText("Plus d'albums").assertDoesNotExist()
        compose.onNodeWithText("3 albums").assertExists()

        assertEquals(
            listOf("serveur [1, 2] depuis 2", "suite", "album du serveur a1", "artiste du serveur p1"),
            gestes,
        )
    }

    @Test
    fun `une suite qui echoue se dit sous les pages lues, et se refait`() {
        val etat = etat(FiltreDeSource.Serveur, contenu = null)
        repondre(etat, erreur = "Le serveur ne répond pas.")
        poser("nuit", etat)

        amener("Distant deux").assertIsDisplayed()
        amener("Le serveur ne répond pas.").assertIsDisplayed()
        amener("Réessayer").performClick()
        assertEquals(listOf("suite"), gestes)

        compose.runOnIdle { repondre(etat, enCours = true) }
        amener("Lecture de la suite…").assertIsDisplayed()
        compose.onNodeWithText("Réessayer").assertDoesNotExist()
    }

    @Test
    fun `un meme titre dans la liste et dans la partie du serveur ne casse pas l'ecran`() {
        // Les mêmes numéros des deux côtés, le temps qu'une demande se refasse.
        val etat = etat().let {
            val deux = listOf("b1", "b2").map { id -> BibliothequeDuCompte(id, id, copiee = true, releveDu = false) }
            EtatDeLaBibliotheque(it.session, it.filtre, it.listes, it.copie, EtatDuCatalogue(it.session, deux))
        }
        repondre(etat)
        poser("nuit", etat)

        compose.onAllNodesWithText("Nuit rouge").onFirst().assertIsDisplayed()
        amener("Distant deux").assertIsDisplayed()
    }

    @Test
    fun `le titre en cours se reconnait a sa source`() {
        val etat = etat(contenu = null)
        repondre(etat)
        poser("nuit", etat, enCours = appareil.songs.first().mediaId)

        compose.onNode(hasText("Nuit blanche") and hasStateDescription("Morceau courant")).assertExists()
        amener("Distant un")
        compose.onNode(hasText("Distant un") and hasStateDescription("Morceau courant")).assertDoesNotExist()
    }
}
