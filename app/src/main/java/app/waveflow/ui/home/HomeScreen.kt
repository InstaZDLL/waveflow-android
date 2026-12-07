package app.waveflow.ui.home

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.waveflow.model.Album
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.RepeatMode
import app.waveflow.suggestion.PisteDeLAppareil
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.PisteSuggeree
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistPortrait
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.PlayButton
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TileCarousel
import app.waveflow.ui.components.WaveMark
import app.waveflow.ui.components.carouselTileWidth
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.navigation.SettingsButton
import app.waveflow.ui.player.CompactSillage
import app.waveflow.ui.player.POOL_ALPHA
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.countOf
import app.waveflow.ui.player.playbackProgress
import app.waveflow.ui.player.rememberAtmosphere
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale

/**
 * L'accueil de Sonic Editorial : dire tout de suite quoi écouter, même avec
 * trois albums (`docs/design/sonic-editorial.md`).
 *
 * De haut en bas :
 * - le salut, la seule ligne éditoriale de l'application, souligné de
 *   l'onde, et ce que contient l'appareil ;
 * - **ce qui joue** (« En écoute », « En pause » ou « Écoute terminée », sa
 *   progression ; un appui ouvre le lecteur), ou, rien n'étant chargé, **la
 *   reprise** de la dernière écoute ; sans historique, de quoi commencer — les
 *   deux ne se confondent jamais ;
 * - les étagères de la bibliothèque, chacune avec ce qu'elle contient ;
 * - la suggestion du jour, sauf quand la carte montre déjà son morceau ;
 * - les ajouts récents, puis les albums écoutés récemment.
 *
 * Chaque bloc ne paraît que s'il a de vraies données, et une bibliothèque vide
 * le dit. Rien n'y est demandé au réseau : l'écran s'affiche hors ligne comme
 * connecté.
 *
 * Le salut porte l'entrée des réglages quand le dock est affiché
 * ([HomeActions.onSettings]) ; à côté du rail, le rail la porte.
 *
 * @param playlistCount le nombre de playlists, `null` tant qu'il n'est pas lu.
 * @param bottomPadding la place du mini-lecteur, sous la dernière rangée.
 * @param now l'heure du salut ; relue à chaque retour de l'application au
 *   premier plan.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    library: Library,
    player: PlayerUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    playlistCount: Int? = null,
    bottomPadding: Dp = 0.dp,
    now: () -> LocalDateTime = LocalDateTime::now,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Sur une tablette, l'accueil garde une colonne de lecture : une reprise
        // étirée sur 1 280 dp laisse un grand vide entre la pochette et le disque.
        val largeur = minOf(maxWidth, HOME_MAX_WIDTH)
        val gouttiere = if (largeur < NARROW_WIDTH) 20.dp else 24.dp
        // La reprise et la rangée des écoutes se relisent quand l'état ou la
        // bibliothèque changent, pas à chaque tic de position du lecteur.
        val reprise = remember(state, library) { resolveResume(state, library) }
        // La reprise, quand elle est à l'écran, montre déjà son album : il ne
        // revient pas dans la rangée. Un morceau chargé la cache : l'album y
        // reprend sa place.
        val repriseAffichee = player.track == null && reprise != null
        val ecoutes = remember(state, library, reprise, repriseAffichee) {
            listenedAlbums(state, library, reprise, repriseAffichee)
        }
        val mise = HomeLayout(
            gouttiere = gouttiere,
            tuile = carouselTileWidth(largeur, gouttiere),
            playlistCount = playlistCount,
            reprise = reprise,
            ecoutes = ecoutes,
        )

        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier
                .widthIn(max = HOME_MAX_WIDTH)
                .fillMaxSize(),
        ) {
            item(key = "salut") {
                Greeting(
                    songCount = state.songCount,
                    albumCount = state.albumCount,
                    now = now,
                    onSettings = actions.onSettings,
                    // Le bouton porte déjà sa marge autour de l'icône : l'icône, et
                    // non le bouton, s'aligne sur la gouttière.
                    modifier = Modifier.padding(
                        start = gouttiere,
                        end = if (actions.onSettings != null) gouttiere - SETTINGS_ICON_INSET else gouttiere,
                    ),
                )
            }
            when {
                // La bibliothèque aussi : pendant un nouvel essai, son état
                // vide ne doit pas se lire « aucun morceau ».
                state.isLoading || library.isLoading -> item(key = "attente") {
                    EmptyState("Lecture de la bibliothèque…", "Un instant : l'appareil compte ses morceaux.")
                }
                // S26 : une bibliothèque vide ou illisible ne cache pas la
                // suggestion du serveur, qui se passe d'elle.
                library.errorMessage != null -> {
                    nowPlaying(library, player, actions, gouttiere)
                    suggestion(bandeAMontrer(state, library, player, null), state, library, actions, gouttiere)
                    item(key = "erreur") {
                        EmptyState(
                            title = "La bibliothèque n'a pas pu être lue.",
                            detail = library.errorMessage.orEmpty(),
                            action = retryAction(actions.onRetry),
                        )
                    }
                }
                library.isEmpty -> {
                    nowPlaying(library, player, actions, gouttiere)
                    suggestion(bandeAMontrer(state, library, player, null), state, library, actions, gouttiere)
                    item(key = "vide") {
                        EmptyState(
                            title = "Aucun morceau sur l'appareil.",
                            detail = "Copiez de la musique dans le dossier Musique du téléphone : " +
                                "WaveFlow la trouvera.",
                        )
                    }
                }
                else -> homeContent(state, library, player, actions, mise)
            }
        }
    }
}

/** « Réessayer », l'action d'un [EmptyState] d'échec ; rien sans [onRetry]. */
private fun retryAction(onRetry: (() -> Unit)?): (@Composable () -> Unit)? =
    onRetry?.let { relancer -> { SonicPill(text = "Réessayer", onClick = relancer) } }

