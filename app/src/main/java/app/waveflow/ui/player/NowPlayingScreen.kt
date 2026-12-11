package app.waveflow.ui.player

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.waveflow.model.PlaybackSpeed
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.AbLoopState
import app.waveflow.playback.PlayingTrack
import app.waveflow.playback.RepeatMode
import app.waveflow.playback.TrackSource
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.PlayButton
import app.waveflow.ui.components.SheetHeader
import app.waveflow.ui.components.SheetOption
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.WaveFlowSheet
import app.waveflow.ui.components.WaveFlowSymbol
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.perso.BoutonFavori
import app.waveflow.ui.perso.FeuilleDeNote
import app.waveflow.ui.perso.PersoDeLEntite
import app.waveflow.ui.perso.libelleDeLaNote
import app.waveflow.ui.theme.WaveFlowTheme
import kotlinx.coroutines.launch

/** Les feuilles du lecteur : une à la fois. */
private enum class Feuille { Plus, File, Vitesse, Minuterie, Note }

/**
 * Now Playing — l'écran qui définit WaveFlow sur un téléphone
 * (`docs/design/sonic-editorial.md`).
 *
 * Deux étages. En haut, sur la nappe de la pochette : une barre légère
 * (réduire, le contexte de lecture, « Plus »), la pochette, qui prend toute la
 * hauteur qui reste, et le titre en grand. En bas, **le pont** : le sillage,
 * les commandes et la rangée des paroles et de la suite, posés sur l'écran
 * même, que la lumière de la pochette rejoint par un lavis continu — sans
 * carte ni bord. La lumière n'est jamais l'accent :
 * le disque de lecture reste vert, quelle que soit la pochette.
 *
 * La pochette n'a pas de taille fixe ([fitCover]) : sur un petit écran ou à
 * police agrandie, l'écran passe en disposition compacte ; en paysage large,
 * en deux volets.
 *
 * @param perso le favori et la note de la piste, pour une piste du serveur
 *   quand une session est ouverte : le cœur à droite du titre, et « Noter… »
 *   dans « Plus » (`docs/donnees-personnelles.md`, D24 et D25). Ignoré
 *   pendant une radio.
 */
@Composable
fun NowPlayingScreen(
    state: PlayerUiState,
    lyrics: LyricsUiState,
    actions: NowPlayingActions,
    modifier: Modifier = Modifier,
    perso: PersoDeLEntite? = null,
) {
    // La file peut se vider pendant que l'écran redescend : on garde le
    // dernier morceau connu plutôt que de le faire disparaître d'un coup.
    var dernier by remember { mutableStateOf(state.track) }
    LaunchedEffect(state.track) { state.track?.let { dernier = it } }
    val track = state.track ?: dernier ?: return

    var feuille by rememberSaveable { mutableStateOf<Feuille?>(null) }
    val colors = WaveFlowTheme.colors
    val nappe = rememberAtmosphere(track.artworkUri)

    // Une radio n'a pas de paroles (`docs/radios.md`, D17) : leur zone ne
    // s'ouvre pas, même laissée ouverte par le morceau d'avant, et la pochette
    // ne les appelle pas. Sous son nom, le morceau qu'elle annonce.
    val enDirect = track.source == TrackSource.Radio
    val parolesVisibles = lyrics.shown && !enDirect
    val sousTitre = if (enDirect) {
        state.ligneDuDirect
    } else {
        listOfNotNull(track.artist.orUnknownArtist(), track.album).joinToString(" · ")
    }
    // Une radio n'est pas une entité du serveur (D9 de `docs/radios.md`) :
    // ni cœur ni note, quoi que l'appelant ait passé.
    val persoDeLaPiste = perso.takeUnless { enDirect }
    // Une radio se joue à ×1 (D12) : la feuille de vitesse, ouverte quand un
    // autre contrôleur lance une station, se ferme, sans quoi un choix y
    // changerait la vitesse du morceau d'après. La minuterie, elle, a cours.
    LaunchedEffect(enDirect) {
        if (enDirect && feuille == Feuille.Vitesse) feuille = null
    }

    // Les paroles ne se cherchent que tant que leur zone est à l'écran (P6).
    // Le signal vit ici, une fois, et non dans la zone : elle change
    // d'emplacement selon la place, et l'ancien emplacement, effacé après le
    // nouveau, aurait dit « hors de l'écran » en dernier.
    if (parolesVisibles) {
        val signaler by rememberUpdatedState(actions.onLyricsOnScreen)
        DisposableEffect(Unit) {
            signaler(true)
            onDispose { signaler(false) }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .atmosphere(nappe, colors.canvas)
            .deckWash(nappe)
            // Le lecteur recouvre la bibliothèque : ses taps ne la traversent pas.
            .pointerInput(Unit) { detectTapGestures {} },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Le bas n'est pas réservé ici : le pont descend sous la barre
                // du système et s'en écarte lui-même.
                .windowInsetsPadding(
                    // Avec l'encoche : en paysage, elle passe à côté des barres du
                    // système, sur la barre du haut.
                    WindowInsets.systemBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
        ) {
            TopBar(state = state, track = track, onCollapse = actions.onCollapse, onMore = { feuille = Feuille.Plus })
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val gouttiere = gutterFor(maxWidth)
                val corps = Modifier.padding(horizontal = gouttiere)
                val details: @Composable (
                    Boolean,
                    Boolean,
                    @Composable () -> Unit,
                ) -> Unit = { mesure, flottant, header ->
                    Details(
                        gouttiere = gouttiere,
                        flottant = flottant,
                        // La copie qui ne sert qu'à mesurer ne joue pas : son
                        // sillage ne coule pas, et la hauteur ne dépend pas de
                        // la lecture.
                        state = if (mesure) state.copy(isPlaying = false, isBuffering = false) else state,
                        track = track,
                        lyricsShown = parolesVisibles,
                        actions = actions,
                        header = header,
                        onOpen = { feuille = it },
                    )
                }
                val cover: @Composable (Modifier) -> Unit = { m ->
                    CoverStage(
                        trackKey = rememberPlayingOccurrence(state, track),
                        artworkUri = track.artworkUri,
                        seed = track.album ?: track.title,
                        playing = state.isPlaying,
                        glow = nappe,
                        lyricsShown = parolesVisibles,
                        onTap = actions.onToggleLyrics,
                        onNext = actions.onSkipNext,
                        onPrevious = actions.onSkipPrevious,
                        // D17 : la pochette d'un direct n'ouvre pas de paroles
                        // et ne change pas de piste.
                        gestes = !enDirect,
                        modifier = m,
                    )
                }
                val paroles: @Composable (Modifier) -> Unit = { m ->
                    Paroles(state, lyrics, track, actions, m)
                }

                // La fenêtre entière dit si l'on est en paysage ; le corps, lui,
                // a déjà perdu la barre du haut et celles du système.
                val fenetre = LocalWindowInfo.current.containerSize
                val (largeur, hauteur) = with(LocalDensity.current) { fenetre.width.toDp() to fenetre.height.toDp() }
                if (usesTwoPanes(largeur, hauteur)) {
                    TwoPanes(maxHeight, parolesVisibles, corps, cover, paroles) {
                        details(false, true) { TitleBlock(track, sousTitre, persoDeLaPiste) }
                    }
                } else {
                    OnePane(parolesVisibles, gouttiere, cover, paroles) { compact, mesure ->
                        // Sur une tablette, la colonne est bornée : le pont y
                        // flotte, arrondi de tous côtés, au lieu de toucher le bas.
                        details(mesure, maxWidth > DETAILS_MAX + gouttiere * 2) {
                            if (compact) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    cover(Modifier.size(COMPACT_COVER))
                                    Spacer(Modifier.width(16.dp))
                                    TitleBlock(track, sousTitre, persoDeLaPiste, modifier = Modifier.weight(1f))
                                }
                            } else {
                                TitleBlock(track, sousTitre, persoDeLaPiste)
                            }
                        }
                    }
                }
            }
        }

        Feuilles(feuille, state, track, actions, persoDeLaPiste, onChange = { feuille = it })
    }
}

