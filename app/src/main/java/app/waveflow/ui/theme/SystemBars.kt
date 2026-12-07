package app.waveflow.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Les icônes des barres du système suivent l'apparence que [WaveFlowTheme] a
 * retenue, et non celle du système (#109).
 *
 * `enableEdgeToEdge()` sans argument, appelé dans `onCreate`, règle les icônes
 * sur le mode sombre **du système** : avec « Sombre » choisi dans les réglages
 * sur un téléphone en clair, la barre d'état gardait des icônes sombres sur le
 * `canvas` sombre, et l'inverse. Les icônes se règlent ici de nouveau, à
 * chaque changement d'apparence, avec les mêmes styles que l'appel par défaut
 * (barre d'état transparente, barre de navigation au voile du système).
 *
 * Le lecteur plein écran ne change rien à ce réglage : sa nappe ne fait que
 * teinter le `canvas`, et ses encres gardent leur contraste sur lui, celles du
 * système aussi.
 *
 * À poser sous [WaveFlowTheme], une seule fois, dans l'activité qui le porte ;
 * hors d'une `ComponentActivity` (un aperçu, un test sans activité), rien ne
 * se fait.
 */
@Composable
fun SystemBarsFollowTheme() {
    val activite = LocalActivity.current as? ComponentActivity ?: return
    val sombre = WaveFlowTheme.colors.dark
    DisposableEffect(activite, sombre) {
        activite.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { sombre },
            navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { sombre },
        )
        onDispose {}
    }
}

/**
 * Les voiles de la barre de navigation, ceux que `enableEdgeToEdge` pose par
 * défaut (`DefaultLightScrim`, `DefaultDarkScrim`, internes à
 * `androidx.activity`). Ils ne se voient que sous l'API 29 : au-delà, le
 * système pose lui-même le sien, d'après l'apparence des icônes.
 */
private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
