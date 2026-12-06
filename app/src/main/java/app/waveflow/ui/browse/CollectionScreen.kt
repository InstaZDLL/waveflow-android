package app.waveflow.ui.browse

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Song
import app.waveflow.ui.components.ArtistPortrait
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.player.POOL_ALPHA
import app.waveflow.ui.player.rememberAtmosphere
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/**
 * La page d'un album ou d'un artiste de Sonic Editorial
 * (`docs/design/sonic-editorial.md`, « Album »).
 *
 * La pochette sur sa nappe, le nom en titre d'écran, une ligne « Album ·
 * 9 titres · 42 min », **Lire** (l'accent) et **Aléatoire** (un ton), puis les
 * pistes — sans pochette répétée sur la page d'un album. La pochette est
 * mesurée pour que, sur un téléphone, plusieurs pistes se voient dès
 * l'ouverture ([coverSideFor]).
 *
 * En défilant, la pochette recule et pâlit avec le geste (vers son bord bas,
 * sans mordre sur le titre) ; la barre du haut prend son fond, puis le nom,
 * **au fil du geste**. Sous « Supprimer les animations », la pochette défile
 * simplement.
 *
 * La page porte sa barre (le retour et le nom replié) : la barre de
 * l'application ne se dessine pas au-dessus d'elle.
 *
 * Pas de numéro de piste ni d'année : l'application ne les lit pas dans le
 * MediaStore. Les pistes sont dans l'ordre de la bibliothèque.
 *
 * @param title le nom de la collection ; vide tant que sa source se lit ou a
 *   échoué ([collectionTitleOf]).
 * @param body ce que montre la page sous l'en-tête ([collectionBodyOf]).
 * @param errorMessage l'échec de lecture de la bibliothèque, dit quand [body]
 *   vaut [CollectionBody.Failed].
 * @param onRetry relit la source de la page après un échec.
 * @param bottomPadding dégage le mini-lecteur sous la dernière piste.
 */
@Composable
fun CollectionScreen(
    kind: CollectionKind,
    title: String,
    subtitle: String?,
    artworkUri: Uri?,
    songs: List<Song>,
    body: CollectionBody,
    errorMessage: String?,
    nowPlayingId: Long?,
    onBack: () -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    songMenu: SongMenu,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    // Sans piste, ni « Album · 0 titre » ni Lire : l'état vide dessous le dit.
    val avecPistes = songs.isNotEmpty()
    CollectionPage(
        kind = kind,
        title = title,
        subtitle = subtitle,
        artworkUri = artworkUri,
        meta = if (avecPistes) collectionMetaLine(kind, songs) else null,
        onPlay = if (avecPistes) ({ onPlay(songs, songs.first()) }) else null,
        onShuffle = if (avecPistes) ({ onShuffle(songs) }) else null,
        notice = when (body) {
            CollectionBody.Waiting -> LIBRARY_WAIT
            CollectionBody.Failed -> failureNotice(errorMessage.orEmpty(), onRetry)
            CollectionBody.Missing, CollectionBody.Songs -> null
        },
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
    ) { gouttiere, _ ->
        when (body) {
            // Rendues par la page, sans liste.
            CollectionBody.Waiting, CollectionBody.Failed -> Unit
            CollectionBody.Missing -> item(key = "introuvable") {
                EmptyState(
                    title = "Rien à écouter ici.",
                    detail = "Ces titres ne sont plus sur l'appareil.",
                    horizontalPadding = gouttiere,
                )
            }
            CollectionBody.Songs -> items(songs, key = { it.id }) { song ->
                TrackRow(
                    title = song.title,
                    subtitle = if (kind == CollectionKind.Album) {
                        // L'artiste seulement s'il n'est pas celui de l'album.
                        song.displayArtist.takeIf { it != subtitle }
                    } else {
                        "${song.displayArtist} · ${song.displayAlbum}"
                    },
                    durationMs = song.durationMs,
                    current = song.id == nowPlayingId,
                    artworkUri = song.artworkUri,
                    coverSeed = song.album ?: song.title,
                    showArtwork = kind != CollectionKind.Album,
                    onClick = { onPlay(songs, song) },
                    menu = songMenu.actionsFor(song),
                    horizontalPadding = gouttiere,
                )
            }
        }
    }
}

