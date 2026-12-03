package app.waveflow.ui.browse

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.waveflow.model.Library
import app.waveflow.testing.song
import app.waveflow.ui.theme.SonicDark
import app.waveflow.ui.theme.SonicLight
import app.waveflow.ui.theme.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les règles des pages d'album et d'artiste : ce que montre la page selon
 * l'état de la bibliothèque, son nom, le repli de l'en-tête et sa nappe.
 * Robolectric pour `Uri.parse` et `HSVToColor`.
 */
@RunWith(RobolectricTestRunner::class)
class CollectionRulesTest {

    private val titres = listOf(song(id = 1L, durationMs = 185_000L), song(id = 2L, durationMs = 213_000L))

    // --- Ce que montre la page -------------------------------------------------

    @Test
    fun `une page restauree attend la bibliotheque au lieu de se dire introuvable`() {
        // Après la mort du processus, NavHost rouvre la page avant que le
        // MediaStore soit relu : l'ancien écran disait alors « Cet album n'est
        // plus disponible » pendant la relecture.
        val enLecture = Library(isLoading = true)

        assertEquals(CollectionBody.Waiting, collectionBodyOf(enLecture, songs = emptyList()))
        assertEquals("", collectionTitleOf(name = null, enLecture, missing = "Album introuvable"))
    }

    @Test
    fun `une bibliotheque illisible se dit, et ne passe pas pour une collection disparue`() {
        val echec = Library(isLoading = false, errorMessage = "Lecture impossible")

        assertEquals(CollectionBody.Failed, collectionBodyOf(echec, songs = emptyList()))
        assertEquals("", collectionTitleOf(name = null, echec, missing = "Album introuvable"))
    }

    @Test
    fun `une collection disparue de la bibliotheque lue se dit introuvable`() {
        val lue = Library(isLoading = false, songs = titres)

        assertEquals(CollectionBody.Missing, collectionBodyOf(lue, songs = emptyList()))
        assertEquals("Album introuvable", collectionTitleOf(name = null, lue, missing = "Album introuvable"))
    }

    @Test
    fun `des pistes se montrent des qu'il y en a`() {
        val lue = Library(isLoading = false, songs = titres)

        assertEquals(CollectionBody.Songs, collectionBodyOf(lue, titres))
        assertEquals("Mer", collectionTitleOf(name = "Mer", lue, missing = "Album introuvable"))
    }

    @Test
    fun `la ligne de l'en-tete dit ce qu'est la page, son compte et sa duree`() {
        assertEquals("Album · 2 titres · 7 min", collectionMetaLine(CollectionKind.Album, titres))
        assertEquals("Artiste · 0 titre · 0 min", collectionMetaLine(CollectionKind.Artiste, emptyList()))
    }

    // --- L'en-tête -------------------------------------------------------------

    @Test
    fun `sur un Pixel 8 la pochette laisse voir les pistes`() {
        // 411 × 891 dp : 62 % de la largeur (254,8) passe sous le tiers de la
        // hauteur (285) et sous les 260 dp.
        assertEquals(254.82.dp.value, coverSideFor(411.dp, 891.dp, sideBySide = false).value, 0.01f)
        // Une fenêtre basse : la hauteur borne.
        assertEquals(128.dp.value, coverSideFor(411.dp, 400.dp, sideBySide = false).value, 0.01f)
        // Côte à côte, sur une tablette : 360 dp au plus.
        assertEquals(360.dp, coverSideFor(1280.dp, 800.dp, sideBySide = true))
    }

    @Test
    fun `le repli suit le geste et un en-tete sorti de l'ecran est replie`() {
        assertEquals(0f, collapseProgress(index = 0, offset = 0, range = 600f))
        assertEquals(0.5f, collapseProgress(index = 0, offset = 300, range = 600f))
        assertEquals(1f, collapseProgress(index = 0, offset = 900, range = 600f))
        assertEquals(1f, collapseProgress(index = 3, offset = 0, range = 600f))
        assertEquals(0f, collapseProgress(index = 0, offset = 10, range = 0f))
    }

    @Test
    fun `la barre prend son fond sur la premiere moitie, et le nom sur la fin`() {
        assertEquals(0.5f, barBackgroundAlpha(0.25f))
        assertEquals(1f, barBackgroundAlpha(0.5f))
        assertEquals(0f, barTitleAlpha(0.65f))
        assertEquals(1f, barTitleAlpha(1f))
    }

    // --- La nappe --------------------------------------------------------------

    /** Le cercle des teintes, plus le blanc, le noir et le gris : les pochettes extrêmes. */
    private val pochettes: List<Int> = (0 until 360 step 15).map { teinte ->
        android.graphics.Color.HSVToColor(floatArrayOf(teinte.toFloat(), 0.9f, 0.95f))
    } + listOf(Color.White.toArgb(), Color.Black.toArgb(), 0xFF808080.toInt())

    @Test
    fun `la seconde encre garde 4,5 contre 1 au coeur de toute nappe`() {
        for (colors in listOf(SonicDark, SonicLight)) {
            // Les pochettes, et la nappe par défaut d'une pochette absente.
            for (argb in pochettes + listOf<Int?>(null)) {
                val nappe = poolColor(argb, colors.dark, colors.atmosphere)
                val fond = nappe.copy(alpha = POOL_ALPHA).compositeOver(colors.canvas)
                assertTrue(
                    "pochette ${argb?.let(Integer::toHexString)} en ${if (colors.dark) "sombre" else "clair"} : " +
                        "${contrast(colors.ink2, fond)}",
                    contrast(colors.ink2, fond) >= 4.5f,
                )
            }
        }
    }
}