/**
 * Une colonne : la pochette prend ce que [content] (le titre, la progression,
 * les commandes, le dock) lui laisse ; en disposition compacte, la vignette
 * passe à côté du titre et la colonne défile au besoin.
 */
@Composable
private fun OnePane(
    lyricsShown: Boolean,
    gouttiere: Dp,
    cover: @Composable (Modifier) -> Unit,
    paroles: @Composable (Modifier) -> Unit,
    content: @Composable (compact: Boolean, measuring: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val corps = Modifier.padding(horizontal = gouttiere)
    SubcomposeLayout(Modifier.fillMaxSize()) { contraintes ->
        val w = contraintes.maxWidth
        val h = contraintes.maxHeight
        val ecart = COVER_GAP.roundToPx()
        // Le haut de la pochette respire aussi : elle ne colle pas à la barre.
        val marge = COVER_TOP.roundToPx()
        // Sur une tablette, le titre et les commandes ne s'étirent pas sur
        // toute la largeur : leur colonne est bornée, et centrée.
        val largeur = minOf(w, (DETAILS_MAX + gouttiere * 2).roundToPx())
        val x0 = (w - largeur) / 2
        val libre = Constraints(maxWidth = largeur, maxHeight = h)
        // Une copie sans sémantique, pour mesurer seulement : la disposition
        // compacte ne doit pas laisser au lecteur d'écran une seconde rangée de
        // commandes, jamais placée.
        val hauteurBloc = subcompose("mesure") { Box(Modifier.clearAndSetSemantics {}) { content(false, true) } }
            .map { it.measure(libre) }
            .maxOfOrNull { it.height } ?: 0
        val details = { subcompose("details") { content(false, false) }.map { it.measure(libre) } }

        val zoneParoles = h - hauteurBloc - ecart
        if (lyricsShown && zoneParoles < LYRICS_MIN.roundToPx()) {
            // Les détails prennent presque tout l'écran (police agrandie sur une
            // fenêtre basse) : les paroles gardent leur hauteur lisible au-dessus
            // d'eux, et l'ensemble défile.
            val serre = subcompose("parolesSerrees") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        paroles(corps.fillMaxWidth().height(LYRICS_MIN))
                        content(false, false)
                    }
                }
            }.map { it.measure(Constraints.fixed(largeur, h)) }
            return@SubcomposeLayout layout(w, h) { serre.forEach { it.place(x0, 0) } }
        }
        if (lyricsShown) {
            val zone = zoneParoles
            val texte = subcompose("paroles") { paroles(corps.fillMaxSize()) }
                .map { it.measure(Constraints.fixed(largeur, zone)) }
            val bloc = details()
            return@SubcomposeLayout layout(w, h) {
                texte.forEach { it.place(x0, 0) }
                bloc.forEach { it.place(x0, h - hauteurBloc) }
            }
        }

        val ajustement = with(density) {
            fitCover(
                width = largeur.toDp() - gouttiere * 2,
                height = h.toDp() - COVER_TOP,
                details = hauteurBloc.toDp(),
                gap = COVER_GAP,
            )
        }
        when (ajustement) {
            is CoverFit.Full -> {
                val cote = ajustement.side.roundToPx()
                val pochette = subcompose("pochette") {
                    cover(Modifier)
                }.map { it.measure(Constraints.fixed(cote, cote)) }
                val bloc = details()
                val (haut, basBloc) = coverAndDetailsTop(
                    height = h,
                    cover = cote,
                    gap = ecart,
                    details = hauteurBloc,
                    margin = marge,
                    floating = largeur < w,
                )
                layout(w, h) {
                    pochette.forEach { it.place((w - cote) / 2, haut) }
                    bloc.forEach { it.place(x0, basBloc) }
                }
            }
            CoverFit.Compact -> {
                val compacte = subcompose("compacte") {
                    // Aligné au pied, à portée du pouce ; s'il déborde
                    // encore (police doublée sur un petit écran), il défile.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.verticalScroll(rememberScrollState())) { content(true, false) }
                    }
                }.map { it.measure(Constraints.fixed(largeur, h)) }
                layout(w, h) { compacte.forEach { it.place(x0, 0) } }
            }
        }
    }
}

