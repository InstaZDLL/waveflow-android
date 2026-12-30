package app.waveflow.ui.server.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.playback.mediaId
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.bleed
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.podcasts.PodcastActions
import app.waveflow.ui.podcasts.VueDesPodcasts
import app.waveflow.ui.podcasts.podcastRows
import app.waveflow.ui.server.ServerLibraryHeader
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La vue Serveur de la bibliothèque, connectée : ce que le serveur porte en
 * plus de son catalogue. Ses titres, ses albums et ses artistes se parcourent
 * et se cherchent dans la bibliothèque, avec ceux de l'appareil
 * (`docs/bibliotheque-unifiee.md`, U23).
 *
 * L'en-tête de la bibliothèque (son titre, son sélecteur), puis le choix entre
 * les radios du compte (`docs/radios.md`) et les podcasts du serveur
 * (`docs/podcasts.md`), et l'accès au compte ; dessous, la vue choisie, en
 * lignes, lue d'un seul tenant. Chaque vue a son propre état de défilement,
 * gardé avec la route.
 */
@Composable
fun ServerCatalogScreen(
    radios: RadiosState,
    nowPlayingMediaId: String?,
    actions: CatalogActions,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    podcasts: VueDesPodcasts = VueDesPodcasts(),
    podcastActions: PodcastActions = PodcastActions(),
) {
    var vue by rememberSaveable(stateSaver = VueDuServeurSaver) { mutableStateOf(VueDuServeur.Radios) }
    val grilleRadios = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val grillePodcasts = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    // Tant que la vue n'a rien, la grille ne prend pas l'état gardé : à la
    // mort du processus, il tient une position que la grille vide ramènerait
    // en haut. Il n'est confié qu'une fois des lignes à y placer. Rien, et non
    // seulement « en chargement » : l'échec de la lecture se dit dans la
    // grille, et Réessayer aurait rendu la liste en haut.
    val grilleEnAttente = remember { LazyGridState() }
    val grille = when (vue) {
        VueDuServeur.Radios -> grilleRadios.takeIf { radios.stations.isNotEmpty() }
        VueDuServeur.Podcasts -> grillePodcasts.takeIf { podcasts.apercu != null }
    } ?: grilleEnAttente

    // Les radios se relisent à chaque ouverture de leur vue (`docs/radios.md`,
    // D2) : une station ajoutée depuis le bureau apparaît sans relancer
    // l'application. La liste déjà lue reste affichée pendant ce temps.
    // Les podcasts de même (`docs/podcasts.md`, P2).
    LaunchedEffect(vue) {
        when (vue) {
            VueDuServeur.Radios -> actions.onLoadRadios()
            VueDuServeur.Podcasts -> podcastActions.onOuvrirLaVue()
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        LazyVerticalGrid(
            // Une colonne : tout ce que la vue montre prend la largeur.
            columns = GridCells.Fixed(1),
            state = grille,
            contentPadding = PaddingValues(start = gouttiere, end = gouttiere, bottom = bottomPadding + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            full("entete") {
                ServerLibraryHeader(onSelectTab = actions.onSelectTab, gutter = gouttiere, inset = gouttiere)
            }
            full("vues") {
                ViewRow(selected = vue, onSelect = { vue = it }, onOpenAccount = actions.onOpenAccount)
            }
            when (vue) {
                VueDuServeur.Radios -> radioRows(radios, nowPlayingMediaId, gouttiere, actions)
                VueDuServeur.Podcasts -> podcastRows(podcasts, nowPlayingMediaId, gouttiere, podcastActions)
            }
        }
    }
}

/** Un élément qui prend toute la largeur de la grille. */
private fun LazyGridScope.full(key: String, content: @Composable LazyGridItemScope.() -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)
}

/**
 * Le choix entre les radios et les podcasts, et le compte. Des pastilles
 * serrées sous le sélecteur : elles ne pèsent pas autant que lui.
 */
@Composable
private fun ViewRow(selected: VueDuServeur, onSelect: (VueDuServeur) -> Unit, onOpenAccount: () -> Unit) {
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
            VueDuServeur.entries.forEach { entree ->
                SonicPill(
                    text = entree.label,
                    onClick = { onSelect(entree) },
                    selected = entree == selected,
                    compact = true,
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

/**
 * Les radios du compte, une par ligne (`docs/radios.md`, D1 à D3). Toucher une
 * station la joue en direct, à la place de la file ; celle qui joue est
 * surlignée. La liste vient d'un seul tenant : tant qu'aucune lecture n'a
 * abouti, son vide se dit « en chargement » et non « aucune radio ». Une
 * relecture qui échoue garde la liste et le dit dessous.
 */
private fun LazyGridScope.radioRows(
    state: RadiosState,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: CatalogActions,
) {
    val erreur = state.errorMessage
    when {
        state.stations.isNotEmpty() -> Unit
        erreur != null -> full("echec") {
            EmptyState(
                "Les radios n'ont pas pu être lues.",
                erreur,
                action = retryAction(actions.onLoadRadios),
                horizontalPadding = 0.dp,
            )
        }
        state.lues -> full("vide") {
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
        state.stations,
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
    if (state.stations.isNotEmpty() && erreur != null) {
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