/**
 * La carte de ce qui joue, au-dessus d'un diagnostic de bibliothèque (vide ou
 * illisible) : un morceau du serveur se joue sans bibliothèque locale, et sa
 * carte ne disparaît pas pour autant. Rien quand rien n'est chargé.
 */
private fun LazyListScope.nowPlaying(library: Library, player: PlayerUiState, actions: HomeActions, gouttiere: Dp) {
    if (player.track == null) return
    item(key = "lecture") {
        ListeningModule(null, library, player, actions, Modifier.padding(horizontal = gouttiere))
    }
}

/**
 * Ce que l'accueil reçoit en plus de son état : ses mesures, prises une fois
 * sur la largeur, le nombre de playlists ([playlistCount], nul tant qu'il
 * n'est pas lu), la reprise relue dans la bibliothèque ([reprise], nulle si
 * son morceau n'y est plus) et les albums écoutés récemment ([ecoutes]).
 */
private class HomeLayout(
    val gouttiere: Dp,
    val tuile: Dp,
    val playlistCount: Int?,
    val reprise: ResolvedResume?,
    val ecoutes: List<Album>,
)

private fun LazyListScope.homeContent(
    state: HomeUiState,
    library: Library,
    player: PlayerUiState,
    actions: HomeActions,
    mise: HomeLayout,
) {
    val gouttiere = mise.gouttiere
    item(key = "lecture") {
        ListeningModule(mise.reprise, library, player, actions, Modifier.padding(horizontal = gouttiere))
    }
    item(key = "etageres") {
        Shelves(library, state, mise.playlistCount, gouttiere, actions.onOpenCategory)
    }
    suggestion(bandeAMontrer(state, library, player, mise.reprise), state, library, actions, gouttiere)
    if (state.recentlyAdded.isNotEmpty()) {
        item(key = "ajouts") {
            AlbumShelf(
                title = "Ajouts récents",
                albums = state.recentlyAdded,
                mise = mise,
                onOpen = actions.onOpenAlbum,
                onSeeAll = { actions.onOpenCategory(LibraryTab.Albums) },
            )
        }
    }
    val ecoutes = mise.ecoutes
    if (ecoutes.isNotEmpty()) {
        item(key = "ecoutes") {
            AlbumShelf(
                title = "Écoutés récemment",
                albums = ecoutes,
                mise = mise,
                onOpen = actions.onOpenAlbum,
                onSeeAll = null,
            )
        }
    }
}

/**
 * La suggestion du jour, quand il y en a une à montrer.
 *
 * Elle s'efface tant que la carte montre ce morceau — chargé, ou à reprendre
 * ([reprise]) : il n'occupe pas deux places. Un morceau qui ne se lancerait pas
 * ne se suggère pas : sur une bibliothèque vide ou illisible, seule une piste du
 * serveur passe (S26).
 */