/**
 * Le haut de la pochette et celui du bloc des détails, en pixels. Sur un
 * téléphone, le pont reste au pied de l'écran et la pochette se centre dans ce
 * qu'il laisse. Dans une colonne bornée (tablette en portrait), le pont flotte :
 * la pochette, le titre et le pont se centrent ensemble, sans grand vide entre
 * la pochette et son titre. Jamais collés à la barre du haut ([margin]).
 */
@Suppress("LongParameterList")
internal fun coverAndDetailsTop(
    height: Int,
    cover: Int,
    gap: Int,
    details: Int,
    margin: Int,
    floating: Boolean,
): Pair<Int, Int> {
    val haut = ((height - cover - gap - details) / 2).coerceAtLeast(margin)
    if (floating) return haut to haut + cover + gap
    return haut to height - details
}

/** En paysage large : la pochette à gauche, le reste à droite, centrés. */
@Composable
private fun TwoPanes(
    hauteur: Dp,
    lyricsShown: Boolean,
    modifier: Modifier,
    cover: @Composable (Modifier) -> Unit,
    paroles: @Composable (Modifier) -> Unit,
    details: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().navigationBarsPadding()) {
        // Assez large (une tablette en paysage), les paroles prennent un volet
        // à elles, entre la pochette et les commandes : la pochette reste.
        val troisVolets = lyricsShown && maxWidth >= THREE_PANES_MIN_WIDTH
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxSize()) {
            val cote = minOf(hauteur - 32.dp, COVER_CAP)
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                // Carrée, et bornée par son volet autant que par la hauteur.
                if (lyricsShown && !troisVolets) {
                    paroles(Modifier.fillMaxSize())
                } else {
                    cover(Modifier.widthIn(max = cote).aspectRatio(1f))
                }
            }
            if (troisVolets) {
                Spacer(Modifier.width(32.dp))
                Box(Modifier.weight(LYRICS_PANE_WEIGHT).fillMaxHeight()) { paroles(Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.width(32.dp))
            TwoPanesDetails(details)
        }
    }
}

/** Le volet des détails : il défile, à police agrandie sur une fenêtre basse. */
@Composable
private fun RowScope.TwoPanesDetails(details: @Composable () -> Unit) {
    // Le poids donne au volet sa largeur, imposée : le plafond de 480 dp ne
    // tient que sur ce qu'il contient, centré dans le volet.
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState())) { details() }
    }
}

@Composable
private fun TopBar(state: PlayerUiState, track: PlayingTrack, onCollapse: () -> Unit, onMore: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
    ) {
        IconButton(onClick = onCollapse) {
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Réduire le lecteur", tint = colors.ink2)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Le W de la marque, au repos : sa respiration redessinait
                // l'en-tête trente fois par seconde pendant toute l'écoute.
                WaveFlowSymbol(playing = false, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = playbackLabel(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.ink3,
                    maxLines = 1,
                )
            }
            Text(
                text = playbackContext(state, track),
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        IconButton(onClick = onMore) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Plus d'options de lecture", tint = colors.ink2)
        }
    }
}

/**
 * La grande pochette. Elle recule à 92 % en pause et revient à la lecture —
 * le seul mouvement de taille de l'écran, qui dit l'état d'un regard. Un
 * appui montre les paroles (ou les cache, quand elles ont leur volet à côté
 * d'elle) ; un balayage horizontal change de morceau,
 * passé [SWIPE_THRESHOLD], et la pochette suit le doigt, amortie.
 *
 * Son ombre est teintée de la nappe : la seule ombre de la direction.
 *
 * @param gestes faux, la pochette n'est qu'une image : ni appui, ni balayage,
 *   ni actions d'accessibilité, qui ne feraient rien (une radio, D17).
 */
