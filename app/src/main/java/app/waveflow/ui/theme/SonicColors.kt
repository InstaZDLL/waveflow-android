package app.waveflow.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/*
 * Les jetons de Sonic Editorial, la direction de WaveFlow Android
 * (`docs/design/sonic-editorial.md`, qui fait foi et donne les contrastes
 * mesurés). Ils remplacent Fluid Editorial et Liquid Aurora Glass sur toute
 * l'application depuis le lot 0 (décision du 29/11), y compris sur les écrans
 * qui gardent encore leur ancienne mise en page.
 *
 * Deux apparences d'une seule identité : elles partagent l'accent (à son
 * palier), la teinte des neutres — un gris très légèrement vert-bleu — et les
 * règles. Le clair n'est pas une inversion : ce qui se lève y est plus blanc
 * que la page, et sa surface de contenu est une menthe.
 *
 * Les valeurs sont celles du prototype (`PocketTheme.kt`), qui reste la
 * référence visuelle jusqu'au lot 9.
 */

/** Le sombre, la direction principale. */
internal val SonicDark = WaveFlowColors(
    canvas = Color(0xFF0B1214),
    raised = Color(0xFF142023),
    surface = Color(0xFF1A282B),
    floating = Color(0xFF22333A),
    ink = Color(0xFFF1F6F4),
    ink2 = Color(0xFFA4B3B4),
    ink3 = Color(0xFF8A9C9E),
    accent = Color(0xFF20D39B),
    onAccent = Color(0xFF06231A),
    hairline = Color(0x14FFFFFF),
    atmosphere = Color(0xFF123A2E),
    // Blanc 8 % sur `surface`, précomposé.
    tone = Color(0xFF2C393C),
    // Blanc 12 %, translucide : l'ancien `hairline-strong`.
    hairlineStrong = Color(0x1FFFFFFF),
    glow = Color(0xFF123A2E),
    glowDeep = Color(0xFF0F2B22),
    ghost = Color(0xFF1A282B),
    dark = true,
)

/** Le clair : un blanc cassé neutre, une menthe, l'émeraude au palier 700. */
internal val SonicLight = WaveFlowColors(
    canvas = Color(0xFFF5F6F2),
    raised = Color(0xFFFFFFFF),
    surface = Color(0xFFE4EEE9),
    floating = Color(0xFFFFFFFF),
    ink = Color(0xFF142023),
    ink2 = Color(0xFF46585B),
    ink3 = Color(0xFF586A6D),
    accent = Color(0xFF047857),
    onAccent = Color(0xFFFFFFFF),
    hairline = Color(0x14142023),
    atmosphere = Color(0xFFCDE9DB),
    // Encre 10 % sur `surface`, précomposée.
    tone = Color(0xFFCFD9D5),
    // Encre 14 %, translucide : l'ancien `hairline-strong`.
    hairlineStrong = Color(0x24142023),
    glow = Color(0xFFCDE9DB),
    glowDeep = Color(0xFFE4EEE9),
    ghost = Color(0xFFE4EEE9),
    dark = false,
)

/**
 * Les jetons sur les rôles de Material 3, que ses composants lisent seuls.
 *
 * La règle des directions précédentes demeure : **un seul accent**.
 * `secondary` et `tertiary` sont l'accent, leurs conteneurs des neutres, pour
 * qu'aucun composant ne trouve de seconde couleur.
 *
 * | Rôle                      | Ce qui le lit (material3 1.5)                      | Jeton       |
 * |---------------------------|----------------------------------------------------|-------------|
 * | `background`, `surface`   | la page, `TopAppBar`, `PrimaryTabRow`              | `canvas`    |
 * | `surfaceContainerLow`     | `ModalBottomSheet`                                 | `raised`    |
 * | `surfaceContainer`        | `NavigationBar`                                    | `raised`    |
 * | `surfaceContainerHigh`    | `AlertDialog`, `WaveFlowSheet` ; le menu, à l'appel | `floating`  |
 * | `surfaceContainerHighest` | `Card`                                             | `surface`   |
 * | `surfaceVariant`          | la carte de reprise, une pochette absente          | `surface`   |
 * | `secondaryContainer`      | indicateur de navigation, pistes de progression    | `tone`      |
 * | `onSurface`               | le texte                                           | `ink`       |
 * | `onSurfaceVariant`        | la seconde ligne                                   | `ink2`      |
 * | `outline`, `outlineVariant` | anneaux, séparateurs                             | `ink3`, `hairline` |
 *
 * **Un écart au prototype** : `secondaryContainer` y vaut `surface`. Le
 * prototype n'emploie ni la barre de navigation de Material ni une piste de
 * progression sur une carte ; les anciens écrans, si. Sur `surface`, la piste
 * du cache, dans les réglages, disparaissait, et l'indicateur de l'onglet
 * ouvert ne se détachait plus de la barre. `tone` est une marche au-dessus de
 * `surface`, comme le ton de Fluid l'était (voir `WaveFlowThemeTest`).
 *
 * `surfaceTint` est transparent : une élévation tonale ne verdit pas.
 *
 * **Les rôles inverses** (la snackbar) : son fond, `inverseSurface`, est
 * l'encre de l'apparence (clair en sombre, sombre en clair), et son action,
 * `inversePrimary`, s'y écrit. L'accent de la même apparence n'y tiendrait
 * pas — le vert vif du sombre sur l'encre presque blanche ne donne que
 * 1,77:1, l'émeraude 700 du clair sur l'encre presque noire 3,04:1 —, d'où
 * [inverseAccent] : l'accent de l'apparence opposée, fait pour un fond de
 * cette clarté (5,02:1 en sombre, 8,61:1 en clair ; voir `WaveFlowThemeTest`).
 */
internal fun WaveFlowColors.toColorScheme(inverseAccent: Color): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = surface,
        onPrimaryContainer = ink,
        inversePrimary = inverseAccent,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = tone,
        onSecondaryContainer = ink,
        tertiary = accent,
        onTertiary = onAccent,
        tertiaryContainer = surface,
        onTertiaryContainer = ink,
        background = canvas,
        onBackground = ink,
        surface = canvas,
        onSurface = ink,
        surfaceVariant = surface,
        onSurfaceVariant = ink2,
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = canvas,
        outline = ink3,
        outlineVariant = hairline,
        surfaceBright = surface,
        surfaceDim = canvas,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = raised,
        surfaceContainer = raised,
        surfaceContainerHigh = floating,
        surfaceContainerHighest = surface,
    )
}

internal val SonicDarkScheme: ColorScheme = SonicDark.toColorScheme(inverseAccent = SonicLight.accent)
internal val SonicLightScheme: ColorScheme = SonicLight.toColorScheme(inverseAccent = SonicDark.accent)
