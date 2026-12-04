package app.waveflow.ui.navigation

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Les règles de la coquille sur les cas du tableau de la section 2.4 de
 * `docs/design/integration-sonic-editorial.md`. La classe de fenêtre se calcule
 * comme `currentWindowAdaptiveInfoV2` la calcule, sur les seuils V2.
 */
class ShellRulesTest {

    private fun classe(largeur: Dp, hauteur: Dp): WindowSizeClass =
        WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(widthDp = largeur.value, heightDp = hauteur.value)

    private fun navigation(largeur: Dp, hauteur: Dp) = navigationSuiteTypeFor(classe(largeur, hauteur))

    private fun panneau(
        largeur: Dp,
        hauteur: Dp,
        morceau: Boolean = true,
        masque: Boolean = false,
        charnieres: List<VerticalHinge> = emptyList(),
        rail: Dp = RAIL_MIN_WIDTH,
    ) = playbackPanel(
        ShellWindow(classe(largeur, hauteur), DpSize(largeur, hauteur), charnieres),
        hasTrack = morceau,
        hidden = masque,
        railWidth = rail,
    )

    @Test
    fun `un telephone en portrait a le dock, sans panneau`() {
        assertEquals(NavigationSuiteType.NavigationBar, navigation(411.dp, 891.dp))
        assertFalse(panneau(411.dp, 891.dp).possible)
    }

    @Test
    fun `le rail commence a 600 dp de large, quelle que soit la hauteur`() {
        assertEquals(NavigationSuiteType.NavigationBar, navigation(599.dp, 1_000.dp))
        assertEquals(NavigationSuiteType.NavigationRail, navigation(600.dp, 1_000.dp))
        assertEquals(NavigationSuiteType.NavigationRail, navigation(600.dp, 300.dp))
    }

    @Test
    fun `une fenetre moyenne a le rail et pas de panneau`() {
        // Une tablette en portrait.
        assertEquals(NavigationSuiteType.NavigationRail, navigation(800.dp, 1_280.dp))
        assertFalse(panneau(800.dp, 1_280.dp).possible)
        assertFalse(panneau(839.dp, 1_280.dp).possible)
    }

    @Test
    fun `un telephone en paysage a le rail, et pas de panneau, trop bas`() {
        // La fenêtre que la règle de Material mettrait en barre du bas.
        assertEquals(NavigationSuiteType.NavigationRail, navigation(915.dp, 411.dp))
        assertFalse(panneau(915.dp, 411.dp).possible)
    }

    @Test
    fun `le panneau demande 840 dp de large et 560 de haut`() {
        assertFalse(panneau(840.dp, 559.dp).possible)
        assertTrue(panneau(840.dp, 560.dp).possible)
        assertFalse(panneau(839.dp, 560.dp).possible)
    }

    @Test
    fun `une tablette en paysage a le rail et le panneau`() {
        assertEquals(NavigationSuiteType.NavigationRail, navigation(1_280.dp, 800.dp))
        assertEquals(PlaybackPanel(possible = true, width = PLAYBACK_PANEL_WIDTH), panneau(1_280.dp, 800.dp))
        // Les grandes largeurs de la V2 restent des fenêtres étendues.
        assertTrue(panneau(1_700.dp, 1_000.dp).shown)
    }

    @Test
    fun `sans morceau charge, pas de panneau ni rien a rouvrir`() {
        assertEquals(PlaybackPanel(possible = false, width = null), panneau(1_280.dp, 800.dp, morceau = false))
    }

    @Test
    fun `masque, le panneau reste possible mais ne s'affiche pas`() {
        assertEquals(PlaybackPanel(possible = true, width = null), panneau(1_280.dp, 800.dp, masque = true))
    }

    @Test
    fun `une charniere qui separe l'ecran donne au panneau le volet qui la suit`() {
        // Un pliable ouvert en livre, la charnière au milieu.
        val charniere = VerticalHinge(start = 499.dp, end = 501.dp)

        val vu = panneau(1_000.dp, 700.dp, charnieres = listOf(charniere))

        assertEquals(499.dp, vu.width)
    }

