package app.waveflow.ui.playlists

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.waveflow.model.Playlist
import app.waveflow.model.Song
import app.waveflow.ui.browse.POOL_ALPHA
import app.waveflow.ui.browse.barBackgroundAlpha
import app.waveflow.ui.browse.barTitleAlpha
import app.waveflow.ui.browse.collapseProgress
import app.waveflow.ui.browse.coverSideFor
import app.waveflow.ui.browse.rememberAtmosphere
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.PocketPill
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.SongMenu
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La page d'une playlist de Sonic Editorial, dans la grammaire de celle d'un
 * album (`CollectionScreen`, `PocketCollection` du prototype) : la pochette de
 * son premier titre sur sa nappe, le nom en titre d'écran, « Playlist ·
 * 9 titres · 42 min », **Lire** et **Aléatoire**, puis les titres — chacun
 * avec sa vignette, son artiste et son album.
 *
 * Elle garde ce que la production savait faire et que le prototype ne
 * montrait pas :
 * - **renommer et supprimer**, par le menu de sa barre ([PlaylistMenu]) ;
 * - **retirer un titre**, par le menu de sa ligne, après confirmation ;
 * - **réordonner**, par la poignée de chaque ligne ([DragState]), ou par
 *   « Monter » et « Descendre » : des actions de la ligne pour le lecteur
 *   d'écran, et des entrées de son menu pour le clavier, qui n'atteint pas
 *   les actions d'accessibilité.
 *
 * Comme celle d'un album, la page porte sa barre — le retour, le nom replié,
 * le menu — et la barre de l'application ne se dessine pas au-dessus d'elle.
 *
 * @param state les playlists et leurs titres résolus ; la page lit celle de
 *   [playlistId], l'identifiant que porte la route.
 * @param libraryError l'échec de lecture de la bibliothèque, qui empêche de
 *   résoudre les titres ([playlistBodyOf]).
 * @param onPlay lance la file [queue] à partir de [song] : les titres dans
 *   l'ordre affiché.
 * @param onReorder enregistre l'ordre affiché ; `onFailure` ramène l'écran à
 *   l'ordre stocké si l'écriture échoue, car la base, alors, ne dit rien.
 * @param songMenu le menu de toute ligne de titre, auquel s'ajoute le retrait.
 * @param onRetry relit la bibliothèque après un échec ; nul quand c'est la
 *   lecture des playlists qui a échoué, qu'aucune relance ne reprend.
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 */
@Composable
fun PlaylistDetailScreen(
    state: PlaylistsUiState,
    playlistId: Long,
    libraryError: String?,
    nowPlayingId: Long?,
    onBack: () -> Unit,
    onPlay: (queue: List<Song>, song: Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onRemoveSong: (Song) -> Unit,
    onReorder: (order: List<Song>, onFailure: () -> Unit) -> Unit,
    songMenu: SongMenu,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    val playlist = state.playlist(playlistId)
    val songs = state.songs(playlistId)
    val body = playlistBodyOf(state, playlistId, libraryError)
    val title = playlistTitleOf(playlist?.name, body)

    // Ordre affiché pendant le geste. Room ne répond qu'au relâchement : la
    // liste doit suivre le doigt sans attendre l'aller-retour. La clé [songs]
    // la ramène à l'ordre stocké dès que la base a parlé, dans la composition
    // même : une liste composée une fois sur l'ancien ordre perdrait sa
    // position restaurée.
    val ordre = remember(songs) { mutableStateOf(songs) }
    var working by ordre
    // L'état du moment, pour le geste d'une ligne : il n'est pas relancé quand
    // la base répond, et lirait et écrirait sinon l'état d'avant, que plus
    // rien n'affiche — les voisines ne s'écarteraient plus sous le doigt.
    val ordreDuMoment by rememberUpdatedState(ordre)
    val geste = remember { mutableStateOf<DragState?>(null) }
    var drag by geste
    // La base a parlé pendant un geste (une écriture précédente, un fichier
    // disparu) : l'ordre affiché vient de changer sous le doigt, et les rangs
    // du geste ne disent plus rien. Le geste est abandonné, la ligne rendue à
    // sa place — y compris quand sa poignée disparaît avec le deuxième titre.
    LaunchedEffect(songs) { drag = null }
    // Le geste change à chaque pixel ; les lignes ne lisent que la saisie, qui
    // ne change qu'à la prise et au lâcher.
    val saisieId by remember { derivedStateOf { drag?.songId } }
    var songToRemove by remember { mutableStateOf<Song?>(null) }

    // Lus au moment du geste, pas à sa première composition : le geste d'une
    // ligne n'est pas relancé quand la base répond (sa clé est le titre), et
    // garderait sinon l'ordre stocké d'avant le déplacement précédent — qu'un
    // geste annulé ou un échec d'écriture ramènerait alors à l'écran.
    val stored by rememberUpdatedState(songs)
    val reorder by rememberUpdatedState(onReorder)

    // Le retour d'une écriture ratée. Il arrive après l'écriture, peut-être
    // après la réponse de la base à une écriture précédente, peut-être pendant
    // un autre geste : il ramène l'ordre stocké du moment, et abandonne ce
    // geste, dont les rangs ne disent plus rien — comme quand la base parle.
    val retablir: () -> Unit = {
        drag = null
        ordreDuMoment.value = stored
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        // Tant que la page attend, pas de liste : composée sur son seul
        // en-tête, elle ramenait en haut la position de défilement restaurée
        // après la mort du processus. Composée une fois les titres là, son
        // état sauvé est relu au bon moment.
        if (body == PlaylistBody.Waiting) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.heightIn(min = BAR_HEIGHT).padding(horizontal = 4.dp)) { BackButton(onBack) }
                EmptyState(
                    "Lecture de la bibliothèque…",
                    "Un instant : l'appareil compte ses morceaux.",
                    horizontalPadding = gouttiere,
                )
            }
            return@BoxWithConstraints
        }

        val liste = rememberLazyListState()
        val large = maxWidth >= SIDE_BY_SIDE
        val cote = coverSideFor(maxWidth, maxHeight, large)
        val repli = with(LocalDensity.current) { cote.toPx() }
        // Lu seulement au dessin de la barre : lu en composition, il
        // recomposerait toute la page à chaque pixel du repli.
        val barre by remember(liste, repli) {
            derivedStateOf { collapseProgress(liste.firstVisibleItemIndex, liste.firstVisibleItemScrollOffset, repli) }
        }

        LazyColumn(
            state = liste,
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = HEADER_KEY) {
                PlaylistHeader(
                    title = title,
                    songs = working,
                    liste = liste,
                    repli = repli,
                    cote = cote,
                    large = large,
                    gouttiere = gouttiere,
                    onPlay = onPlay,
                    onShuffle = onShuffle,
                )
            }
            when (body) {
                // Rendue plus haut, sans liste.
                PlaylistBody.Waiting -> Unit
                PlaylistBody.Failed, PlaylistBody.Missing, PlaylistBody.Empty -> item(key = body.name) {
                    PlaylistMessage(body, state.errorMessage ?: libraryError.orEmpty(), onRetry, gouttiere)
                }
                PlaylistBody.Songs -> itemsIndexed(working, key = { _, song -> song.id }) { index, song ->
                    // Le glissement est hors de portée de TalkBack et du
                    // clavier : les mêmes déplacements sont des actions nommées
                    // de la ligne et des entrées de son menu, par le même
                    // chemin d'écriture, restauration comprise. Le rang de la
                    // ligne se relit à l'appel : deux appels avant la
                    // recomposition suivante partiraient sinon du même rang,
                    // et le second défairait le premier.
                    fun moveBy(delta: Int): Boolean {
                        val from = working.indexOfFirst { it.id == song.id }
                        val target = from + delta
                        if (from < 0 || target !in working.indices) return false
                        val reordered = working.moved(from, target)
                        working = reordered
                        reorder(reordered, retablir)
                        return true
                    }

                    val moves = movesFor(index, working.lastIndex)

                    val saisie = saisieId == song.id
                    PlaylistTrack(
                        song = song,
                        current = song.id == nowPlayingId,
                        dragged = saisie,
                        gouttiere = gouttiere,
                        menu = playlistRowActions(
                            songActions = songMenu.actionsFor(song),
                            moveActions = moves.map { (label, delta) -> RowAction(label) { moveBy(delta) } },
                        ) { songToRemove = song },
                        onClick = { onPlay(working, song) },
                        moveActions = moves.map { (label, delta) ->
                            CustomAccessibilityAction(label) { moveBy(delta) }
                        },
                        modifier = Modifier
                            // La ligne saisie passe au-dessus de ses voisines,
                            // sans quoi elle glisserait dessous en les croisant.
                            .zIndex(if (saisie) 1f else 0f)
                            .graphicsLayer { translationY = drag?.translationFor(song.id) ?: 0f },
                        // Rien à déplacer dans une playlist d'un titre.
                        handle = Modifier.dragHandle(
                            songId = song.id,
                            liste = liste,
                            // Ce geste n'est pas relancé quand la base répond :
                            // il ne touche l'ordre affiché que par l'état du
                            // moment.
                            ordre = { ordreDuMoment },
                            geste = geste,
                            onEnd = { nouvelOrdre ->
                                if (nouvelOrdre == null) {
                                    ordreDuMoment.value = stored
                                } else {
                                    // Une écriture qui échoue ne fait rien
                                    // émettre à Room : sans ce retour, l'écran
                                    // garderait un ordre que la base ignore.
                                    reorder(nouvelOrdre, retablir)
                                }
                            },
                        ).takeIf { working.size > 1 },
                    )
                }
            }
        }

        PlaylistBar(
            title = title,
            playlist = playlist,
            progress = { barre },
            large = large,
            onBack = onBack,
            onRename = onRename,
            onDelete = onDelete,
        )
    }

    songToRemove?.let { song ->
        AlertDialog(
            onDismissRequest = { songToRemove = null },
            title = { Text("Retirer de la playlist") },
            text = { Text("Retirer « ${song.title} » de « $title » ?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveSong(song)
                        songToRemove = null
                    },
                ) {
                    Text("Retirer")
                }
            },
            dismissButton = {
                TextButton(onClick = { songToRemove = null }) { Text("Annuler") }
            },
        )
    }
}