private fun bandeAMontrer(
    state: HomeUiState,
    library: Library,
    player: PlayerUiState,
    reprise: ResolvedResume?,
): SuggestionBand? = state.suggestion
    ?.takeIf { jouable(it.piste, library) }
    ?.takeUnless { suggestionShownByCard(it, player, reprise) }

/** La bande de la suggestion du jour [bande], rien quand elle est nulle. */
private fun LazyListScope.suggestion(
    bande: SuggestionBand?,
    state: HomeUiState,
    library: Library,
    actions: HomeActions,
    gouttiere: Dp,
) {
    if (bande == null) return
    item(key = "suggestion") {
        SuggestionOfTheDay(
            band = bande,
            line = suggestionLine(bande, listenedIds(state)),
            onPlay = { ecouter(bande.piste, library, actions) },
            onAnother = actions.onAnotherSuggestion,
            modifier = Modifier.padding(horizontal = gouttiere),
        )
    }
}

/**
 * La suggestion se lance-t-elle d'ici : un morceau que la bibliothèque connaît
 * encore, ou une piste du serveur, que l'accueil sait toujours jouer ? Une
 * bibliothèque illisible garde les morceaux de sa dernière lecture réussie : ils
 * ne disent plus ce que l'appareil contient, et ne valent pas (S26).
 */
private fun jouable(piste: PisteSuggeree, library: Library): Boolean = when (piste) {
    is PisteDeLAppareil -> library.errorMessage == null && piste.song.id in library.songsById
    is PisteDuServeur -> true
}

/**
 * « Écouter » : un morceau de l'appareil, puis la bibliothèque à sa suite (S16) ;
 * une piste du serveur, seule (S24).
 */
private fun ecouter(piste: PisteSuggeree, library: Library, actions: HomeActions) {
    when (piste) {
        is PisteDeLAppareil -> actions.onPlay(library.songs, piste.song)
        is PisteDuServeur -> actions.onPlayRemote(piste.song)
    }
}

/**
 * Le module de lecture : ce qui joue, ou ce qu'on peut reprendre, ou de quoi
 * commencer. **En écoute** dit le morceau que le lecteur tient — en lecture ou
 * en pause — et un appui ouvre le lecteur ; **Reprendre** dit la dernière
 * écoute de l'historique quand rien n'est chargé, et la relance dans son album.
 *
 * La reprise est [resume], relue dans la bibliothèque : le morceau tel qu'elle
 * le connaît maintenant (un rechargement peut l'avoir déplacé d'album), et
 * nulle s'il n'y est plus — de quoi commencer, plutôt qu'un disque muet.
 */
@Composable
private fun ListeningModule(
    resume: ResolvedResume?,
    library: Library,
    player: PlayerUiState,
    actions: HomeActions,
    modifier: Modifier,
) {
    val enCours = player.track
    when {
        enCours != null -> ListeningCard(
            kicker = listeningKicker(player),
            title = enCours.title,
            subtitle = listOfNotNull(enCours.artist.orUnknownArtist(), enCours.album).joinToString(" · "),
            artworkUri = enCours.artworkUri,
            seed = enCours.album ?: enCours.title,
            playing = !player.showsPlay,
            buffering = player.isBuffering,
            // Le mini-lecteur porte déjà lecture et pause : la carte ouvre le lecteur.
            onPlay = null,
            onOpen = actions.onExpandPlayer,
            openLabel = "Ouvrir le lecteur",
            progress = { NowProgress(player) },
            modifier = modifier,
        )
        resume != null -> {
            val reprise = resume.song
            ListeningCard(
                kicker = "REPRENDRE",
                title = reprise.title,
                subtitle = listOfNotNull(reprise.displayArtist, resume.album?.title).joinToString(" · "),
                artworkUri = reprise.artworkUri,
                seed = resume.album?.title ?: reprise.title,
                playing = false,
                buffering = false,
                onPlay = { actions.onPlay(library.songsOfAlbum(reprise.albumId), reprise) },
                onOpen = resume.album?.let { album -> { actions.onOpenAlbum(album.id) } },
                openLabel = "Ouvrir l'album",
                playLabel = "Reprendre ${reprise.title}",
                progress = null,
                modifier = modifier,
            )
        }
        else -> StartCard(onShuffle = { actions.onShuffle(library.songs) }, modifier = modifier)
    }
}

