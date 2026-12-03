package app.waveflow.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.theme.oklchToColor
import coil.compose.AsyncImage

/**
 * Le portrait d'un artiste de Sonic Editorial : un disque.
 *
 * Le MediaStore n'a pas d'image d'artiste : c'est la pochette d'un de ses
 * albums. Dessous, ses initiales sur une teinte tirée de son nom, qui se
 * voient quand la pochette manque ou ne se charge pas. Pas une note de
 * musique : deux artistes sans pochette restent deux visages différents.
 *
 * Le lecteur d'écran n'en dit rien, ni les initiales ni la pochette : leur
 * sémantique est effacée (`clearAndSetSemantics`). Le nom de l'artiste est
 * toujours écrit à côté, ou en titre de la page, et se lit là.
 */
@Composable
fun ArtistPortrait(name: String, artworkUri: Uri?, size: Dp, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val teinte = remember(name, colors.dark) { artistTint(name, colors.dark) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(WaveFlowTheme.shapes.portrait)
            .background(teinte)
            .clearAndSetSemantics {},
    ) {
        Text(
            text = initialsOf(name),
            style = if (size >= LARGE_PORTRAIT) {
                MaterialTheme.typography.displaySmall
            } else {
                MaterialTheme.typography.titleMedium
            },
            color = colors.ink,
        )
        if (artworkUri != null) {
            AsyncImage(
                model = artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** À partir de cette taille, les initiales passent en titre d'écran. */
private val LARGE_PORTRAIT = 96.dp

/**
 * Les initiales d'un artiste : la première lettre de ses deux premiers mots,
 * en capitales. « ? » pour un artiste inconnu, plutôt que « AI ».
 */
fun initialsOf(name: String): String {
    if (name.isBlank() || name == UNKNOWN_ARTIST) return "?"
    return name.split(' ', '-', '_')
        .filter { mot -> mot.firstOrNull()?.isLetterOrDigit() == true }
        .take(2)
        .joinToString("") { mot -> mot.first().uppercase() }
        .ifEmpty { name.first().uppercase() }
}

/** Ce que l'application affiche pour un artiste sans tag (`orUnknownArtist`). */
private const val UNKNOWN_ARTIST = "Artiste inconnu"

/**
 * La teinte du disque d'un artiste : une teinte tirée de son nom — la même à
 * chaque fois —, à une clarté et une vivacité fixes, pour que l'encre y tienne
 * dans les deux apparences.
 */
fun artistTint(name: String, dark: Boolean): Color {
    val teinte = ((name.hashCode() % HUE_TURN) + HUE_TURN) % HUE_TURN
    return oklchToColor(
        if (dark) TINT_DARK_L else TINT_LIGHT_L,
        if (dark) TINT_DARK_C else TINT_LIGHT_C,
        teinte.toFloat(),
    )
}

private const val HUE_TURN = 360
private const val TINT_DARK_L = 0.36f
private const val TINT_DARK_C = 0.06f
private const val TINT_LIGHT_L = 0.88f
private const val TINT_LIGHT_C = 0.05f
