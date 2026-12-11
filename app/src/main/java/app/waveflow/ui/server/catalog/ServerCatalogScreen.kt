package app.waveflow.ui.server.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.RadioStation
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSearchResults
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistPortrait
import app.waveflow.ui.components.CAROUSEL_SPACING
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TRACK_ROW_HEIGHT
import app.waveflow.ui.components.TileCarousel
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.components.carouselTileWidth
import app.waveflow.ui.library.bleed
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.podcasts.PodcastActions
import app.waveflow.ui.podcasts.VueDesPodcasts
import app.waveflow.ui.podcasts.podcastRows
import app.waveflow.ui.server.ServerLibraryHeader
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La vue Serveur de la bibliothèque, connectée : le catalogue distant dans la
 * grammaire de Sonic Editorial.
 *
 * L'en-tête de la bibliothèque (son titre, son sélecteur), le champ qui
 * cherche **sur le serveur**, puis le choix entre ses albums, ses artistes,
 * ses radios et ses podcasts, et l'accès au compte ; dessous, les albums en
 * tuiles ou les artistes en lignes, page par page, les radios en lignes, d'un
 * seul tenant (`docs/radios.md`), ou les podcasts (`docs/podcasts.md`). Une
 * recherche remplace la liste par ses résultats : titres, albums, artistes.
 *
 * Tout tient dans **une seule grille**, l'en-tête et le champ compris : passer
 * de la liste aux résultats en tapant la première lettre ne recompose pas le
 * champ ailleurs, et il garde le clavier. Chaque contenu a son propre état de
 * défilement, gardé avec la route : l'effacement d'une recherche ramène la
 * liste là où on l'avait laissée.
 *
 * La pagination suit [PagedList] : la page suivante se demande à l'approche
 * de la fin ; son échec se dit au pied de la liste, sans effacer ce qui est
 * déjà là, et « Réessayer » n'y redemande que la page manquante.
 */
