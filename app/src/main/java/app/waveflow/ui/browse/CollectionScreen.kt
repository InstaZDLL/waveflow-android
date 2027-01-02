package app.waveflow.ui.browse

import android.net.Uri
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.Song
import app.waveflow.ui.actualisation.actualisable
import app.waveflow.ui.components.ArtistPortrait
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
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
 * Ni numéro de piste ni année : le numéro range les pistes d'un album
 * (`Library.songsOfAlbum`) sans s'afficher, et l'année n'est pas lue dans le
 * MediaStore. Les pistes d'un artiste sont dans l'ordre de la bibliothèque.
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

/** L'échec de lecture d'une page, et Réessayer, qui relit sa source, s'il est donné. */
internal fun failureNotice(message: String, onRetry: (() -> Unit)? = null) =
    CollectionNotice("Cette page n'a pas pu être lue.", message, retryAction(onRetry))

/**
 * Ce que l'en-tête d'une page de collection ([CollectionHeader]) dit à côté
 * de la pochette : le nom, la ligne qui le suit, et Lire et Aléatoire, qui ne
 * paraissent que si les deux sont donnés.
 */
internal class HeaderContent(
    val title: String,
    val subtitle: String?,
    val meta: String?,
    val onPlay: (() -> Unit)?,
    val onShuffle: (() -> Unit)?,
)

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
 * @param barActions les actions de la barre, à droite du nom replié : le
 *   cœur et « Noter… » d'une page du serveur (`docs/donnees-personnelles.md`,
 *   D24).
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
    barActions: @Composable RowScope.() -> Unit = {},
    body: LazyListScope.(gutter: Dp, width: Dp) -> Unit,
) {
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
                Row(Modifier.heightIn(min = COLLECTION_BAR_HEIGHT).padding(horizontal = 4.dp)) {
                    CollectionBackButton(onBack)
                }
                // L'avis défile sous la barre, qui garde le retour : un long
                // message d'échec, à police doublée ou en paysage, mettrait
                // sinon Réessayer hors de l'écran, sans moyen de l'atteindre.
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    // Sans titre de page ici, l'avis porte la voie du lecteur d'écran.
                    EmptyState(
                        notice.title,
                        notice.detail,
                        Modifier.actualisable(),
                        action = notice.action,
                        horizontalPadding = gouttiere,
                    )
                }
            }
            return@BoxWithConstraints
        }

        val liste = rememberLazyListState()
        val large = maxWidth >= COLLECTION_SIDE_BY_SIDE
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
                CollectionHeader(
                    content = HeaderContent(title, subtitle, meta, onPlay, onShuffle),
                    nappe = nappe,
                    liste = liste,
                    repli = repli,
                    cote = cote,
                    large = large,
                    gouttiere = gouttiere,
                ) { pochette -> Cover(kind, title, artworkUri, nappe, cote, pochette) }
            }
            body(gouttiere, largeur)
        }

        CollectionBar(title = title, progress = { barre }, large = large, onBack = onBack, actions = barActions)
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

/** « Album · 9 titres · 42 min » : ce qu'est la page, et ce qu'elle tient. */
fun collectionMetaLine(kind: CollectionKind, songs: List<Song>): String =
    listOf(kind.label, trackCountLabel(songs.size), formatTotal(songs.sumOf { it.durationMs }))
        .joinToString(" · ")

private const val SIDE_COVER_SHARE = 0.36f
private const val SIDE_HEIGHT_SHARE = 0.5f
private val SIDE_COVER_MAX = 360.dp
private const val COVER_WIDTH_SHARE = 0.62f
private const val COVER_HEIGHT_SHARE = 0.32f
private val COVER_MAX = 260.dp
private const val TITLE_FROM = 0.65f
private const val BACKGROUND_UNTIL = 0.5f