@Composable
private fun CoverStage(
    trackKey: String,
    artworkUri: Uri?,
    seed: String,
    playing: Boolean,
    glow: Color,
    lyricsShown: Boolean,
    onTap: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    gestes: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = WaveFlowTheme.motion
    // Sous mouvement réduit, la pochette ne recule pas : un changement de taille
    // sans transition serait un saut.
    val echelle by animateFloatAsState(
        if (playing || motion.reduced) 1f else PAUSED_SCALE,
        motion.shape(),
        label = "recul",
    )
    // Un décalage par occurrence : le geste relancé à son changement ne passe
    // ni par onDragEnd ni par onDragCancel, et la pochette suivante resterait
    // décalée de ce que le doigt avait parcouru.
    val decalage = remember(trackKey) { Animatable(0f) }
    val portee = rememberCoroutineScope()
    val seuil = with(LocalDensity.current) { SWIPE_THRESHOLD.toPx() }
    val suivant by rememberUpdatedState(onNext)
    val precedent by rememberUpdatedState(onPrevious)

    Artwork(
        artworkUri = artworkUri,
        seed = seed,
        shape = WaveFlowTheme.shapes.cover,
        modifier = modifier
            .graphicsLayer {
                scaleX = echelle
                scaleY = echelle
                translationX = if (motion.reduced) 0f else decalage.value * SWIPE_FOLLOW
            }
            .shadow(elevation = 28.dp, shape = WaveFlowTheme.shapes.cover, ambientColor = glow, spotColor = glow)
            .clip(WaveFlowTheme.shapes.cover)
            .then(
                if (!gestes) {
                    Modifier
                } else {
                    Modifier
                        // Relancé à chaque occurrence de la file : un balayage
                        // commencé sur la fin d'un morceau ne saute pas le
                        // suivant, arrivé sous le doigt, même quand c'est le
                        // même titre.
                        .pointerInput(trackKey) {
                            // Le geste compte sa propre course : commencé pendant le retour
                            // du précédent, il ne reprend pas ce qui en restait.
                            var course = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { course = 0f },
                                onDragEnd = {
                                    when {
                                        course <= -seuil -> suivant()
                                        course >= seuil -> precedent()
                                    }
                                    portee.launch { decalage.animateTo(0f, motion.shape()) }
                                },
                                onDragCancel = { portee.launch { decalage.animateTo(0f, motion.shape()) } },
                            ) { change, glisse ->
                                change.consume()
                                course += glisse
                                portee.launch { decalage.snapTo(course) }
                            }
                        }
                        .clickable(
                            onClickLabel = if (lyricsShown) "Masquer les paroles" else "Afficher les paroles",
                            role = Role.Button,
                            onClick = onTap,
                        )
                },
            )
            .semantics {
                contentDescription = "Pochette"
                if (gestes) {
                    customActions = listOf(
                        CustomAccessibilityAction("Morceau suivant") { suivant().let { true } },
                        CustomAccessibilityAction("Morceau précédent") { precedent().let { true } },
                    )
                }
            },
    )
}

/**
 * Le titre, puis [sousTitre], collés à la pochette : l'artiste et l'album d'un
 * morceau, ou ce qu'annonce une radio sous son nom. Le cœur à leur droite
 * pour une piste du serveur ([perso], D24) ; jamais pour une radio.
 */
@Composable
private fun TitleBlock(
    track: PlayingTrack,
    sousTitre: String,
    perso: PersoDeLEntite?,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TitleText(track, sousTitre, Modifier.weight(1f))
        if (perso != null) BoutonFavori(favori = perso.favori, onClick = perso.onBasculerFavori)
    }
}

