package app.waveflow.ui.horsligne

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.horsligne.Commandes
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.Geste
import app.waveflow.horsligne.Place
import app.waveflow.horsligne.Poids
import app.waveflow.horsligne.RaisonDEchec
import app.waveflow.model.RemoteSong
import app.waveflow.model.ThemeChoice
import app.waveflow.playback.ReseauDuMoment
import app.waveflow.testing.remoteSong
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.playlists.ActionsDePlaylist
import app.waveflow.ui.playlists.PlaylistDuServeurScreen
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** La musique gardée telle que l'utilisateur et le lecteur d'écran la voient (HO34 à HO39 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "fr-w411dp-h2400dp-xhdpi")
class EcransHorsLigneTest {

    @get:Rule
    val compose = createComposeRule()

    private val faits = mutableListOf<String>()
    private val lectures = mutableListOf<Pair<List<String>, Int>>()
    private val jazz = geste(SorteDeGeste.ALBUM, "a1", "Jazz", "t1", "t2", "t3")
    private val route = geste(SorteDeGeste.PLAYLIST, "p1", "Route", "t1")
    private val seule = geste(SorteDeGeste.PISTE, "t9", "Titre t9", "t9")

    private val vue = mutableStateOf(VueHorsLigne(ALICE, EtatHorsLigne.Verification))
    private val conditions = mutableStateOf(Conditions())
    private val octetsEnRoute = mutableStateOf(0L)
    private val poids = mutableStateOf<Poids?>(Poids(Place(3_200_000_000, 40_000_000_000), emptyMap()))
    private val enPreparation = mutableStateOf<Set<Preparation>>(emptySet())

    private fun poserLaPage(depart: VueHorsLigne) {
        vue.value = depart
        compose.setContent {
            WaveFlowTheme(theme = ThemeChoice.Dark) {
                MusiqueGardeeScreen(
                    vue = vue.value,
                    conditions = conditions.value,
                    poids = poids.value,
                    octetsEnRoute = octetsEnRoute,
                    pochette = { null },
                    nowPlayingMediaId = null,
                    actions = ActionsDeLaMusiqueGardee(
                        onBack = { faits += "retour" },
                        onOuvrir = { faits += "ouvrir ${it.id}" },
                        onLire = { file, rang -> lectures += file.map { it.id } to rang },
                        onRetirer = { compte, cible -> faits += "retirer ${cible.id} de $compte" },
                        onRetirerTout = { faits += "tout retirer de $it" },
                        onEffacerLesAutres = { faits += "effacer les autres que $it" },
                        onReessayer = { _, pistes -> faits += "réessayer $pistes" },
                        onPause = { faits += "pause $it" },
                        onContinuer = { faits += "continuer $it" },
                        onToujoursSurMobiles = { faits += "toujours $it" },
                        onLimiter = { faits += "limite $it" },
                    ),
                )
            }
        }
    }

    private val compositions = mutableMapOf<String, Int>()

    private fun poser(depart: VueHorsLigne, contenu: @Composable () -> Unit) {
        vue.value = depart
        val horsLigne = HorsLigneDesEcrans(
            vue,
            conditions,
            enPreparation,
            ActionsHorsLigne(
                onGarder = { compte, geste, pistes ->
                    faits +=
                        "garder ${geste.sorte} ${geste.cible} $pistes pour $compte"
                },
                onRetirer = { compte, cible -> faits += "retirer ${cible.id} de $compte" },
                onReessayer = { _, pistes -> faits += "réessayer $pistes" },
                onContinuer = { faits += "continuer" },
                onReprendre = { faits += "reprendre" },
            ),
        ).apply { ouvrir = { faits += "ouvrir ${it.sorte} ${it.id}" } }
        compose.setContent {
            CompositionLocalProvider(LocalHorsLigne provides horsLigne) {
                WaveFlowTheme(theme = ThemeChoice.Dark) { Column { contenu() } }
            }
        }
    }