/**
 * Ce que dit une page qui n'a pas de quoi composer sa liste : sa source se
 * lit, ou n'a pas pu être lue. Son titre, son détail, et ce qu'on peut y faire
 * ([action] : Réessayer, après un échec). Tant qu'elle le dit, la page ne
 * compose pas sa liste (voir [CollectionPage]).
 */
class CollectionNotice(
    val title: String,
    val detail: String,
    val action: (@Composable () -> Unit)? = null,
)

/** L'échec de lecture d'une page, et Réessayer, qui relit sa source. */
internal fun failureNotice(message: String, onRetry: () -> Unit) =
    CollectionNotice("Cette page n'a pas pu être lue.", message, retryAction(onRetry))

private val LIBRARY_WAIT = CollectionNotice(
    "Lecture de la bibliothèque…",
    "Un instant : l'appareil compte ses morceaux.",
)

/**
 * Le cadre d'une page de collection, quelle que soit sa source : l'en-tête
 * (la pochette sur sa nappe, le nom, la ligne, Lire et Aléatoire), la barre
 * qui se replie, et sous l'en-tête ce que [body] y pose. C'est la page de
 * [CollectionScreen] pour l'appareil ; le catalogue du serveur la reprend pour
 * ses albums et ses artistes.
 *
 * @param meta la ligne sous le nom (« Album · 9 titres · 42 min ») ; rien
 *   tant que la page n'a pas de quoi la dire.
 * @param onPlay lance la collection ; avec [onShuffle], les deux pastilles ne
 *   paraissent que si les deux sont donnés.
 * @param notice non nul tant que la source se lit, ou après son échec : la
 *   page montre son retour et ce message, sans liste. Composée plus tôt, la
 *   liste perdait la position de défilement restaurée après la mort du
 *   processus.
 * @param body les éléments sous l'en-tête, avec la gouttière de la page et sa
 *   largeur.
 */