@Composable
private fun TitleText(track: PlayingTrack, sousTitre: String, modifier: Modifier) {
    val colors = WaveFlowTheme.colors
    Column(modifier = modifier) {
        Text(
            text = track.title,
            style = MaterialTheme.typography.displaySmall,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = sousTitre,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Les pastilles d'état : **seulement** quand un réglage s'écarte de
 * l'ordinaire. Une vitesse active et invisible est un défaut qu'on cherche
 * longtemps ; une minuterie, une boucle aussi.
 *
 * Elles vivent entre les deux durées, sur une rangée de hauteur constante :
 * une pastille qui paraît ne déplace ni la pochette ni les commandes. La
 * boucle y est chez elle — A et B sont des positions, et se posent en
 * regardant celle qui défile.
 *
 * Chacune répond sur les 48 dp de la cible minimale, sous la zone du sillage
 * et sans la chevaucher ([Sillage] leur réserve la rangée). Quand la place
 * manque (police agrandie, fenêtre étroite), elles se la partagent sans rien
 * couper de ce qui tient ([PillsRow]) : une étiquette se coupe plutôt qu'une
 * pastille ne tombe sous 48 dp (#135).
 *
 * Quand les durées du morceau, à leur plus large, ne laissent pas entre elles
 * les 48 dp de chacune des trois ([statusRowMinPx]) — une piste longue dans
 * une fenêtre étroite à grande police —, la rangée passe sur sa propre ligne,
 * sous les durées (#144). La décision se prend pour le morceau entier, sur
 * les trois pastilles possibles et non sur celles qui paraissent : la rangée
 * garde sa place quand on en allume une.
 */
@Composable
private fun StatusPills(state: PlayerUiState, trackKey: String, onOpen: (Feuille) -> Unit) {
    val vitesse = state.playbackSpeed != PlaybackSpeed.NORMALE
    val boucle = loopOfTrack(state.abLoop, trackKey)
    PillsRow {
        if (vitesse) {
            val libelle = PlaybackSpeed.format(state.playbackSpeed)
            SonicPill(
                text = libelle,
                icon = Icons.Rounded.Speed,
                compact = true,
                fullTouchTarget = true,
                onClick = { onOpen(Feuille.Vitesse) },
                description = "Vitesse de lecture : $libelle",
            )
        }
        if (state.sleepTimerActive) {
            SonicPill(
                text = "Veille",
                icon = Icons.Rounded.Bedtime,
                compact = true,
                fullTouchTarget = true,
                onClick = { onOpen(Feuille.Minuterie) },
                description = "Minuterie de veille active",
            )
        }
        if (boucle != AbLoopState.Off) {
            SonicPill(
                text = if (boucle is AbLoopState.Started) "A–" else "A–B",
                icon = Icons.Rounded.Loop,
                compact = true,
                fullTouchTarget = true,
                onClick = { onOpen(Feuille.Plus) },
                // Les bornes avec l'état : seul le dessin du sillage les montrait.
                description = "Boucle A-B : ${loopBoundsDescription(boucle)}",
            )
        }
    }
}

/**
 * Les pastilles côte à côte, centrées, sans rien couper de ce qui tient :
 * chacune prend sa largeur naturelle tant que la somme passe. Sinon, les plus
 * étroites gardent la leur et les autres se partagent le reste à parts égales
 * ([partagerLaPlace]). Un partage égal d'emblée coupait « Veille » sur un
 * Pixel 8 à police doublée, alors que les trois tenaient côte à côte.
 */
@Composable
private fun PillsRow(content: @Composable () -> Unit) {
    Layout(content) { mesurables, contraintes ->
        val ecart = PILL_GAP.roundToPx()
        val ecarts = ecart * (mesurables.size - 1).coerceAtLeast(0)
        val naturelles = mesurables.map { it.maxIntrinsicWidth(contraintes.maxHeight) }
        val parts = if (contraintes.hasBoundedWidth) {
            partagerLaPlace(naturelles, (contraintes.maxWidth - ecarts).coerceAtLeast(0))
        } else {
            naturelles
        }
        val places = mesurables.mapIndexed { i, m -> m.measure(contraintes.copy(minWidth = 0, maxWidth = parts[i])) }
        val largeur = (places.sumOf { it.width } + ecarts).coerceIn(contraintes.minWidth, contraintes.maxWidth)
        val hauteur = (places.maxOfOrNull { it.height } ?: 0).coerceIn(contraintes.minHeight, contraintes.maxHeight)
        layout(largeur, hauteur) {
            var x = 0
            places.forEach { place ->
                place.placeRelative(x, (hauteur - place.height) / 2)
                x += place.width + ecart
            }
        }
    }
}

/**
 * Les largeurs de [naturelles] ramenées dans [disponible] : de la plus
 * étroite à la plus large, chacune reçoit sa largeur naturelle, ou sa part
 * égale de ce qui reste si elle est plus large.
 */
internal fun partagerLaPlace(naturelles: List<Int>, disponible: Int): List<Int> {
    val parts = IntArray(naturelles.size)
    var reste = disponible
    var restantes = naturelles.size
    for (i in naturelles.indices.sortedBy { naturelles[it] }) {
        parts[i] = minOf(naturelles[i], reste / restantes)
        reste -= parts[i]
        restantes--
    }
    return parts.toList()
}

/** L'écart entre deux pastilles d'état. */
internal val PILL_GAP = 4.dp

/**
 * La place des trois pastilles d'état à leur cible minimale de 48 dp, écarts
 * compris, en pixels : chaque pièce arrondie à part, comme [PillsRow] la
 * consomme. Arrondie d'un bloc, elle manquait d'un pixel à certaines
 * densités : à 2,625, 152 dp valent 399 px, la rangée en consomme
 * 3 × 126 + 2 × 11 = 400, et la première pastille tombait à 47,6 dp.
 */
internal fun Density.statusRowMinPx(): Int =
    STATUS_PILLS * PILL_TARGET.roundToPx() + (STATUS_PILLS - 1) * PILL_GAP.roundToPx()

/** Les pastilles d'état possibles : vitesse, veille, boucle. */
private const val STATUS_PILLS = 3

/** La cible minimale d'une pastille d'état. */
private val PILL_TARGET = 48.dp

/**
 * Le titre, dans la gouttière, puis le pont.
 *
 * @param flottant le pont ne touche pas le bas de l'écran (une colonne bornée,
 *   deux volets) : il garde une marge au-dessus de la barre du système.
 */
@Composable
private fun Details(
    gouttiere: Dp,
    flottant: Boolean,
    state: PlayerUiState,
    track: PlayingTrack,
    lyricsShown: Boolean,
    actions: NowPlayingActions,
    header: @Composable () -> Unit,
    onOpen: (Feuille) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.padding(horizontal = gouttiere)) { header() }
        Spacer(Modifier.height(DECK_GAP))
        Deck(gouttiere = gouttiere, flottant = flottant) {
            if (track.source == TrackSource.Radio) {
                EnDirect(state = state, onOpenSleepTimer = {
                    onOpen(Feuille.Minuterie)
                }, modifier = Modifier.zIndex(1f))
            } else {
                Sillage(
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    trackKey = rememberPlayingOccurrence(state, track),
                    // Au-dessus des commandes : la rangée d'état descend sur
                    // l'anneau du bouton de lecture (voir [TRANSPORT_TUCK]), et
                    // ses pastilles y répondent avant le défilement des commandes.
                    modifier = Modifier.zIndex(1f),
                    playing = state.isPlaying,
                    onSeek = actions.onSeek,
                    loop = loopMarks(state.abLoop, track.mediaId, state.durationMs),
                    loopDescription = loopBoundsDescription(loopOfTrack(state.abLoop, track.mediaId)),
                    center = { StatusPills(state = state, trackKey = track.mediaId, onOpen = onOpen) },
                    centerMinWidth = with(LocalDensity.current) { statusRowMinPx().toDp() },
                )
            }
            Transport(
                state,
                actions,
                Modifier.layout { mesurable, contraintes ->
                    val place = mesurable.measure(contraintes)
                    val remonte = TRANSPORT_TUCK.roundToPx()
                    layout(place.width, (place.height - remonte).coerceAtLeast(0)) { place.place(0, -remonte) }
                },
            )
            Spacer(Modifier.height(8.dp))
            Dock(state = state, lyricsShown = lyricsShown, onToggleLyrics = actions.onToggleLyrics, onOpenQueue = {
                onOpen(Feuille.File)
            })
        }
    }
}

/**
 * Ce qui tient la place du sillage pendant une radio (`docs/radios.md`, D17) :
 * « En direct », sans durée ni curseur, puisqu'un direct ne se déplace pas.
 * La minuterie de veille garde sa pastille ; la vitesse et la boucle A-B n'ont
 * pas cours. La rangée prend la hauteur de la ligne du sillage et de ses
 * durées ([LIVE_ROW_HEIGHT]) : les commandes restent à peu près où elles
 * étaient.
 *
 * Tant que le lecteur attend le flux (à l'ouverture, ou pendant que Media3
 * rouvre une liaison coupée, D15), la rangée le dit au lieu d'annoncer un
 * direct qu'on n'entend pas.
 *
 * @param onOpenSleepTimer ouvre la minuterie depuis sa pastille ; nul, la
 *   pastille ne s'affiche pas (le panneau latéral n'en a aucune).
 */
@Composable
internal fun EnDirect(state: PlayerUiState, modifier: Modifier = Modifier, onOpenSleepTimer: (() -> Unit)? = null) {
    val colors = WaveFlowTheme.colors
    val attente = state.isBuffering
    val encre = if (attente) colors.ink2 else colors.accent
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = LIVE_ROW_HEIGHT),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(encre),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (attente) "EN ATTENTE DU FLUX" else "EN DIRECT",
            style = MaterialTheme.typography.labelLarge,
            color = encre,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Mesuré après la pastille de veille : une police agrandie
            // tronque le texte, sans rogner la cible de la pastille.
            modifier = Modifier.weight(1f, fill = false),
        )
        val ouvrirVeille = onOpenSleepTimer
        if (state.sleepTimerActive && ouvrirVeille != null) {
            Spacer(Modifier.width(12.dp))
            SonicPill(
                text = "Veille",
                icon = Icons.Rounded.Bedtime,
                compact = true,
                fullTouchTarget = true,
                onClick = ouvrirVeille,
                description = "Minuterie de veille active",
            )
        }
    }
}