/**
 * La progression du morceau qui joue, au pied de sa carte : le bord du
 * mini-lecteur, rapporté ici. TalkBack la lit en lecture seule (sans
 * `setProgress` : la carte ne déplace pas la lecture), et ne dit rien tant que
 * la durée est inconnue.
 */
@Composable
private fun NowProgress(player: PlayerUiState) {
    val avance = playbackProgress(player.positionMs, player.durationMs)
    val connue = player.durationMs > 0L
    CompactSillage(
        progress = { avance },
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .semantics { if (connue) progressBarRangeInfo = ProgressBarRangeInfo(avance, 0f..1f) },
    )
}

/**
 * Le disque de lecture tel que le lit TalkBack : [label] nomme ce qu'il lance
 * (« Écouter Strange Fruit », « Reprendre Nocturne »). Le `PlayButton` partagé
 * ne dit que « Lecture », et deux disques à l'écran — la reprise et la
 * suggestion — se confondraient. Sa sémantique est remplacée par celle-ci,
 * appui compris.
 */
internal fun Modifier.playSemantics(label: String, onPlay: () -> Unit): Modifier =
    // Un nœud à lui : sans lui, la carte cliquable autour l'absorberait.
    semantics(mergeDescendants = true) {}.clearAndSetSemantics {
        contentDescription = label
        role = Role.Button
        onClick(label = "Lire") {
            onPlay()
            true
        }
    }

/**
 * Le salut, en Playfair italique — la seule ligne éditoriale de
 * l'application —, souligné de l'onde de WaveFlow, et ce que contient
 * l'appareil. Il change de lui-même à l'heure du palier suivant
 * ([nextGreetingChange]).
 */
@Composable
private fun Greeting(
    songCount: Int,
    albumCount: Int,
    now: () -> LocalDateTime,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // Relue à chaque retour au premier plan, et pas seulement à l'arrivée sur
    // la page : une application laissée en arrière-plan la veille au soir
    // dirait sinon « Bonsoir » en revenant au matin.
    var maintenant by remember { mutableStateOf(now()) }
    val horloge by rememberUpdatedState(now)
    LifecycleResumeEffect(Unit) {
        maintenant = horloge()
        onPauseOrDispose {}
    }
    // Relue aussi quand le salut doit changer alors que la page reste ouverte :
    // l'attente court jusqu'à la prochaine frontière, puis repart de la
    // nouvelle heure.
    LaunchedEffect(maintenant) {
        delay(Duration.between(maintenant, nextGreetingChange(maintenant)).toMillis().coerceAtLeast(1L))
        val apres = horloge()
        maintenant = apres
    }
    val colors = WaveFlowTheme.colors
    Row(verticalAlignment = Alignment.Top, modifier = modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                text = greetingFor(maintenant.hour) + ".",
                style = WaveFlowTheme.greeting,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(6.dp))
            WaveMark(modifier = Modifier.size(GREETING_MARK_WIDTH, GREETING_MARK_HEIGHT), color = colors.accent)
            if (songCount > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${trackCountLabel(songCount)} · ${albumCountLabel(albumCount)} sur l'appareil",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.ink3,
                )
            }
        }
        // À sa droite, les réglages, quand le dock est affiché.
        onSettings?.let { SettingsButton(it) }
    }
}

/**
 * Le salut selon l'heure : « Bonjour » le jour, « Bonsoir » de 18 h à 23 h,
 * « Bonne nuit » ensuite.
 */
internal fun greetingFor(hour: Int): String = when (hour) {
    in MORNING until EVENING -> "Bonjour"
    in EVENING until NIGHT -> "Bonsoir"
    else -> "Bonne nuit"
}

/**
 * Le prochain instant, strictement après [now], où le salut change : 5 h,
 * 18 h, 23 h, ou minuit.
 */
internal fun nextGreetingChange(now: LocalDateTime): LocalDateTime {
    val jour = now.toLocalDate()
    return listOf(MORNING, EVENING, NIGHT)
        .map { heure -> jour.atTime(heure, 0) }
        .plus(jour.plusDays(1).atStartOfDay())
        .first { it.isAfter(now) }
}