@Composable
internal fun CollectionPage(
    kind: CollectionKind,
    title: String,
    subtitle: String?,
    artworkUri: Uri?,
    meta: String?,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    notice: CollectionNotice?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    body: LazyListScope.(gutter: Dp, width: Dp) -> Unit,
) {
    val colors = WaveFlowTheme.colors
    val reduit = WaveFlowTheme.motion.reduced
    val nappe = rememberAtmosphere(artworkUri)
    val density = LocalDensity.current

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        // Tant que la source se lit, ou qu'elle a échoué, pas de liste : une
        // page restaurée après la mort du processus s'ouvre avant que sa source
        // soit relue, et cette lecture peut échouer. Composée sur son seul
        // en-tête et l'attente ou l'erreur, la liste ramenait la position de
        // défilement restaurée en haut, et Réessayer ne la rendait pas.
        // Composée seulement une fois les pistes là, son état sauvé est relu
        // au bon moment.
        if (notice != null) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.heightIn(min = BAR_HEIGHT).padding(horizontal = 4.dp)) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Retour", tint = colors.ink)
                    }
                }
                // L'avis défile sous la barre, qui garde le retour : un long
                // message d'échec, à police doublée ou en paysage, mettrait
                // sinon Réessayer hors de l'écran, sans moyen de l'atteindre.
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    EmptyState(notice.title, notice.detail, action = notice.action, horizontalPadding = gouttiere)
                }
            }
            return@BoxWithConstraints
        }

        val liste = rememberLazyListState()
        val large = maxWidth >= SIDE_BY_SIDE
        val cote = coverSideFor(maxWidth, maxHeight, large)
        val repli = with(density) { cote.toPx() }
        val largeur = maxWidth
        // Relu à chaque nouvelle mesure : après un redimensionnement, le titre et
        // la pochette se replient au même seuil. Lu seulement au dessin de la
        // barre, jamais ici : lu en composition, il recomposait toute la page à
        // chaque pixel du repli.
        val barre by remember(liste, repli) {
            derivedStateOf { collapseProgress(liste.firstVisibleItemIndex, liste.firstVisibleItemScrollOffset, repli) }
        }

        LazyColumn(
            state = liste,
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "entete") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            // La nappe de la pochette, derrière l'en-tête seul :
                            // elle défile avec lui et ne teint pas les pistes.
                            drawRect(
                                Brush.radialGradient(
                                    0f to nappe.copy(alpha = POOL_ALPHA),
                                    1f to Color.Transparent,
                                    center = Offset(size.width / 2f, size.height * HEADER_POOL_Y),
                                    radius = size.width * HEADER_POOL_RADIUS,
                                ),
                            )
                        }
                        .padding(top = BAR_HEIGHT, start = gouttiere, end = gouttiere),
                ) {
                    val pochette = Modifier
                        .size(cote)
                        .graphicsLayer {
                            if (reduit) return@graphicsLayer
                            val p = collapseProgress(
                                liste.firstVisibleItemIndex,
                                liste.firstVisibleItemScrollOffset,
                                repli,
                            )
                            val echelle = 1f - COLLAPSE_SCALE * p
                            scaleX = echelle
                            scaleY = echelle
                            alpha = 1f - COLLAPSE_FADE * p
                            // Elle recule vers son bord bas : elle se retire
                            // sans jamais mordre sur le titre qui la suit.
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        }
                    val texte = HeaderContent(title, subtitle, meta, onPlay, onShuffle)
                    if (large) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Cover(kind, title, artworkUri, nappe, cote, pochette)
                            Spacer(Modifier.width(32.dp))
                            HeaderText(texte, Modifier.weight(1f))
                        }
                    } else {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Cover(kind, title, artworkUri, nappe, cote, pochette)
                        }
                        Spacer(Modifier.height(14.dp))
                        HeaderText(texte)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            body(gouttiere, largeur)
        }

        // La barre du haut : le retour, toujours ; le nom et un fond, une fois
        // l'en-tête replié. Posée par-dessus la liste, elle passerait après
        // toutes les pistes dans l'ordre du lecteur d'écran, qui range les
        // éléments par position : elle vient en premier, comme une barre.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .semantics {
                    isTraversalGroup = true
                    traversalIndex = -1f
                }
                .fillMaxWidth()
                .drawBehind { drawRect(colors.canvas.copy(alpha = barBackgroundAlpha(barre))) }
                .heightIn(min = BAR_HEIGHT)
                .padding(horizontal = 4.dp),
        ) {
            // En colonne, la pochette, plus étroite que l'écran, ne passe pas
            // sous la flèche. Côte à côte, elle part du bord : un disque de la
            // page garde la flèche lisible tant que la barre est transparente.
            IconButton(
                onClick = onBack,
                modifier = if (large) {
                    Modifier.drawBehind {
                        drawCircle(colors.canvas.copy(alpha = BACK_SCRIM * (1f - barBackgroundAlpha(barre))))
                    }
                } else {
                    Modifier
                },
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Retour", tint = colors.ink)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Le titre de la page le dit déjà : le lecteur d'écran ne le lit
                // pas deux fois.
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = barTitleAlpha(barre) }
                    .semantics { hideFromAccessibility() },
            )
        }
    }
}

/**
 * Le côté de la pochette de l'en-tête. Sur un téléphone, 62 % de la largeur,
 * bornée par le tiers de la hauteur et par 260 dp : sur un Pixel 8, l'en-tête
 * laisse voir plusieurs pistes avant le mini-lecteur. À côté du texte sur un
 * écran large, plus de place.
 */
fun coverSideFor(width: Dp, height: Dp, sideBySide: Boolean): Dp =
    if (sideBySide) {
        minOf(width * SIDE_COVER_SHARE, height * SIDE_HEIGHT_SHARE, SIDE_COVER_MAX)
    } else {
        minOf(width * COVER_WIDTH_SHARE, height * COVER_HEIGHT_SHARE, COVER_MAX)
    }