/**
 * Le pont : ce qui porte les commandes. Il n'a plus de surface à lui — la
 * troisième version a retiré la carte arrondie, qui faisait feuille ouverte en
 * permanence : la lumière de la pochette descend jusqu'à lui ([deckWash]), et
 * les commandes se posent sur l'écran même. Il s'écarte lui-même de la barre
 * du système ; flottant (colonne bornée, deux volets), avec une marge en plus.
 */
@Composable
private fun Deck(gouttiere: Dp, flottant: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .navigationBarsPadding()
            .then(if (flottant) Modifier.padding(bottom = DECK_FLOAT_MARGIN) else Modifier)
            .fillMaxWidth()
            .padding(start = gouttiere, end = gouttiere, top = 4.dp, bottom = 12.dp),
        content = content,
    )
}

/**
 * Le lavis qui relie la pochette aux commandes : la lumière de la pochette,
 * faible, descend sur toute la hauteur et s'éteint au pied de l'écran. Pas de
 * bord, pas de bande : un seul dégradé, préparé une fois par couleur et par
 * taille.
 */
internal fun Modifier.deckWash(glow: Color): Modifier = drawWithCache {
    val lavis = Brush.verticalGradient(
        0f to glow.copy(alpha = WASH_TOP_ALPHA),
        WASH_MIDDLE to glow.copy(alpha = WASH_MIDDLE_ALPHA),
        1f to Color.Transparent,
    )
    onDrawBehind { drawRect(lavis) }
}

/**
 * Les cinq commandes de lecture. Elles s'écartent sur la largeur du volet
 * (plafonnée à [TRANSPORT_MAX]) ; un volet plus étroit qu'elles — les deux
 * volets d'un téléphone bas en paysage — les fait défiler plutôt que de
 * réduire à rien les dernières.
 */