private const val MORNING = 5
private const val EVENING = 18
private const val NIGHT = 23

/**
 * La carte de lecture : la pochette sur sa nappe, le titre, le disque. Le
 * disque joue ; le reste de la carte ouvre ([onOpen]) le lecteur ou l'album.
 */
@Composable
private fun ListeningCard(
    kicker: String,
    title: String,
    subtitle: String,
    artworkUri: Uri?,
    seed: String,
    playing: Boolean,
    buffering: Boolean,
    onPlay: (() -> Unit)?,
    onOpen: (() -> Unit)?,
    openLabel: String,
    progress: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    playLabel: String = "Lire $title",
) {
    val colors = WaveFlowTheme.colors
    val nappe = rememberAtmosphere(artworkUri)
    Surface(shape = WaveFlowTheme.shapes.card, color = colors.surface, modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier
                .drawBehind {
                    // La nappe naît derrière la pochette et s'éteint avant le
                    // disque de lecture.
                    drawRect(
                        Brush.radialGradient(
                            0f to nappe.copy(alpha = POOL_ALPHA),
                            1f to Color.Transparent,
                            center = Offset(size.height / 2f, size.height / 2f),
                            radius = size.width * CARD_POOL_RADIUS,
                        ),
                    )
                }
                .clickable(enabled = onOpen != null, onClickLabel = openLabel) { onOpen?.invoke() },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                // À police agrandie, la pochette cède de la place au titre, qui se
                // coupait sinon au milieu d'un mot.
                val cote = if (LocalDensity.current.fontScale >
                    LARGE_FONT_SCALE
                ) {
                    RESUME_COVER_LARGE_FONT
                } else {
                    RESUME_COVER
                }
                Artwork(artworkUri, seed = seed, shape = WaveFlowTheme.shapes.tile, modifier = Modifier.size(cote))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(kicker, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (onPlay != null) {
                    PlayButton(
                        playing = playing,
                        buffering = buffering,
                        onClick = onPlay,
                        size = 48.dp,
                        modifier = Modifier.playSemantics(playLabel, onPlay),
                    )
                } else {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.ink3)
                }
            }
            progress?.invoke()
        }
    }
}

/**
 * Rien à reprendre — pas d'historique, ou un morceau repris que la
 * bibliothèque n'a plus : de quoi commencer, jamais une écoute inventée.
 */
@Composable
private fun StartCard(onShuffle: () -> Unit, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    // Sur la page et non sur une surface : la pastille tonale y garde son fond.
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("Votre musique est là.", style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "Lancez tout au hasard, ou partez d'une étagère ci-dessous.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
        )
        Spacer(Modifier.height(12.dp))
        PrimaryPill(text = "Au hasard", icon = Icons.Rounded.Shuffle, onClick = onShuffle)
    }
}

/**
 * Les étagères : les onglets de la bibliothèque, chacun montré par ce qu'il
 * contient — trois pochettes en éventail, les disques de trois artistes — et
 * compté. Un coup d'œil sur ce qu'on a ; un appui ouvre l'onglet.
 */
@Composable
private fun Shelves(
    library: Library,
    state: HomeUiState,
    playlistCount: Int?,
    gouttiere: Dp,
    onOpen: (LibraryTab) -> Unit,
) {
    val etageres = remember(library, state.recentlyAdded, playlistCount) {
        listOf(
            Shelf(
                LibraryTab.Albums,
                Icons.Rounded.Album,
                albumCountLabel(library.albums.size),
                state.recentlyAdded.map { it.artworkUri },
            ),
            Shelf(
                LibraryTab.Artists,
                Icons.Rounded.Person,
                countOf(library.artists.size, "artiste", "artistes"),
                emptyList(),
                library.artists.take(SHELF_PREVIEW).map { it.name to it.artworkUri },
            ),
            Shelf(
                LibraryTab.Songs,
                Icons.Rounded.LibraryMusic,
                trackCountLabel(library.songs.size),
                library.songs.map { it.artworkUri }.distinct(),
            ),
            Shelf(
                LibraryTab.Playlists,
                Icons.AutoMirrored.Rounded.QueueMusic,
                playlistCount?.let { countOf(it, "playlist", "playlists") },
            ),
        )
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = gouttiere, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(etageres, key = { it.tab.name }) { etagere -> ShelfItem(etagere, onClick = { onOpen(etagere.tab) }) }
    }
}

