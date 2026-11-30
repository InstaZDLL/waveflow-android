package app.waveflow.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import app.waveflow.model.ThemeChoice

/*
 * Sonic Editorial sur les rôles Material 3 (`SonicColors.kt`).
 *
 * Le principe de la direction : **un seul accent**, dépensé avec soin — sur
 * l'action principale, ce qui est allumé, l'anneau du focus. Tout le reste est
 * de l'encre sur un fond. D'où `secondary` et `tertiary` égaux à l'accent, et
 * leurs conteneurs pris dans les neutres : un composant Material qui
 * chercherait une deuxième couleur n'en trouve pas.
 *
 * Les états — survol, appui, focus — sont les calques d'état de Material, la
 * couleur du contenu posée en transparence : du blanc sur le sombre, de l'encre
 * sur le clair, jamais une nouvelle couleur. Material les dessine à 8 % au
 * survol, 10 % à l'appui et au focus, 16 % au glisser ; les documents posent
 * 4 % au survol et 6 % à l'appui — c'est [WaveFlowRippleAlpha], fourni par
 * [WaveFlowTheme].
 *
 * Un composant lit un rôle qui ne lui convient pas, et l'écran le corrige à
 * l'appel : le menu déroulant prend `surfaceContainer`, le niveau des barres,
 * et la forme `extraSmall`, celle du champ ; il se pose au niveau flottant
 * (`surfaceContainerHigh`, forme `medium`).
 *
 * Non couverts par les documents, laissés aux valeurs de Material : les rôles
 * d'erreur et le voile (`scrim`).
 */

/**
 * Les couleurs de Sonic Editorial, y compris celles que Material 3 n'a pas.
 * Les composants partagés de Sonic (`TrackRow`, `PlayButton`…) les lisent ici
 * plutôt que dans `MaterialTheme` : le lecteur y pose l'accent de la pochette
 * (`PlayerAccent`), et le `PlayButton` de Sonic reste vert. Les boutons du
 * vieux lecteur, eux, prennent l'accent de la pochette jusqu'au lot 3.
 *
 * @property canvas la page, ce qui défile.
 * @property raised la barre de navigation.
 * @property surface une surface de contenu : le mini-lecteur, une mise en
 *   avant, une pastille.
 * @property floating feuilles, menus, dialogues.
 * @property ink les titres.
 * @property ink2 la seconde ligne, le corps.
 * @property ink3 étiquettes, durées, icônes au repos. Une feuille écrit sa
 *   troisième ligne en [ink2] : sur [floating], en sombre, [ink3] ne tient
 *   que 4,57:1.
 * @property accent l'action principale, ce qui est allumé. Jamais décoratif.
 * @property onAccent l'encre posée sur l'accent.
 * @property hairline un séparateur, au besoin.
 * @property atmosphere la nappe par défaut, quand la pochette n'en donne pas.
 * @property tone une marche au-dessus de [surface] : la piste d'une
 *   progression, l'indicateur de l'onglet ouvert (`secondaryContainer`).
 * @property hairlineStrong le filet appuyé des anciens écrans : l'anneau d'une
 *   puce, d'un champ.
 * @property glow la lumière par défaut des anciens écrans — [atmosphere].
 * @property glowDeep la seconde nappe de cette lumière.
 * @property ghost le fond d'une pilule secondaire des anciens écrans : la
 *   [surface], comme une pastille de Sonic.
 * @property dark l'apparence sombre est en vigueur.
 */
@Immutable
@Suppress("LongParameterList") // Un jeu de jetons : un paramètre par jeton nommé du document.
class WaveFlowColors(
    val canvas: Color,
    val raised: Color,
    val surface: Color,
    val floating: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val accent: Color,
    val onAccent: Color,
    val hairline: Color,
    val atmosphere: Color,
    val tone: Color,
    val hairlineStrong: Color,
    val glow: Color,
    val glowDeep: Color,
    val ghost: Color,
    val dark: Boolean,
)

/**
 * Les calques d'état, pris aux tons des documents (« white at 4 %, 6 %, 8 % » :
 * le survol, l'appui, le fond d'une tuile). Le focus prend l'opacité de
 * l'appui, comme dans Material ; le glisser, que les documents ne nomment pas,
 * la marche du dessus, 8 %.
 *
 * material3 1.5 déprécie le choix de ces opacités sans rien offrir à la place
 * (`RippleConfiguration(rippleAlpha = …)`) ; ses nœuds de ripple les lisent
 * pourtant toujours. Quand le paramètre disparaîtra, l'application retombera
 * sur les opacités de Material — plus appuyées, sans autre dégât.
 */
internal val WaveFlowRippleAlpha = RippleAlpha(
    draggedAlpha = 0.08f,
    focusedAlpha = 0.06f,
    hoveredAlpha = 0.04f,
    pressedAlpha = 0.06f,
)

@Suppress("DEPRECATION")
private val WaveFlowRipple = RippleConfiguration(rippleAlpha = WaveFlowRippleAlpha)