@Composable
fun ServerCatalogScreen(
    albums: PagedList<RemoteAlbum>,
    artists: PagedList<RemoteArtist>,
    radios: PagedList<RadioStation>,
    search: RemoteSearchState,
    nowPlayingMediaId: String?,
    actions: CatalogActions,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    podcasts: VueDesPodcasts = VueDesPodcasts(),
    podcastActions: PodcastActions = PodcastActions(),
) {
    var vue by rememberSaveable { mutableStateOf(CatalogView.Albums) }
    val grilleAlbums = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val grilleArtistes = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val grilleRadios = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val grillePodcasts = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val grilleRecherche = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    // Tant que la liste n'a rien, la grille ne prend pas l'état gardé : à la
    // mort du processus, il tient une position que la grille vide ramènerait
    // en haut. Il n'est confié qu'une fois des tuiles à y placer. Rien, et non
    // seulement « en chargement » : l'échec de la première page se dit dans
    // la grille, et Réessayer aurait rendu la liste en haut.
    val grilleEnAttente = remember { LazyGridState() }

    // Les podcasts ne sont pas une liste paginée : ils ont du contenu dès
    // qu'une lecture a abouti.
    val liste = listeDeLaVue(vue, albums, artists, radios)
    val contenu = liste?.hasContent ?: (podcasts.apercu != null)
    val grillesDesVues = mapOf(
        CatalogView.Albums to grilleAlbums,
        CatalogView.Artistes to grilleArtistes,
        CatalogView.Radios to grilleRadios,
        CatalogView.Podcasts to grillePodcasts,
    )
    val grille = grilleDeLaVue(
        recherche = search.isActive,
        contenu = contenu,
        grilleDeLaVue = grillesDesVues.getValue(vue),
        grilleRecherche = grilleRecherche,
        grilleEnAttente = grilleEnAttente,
    )

    // Les radios se relisent à chaque ouverture de leur vue (`docs/radios.md`,
    // D2) : une station ajoutée depuis le bureau apparaît sans relancer
    // l'application. La liste déjà lue reste affichée pendant ce temps.
    // Les podcasts de même (`docs/podcasts.md`, P2).
    LaunchedEffect(vue) {
        if (vue == CatalogView.Radios) actions.onLoadRadios()
        if (vue == CatalogView.Podcasts) podcastActions.onOuvrirLaVue()
    }

    // Une autre requête, d'autres résultats : on les lit depuis le premier. La
    // dernière requête vue est gardée avec la route, si bien que revenir sur
    // les mêmes résultats (d'un album ouvert parmi eux) retrouve sa position.
    val requete = search.query.trim()
    var requeteVue by rememberSaveable { mutableStateOf(requete) }
    LaunchedEffect(requete) {
        if (requete != requeteVue) {
            requeteVue = requete
            grilleRecherche.scrollToItem(0)
        }
    }

    // La première page appartient au ViewModel : tant qu'aucune entrée n'est
    // lue, son chargement et son échec se disent dans la liste, et rien ne la
    // redemande en douce. Sans cette garde, l'échec de la première page, qui
    // tient dans l'écran, la ferait redemander aussitôt, et sans fin.
    // Les radios viennent d'un seul tenant : pas de page suivante à demander.
    val suivante = suiteDeLaVue(vue, actions)
    if (!search.isActive && liste?.hasContent == true && suivante != null) {
        LoadMoreOnApproachingEnd(gridState = grille, itemCount = liste.items.size, onLoadMore = suivante)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        val colonnes = albumColumnsFor(maxWidth, gouttiere)
        val tuile = carouselTileWidth(maxWidth, gouttiere)
        LazyVerticalGrid(
            columns = GridCells.Fixed(colonnes),
            state = grille,
            contentPadding = PaddingValues(start = gouttiere, end = gouttiere, bottom = bottomPadding + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(CAROUSEL_SPACING),
            modifier = Modifier.fillMaxSize(),
        ) {
            full("entete") {
                ServerLibraryHeader(onSelectTab = actions.onSelectTab, gutter = gouttiere, inset = gouttiere)
            }
            full("champ") {
                ServerSearchBox(
                    query = search.query,
                    onQueryChange = actions.onSearchQueryChange,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (search.isActive) {
                searchResults(search, nowPlayingMediaId, gouttiere, tuile, actions)
            } else {
                full("vues") {
                    ViewRow(selected = vue, onSelect = { vue = it }, onOpenAccount = actions.onOpenAccount)
                }
                when (vue) {
                    CatalogView.Albums -> albumTiles(albums, actions)
                    CatalogView.Artistes -> artistRows(artists, gouttiere, actions)
                    CatalogView.Radios -> radioRows(radios, nowPlayingMediaId, gouttiere, actions)
                    CatalogView.Podcasts -> podcastRows(podcasts, nowPlayingMediaId, gouttiere, podcastActions)
                }
            }
        }
    }
}

/** La liste que montre la vue ; aucune pour les podcasts, qui ne se paginent pas. */
private fun listeDeLaVue(
    vue: CatalogView,
    albums: PagedList<RemoteAlbum>,
    artists: PagedList<RemoteArtist>,
    radios: PagedList<RadioStation>,
): PagedList<*>? = when (vue) {
    CatalogView.Albums -> albums
    CatalogView.Artistes -> artists
    CatalogView.Radios -> radios
    CatalogView.Podcasts -> null
}

/** La page suivante de la vue ; aucune pour les radios et les podcasts, lus d'un seul tenant. */
private fun suiteDeLaVue(vue: CatalogView, actions: CatalogActions): (() -> Unit)? = when (vue) {
    CatalogView.Albums -> actions.onLoadMoreAlbums
    CatalogView.Artistes -> actions.onLoadMoreArtists
    CatalogView.Radios, CatalogView.Podcasts -> null
}

/**
 * La grille à montrer : celle de la recherche quand elle est ouverte, une
 * grille neuve tant que la vue n'a rien à placer, la grille gardée de la vue
 * sinon.
 */
private fun grilleDeLaVue(
    recherche: Boolean,
    contenu: Boolean,
    grilleDeLaVue: LazyGridState,
    grilleRecherche: LazyGridState,
    grilleEnAttente: LazyGridState,
): LazyGridState = when {
    recherche -> grilleRecherche
    !contenu -> grilleEnAttente
    else -> grilleDeLaVue
}

/** Un élément qui prend toute la largeur de la grille. */
private fun LazyGridScope.full(key: String, content: @Composable LazyGridItemScope.() -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)
}

/**
 * Le choix entre les albums, les artistes, les radios et les podcasts du
 * serveur, et le compte. Quatre pastilles serrées sous le sélecteur : elles ne
 * pèsent pas autant que lui.
 */
@Composable
private fun ViewRow(selected: CatalogView, onSelect: (CatalogView) -> Unit, onOpenAccount: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        // Les pastilles défilent quand elles ne tiennent pas (320 dp, police
        // agrandie) : le bouton du compte garde sa place et sa taille.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
        ) {
            CatalogView.entries.forEach { entree ->
                SonicPill(
                    text = entree.label,
                    onClick = { onSelect(entree) },
                    selected = entree == selected,
                    compact = true,
                    // Le sélecteur de la bibliothèque, juste au-dessus, a aussi ses
                    // « Albums » et « Artistes » : ceux de l'appareil.
                    description = "${entree.label} du serveur",
                )
            }
        }
        IconButton(onClick = onOpenAccount) {
            Icon(
                Icons.Rounded.AccountCircle,
                contentDescription = "Compte du serveur",
                tint = WaveFlowTheme.colors.ink2,
            )
        }
    }
}

