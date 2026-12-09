package app.waveflow.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.waveflow.ui.formatDuration
import app.waveflow.ui.theme.WaveFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ce que le sillage pose entre ses durées ([Sillage], `center`) ne change ni
 * de ligne ni de place en cours de morceau, quand une durée gagne ou perd un
 * chiffre : « 9:59 » qui devient « 10:00 », « −10:00 » qui devient « −9:59 »,
 * ou une heure qui paraît. La décision de rester entre les durées ou de passer
 * dessous (#144) se prend une fois pour le morceau.
 *
 * Chaque cas parcourt tous les seuils, de dp en dp, sur toute la largeur du
 * sillage : un seuil qui tombe entre la place laissée avant le changement et
 * celle laissée après ferait changer la rangée de ligne. Les chiffres de
 * `labelMedium` sont tabulaires : seul un chiffre de plus ou de moins change
 * la largeur d'une durée.
 *
 * En `GraphicsMode.NATIVE` : sans lui, Robolectric ne mesure pas le texte.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SillageDureesTest {

    @get:Rule
    val compose = createComposeRule()

    private var position by mutableLongStateOf(0L)
    private var seuil by mutableStateOf(0.dp)

    /** Les bornes du centre à chaque seuil, de 0 à toute la largeur, à [positionMs]. */
    private fun bornesParSeuil(positionMs: Long): List<DpRect> {
        position = positionMs
        return (0..LARGEUR.value.toInt()).map { dp ->
            seuil = dp.dp
            compose.waitForIdle()
            compose.onNodeWithTag(CENTRE).getUnclippedBoundsInRoot()
        }
    }

    private fun verifierQueLeCentreNeBougePas(durationMs: Long, avant: Long, apres: Long) {
        compose.setContent {
            WaveFlowTheme {
                Box(Modifier.width(LARGEUR)) {
                    Sillage(
                        positionMs = position,
                        durationMs = durationMs,
                        trackKey = "piste",
                        playing = false,
                        onSeek = {},
                        center = { Box(Modifier.size(10.dp).testTag(CENTRE)) },
                        centerMinWidth = seuil,
                    )
                }
            }
        }
        val premieres = bornesParSeuil(avant)
        val secondes = bornesParSeuil(apres)

        for (i in premieres.indices) {
            assertEquals(
                "seuil de $i dp, de ${formatDuration(
                    avant,
                )} à ${formatDuration(apres)} sur ${formatDuration(durationMs)}",
                premieres[i],
                secondes[i],
            )
        }
    }

    @Test
    fun `le temps ecoule gagne un chiffre`() = verifierQueLeCentreNeBougePas(3_599_000L, 599_000L, 600_000L)

    @Test
    fun `le temps ecoule passe l'heure`() = verifierQueLeCentreNeBougePas(7_200_000L, 3_599_000L, 3_600_000L)

    @Test
    fun `le temps restant perd un chiffre`() = verifierQueLeCentreNeBougePas(1_200_000L, 600_000L, 601_000L)

    @Test
    fun `le temps restant passe sous l'heure`() = verifierQueLeCentreNeBougePas(7_200_000L, 3_600_000L, 3_601_000L)

    /**
     * Sans durée — un transcodage dont le serveur ne publie pas la durée —, le
     * temps écoulé grandit sans qu'aucune forme la plus large ne le borne.
     */
    @Test
    fun `sans duree, le temps ecoule gagne un chiffre`() = verifierQueLeCentreNeBougePas(0L, 599_000L, 600_000L)

    @Test
    fun `sans duree, le temps ecoule passe l'heure`() = verifierQueLeCentreNeBougePas(0L, 3_599_000L, 3_600_000L)

    private companion object {
        const val CENTRE = "centre"

        /** Assez étroit pour que les durées d'une piste longue prennent une bonne part de la place. */
        val LARGEUR: Dp = 200.dp
    }
}