/**
 * Ce que dit la page quand elle n'a pas de titres à montrer.
 *
 * @param error l'échec de lecture, montré sous le titre de [PlaylistBody.Failed].
 */
@Composable
private fun PlaylistMessage(body: PlaylistBody, error: String, onRetry: (() -> Unit)?, gouttiere: Dp) {
    when (body) {
        PlaylistBody.Failed -> EmptyState(
            "Cette page n'a pas pu être lue.",
            error,
            action = retryAction(onRetry),
            horizontalPadding = gouttiere,
        )
        PlaylistBody.Missing -> EmptyState(
            "Cette playlist n'existe plus.",
            "Elle a été supprimée de l'appareil.",
            horizontalPadding = gouttiere,
        )
        PlaylistBody.Empty -> EmptyState(
            "Rien à écouter ici.",
            "Cette playlist est vide, ou ses titres ne sont plus sur l'appareil. " +
                "Ajoutez-en depuis le menu d'un titre.",
            horizontalPadding = gouttiere,
        )
        // La page attend sans liste, ou montre ses titres.
        PlaylistBody.Waiting, PlaylistBody.Songs -> Unit
    }
}

/**
 * Les déplacements d'une ligne offerts à TalkBack et au clavier, chacun avec
 * son sens : monter, sauf la première ; descendre, sauf la dernière.
 */