private fun LazyGridScope.albumTiles(state: PagedList<RemoteAlbum>, actions: CatalogActions) {
    pagedStates(
        state = state,
        loading = "Chargement des albums…",
        empty = CollectionEmpty("Ce serveur n'a aucun album.", "Lancez une analyse depuis son administration."),
        onRetry = actions.onRetryAlbums,
    )
    items(state.items, key = { "album-${it.id}" }, contentType = { "album" }) { album ->
        AlbumTile(
            title = album.title,
            subtitle = album.artist.orUnknownArtist(),
            artworkUri = album.artworkUri,
            onClick = { actions.onOpenAlbum(album) },
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
    footer(state, actions.onLoadMoreAlbums)
}

private fun LazyGridScope.artistRows(state: PagedList<RemoteArtist>, gouttiere: Dp, actions: CatalogActions) {
    pagedStates(
        state = state,
        loading = "Chargement des artistes…",
        empty = CollectionEmpty("Ce serveur n'a aucun artiste.", "Lancez une analyse depuis son administration."),
        onRetry = actions.onRetryArtists,
    )
    items(
        state.items,
        key = { "artiste-${it.id}" },
        span = { GridItemSpan(maxLineSpan) },
        contentType = { "artiste" },
    ) { artist ->
        RemoteArtistRow(artist, gouttiere, onClick = { actions.onOpenArtist(artist) })
    }
    footer(state, actions.onLoadMoreArtists)
}

/**
 * Les radios du compte, une par ligne (`docs/radios.md`, D1 à D3). Toucher une
 * station la joue en direct, à la place de la file ; celle qui joue est
 * surlignée. La liste vient d'un seul tenant : tant qu'aucune lecture n'a
 * abouti, son vide se dit « en chargement » et non « aucune radio ». Une
 * relecture qui échoue garde la liste et le dit dessous.
 */
private fun LazyGridScope.radioRows(
    state: PagedList<RadioStation>,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: CatalogActions,
) {
    val erreur = state.errorMessage
    when {
        state.hasContent -> Unit
        erreur != null -> full("echec") {
            EmptyState(
                "Les radios n'ont pas pu être lues.",
                erreur,
                action = retryAction(actions.onLoadRadios),
                horizontalPadding = 0.dp,
            )
        }
        state.endReached -> full("vide") {
            EmptyState(
                "Ce compte n'a aucune radio.",
                "Ajoutez-en depuis le bureau ou le client web.",
                horizontalPadding = 0.dp,
            )
        }
        else -> full("attente") {
            EmptyState("Chargement des radios…", "Le serveur envoie la liste des stations.", horizontalPadding = 0.dp)
        }
    }
    items(
        state.items,
        key = { "radio-${it.id}" },
        span = { GridItemSpan(maxLineSpan) },
        contentType = { "radio" },
    ) { station ->
        TrackRow(
            title = station.name,
            subtitle = "Radio en direct",
            durationMs = 0L,
            showDuration = false,
            current = station.mediaId == nowPlayingMediaId,
            artworkUri = station.artworkUri,
            onClick = { actions.onPlayRadio(station) },
            horizontalPadding = gouttiere,
            modifier = Modifier.bleed(gouttiere),
        )
    }
    if (state.hasContent && erreur != null) {
        full("pied") {
            EmptyState(
                "La liste n'a pas pu être relue.",
                erreur,
                action = retryAction(actions.onLoadRadios),
                horizontalPadding = 0.dp,
            )
        }
    }
}

private class CollectionEmpty(val title: String, val detail: String)

/**
 * Ce qu'une liste paginée dit tant qu'elle n'a rien à montrer : elle se
 * charge, elle a échoué (« Réessayer » repart de la première page), ou elle
 * est vide.
 */
private fun LazyGridScope.pagedStates(
    state: PagedList<*>,
    loading: String,
    empty: CollectionEmpty,
    onRetry: () -> Unit,
) {
    val erreur = state.errorMessage
    when {
        state.hasContent -> Unit
        state.isInitialLoad -> full("attente") {
            EmptyState(loading, "Le serveur envoie son catalogue page par page.", horizontalPadding = 0.dp)
        }
        erreur != null -> full("echec") {
            EmptyState(
                "Le catalogue n'a pas pu être lu.",
                erreur,
                action = retryAction(onRetry),
                horizontalPadding = 0.dp,
            )
        }
        state.isEmpty -> full("vide") { EmptyState(empty.title, empty.detail, horizontalPadding = 0.dp) }
    }
}

/**
 * Le pied d'une liste qui a déjà du contenu : la page suivante en route, ou
 * son échec. « Réessayer » y redemande cette seule page ([onLoadMore]) : repartir
 * de la première effacerait tout ce qui est lu, et ramènerait la liste en haut.
 */
private fun LazyGridScope.footer(state: PagedList<*>, onLoadMore: () -> Unit) {
    if (!state.hasContent) return
    val erreur = state.errorMessage
    when {
        state.isLoading -> full("pied") { PageProgress() }
        erreur != null -> full("pied") {
            EmptyState(
                "La suite n'a pas pu être lue.",
                erreur,
                action = retryAction(onLoadMore),
                horizontalPadding = 0.dp,
            )
        }
    }
}

/**
 * Un artiste du serveur en ligne de 56 dp, comme ceux de la bibliothèque : son
 * disque, son nom, ses albums quand le serveur les compte.
 */
@Composable
private fun RemoteArtistRow(artist: RemoteArtist, gouttiere: Dp, onClick: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .bleed(gouttiere)
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_HEIGHT)
            .clickable(onClickLabel = "Ouvrir l'artiste", onClick = onClick)
            .padding(horizontal = gouttiere, vertical = 6.dp),
    ) {
        ArtistPortrait(name = artist.name, artworkUri = artist.artworkUri, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                artist.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            artist.albumCount?.let {
                Text(albumCountLabel(it), style = MaterialTheme.typography.bodySmall, color = colors.ink2)
            }
        }
    }
}