/**
 * La matière des anciens écrans. Les jetons suffisent à presque tout ; il
 * reste les composants que Fluid Editorial et Liquid Aurora Glass dessinaient
 * **autrement**, et non seulement dans d'autres couleurs — la progression du
 * lecteur est une onde en Fluid, une ligne de lumière en Liquid ; la lumière
 * de la pochette y fait deux nappes sombres ou trois nappes pastel.
 *
 * Depuis le lot 0, ces composants prennent les couleurs de Sonic Editorial :
 * la matière ne choisit plus que leur dessin. Elle disparaît au lot 9, quand
 * le dernier écran qui la lit est remplacé.
 */
enum class WaveFlowMaterial {
    /** Fluid Editorial, le sombre. */
    Fluid,

    /** Liquid Aurora Glass, le clair. */
    Liquid,
}

private val LocalWaveFlowMaterial = staticCompositionLocalOf { WaveFlowMaterial.Fluid }
private val LocalWaveFlowColors = staticCompositionLocalOf { SonicDark }
private val LocalWaveFlowMotion = staticCompositionLocalOf { WaveFlowMotion(reduced = false) }
private val LocalEditorialStyle = staticCompositionLocalOf { FluidEditorial }

/**
 * Habille l'application de **Sonic Editorial**, en sombre comme en clair.
 * Couleurs, formes et typographie passent par [MaterialTheme] ; ce que
 * Material n'a pas, par [WaveFlowTheme].
 *
 * Les anciens écrans gardent leur mise en page et leur typographie jusqu'à
 * leur lot : ils prennent les couleurs et les formes de Sonic, et leur
 * [WaveFlowMaterial] — Fluid en sombre, Liquid en clair — ne choisit plus que
 * le dessin de leurs composants propres.
 *
 * Les couleurs du système (Material You) ne sont pas proposées : la direction
 * n'a qu'un accent, et c'est le sien — dans le lecteur seul, celui de la
 * pochette, que `PlayerAccent` pose par-dessus.
 *
 * @param theme ce que l'utilisateur a choisi. La traduction en clair ou sombre
 *   se fait ici et nulle part ailleurs : un appelant qui la referait pourrait
 *   la faire autrement.
 */
@Composable
fun WaveFlowTheme(
    theme: ThemeChoice = ThemeChoice.System,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (theme) {
        ThemeChoice.System -> isSystemInDarkTheme()
        ThemeChoice.Light -> false
        ThemeChoice.Dark -> true
    }
    val reducedMotion = rememberReducedMotion()
    val motion = remember(reducedMotion) { WaveFlowMotion(reducedMotion) }

    CompositionLocalProvider(
        LocalWaveFlowMaterial provides if (darkTheme) WaveFlowMaterial.Fluid else WaveFlowMaterial.Liquid,
        LocalWaveFlowColors provides if (darkTheme) SonicDark else SonicLight,
        LocalWaveFlowMotion provides motion,
        LocalEditorialStyle provides if (darkTheme) FluidEditorial else LiquidEditorial,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) SonicDarkScheme else SonicLightScheme,
            shapes = SonicMaterialShapes,
            typography = Typography,
        ) {
            // Sous MaterialTheme, pour qu'aucune valeur posée par lui ne passe
            // devant.
            CompositionLocalProvider(LocalRippleConfiguration provides WaveFlowRipple, content = content)
        }
    }
}

/** Les jetons de WaveFlow que [MaterialTheme] ne porte pas, lus comme les siens. */
object WaveFlowTheme {

    /** La matière en vigueur, pour les composants que les documents dessinent autrement. */
    val material: WaveFlowMaterial
        @Composable @ReadOnlyComposable
        get() = LocalWaveFlowMaterial.current

    /** Les jetons de Sonic Editorial, y compris ceux que Material n'a pas. */
    val colors: WaveFlowColors
        @Composable @ReadOnlyComposable
        get() = LocalWaveFlowColors.current

    /**
     * Les formes par intention : vignette, tuile, carte, pochette… Une seule
     * échelle, la même dans les deux apparences.
     */
    val shapes: WaveFlowShapes
        @Composable @ReadOnlyComposable
        get() = SonicShapes

    /** La courbe, les durées, et si l'utilisateur a retiré les animations. */
    val motion: WaveFlowMotion
        @Composable @ReadOnlyComposable
        get() = LocalWaveFlowMotion.current

    /**
     * La ligne éditoriale des anciens écrans, une par page au plus : Playfair
     * italique en sombre, DM Sans légère en clair. Les écrans de Sonic lisent
     * [greeting].
     */
    val editorial: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalEditorialStyle.current

    /**
     * Le salut de l'accueil de Sonic Editorial : Playfair Display italique, la
     * **seule** ligne de l'application qui la prend, dans les deux apparences
     * (décision du 28/11). Jamais pour du texte courant.
     */
    val greeting: TextStyle
        @Composable @ReadOnlyComposable
        get() = SonicGreeting
}