private fun movesFor(index: Int, lastIndex: Int): List<Pair<String, Int>> = buildList {
    if (index > 0) add("Monter" to -1)
    if (index < lastIndex) add("Descendre" to 1)
}

/**
 * Le geste de la poignée : saisir la ligne, la glisser, la lâcher.
 *
 * L'état du geste vit dans la page : le geste n'est pas relancé à chaque
 * recomposition (sa clé est le titre), et doit pourtant lire et écrire l'ordre
 * affiché du moment, que [ordre] lui donne.
 *
 * @param geste le geste en cours ; la page le remet à null quand la base parle
 *   ou qu'une écriture échoue, et le geste s'arrête là.
 * @param onEnd le nouvel ordre au lâcher, s'il a changé ; null quand le geste
 *   est annulé.
 */
private fun Modifier.dragHandle(
    songId: Long,
    liste: LazyListState,
    ordre: () -> MutableState<List<Song>>,
    geste: MutableState<DragState?>,
    onEnd: (List<Song>?) -> Unit,
): Modifier = pointerInput(songId) {
    // La liste que le geste a laissée à l'écran : à la saisie, puis à chaque
    // pas. Un ordre affiché qui n'est plus elle a changé sans le geste.
    var laissee: List<Song>? = null
    detectDragGestures(
        onDragStart = {
            laissee = ordre().value
            geste.value = startDrag(songId, ordre().value, liste)
        },
        onDrag = { change, amount ->
            // La poignée s'approprie le geste : sans ça, la liste le prendrait
            // pour un défilement.
            change.consume()
            val affiche = ordre()
            geste.value?.let { current ->
                // Null quand l'ordre a changé sous le doigt avant que la page
                // n'abandonne le geste : il l'est ici, sans permuter.
                val pas = current.dragBy(amount.y, affiche.value, expected = laissee ?: return@let)
                if (pas != null) {
                    affiche.value = pas.order
                    laissee = affiche.value
                }
                geste.value = pas?.state
            }
        },
        onDragEnd = {
            geste.value?.let { current -> if (current.toIndex != current.fromIndex) onEnd(ordre().value) }
            geste.value = null
        },
        onDragCancel = {
            // Un geste déjà abandonné par la page n'a rien à rendre.
            if (geste.value != null) onEnd(null)
            geste.value = null
        },
    )
}

