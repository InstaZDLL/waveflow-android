package app.waveflow.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.waveflow.model.ThemeChoice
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
 * Les règles que portent les composants partagés de Sonic Editorial, telles
 * qu'un écran et le lecteur d'écran les voient.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SonicComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    private val estUnBouton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun habiller(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { WaveFlowTheme(theme = ThemeChoice.Dark, content = content) }
    }

    // --- TrackRow -------------------------------------------------------------

    @Test
    fun `le morceau courant s'annonce et montre l'onde a la place de sa duree`() {
        habiller {
            Column {
                TrackRow(title = "Doughnut", subtitle = "Twice", durationMs = 185_000, current = true, onClick = {})
                TrackRow(title = "Fancy", subtitle = "Twice", durationMs = 213_000, current = false, onClick = {})
            }
        }

        compose.onNode(hasText("Doughnut"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Morceau courant"))
        compose.onNode(hasText("3:05")).assertDoesNotExist()

        compose.onNode(hasText("Fancy"))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.onNode(hasText("3:33")).assertExists()
    }

    @Test
    fun `le menu d'une ligne appelle l'action choisie, et elle seule, puis se ferme`() {
        var ajouts = 0
        var retraits = 0
        habiller {
            TrackRow(
                title = "Fancy",
                subtitle = "Twice",
                durationMs = 213_000,
                current = false,
                onClick = {},
                menu = listOf(
                    RowAction("Ajouter à la file") { ajouts++ },
                    RowAction("Retirer de la playlist") { retraits++ },
                ),
            )
        }

        // Fermé, le menu ne montre aucune action.
        compose.onNodeWithText("Retirer de la playlist").assertDoesNotExist()
        compose.onNodeWithContentDescription("Options de Fancy").performClick()
        compose.onNodeWithText("Ajouter à la file").assertExists()
        compose.onNodeWithText("Retirer de la playlist").performClick()

        assertEquals(0, ajouts)
        assertEquals(1, retraits)
        compose.onNodeWithText("Ajouter à la file").assertDoesNotExist()
        compose.onNodeWithText("Retirer de la playlist").assertDoesNotExist()
    }

    // --- PocketPill -----------------------------------------------------------

    @Test
    fun `une pastille simple n'annonce pas d'etat selectionne, une bascule si`() {
        habiller {
            Column {
                PocketPill(text = "Tout voir", onClick = {}, description = "Voir tous les albums")
                PocketPill(text = "Paroles", onClick = {}, selected = false, description = "Afficher les paroles")
            }
        }

        compose.onNodeWithContentDescription("Voir tous les albums")
            .assert(estUnBouton)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        compose.onNodeWithContentDescription("Afficher les paroles")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun `une etiquette trop longue pour la pastille finit par des points de suspension`() {
        val etiquette = "Ensuite · Un titre bien trop long pour tenir dans la pastille"
        habiller {
            Box(Modifier.width(200.dp)) {
                PocketPill(text = etiquette, icon = Icons.AutoMirrored.Rounded.QueueMusic, onClick = {})
            }
        }

        val mises = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(etiquette, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(mises)
        // Coupée net, l'étiquette passerait à la ligne et n'en montrerait que
        // la première, finie au dernier mot entier : rien ne dirait qu'il en
        // manque.
        assertTrue(mises.single().isLineEllipsized(0))
    }

    // --- PlayButton -----------------------------------------------------------

    @Test
    fun `pendant l'attente l'anneau entoure le bouton, qui reste un bouton`() {
        habiller { PlayButton(playing = false, buffering = true, onClick = {}, size = 72.dp) }

        compose.onNodeWithContentDescription("Chargement du morceau").assertExists()
        compose.onNodeWithContentDescription("Lecture")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `le bouton de lecture reste vert sous l'accent d'une pochette`() {
        // Le lecteur pose l'accent de la pochette sur `primary`
        // (`PlayerAccent`) : le disque garde l'accent de Sonic.
        habiller {
            MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primary = Color.Red)) {
                PlayButton(
                    playing = false,
                    buffering = false,
                    onClick = {},
                    size = 72.dp,
                    modifier = Modifier.testTag("lecture"),
                )
            }
        }

        val image = compose.onNodeWithTag("lecture").captureToImage().toPixelMap()
        // Un point du disque, sous l'icône.
        val centre = Offset(image.width / 2f, image.height / 2f)
        val point = centre + Offset(0f, image.height * DISQUE_SOUS_ICONE)
        assertEquals(Color(0xFF20D39B), image[point.x.toInt(), point.y.toInt()])
    }

    // --- SectionTitle, EmptyState, AlbumTile ------------------------------------

    @Test
    fun `un titre de section est un en-tete, a la hauteur d'une cible`() {
        habiller { SectionTitle(text = "Ajouts récents", modifier = Modifier.testTag("section")) }

        compose.onNodeWithText("Ajouts récents")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithTag("section").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `un etat vide se lit d'une traite`() {
        habiller { EmptyState(title = "Aucun album", detail = "Ajoutez de la musique au téléphone.") }

        compose.onNode(hasText("Aucun album") and hasText("Ajoutez de la musique au téléphone."))
            .assertExists()
    }

    @Test
    fun `une tuile d'album est un seul bouton, titre et artiste compris`() {
        habiller { AlbumTile(title = "Formula of Love", subtitle = "Twice", artworkUri = null, onClick = {}) }

        compose.onNode(hasText("Formula of Love") and hasText("Twice"))
            .assert(estUnBouton)
    }

    private companion object {
        /**
         * L'écart vertical, en part de la boîte, entre le centre du bouton et
         * un point du disque hors de l'icône : l'icône couvre 46 % du disque,
         * qui couvre 72 / 84 de la boîte (l'anneau en prend le reste).
         */
        const val DISQUE_SOUS_ICONE = 0.32f
    }
}