/**
 * L'opacité du fond de la barre : pleine dès la moitié du repli. Une barre à
 * demi transparente laissait voir la pochette passer dessous, et son nom en
 * double avec celui de l'en-tête.
 */
fun barBackgroundAlpha(progress: Float): Float = (progress / BACKGROUND_UNTIL).coerceIn(0f, 1f)

/** L'opacité du nom dans la barre : nulle jusqu'à 65 % du repli, pleine au bout. */
fun barTitleAlpha(progress: Float): Float = ((progress - TITLE_FROM) / (1f - TITLE_FROM)).coerceIn(0f, 1f)

/**
 * Où en est le repli de l'en-tête, de 0 à 1, pour une liste dont le premier
 * élément visible est [index] décalé de [offset] pixels, quand le repli se
 * fait sur [range] pixels. Un en-tête sorti de l'écran est replié.
 */
fun collapseProgress(index: Int, offset: Int, range: Float): Float = when {
    index > 0 -> 1f
    range <= 0f -> 0f
    else -> (offset / range).coerceIn(0f, 1f)
}

@Composable
private fun Cover(kind: CollectionKind, title: String, artworkUri: Uri?, glow: Color, side: Dp, modifier: Modifier) {
    if (kind == CollectionKind.Artiste) {
        // Un artiste est un disque, partout.
        ArtistPortrait(name = title, artworkUri = artworkUri, size = side, modifier = modifier)
    } else {
        Artwork(
            artworkUri = artworkUri,
            seed = title,
            shape = WaveFlowTheme.shapes.cover,
            modifier = modifier.shadow(24.dp, WaveFlowTheme.shapes.cover, ambientColor = glow, spotColor = glow),
        )
    }
}

/** Ce que l'en-tête dit à côté de la pochette. */
private class HeaderContent(
    val title: String,
    val subtitle: String?,
    val meta: String?,
    val onPlay: (() -> Unit)?,
    val onShuffle: (() -> Unit)?,
)

@Composable
private fun HeaderText(content: HeaderContent, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    Column(modifier) {
        // Sans nom (la source n'a pas pu être lue), pas de titre vide que le
        // lecteur d'écran annoncerait comme un en-tête.
        if (content.title.isNotBlank()) {
            Text(
                content.title,
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        content.subtitle?.let {
            Spacer(Modifier.height(2.dp))
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content.meta?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.ink3)
        }
        val lire = content.onPlay
        val melanger = content.onShuffle
        if (lire != null && melanger != null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryPill(text = "Lire", icon = Icons.Rounded.PlayArrow, onClick = lire)
                SonicPill(text = "Aléatoire", icon = Icons.Rounded.Shuffle, onClick = melanger)
            }
        }
    }
}

/** « Album · 9 titres · 42 min » : ce qu'est la page, et ce qu'elle tient. */
fun collectionMetaLine(kind: CollectionKind, songs: List<Song>): String =
    listOf(kind.label, trackCountLabel(songs.size), formatTotal(songs.sumOf { it.durationMs }))
        .joinToString(" · ")

private val BAR_HEIGHT = 48.dp
private const val BACK_SCRIM = 0.7f
private val SIDE_BY_SIDE = 600.dp
private const val SIDE_COVER_SHARE = 0.36f
private const val SIDE_HEIGHT_SHARE = 0.5f
private val SIDE_COVER_MAX = 360.dp
private const val COVER_WIDTH_SHARE = 0.62f
private const val COVER_HEIGHT_SHARE = 0.32f
private val COVER_MAX = 260.dp
private const val TITLE_FROM = 0.65f
private const val BACKGROUND_UNTIL = 0.5f
private const val HEADER_POOL_Y = 0.35f
private const val HEADER_POOL_RADIUS = 0.9f
private const val COLLAPSE_SCALE = 0.12f
private const val COLLAPSE_FADE = 0.5f