@Composable
internal fun Transport(state: PlayerUiState, actions: NowPlayingActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(contentAlignment = Alignment.Center, modifier = modifier.fillMaxWidth()) {
        // La largeur du volet devient un minimum, après le défilement : la
        // rangée s'écarte jusqu'à elle, et la dépasse si ses commandes l'exigent.
        TransportRow(
            state,
            actions,
            Modifier
                .horizontalScroll(rememberScrollState())
                .widthIn(min = minOf(maxWidth, TRANSPORT_MAX)),
        )
    }
}

@Composable
private fun TransportRow(state: PlayerUiState, actions: NowPlayingActions, modifier: Modifier) {
    val colors = WaveFlowTheme.colors
    // Une radio est seule dans sa file et ne se déplace pas (`docs/radios.md`,
    // D10, D11) : l'aléatoire, la répétition, le précédent et le suivant
    // restent à leur place, grisés, pour que la rangée ne saute pas.
    val libre = !state.enDirect
    val encre = if (libre) colors.ink else colors.ink3
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        ToggleIcon(
            icon = Icons.Rounded.Shuffle,
            label = "Lecture aléatoire",
            active = state.shuffleEnabled,
            onClick = actions.onToggleShuffle,
            enabled = libre,
        )
        IconButton(onClick = actions.onSkipPrevious, enabled = libre, modifier = Modifier.size(56.dp)) {
            Icon(
                Icons.Rounded.SkipPrevious,
                contentDescription = "Morceau précédent",
                tint = encre,
                modifier = Modifier.size(36.dp),
            )
        }
        PlayButton(
            playing = !state.showsPlay,
            buffering = state.isBuffering,
            onClick = actions.onTogglePlayPause,
            size = PLAY_SIZE,
        )
        IconButton(onClick = actions.onSkipNext, enabled = libre, modifier = Modifier.size(56.dp)) {
            Icon(
                Icons.Rounded.SkipNext,
                contentDescription = "Morceau suivant",
                tint = encre,
                modifier = Modifier.size(36.dp),
            )
        }
        ToggleIcon(
            enabled = libre,
            icon = if (state.repeatMode == RepeatMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            label = when (state.repeatMode) {
                RepeatMode.Off -> "Répétition"
                RepeatMode.All -> "Répétition de la file"
                RepeatMode.One -> "Répétition de ce morceau"
            },
            active = state.repeatMode != RepeatMode.Off,
            onClick = actions.onCycleRepeat,
        )
    }
}

/**
 * La rangée au pouce : les paroles, et la suite. La suite nomme le prochain
 * morceau — « Ensuite · Wonderful Day » — plutôt que de compter la file : c'est
 * ce qu'on se demande en écoutant —, dans l'ordre réel de lecture
 * (`PlayerUiState.playOrder`), aléatoire compris. En répétition d'un titre, ou en fin de
 * file, elle s'appelle « File ». Elle ouvre la file.
 */