    @Composable
    private fun Ligne(piste: RemoteSong) {
        val horsLigne = ligneHorsLigne(piste)
        SideEffect { compositions[piste.id] = (compositions[piste.id] ?: 0) + 1 }
        TrackRow(
            title = piste.title,
            subtitle = null,
            durationMs = 1_000,
            current = false,
            onClick = {},
            menu = horsLigne.menu,
            horsLigne = horsLigne.etat,
            introuvable = horsLigne.introuvable,
        )
    }

    private fun ouvrirLeMenu(titre: String) = compose.onNodeWithContentDescription("Options de $titre").performClick()

    private fun absent(texte: String) = compose.onAllNodesWithText(texte, substring = true).assertCountEquals(0)

    private fun visible(texte: String) = compose.onNodeWithText(texte, substring = true).assertIsDisplayed()

    private val piste = remoteSong(id = "t1", title = "Ciel")

    // Le menu d'une piste (HO1, HO37, HO38)

    @Test
    fun `une piste libre se garde, pour le compte montre`() {
        poser(vue(emptyList())) { Ligne(piste) }

        ouvrirLeMenu("Ciel")
        compose.onNodeWithText("Garder hors ligne").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("garder PISTE t1 [t1] pour $ALICE"), faits)
    }

    @Test
    fun `une piste gardee seule le dit et se retire sans demander`() {
        poser(vue(listOf(geste(SorteDeGeste.PISTE, "t1", "Ciel", "t1")), gardee("t1"))) { Ligne(piste) }

        compose.onNode(hasText("Ciel") and hasContentDescription("Gardé hors ligne")).assertIsDisplayed()
        ouvrirLeMenu("Ciel")
        compose.onNodeWithText("Retirer du téléphone").performClick()

        assertEquals(listOf("retirer t1 de $ALICE"), faits)
    }

    @Test
    fun `une piste tenue par un album et une playlist mene a eux, sans se retirer`() {
        poser(vue(listOf(jazz, route), gardee("t1"))) { Ligne(piste) }

        ouvrirLeMenu("Ciel")
        absent("Retirer du téléphone")
        visible("Gardé avec la playlist « Route »")
        compose.onNodeWithText("Gardé avec l'album « Jazz »").performClick()

        assertEquals(listOf("ouvrir ALBUM a1"), faits)
    }

    @Test
    fun `un echec dit sa cause et se reessaie`() {
        val echouee = gardee("t1", EtatDePiste.ECHEC, cause = RaisonDEchec.ERREUR_DU_SERVEUR)
        poser(vue(listOf(jazz), echouee)) { Ligne(piste) }

        ouvrirLeMenu("Ciel")
        visible("Erreur du serveur.")
        compose.onNodeWithText("Réessayer le téléchargement").performClick()

        assertEquals(listOf("réessayer [t1]"), faits)
    }

    @Test
    fun `sans compte, ou avant la lecture, la ligne reste comme avant`() {
        poser(VueHorsLigne(null, EtatHorsLigne.Verification)) { Ligne(piste) }
        compose.onNodeWithContentDescription("Options de Ciel").assertDoesNotExist()

        vue.value = VueHorsLigne(ALICE, EtatHorsLigne.Verification)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Options de Ciel").assertDoesNotExist()
    }

    @Test
    fun `une piste qui avance ne recompose que sa ligne`() {
        fun pendant(etat: EtatDePiste) = vue(listOf(jazz), gardee("t1", etat), gardee("t2", EtatDePiste.EN_ATTENTE))
        poser(pendant(EtatDePiste.EN_ATTENTE)) {
            Ligne(piste)
            Ligne(remoteSong(id = "t2", title = "Nuit"))
        }
        compose.waitForIdle()
        val avant = compositions.toMap()

        vue.value = pendant(EtatDePiste.EN_COURS)
        compose.waitForIdle()

        compose.onNode(hasText("Ciel") and hasContentDescription("Téléchargement en cours")).assertIsDisplayed()
        assertTrue(compositions.getValue("t1") > avant.getValue("t1"))
        assertEquals(avant.getValue("t2"), compositions.getValue("t2"))
    }

    // La page d'un album ou d'une playlist

    private val album = CibleGardee(SorteDeGeste.ALBUM, "a1", "Jazz")

    @Test
    fun `une page pas gardee offre le geste, et dit ce qui l'est deja`() {
        poser(vue(listOf(route), gardee("t1"))) { BandeauHorsLigne(album, "Aurore", listOf("t1", "t2"), 20.dp) }

        visible("1 titre sur 2 gardé hors ligne")
        compose.onNodeWithText("Garder hors ligne").performClick()

        assertEquals(listOf("garder ALBUM a1 [t1, t2] pour $ALICE"), faits)
    }

    @Test
    fun `une page partielle dit ses comptes, et sa cause`() {
        val partielle = vue(
            listOf(jazz),
            gardee("t1"),
            gardee("t2", EtatDePiste.EN_ATTENTE),
            gardee("t3", EtatDePiste.ECHEC, cause = RaisonDEchec.STOCKAGE),
        )
        conditions.value = Conditions(reseau = ReseauDuMoment.MOBILE)
        poser(partielle) { BandeauHorsLigne(album, null, listOf("t1", "t2", "t3"), 20.dp) }

        compose.onNodeWithText("En attente du Wi-Fi").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        // Le compte change à chaque titre : il ne s'annonce pas.
        compose.onNodeWithText("1 titre sur 3").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        visible("1 titre en échec")
        visible("Le téléphone n'a pas pu l'enregistrer.")
        absent("Copie du moment du geste")
        absent("ntrouvable")
        compose.onNodeWithText("Continuer sur les données mobiles").performClick()
        compose.onNodeWithText("Réessayer").performClick()

        assertEquals(listOf("continuer", "réessayer [t3]"), faits)
    }

    // Ce que le serveur ne rend plus (HO31)

    @Test
    fun `un titre introuvable le dit, sans se mettre en echec`() {
        poser(vue(listOf(jazz), gardee("t1", introuvable = true), gardee("t2"), gardee("t3"))) {
            BandeauHorsLigne(album, null, listOf("t1", "t2", "t3"), 20.dp)
            Ligne(piste)
        }

        visible("Gardé hors ligne")
        visible("1 titre introuvable sur le serveur")
        compose.onNodeWithText("Introuvable sur le serveur").assertIsDisplayed()

        vue.value = vue(listOf(jazz), gardee("t1"), gardee("t2"), gardee("t3"))
        absent("ntrouvable")
    }

    @Test
    fun `un album introuvable le dit une fois, sans compter ses titres`() {
        val disparu = jazz.copy(geste = jazz.geste.copy(introuvable = true))
        poser(vue(listOf(disparu), *Array(3) { gardee("t${it + 1}", introuvable = true) })) {
            BandeauHorsLigne(album, null, listOf("t1", "t2", "t3"), 20.dp)
        }

        compose.onNodeWithText("Introuvable sur le serveur").assertIsDisplayed()
        absent("titres introuvables")
        visible("Retirer du téléphone")
    }

    @Test
    fun `la page de la musique gardee marque ce qui manque, et le joue toujours`() {
        val disparu = jazz.copy(geste = jazz.geste.copy(introuvable = true))
        val vide = route.copy(pistes = emptyList())
        val pistes = Array(3) { gardee("t${it + 1}") }
        poserLaPage(vue(listOf(disparu, vide, seule), *pistes, gardee("t9", introuvable = true)))

        compose.onAllNodesWithText("Introuvable sur le serveur").assertCountEquals(2)
        visible("Aucun titre")
        compose.onNodeWithText("Titre t9").performClick()

        assertEquals(listOf(listOf("t9") to 0), lectures)
    }

    @Test
    fun `une playlist gardee, videe sur le serveur, se retire encore`() {
        poser(vue(listOf(route), gardee("t1"))) {
            PlaylistDuServeurScreen(
                playlist = PlaylistAffichee("p1", "Route", pistes = emptyList(), majLeMs = 1L),
                nowPlayingMediaId = null,
                onBack = {},
                actions = ActionsDePlaylist({ _, _ -> }, {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }),
            )
        }

        visible("Playlist vide.")
        visible("Retirer du téléphone")
    }

    @Test
    fun `un acces retire se dit une fois, montre jusqu'au bout`() {
        val ecran = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val barre = SnackbarHostState()
        val retrait = RetraitADireEntity(id = 1, compte = ALICE, bibliotheque = "Jazz", titres = 14)
        compose.runOnUiThread { ecran.lifecycle.currentState = Lifecycle.State.RESUMED }
        poser(vue(emptyList())) {
            CompositionLocalProvider(LocalLifecycleOwner provides ecran) {
                DireLesRetraits(flowOf(retrait), { faits += "dit ${it.id}" }, barre)
            }
        }
        compose.waitForIdle()
        val texte = "14 titres retirés : vous n'avez plus accès à « Jazz »"
        assertEquals(texte, barre.currentSnackbarData?.visuals?.message)

        // L'application quittée pendant qu'il s'affiche : il n'a pas été vu.
        compose.runOnUiThread { ecran.lifecycle.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        assertNull(barre.currentSnackbarData)
        assertTrue(faits.isEmpty())

        compose.runOnUiThread { ecran.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        compose.runOnUiThread { barre.currentSnackbarData!!.dismiss() }
        compose.waitForIdle()
        assertEquals(listOf("dit 1"), faits)
    }

    @Test
    fun `sur un Wi-Fi, rien ne parle de donnees mobiles`() {
        poser(vue(listOf(route), gardee("t1", EtatDePiste.EN_ATTENTE))) {
            BandeauHorsLigne(CibleGardee(SorteDeGeste.PLAYLIST, "p1", "Route"), null, listOf("t1"), 20.dp)
        }
        for (reseau in listOf(ReseauDuMoment.WIFI_FACTURE, ReseauDuMoment.VPN_FACTURE)) {
            conditions.value = Conditions(reseau = reseau)
            compose.waitForIdle()
            absent("données mobiles")
            visible("Télécharger quand même")
        }

        conditions.value = Conditions(reseau = ReseauDuMoment.WIFI_SANS_INTERNET)
        compose.waitForIdle()

        visible("Ce Wi-Fi n'a pas accès à Internet")
        absent("Télécharger quand même")
    }

    @Test
    fun `retirer un album annonce ce qui est garde au moment de confirmer`() {
        val trois = arrayOf(gardee("t1"), gardee("t2"), gardee("t3"))
        poser(vue(listOf(jazz), *trois)) { BandeauHorsLigne(album, null, listOf("t1", "t2", "t3"), 20.dp) }
        compose.onNodeWithText("Retirer du téléphone").performClick()
        visible("3 titres quittent ce téléphone et libèrent 30")
        assertTrue(faits.isEmpty())

        // Une playlist gardée entre-temps en tient un.
        vue.value = vue(listOf(jazz, route), *trois)
        compose.waitForIdle()

        visible("2 titres quittent ce téléphone et libèrent 20")
        visible("1 titre reste ici")
        compose.onNodeWithText("Retirer").performClick()
        assertEquals(listOf("retirer a1 de $ALICE"), faits)
    }

    @Test
    fun `retirer ce qui n'est pas encore arrive ne promet aucune place`() {
        poser(vue(listOf(jazz), gardee("t1", EtatDePiste.EN_ATTENTE), gardee("t2", EtatDePiste.EN_COURS))) {
            BandeauHorsLigne(album, null, listOf("t1", "t2"), 20.dp)
        }

        compose.onNodeWithText("Retirer du téléphone").performClick()

        visible("3 titres quittent ce téléphone. Rien n'est effacé sur le serveur.")
    }

    @Test
    fun `une panne se dit sur la page, sans geste`() {
        poser(VueHorsLigne(ALICE, EtatHorsLigne.Indisponible)) { BandeauHorsLigne(album, null, listOf("t1"), 20.dp) }

        visible("La musique gardée est inaccessible.")
        absent("Garder hors ligne")
    }

    // « Musique gardée » (HO39)

    @Test
    fun `vide, en verification et inaccessible sont trois pages differentes`() {
        poserLaPage(vue(emptyList()))
        visible("Rien n'est gardé.")
        absent("Tout retirer")

        vue.value = VueHorsLigne(ALICE, EtatHorsLigne.Verification)
        compose.waitForIdle()
        absent("Rien n'est gardé.")
        visible("Vérification de la musique gardée")

        vue.value = VueHorsLigne(ALICE, EtatHorsLigne.Indisponible)
        compose.waitForIdle()
        absent("Rien n'est gardé.")
        visible("La musique gardée est inaccessible.")
    }

    @Test
    fun `la page range albums, playlists et titres, et joue les titres`() {
        poserLaPage(vue(listOf(jazz, route, seule), gardee("t1"), gardee("t2"), gardee("t3"), gardee("t9")))

        visible("sur 10")
        compose.onNodeWithText("Jazz").performClick()
        compose.onNodeWithText("Route").performClick()
        compose.onNodeWithText("Titre t9").performClick()

        assertEquals(listOf("ouvrir a1", "ouvrir p1"), faits)
        assertEquals(listOf(listOf("t9") to 0), lectures)
        absent("Téléchargements")
    }

    @Test
    fun `retirer un titre est immediat, retirer un album ou tout se confirme`() {
        poserLaPage(vue(listOf(jazz, seule), gardee("t1"), gardee("t2"), gardee("t3"), gardee("t9")))

        ouvrirLeMenu("Titre t9")
        compose.onNodeWithText("Retirer du téléphone").performClick()
        ouvrirLeMenu("Jazz")
        compose.onNodeWithText("Retirer du téléphone").performClick()
        assertEquals(listOf("retirer t9 de $ALICE"), faits)
        compose.onNodeWithText("Retirer").performClick()
        compose.onNodeWithText("Tout retirer").performClick()
        visible("4 titres quittent ce téléphone")
        compose.onNode(hasText("Tout retirer") and hasClickAction() and hasAnyAncestor(isDialog()))
            .performClick()

        assertEquals(listOf("retirer t9 de $ALICE", "retirer a1 de $ALICE", "tout retirer de $ALICE"), faits)
    }

    @Test
    fun `un compte qui change ferme la confirmation du premier`() {
        poserLaPage(vue(listOf(jazz), gardee("t1")))
        compose.onNodeWithText("Tout retirer").performClick()
        visible("Annuler")

        vue.value = vue(listOf(route), gardee("t1"), compte = BOB)
        compose.waitForIdle()

        absent("Annuler")
        assertTrue(faits.isEmpty())
    }

    @Test
    fun `les autres comptes montrent leur place, et leur effacement se confirme`() {
        poids.value = Poids(Place(1_500_000_000, 40_000_000_000), mapOf(ALICE to 100L, BOB to 1_400_000_000L))
        poserLaPage(vue(emptyList()))

        visible("Autres comptes : 1,4")
        compose.onNodeWithText("Effacer").performClick()
        assertTrue(faits.isEmpty())
        visible("de musique gardée par d'autres comptes")
        compose.onNode(hasText("Effacer") and hasAnyAncestor(isDialog())).performClick()

        assertEquals(listOf("effacer les autres que $ALICE"), faits)
    }

    @Test
    fun `avant la relecture de la session, ni autres comptes, ni effacement`() {
        poids.value = Poids(Place(1_500_000_000, 40_000_000_000), mapOf(ALICE to 1_400_000_000L))
        poserLaPage(VueHorsLigne(null, EtatHorsLigne.Verification, sessionRelue = false))

        visible("Vérification de la musique gardée…")
        absent("Aucune session ouverte")
        absent("Autres comptes")
        absent("Effacer")

        vue.value = VueHorsLigne(null, EtatHorsLigne.Verification)
        compose.waitForIdle()
        visible("Aucune session ouverte")
        compose.onNodeWithText("Effacer").performClick()
        visible("de musique gardée par d'autres comptes")
    }

    @Test
    fun `un album garde attend la relecture de la session`() {
        poser(VueHorsLigne(null, EtatHorsLigne.Verification, sessionRelue = false)) {
            CollectionGardeeScreen(album, vue.value, { null }, null, {}, { _, _ -> }, {})
        }

        visible("Vérification de la musique gardée…")
        absent("Aucune session ouverte")
    }

    @Test
    fun `la pause, les mobiles et la limite se reglent`() {
        conditions.value = Conditions(Commandes(mobilesToujours = true))
        poserLaPage(vue(listOf(jazz), gardee("t1", EtatDePiste.EN_COURS)))

        compose.onNodeWithText("Mettre en pause").performClick()
        compose.onNodeWithText("Toujours autoriser les réseaux facturés").assertIsOn().performClick()
        compose.onNodeWithText("Limite de place").performClick()
        compose.onNode(hasText("10", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected()
        compose.onNodeWithText("Sans limite").assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(listOf("pause true", "toujours false", "limite null"), faits)
    }

    // Un album gardé, sans serveur

    @Test
    fun `une playlist gardee se lit et se joue sans serveur, doublons compris`() {
        val playlist = geste(SorteDeGeste.PLAYLIST, "p1", "Route", "t1", "t2", "t1")
        poser(vue(listOf(playlist), gardee("t1"), gardee("t2", fiche = null))) {
            CollectionGardeeScreen(
                cible = CibleGardee(SorteDeGeste.PLAYLIST, "p1"),
                vue = vue.value,
                pochette = { null },
                nowPlayingMediaId = null,
                onBack = {},
                onPlayAt = { file, rang -> lectures += file.map { it.id } to rang },
                onShuffle = {},
            )
        }

        compose.onAllNodesWithText("Titre t1").assertCountEquals(2)
        compose.onNodeWithText("Titre pas encore reçu").performClick()

        assertEquals(listOf(listOf("t1", "t2", "t1") to 1), lectures)
    }

    @Test
    fun `retiree pendant qu'on la regarde, elle le dit`() {
        poser(vue(emptyList())) {
            CollectionGardeeScreen(album, vue.value, { null }, null, {}, { _, _ -> }, {})
        }

        visible("Ce n'est plus gardé.")
    }

    // Les confirmations du réseau et de la place

    @Test
    fun `l'accord dit le volume, ou qu'il ne se lit pas`() {
        val accord = mutableStateOf(AccordADonner(ALICE, ReseauDuMoment.MOBILE, setOf("t1", "t2"), octets = 84_000_000))
        poser(vue(emptyList())) { ConfirmerLAccord(accord.value, { faits += "oui" }, { faits += "fermé" }) }
        visible("Télécharger sur les données mobiles ?")
        visible("2 titres attendent, soit 84")

        accord.value = accord.value.copy(reseau = ReseauDuMoment.VPN_FACTURE, octets = null)
        compose.waitForIdle()
        visible("Leur volume n'a pas pu être lu.")
        absent("données mobiles")
        compose.onNodeWithText("Télécharger").performClick()

        assertEquals(listOf("fermé", "oui"), faits)
    }

    @Test
    fun `ce qui ne tient pas dit ce qui arrete`() {
        val manque = Manque(voulu = 6_000_000_000, disponible = 2_000_000_000, parLaLimite = true)
        val avertissement = Avertissement(ALICE, Geste(SorteDeGeste.ALBUM, "a1", "Jazz"), listOf("t1"), manque)
        poser(vue(emptyList())) { AvertirDuManque(avertissement, { faits += "oui" }, { faits += "fermé" }) }

        visible("« Jazz » ne tient pas en entier")
        visible("sous votre limite de place")
        compose.onNodeWithText("Garder quand même").performClick()

        assertEquals(listOf("fermé", "oui"), faits)
    }
}