/**
 * Une ligne de la page : la ligne de titre de Sonic ([TrackRow]) et, à sa
 * suite, la poignée qui la déplace.
 *
 * Les actions « Monter » et « Descendre » sont portées par la ligne de titre :
 * c'est elle que le lecteur d'écran met au foyer.
 *
 * @param dragged la ligne est saisie : elle prend le fond de la page, sans
 *   quoi ses voisines se verraient à travers quand elle passe dessus.
 * @param handle le geste de la poignée ; pas de poignée sans lui.
 */
@Composable
private fun PlaylistTrack(
    song: Song,
    current: Boolean,
    dragged: Boolean,
    gouttiere: Dp,
    menu: List<RowAction>,
    onClick: () -> Unit,
    moveActions: List<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
    handle: Modifier? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .then(if (dragged) Modifier.background(WaveFlowTheme.colors.canvas) else Modifier)
            // La poignée tient la gouttière de fin : son icône, centrée dans
            // ses 48 dp, s'aligne sur le bord des durées.
            .padding(end = if (handle != null) (gouttiere - HANDLE_INSET).coerceAtLeast(0.dp) else 0.dp),
    ) {
        TrackRow(
            title = song.title,
            subtitle = "${song.displayArtist} · ${song.displayAlbum}",
            durationMs = song.durationMs,
            current = current,
            onClick = onClick,
            artworkUri = song.artworkUri,
            coverSeed = song.album ?: song.title,
            menu = menu,
            horizontalPadding = gouttiere,
            modifier = Modifier
                .weight(1f)
                .semantics { customActions = moveActions },
        )
        if (handle != null) {
            DragHandle(handle)
        }
    }
}

/**
 * L'en-tête : la pochette sur sa nappe, le nom, la ligne de compte, Lire et
 * Aléatoire. En défilant, la pochette recule et pâlit avec le geste, comme
 * celle d'un album ; sous « Supprimer les animations », elle défile seulement.
 */
