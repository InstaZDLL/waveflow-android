package app.waveflow.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.waveflow.model.Artist
import app.waveflow.model.ThemeChoice
import app.waveflow.ui.theme.SonicDark
import app.waveflow.ui.theme.SonicLight
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Les pièces de Sonic Editorial qu'apporte le lot 5 à `ui/components/`,
 * telles qu'un écran et le lecteur d'écran les voient.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SonicLibraryPartsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun habiller(content: @Composable () -> Unit) {
        compose.setContent { WaveFlowTheme(theme = ThemeChoice.Dark, content = content) }
    }

    private val estUnOnglet = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val estUnBouton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    // --- CategorySelector ------------------------------------------------------

    @Test
    fun `le selecteur annonce des onglets, et la pastille touchee devient l'ouverte`() {
        habiller {
            var ouverte by remember { mutableStateOf("Albums") }
            CategorySelector(
                entries = listOf("Albums", "Artistes", "Titres"),
                selected = ouverte,
                label = { it },
                onSelect = { ouverte = it },
                gutter = 20.dp,
            )
        }

        compose.onNode(hasText("Albums") and estUnOnglet).assertIsSelected()
        compose.onNode(hasText("Titres") and estUnOnglet).assertIsNotSelected().performClick()

        compose.onNode(hasText("Titres") and estUnOnglet).assertIsSelected()
        compose.onNode(hasText("Albums") and estUnOnglet).assertIsNotSelected()
    }

    // --- PrimaryPill -----------------------------------------------------------

    @Test
    fun `la pilule d'accent est un bouton qui dit son libelle une fois`() {
        var appuis = 0
        habiller { PrimaryPill(text = "Lire", icon = Icons.Rounded.PlayArrow, onClick = { appuis++ }) }

        compose.onNode(hasText("Lire"))
            .assert(estUnBouton)
            // Le libellé n'est pas répété en description : il ne se lirait deux fois.
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            .performClick()

        assertEquals(1, appuis)
    }

    // --- ArtistRow et ArtistPortrait ------------------------------------------

    @Test
    fun `une ligne d'artiste dit son nom, ses albums et ses titres, et s'ouvre`() {
        var ouvertures = 0
        habiller {
            ArtistRow(
                artist = Artist(id = 1L, name = "Daft Punk", albumCount = 2, trackCount = 9, artworkUri = null),
                onClick = { ouvertures++ },
                horizontalPadding = 20.dp,
            )
        }

        val ligne = compose.onNode(hasText("Daft Punk"))
        ligne.assert(hasText("2 albums · 9 titres"))
        ligne.assert(
            SemanticsMatcher("ouvre l'artiste") { it.config[SemanticsActions.OnClick].label == "Ouvrir l'artiste" },
        )
        ligne.performClick()
        assertEquals(1, ouvertures)
    }

    @Test
    fun `une ligne d'artiste ne lit pas les initiales de son disque`() {
        habiller {
            ArtistRow(
                artist = Artist(id = 1L, name = "Daft Punk", albumCount = 2, trackCount = 9, artworkUri = null),
                onClick = {},
                horizontalPadding = 20.dp,
            )
        }

        // Sans pochette, le disque montre « DP » ; le lecteur d'écran, lui, ne
        // dit que le nom et les comptes, sans « DP » devant.
        compose.onNode(hasText("Daft Punk")).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.Text,
                listOf(AnnotatedString("Daft Punk"), AnnotatedString("2 albums · 9 titres")),
            ),
        )
        compose.onAllNodesWithText("DP").assertCountEquals(0)
    }

    @Test
    fun `les initiales sont celles des deux premiers mots, la teinte celle du nom`() {
        assertEquals("DP", initialsOf("Daft Punk"))
        assertEquals("B1", initialsOf("blink-182"))
        assertEquals("?", initialsOf("Artiste inconnu"))
        assertEquals("?", initialsOf(" "))
        assertEquals(artistTint("Twice", dark = true), artistTint("Twice", dark = true))
    }

    @Test
    fun `l'encre se lit sur le disque de tout artiste dans les deux apparences`() {
        val noms = (0 until 200).map { "Artiste numéro $it" } + listOf("TWICE", "Purrple Cat", "Tom Doolie")
        for (colors in listOf(SonicDark, SonicLight)) {
            for (nom in noms) {
                val fond = artistTint(nom, colors.dark)
                assertTrue("$nom : ${contrast(colors.ink, fond)}", contrast(colors.ink, fond) >= 4.5f)
            }
        }
    }

    // --- TileCarousel ----------------------------------------------------------

    @Test
    fun `le carrousel defile jusqu'a sa derniere tuile`() {
        habiller {
            TileCarousel(items = (1..12).toList(), key = { it }, gutter = 20.dp, tileWidth = 150.dp) { n, m ->
                AlbumTile(title = "Album $n", subtitle = "Artiste", artworkUri = null, onClick = {}, modifier = m)
            }
        }

        compose.onNodeWithText("Album 12").assertDoesNotExist()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
            .performScrollToNode(hasText("Album 12"))
        compose.onNodeWithText("Album 12").assertIsDisplayed()
    }

    @Test
    fun `une tuile de carrousel montre deux tuiles et le bord d'une troisieme, bornee`() {
        // Un Pixel 8 : (411 - 20 - 24) / 2,35.
        assertEquals(156.17f, carouselTileWidth(411.dp, 20.dp).value, 0.01f)
        assertEquals(132.dp, carouselTileWidth(300.dp, 20.dp))
        assertEquals(200.dp, carouselTileWidth(1280.dp, 24.dp))
    }
}