    @Test
    fun `une charniere epaisse de 20 dp n'est ni a la page ni au panneau`() {
        // Un écran double : la charnière n'a pas de pixels, elle a une épaisseur.
        val charniere = VerticalHinge(start = 490.dp, end = 510.dp)

        assertEquals(
            PlaybackPanel(possible = true, width = 490.dp, hingeWidth = 20.dp),
            panneau(1_000.dp, 700.dp, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `une charniere sans epaisseur ne reserve rien`() {
        val charniere = VerticalHinge(start = 500.dp, end = 500.dp)

        assertEquals(
            PlaybackPanel(possible = true, width = 500.dp, hingeWidth = 0.dp),
            panneau(1_000.dp, 700.dp, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `masque, le panneau ne reserve pas la charniere`() {
        // La page reprend toute la fenêtre, charnière comprise, comme sans panneau.
        val charniere = VerticalHinge(start = 490.dp, end = 510.dp)

        assertEquals(
            PlaybackPanel(possible = true, width = null, hingeWidth = 0.dp),
            panneau(1_000.dp, 700.dp, masque = true, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `une charniere trop pres du bord de debut ne laisse pas sa place a la page`() {
        // Une fenêtre partagée : le volet de fin porterait le panneau, mais
        // celui de début n'aurait que 150 dp pour le rail et la page.
        val charniere = VerticalHinge(start = 150.dp, end = 150.dp)

        assertEquals(
            PlaybackPanel(possible = false, width = null, hingeWidth = 0.dp),
            panneau(900.dp, 700.dp, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `un pliable deplie, la charniere au milieu, garde le panneau`() {
        // Un Pixel Fold déplié : 841 dp, la charnière à 420 dp ; la page a
        // 332 dp à côté du rail.
        val charniere = VerticalHinge(start = 420.dp, end = 420.dp)

        assertEquals(
            PlaybackPanel(possible = true, width = 421.dp, hingeWidth = 0.dp),
            panneau(841.dp, 701.dp, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `le volet de debut suffit des qu'il tient le rail et la page`() {
        val charniere = VerticalHinge(
            start = RAIL_MIN_WIDTH + PAGE_BESIDE_PANEL_MIN_WIDTH,
            end = RAIL_MIN_WIDTH + PAGE_BESIDE_PANEL_MIN_WIDTH,
        )

        assertTrue(panneau(1_000.dp, 700.dp, charnieres = listOf(charniere)).possible)
    }

    @Test
    fun `le volet de debut compte le rail a sa largeur reelle`() {
        // 408 dp : la place d'un rail de 88 dp et d'une page de 320 dp. Un
        // rail élargi à 100 dp (police agrandie, barre du système au bord de
        // début) ne laisse plus que 308 dp à la page.
        val charniere = VerticalHinge(start = 408.dp, end = 408.dp)

        assertTrue(panneau(1_000.dp, 700.dp, charnieres = listOf(charniere), rail = 88.dp).possible)
        assertEquals(
            PlaybackPanel(possible = false, width = null, hingeWidth = 0.dp),
            panneau(1_000.dp, 700.dp, charnieres = listOf(charniere), rail = 100.dp),
        )
    }

    @Test
    fun `un volet trop etroit pour le panneau ne le porte pas`() {
        val charniere = VerticalHinge(start = 899.dp, end = 901.dp)

        assertEquals(
            PlaybackPanel(possible = false, width = null),
            panneau(1_000.dp, 700.dp, charnieres = listOf(charniere)),
        )
    }

    @Test
    fun `de gauche a droite, une charniere garde les bornes que donne la fenetre`() {
        assertEquals(
            VerticalHinge(start = 299.dp, end = 301.dp),
            verticalHingeFromLeft(299.dp, 301.dp, windowWidth = 1_000.dp, layoutDirection = LayoutDirection.Ltr),
        )
    }

    @Test
    fun `de droite a gauche, une charniere se compte depuis la droite`() {
        // Près du bord gauche : en arabe, c'est le volet de fin, trop étroit
        // pour le panneau ; de gauche à droite, il en aurait toute la place.
        val charniere =
            verticalHingeFromLeft(299.dp, 301.dp, windowWidth = 1_000.dp, layoutDirection = LayoutDirection.Rtl)

        assertEquals(VerticalHinge(start = 699.dp, end = 701.dp), charniere)
        assertFalse(panneau(1_000.dp, 700.dp, charnieres = listOf(charniere)).possible)
    }

    @Test
    fun `sans charniere qui separe, le panneau garde sa largeur`() {
        assertEquals(PLAYBACK_PANEL_WIDTH, panneau(1_000.dp, 700.dp).width)
    }

    @Test
    fun `la posture ne change pas la navigation, seule la largeur decide`() {
        // Posé « sur table », un pliable déplié garde la largeur de sa fenêtre :
        // la règle ne lit ni la posture ni la hauteur.
        assertEquals(navigation(673.dp, 841.dp), navigation(673.dp, 400.dp))
        assertEquals(NavigationSuiteType.NavigationRail, navigation(673.dp, 400.dp))
    }

    @Test
    fun `l'accueil, les playlists et le serveur perdent leur barre du haut`() {
        // Le salut de l'accueil porte l'entrée des réglages, le rail aussi ;
        // les playlists (lot 6) et la vue Serveur (lot 7) portent l'en-tête de
        // la bibliothèque.
        assertFalse(showsTopBar(Routes.HOME))
        assertFalse(showsTopBar(Routes.PLAYLISTS))
        assertFalse(showsTopBar(Routes.SERVER))
    }
}