@Composable
private fun PlaylistHeader(
    title: String,
    songs: List<Song>,
    liste: LazyListState,
    repli: Float,
    cote: Dp,
    large: Boolean,
    gouttiere: Dp,
    onPlay: (List<Song>, Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
) {
    val reduit = WaveFlowTheme.motion.reduced
    val artworkUri = songs.firstOrNull()?.artworkUri
    val nappe = rememberAtmosphere(artworkUri)
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                // La nappe de la pochette, derrière l'en-tête seul : elle défile
                // avec lui et ne teint pas les titres.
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
                val p = collapseProgress(liste.firstVisibleItemIndex, liste.firstVisibleItemScrollOffset, repli)
                val echelle = 1f - COLLAPSE_SCALE * p
                scaleX = echelle
                scaleY = echelle
                alpha = 1f - COLLAPSE_FADE * p
                // Elle recule vers son bord bas, sans mordre sur le titre.
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .shadow(24.dp, WaveFlowTheme.shapes.cover, ambientColor = nappe, spotColor = nappe)
        // La graine est le nom : une playlist sans pochette garde sa teinte
        // quand ses titres changent.
        val cover: @Composable () -> Unit = {
            Artwork(artworkUri = artworkUri, seed = title, shape = WaveFlowTheme.shapes.cover, modifier = pochette)
        }
        if (large) {
            Row(verticalAlignment = Alignment.Bottom) {
                cover()
                Spacer(Modifier.width(32.dp))
                HeaderText(title, songs, onPlay, onShuffle, Modifier.weight(1f))
            }
        } else {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { cover() }
            Spacer(Modifier.height(14.dp))
            HeaderText(title, songs, onPlay, onShuffle)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun HeaderText(
    title: String,
    songs: List<Song>,
    onPlay: (List<Song>, Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    Column(modifier) {
        // Sans nom (la page n'a pas pu être lue), pas de titre vide que le
        // lecteur d'écran annoncerait comme un en-tête.
        if (title.isNotBlank()) {
            Text(
                title,
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        // « Playlist · 0 titre » ne dirait rien de plus que l'état vide dessous.
        if (songs.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(playlistMetaLine(songs), style = MaterialTheme.typography.bodySmall, color = colors.ink3)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryPill(text = "Lire", icon = Icons.Rounded.PlayArrow, onClick = { onPlay(songs, songs.first()) })
                PocketPill(text = "Aléatoire", icon = Icons.Rounded.Shuffle, onClick = { onShuffle(songs) })
            }
        }
    }
}

/**
 * La barre de la page : le retour, toujours ; le nom et un fond, une fois
 * l'en-tête replié ; le menu de la playlist, tant qu'elle existe.
 *
 * Posée par-dessus la liste, elle passerait après tous les titres dans
 * l'ordre du lecteur d'écran, qui range les éléments par position : elle
 * vient en premier, comme une barre.
 *
 * @param progress le repli de l'en-tête, lu au dessin seulement.
 */
@Composable
private fun PlaylistBar(
    title: String,
    playlist: Playlist?,
    progress: () -> Float,
    large: Boolean,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            }
            .fillMaxWidth()
            .drawBehind { drawRect(colors.canvas.copy(alpha = barBackgroundAlpha(progress()))) }
            .heightIn(min = BAR_HEIGHT)
            .padding(horizontal = 4.dp),
    ) {
        // Côte à côte, la pochette part du bord : un disque de la page garde
        // la flèche lisible tant que la barre est transparente.
        BackButton(
            onBack,
            if (large) {
                Modifier.drawBehind {
                    drawCircle(colors.canvas.copy(alpha = BACK_SCRIM * (1f - barBackgroundAlpha(progress()))))
                }
            } else {
                Modifier
            },
        )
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
                .graphicsLayer { alpha = barTitleAlpha(progress()) }
                .semantics { hideFromAccessibility() },
        )
        playlist?.let { PlaylistMenu(playlist = it, onRename = onRename, onDelete = onDelete) }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onBack, modifier = modifier) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Retour", tint = WaveFlowTheme.colors.ink)
    }
}

private const val HEADER_KEY = "entete"

/*
 * Les mesures de l'en-tête et de sa barre : celles de la page d'un album
 * (`CollectionScreen`), pour que les deux pages se replient de même.
 */
private val BAR_HEIGHT = 48.dp
private const val BACK_SCRIM = 0.7f
private val SIDE_BY_SIDE = 600.dp
private const val HEADER_POOL_Y = 0.35f
private const val HEADER_POOL_RADIUS = 0.9f
private const val COLLAPSE_SCALE = 0.12f
private const val COLLAPSE_FADE = 0.5f

/** La marge entre l'icône de la poignée et le bord de sa cible de 48 dp. */
private val HANDLE_INSET = 12.dp