@Composable
private fun Dock(state: PlayerUiState, lyricsShown: Boolean, onToggleLyrics: () -> Unit, onOpenQueue: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        // Une radio n'a pas de paroles (`docs/radios.md`, D17).
        if (!state.enDirect) {
            SonicPill(
                text = "Paroles",
                icon = Icons.Rounded.Lyrics,
                selected = lyricsShown,
                onClick = onToggleLyrics,
                description = if (lyricsShown) "Masquer les paroles" else "Afficher les paroles",
            )
        }
        val sections = queueSections(state)
        val suite = sections.upcoming.size
        val prochain = nextUp(state, sections)?.let(state.queue::getOrNull)
        SonicPill(
            text = prochain?.let { "Ensuite · ${it.title}" } ?: "File",
            icon = Icons.AutoMirrored.Rounded.QueueMusic,
            onClick = onOpenQueue,
            description = queueButtonDescription(suite, prochain?.title),
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun Paroles(
    state: PlayerUiState,
    lyrics: LyricsUiState,
    track: PlayingTrack,
    actions: NowPlayingActions,
    modifier: Modifier,
) {
    LyricsPane(
        state = lyrics,
        trackKey = track.mediaId,
        source = track.source,
        positionMs = state.positionMs,
        playing = state.isPlaying,
        playbackSpeed = state.playbackSpeed,
        onSeek = actions.onSeek,
        onHide = actions.onToggleLyrics,
        onRetry = actions.onRetryLyrics,
        modifier = modifier.testTag(LYRICS_TAG),
    )
}

/** Les feuilles du bas : « Plus », la file, la vitesse, la minuterie. */
@Composable
private fun Feuilles(
    feuille: Feuille?,
    state: PlayerUiState,
    track: PlayingTrack,
    actions: NowPlayingActions,
    perso: PersoDeLEntite?,
    onChange: (Feuille?) -> Unit,
) {
    val fermer = { onChange(null) }
    when (feuille) {
        null -> Unit
        Feuille.Plus -> FeuillePlus(state, track, actions, perso, onChange)
        Feuille.File -> QueueSheet(state, actions, onDismiss = fermer)
        // La session a pu se fermer pendant que la feuille était ouverte.
        Feuille.Note -> if (perso == null) {
            LaunchedEffect(Unit) { fermer() }
        } else {
            FeuilleDeNote(titre = track.title, note = perso.note, onNoter = perso.onNoter, onDismiss = fermer)
        }
        Feuille.Vitesse -> PlaybackSpeedSheet(
            speed = state.playbackSpeed,
            onPick = { vitesse ->
                actions.onSetPlaybackSpeed(vitesse)
                fermer()
            },
            onDismiss = fermer,
        )
        Feuille.Minuterie -> SleepTimerSheet(
            remainingMs = actions.onSleepTimerRemainingMs,
            onPick = { duree ->
                actions.onStartSleepTimer(duree)
                fermer()
            },
            onCancelTimer = {
                actions.onCancelSleepTimer()
                fermer()
            },
            onDismiss = fermer,
        )
    }
}

/** La feuille « Plus » : la vitesse, la minuterie, la boucle et la note. */
@Composable
private fun FeuillePlus(
    state: PlayerUiState,
    track: PlayingTrack,
    actions: NowPlayingActions,
    perso: PersoDeLEntite?,
    onChange: (Feuille?) -> Unit,
) {
    val fermer = { onChange(null) }
    WaveFlowSheet(onDismissRequest = fermer) {
        // Elle défile : dans une fenêtre basse à police doublée, la boucle
        // passerait sous le bord sans qu'on puisse l'atteindre.
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SheetHeader(title = "Lecture", supporting = null)
            Spacer(Modifier.height(8.dp))
            // Une radio se joue à ×1 et ne se déplace pas (`docs/radios.md`,
            // D11, D12) : ni vitesse ni boucle à régler pendant le direct.
            val enDirect = track.source == TrackSource.Radio
            if (!enDirect) {
                SheetOption(
                    text = "Vitesse",
                    supporting = PlaybackSpeed.format(state.playbackSpeed),
                    leading = Icons.Rounded.Speed,
                    interaction = Modifier.clickable(role = Role.Button) { onChange(Feuille.Vitesse) },
                )
            }
            SheetOption(
                text = "Minuterie de veille",
                supporting = if (state.sleepTimerActive) "Active" else "Arrêter la lecture plus tard",
                leading = Icons.Rounded.Bedtime,
                interaction = Modifier.clickable(role = Role.Button) { onChange(Feuille.Minuterie) },
            )
            if (!enDirect) {
                val boucle = loopOfTrack(state.abLoop, track.mediaId)
                SheetOption(
                    text = "Boucle A-B",
                    supporting = when (boucle) {
                        AbLoopState.Off -> "Poser A à la position actuelle"
                        is AbLoopState.Started -> "Poser B à la position actuelle"
                        is AbLoopState.Armed -> "Effacer la boucle"
                    },
                    leading = Icons.Rounded.Loop,
                    interaction = Modifier
                        .clickable(role = Role.Button) {
                            actions.onMarkAbLoop()
                            fermer()
                        }
                        // Les bornes posées, pour le lecteur d'écran : rien ne change à l'œil.
                        .semantics { loopBoundsDescription(boucle)?.let { stateDescription = it } },
                )
            }
            if (perso != null) {
                SheetOption(
                    text = "Noter…",
                    supporting = libelleDeLaNote(perso.note),
                    leading = Icons.Rounded.StarBorder,
                    interaction = Modifier.clickable(role = Role.Button) { onChange(Feuille.Note) },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** La pochette en pause : elle recule, sans disparaître. */
private const val PAUSED_SCALE = 0.92f

/** Le balayage qui change de morceau. */
private val SWIPE_THRESHOLD = 96.dp

/** La part du geste que la pochette suit : elle résiste, elle ne glisse pas. */
private const val SWIPE_FOLLOW = 0.35f

private val COVER_GAP = 24.dp

/** L'air au-dessus de la pochette, sous la barre du haut. */
private val COVER_TOP = 8.dp

/** Entre le titre et le pont. */
private val DECK_GAP = 20.dp

/** Sous le pont flottant, au-dessus de la barre du système. */
private val DECK_FLOAT_MARGIN = 16.dp

/** La lumière de la pochette au bord haut du pont, et où elle s'éteint. */
internal const val DECK_GLOW_ALPHA = 0.55f

/** Le lavis de la pochette vers les commandes : faible en haut, éteint au pied. */
private const val WASH_TOP_ALPHA = 0.16f
private const val WASH_MIDDLE = 0.62f
private const val WASH_MIDDLE_ALPHA = 0.10f

/** L'étiquette de test de la zone des paroles. */
internal const val LYRICS_TAG = "paroles"

/** La hauteur sous laquelle les paroles ne se lisent plus : quatre lignes environ. */
internal val LYRICS_MIN = 160.dp
private val PLAY_SIZE = 72.dp

/** La rangée « En direct » : la ligne du sillage (48 dp) et ses durées (32 dp). */
private val LIVE_ROW_HEIGHT = 80.dp

/**
 * Ce que les commandes remontent sous la rangée d'état : les 6 dp que celle-ci
 * prend en plus pour donner 48 dp à ses pastilles (`Sillage`). Ils tombent
 * sur l'anneau du bouton de lecture (`PlayButton`, 6 dp autour du disque), et
 * au-dessus des boutons voisins, plus bas que lui : rien n'y répond, et rien ne
 * bouge à l'écran (#135).
 */
private val TRANSPORT_TUCK = 6.dp
private val TRANSPORT_MAX = 420.dp

/** La colonne du titre et des commandes, au plus : une tablette ne l'étire pas. */
private val DETAILS_MAX = 560.dp

/** Trois volets (pochette, paroles, commandes) à partir de cette largeur. */
private val THREE_PANES_MIN_WIDTH = 1000.dp
private const val LYRICS_PANE_WEIGHT = 1.2f