/**
 * Les résultats d'une recherche sur le serveur, groupés comme ceux de
 * l'appareil : titres, albums en carrousel, artistes. Le serveur les a déjà
 * classés ; rien n'est retrié ici.
 */
private fun LazyGridScope.searchResults(
    search: RemoteSearchState,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    tuile: Dp,
    actions: CatalogActions,
) {
    val resultats = search.results
    val erreur = search.errorMessage
    when {
        erreur != null -> full("recherche-echec") {
            EmptyState("La recherche n'a pas abouti.", erreur, horizontalPadding = 0.dp)
        }
        // Pendant une frappe suivante, les résultats précédents restent
        // lisibles plutôt que de clignoter.
        search.isSearching && resultats.isEmpty -> full("recherche-attente") {
            EmptyState("Recherche sur le serveur…", "« ${search.query.trim()} »", horizontalPadding = 0.dp)
        }
        search.foundNothing -> full("recherche-vide") {
            EmptyState(
                "Aucun résultat sur le serveur pour « ${search.query.trim()} ».",
                "Essayez un autre mot, ou une partie du nom.",
                horizontalPadding = 0.dp,
            )
        }
        else -> foundResults(resultats, nowPlayingMediaId, gouttiere, tuile, actions)
    }
}

/** Ce que la recherche a trouvé, section par section ; une section vide se tait. */
private fun LazyGridScope.foundResults(
    resultats: RemoteSearchResults,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    tuile: Dp,
    actions: CatalogActions,
) {
    // Les identifiants du serveur d'un titre, d'un album et d'un
    // artiste peuvent coïncider : chaque clé porte sa section.
    if (resultats.songs.isNotEmpty()) {
        full("titres") { Section("Titres", resultats.songs.size) }
        items(resultats.songs, key = { "titre-${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { song ->
            TrackRow(
                title = song.title,
                subtitle = song.artist.orUnknownArtist(),
                durationMs = song.durationMs,
                current = song.mediaId == nowPlayingMediaId,
                artworkUri = song.artworkUri,
                coverSeed = song.album ?: song.title,
                // Un résultat se lit seul : la file est ce morceau,
                // faute de contexte d'album.
                onClick = { actions.onPlaySong(song) },
                horizontalPadding = gouttiere,
                modifier = Modifier.bleed(gouttiere),
                menu = actions.menuDePiste(song),
            )
        }
    }
    if (resultats.albums.isNotEmpty()) {
        full("albums") {
            Column {
                Section("Albums", resultats.albums.size)
                TileCarousel(
                    items = resultats.albums,
                    key = { it.id },
                    gutter = gouttiere,
                    tileWidth = tuile,
                    modifier = Modifier.bleed(gouttiere),
                ) { album, m ->
                    AlbumTile(
                        title = album.title,
                        subtitle = album.artist.orUnknownArtist(),
                        artworkUri = album.artworkUri,
                        onClick = { actions.onOpenAlbum(album) },
                        modifier = m,
                    )
                }
            }
        }
    }
    if (resultats.artists.isNotEmpty()) {
        full("artistes") { Section("Artistes", resultats.artists.size) }
        items(resultats.artists, key = { "artiste-${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { artist ->
            RemoteArtistRow(artist, gouttiere, onClick = { actions.onOpenArtist(artist) })
        }
    }
}

@Composable
private fun Section(title: String, count: Int) {
    SectionTitle(text = "$title · $count", modifier = Modifier.padding(top = 16.dp))
}

/**
 * Le champ qui cherche sur le serveur : celui de la recherche de Sonic, une
 * surface arrondie, la loupe, la saisie, de quoi l'effacer. Il ne prend pas le
 * focus de lui-même : on vient ici parcourir le catalogue, pas forcément
 * chercher.
 */
@Composable
private fun ServerSearchBox(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val focus = LocalFocusManager.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(WaveFlowTheme.shapes.pill)
            .background(colors.surface)
            .padding(start = 16.dp, end = 4.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.ink2)
        TextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Chercher sur le serveur", style = MaterialTheme.typography.bodyLarge) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
                focusedPlaceholderColor = colors.ink3,
                unfocusedPlaceholderColor = colors.ink3,
                cursorColor = colors.accent,
            ),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "Chercher sur le serveur" },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(Icons.Rounded.Close, contentDescription = "Effacer la recherche", tint = colors.ink2)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}