/** Une étagère : son onglet, son icône, son compte, et ce qui la montre. */
private class Shelf(
    val tab: LibraryTab,
    val icon: ImageVector,
    val count: String?,
    covers: List<Uri?> = emptyList(),
    val portraits: List<Pair<String, Uri?>> = emptyList(),
) {
    val covers: List<Uri?> = covers.take(SHELF_PREVIEW)
}

@Composable
private fun ShelfItem(shelf: Shelf, onClick: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Surface(
        onClick = onClick,
        shape = WaveFlowTheme.shapes.card,
        color = colors.surface,
        modifier = Modifier.semantics { this.role = Role.Button },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 56.dp)
                .padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        ) {
            // L'aperçu décore : l'étagère se lit par son nom et son compte, pas
            // par les initiales des artistes qui la montrent.
            ShelfPreview(shelf, Modifier.clearAndSetSemantics {})
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    shelf.tab.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                    maxLines = 1,
                )
                shelf.count?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = colors.ink3, maxLines = 1)
                }
            }
        }
    }
}

/** Trois pochettes ou trois disques qui se chevauchent ; l'icône de l'onglet quand il n'y a rien à montrer. */
@Composable
private fun ShelfPreview(shelf: Shelf, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val shapes = WaveFlowTheme.shapes
    val nombre = maxOf(shelf.covers.size, shelf.portraits.size)
    if (nombre == 0) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.size(SHELF_THUMB).clip(shapes.thumbnail).background(colors.raised),
        ) {
            Icon(shelf.icon, contentDescription = null, tint = colors.ink2, modifier = Modifier.size(18.dp))
        }
        return
    }
    Box(modifier.width(SHELF_THUMB + SHELF_OVERLAP * (nombre - 1)).height(SHELF_THUMB)) {
        shelf.covers.forEachIndexed { i, uri ->
            Artwork(
                uri,
                seed = "${shelf.tab.name}-$i",
                shape = shapes.thumbnail,
                modifier = Modifier
                    .offset(x = SHELF_OVERLAP * i)
                    .size(SHELF_THUMB)
                    .border(1.5.dp, colors.surface, shapes.thumbnail),
            )
        }
        shelf.portraits.forEachIndexed { i, (nom, uri) ->
            ArtistPortrait(
                name = nom,
                artworkUri = uri,
                size = SHELF_THUMB,
                modifier = Modifier.offset(x = SHELF_OVERLAP * i).border(1.5.dp, colors.surface, shapes.portrait),
            )
        }
    }
}

@Composable
private fun AlbumShelf(
    title: String,
    albums: List<Album>,
    mise: HomeLayout,
    onOpen: (Long) -> Unit,
    onSeeAll: (() -> Unit)?,
) {
    Column(Modifier.padding(top = 12.dp)) {
        SectionTitle(
            text = title,
            modifier = Modifier.padding(horizontal = mise.gouttiere),
            action = onSeeAll?.let { voir ->
                { SonicPill(text = "Tout voir", compact = true, onClick = voir, description = "Voir tous les albums") }
            },
        )
        TileCarousel(items = albums, key = { it.id }, gutter = mise.gouttiere, tileWidth = mise.tuile) { album, m ->
            AlbumTile(
                title = album.title,
                subtitle = album.displayArtist,
                artworkUri = album.artworkUri,
                onClick = { onOpen(album.id) },
                modifier = m,
            )
        }
    }
}

private val RESUME_COVER = 96.dp
private val RESUME_COVER_LARGE_FONT = 64.dp
private const val LARGE_FONT_SCALE = 1.3f
private val SHELF_THUMB = 32.dp
private val SHELF_OVERLAP = 14.dp
private const val SHELF_PREVIEW = 3
private val GREETING_MARK_WIDTH = 36.dp
private val GREETING_MARK_HEIGHT = 9.dp

/** La marge d'un bouton d'icône autour de son icône (48 dp pour 24). */
private val SETTINGS_ICON_INSET = 12.dp

/** La colonne de l'accueil, au plus. */
private val HOME_MAX_WIDTH = 840.dp
private const val CARD_POOL_RADIUS = 0.75f

/** Sous cette largeur, la gouttière passe à 20 dp. */
private val NARROW_WIDTH = 400.dp
