package app.waveflow.ui.search

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.orUnknownArtist
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistRow
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TileCarousel
import app.waveflow.ui.components.carouselTileWidth
import app.waveflow.ui.library.LibraryActions
import app.waveflow.ui.library.LigneDArtiste
import app.waveflow.ui.library.LigneDeTitre
import app.waveflow.ui.library.LigneDuServeur
import app.waveflow.ui.library.MessageDeListe
import app.waveflow.ui.library.SortRow
import app.waveflow.ui.library.TuileDAlbum
import app.waveflow.ui.library.boutonDe
import app.waveflow.ui.library.cleDAlbum
import app.waveflow.ui.library.cleDArtiste
import app.waveflow.ui.library.cleDeTitre
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La recherche de Sonic Editorial : le titre d'écran, le champ, le filtre de
 * source, puis les titres, les albums en carrousel et les artistes en lignes ;
 * chaque partie seulement si elle a des résultats. Un appui sur un titre lit
 * les titres trouvés de sa source, à partir de lui.
 *
 * L'appareil et la copie du serveur répondent dans une même liste, sous le
 * filtre de la Bibliothèque. Les bibliothèques sans copie se cherchent sur le
 * serveur, dans une partie à elles : sa règle et son ordre ne sont pas ceux de
 * la liste (U19 à U21 de `docs/bibliotheque-unifiee.md`).
 *
 * @param vue ce qui se montre, déjà décidé et rangé ([vueDeLaRecherche]).
 * @param actions celles de la Bibliothèque : un résultat s'ouvre et se lit comme sa ligne.
 * @param inviteDeLAppareil sans la permission audio, l'invite à l'accorder,
 *   au-dessus de ce que le serveur a trouvé (U6).
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 */
@Composable
internal fun SearchScreen(
    query: String,
    vue: VueDeLaRecherche,
    nowPlayingMediaId: String?,
    onQueryChange: (String) -> Unit,
    actions: LibraryActions,
    serveur: ActionsDuServeurCherche,
    modifier: Modifier = Modifier,
    inviteDeLAppareil: (@Composable () -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val largeur = minOf(maxWidth, SEARCH_MAX_WIDTH)
        val gouttiere = gutterFor(largeur)
        val dessin = Dessin(gouttiere, carouselTileWidth(largeur, gouttiere), nowPlayingMediaId, vue.marques, actions)
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier
                .widthIn(max = SEARCH_MAX_WIDTH)
                .fillMaxSize(),
        ) {
            item(key = "titre") {
                Text(
                    "Recherche",
                    style = MaterialTheme.typography.displaySmall,
                    color = WaveFlowTheme.colors.ink,
                    modifier = Modifier
                        .padding(start = gouttiere, end = gouttiere, top = 20.dp, bottom = 12.dp)
                        .semantics { heading() },
                )
            }
            item(key = "champ") {
                SearchBox(
                    query = query,
                    onQueryChange = onQueryChange,
                    modifier = Modifier.padding(horizontal = gouttiere),
                )
            }
            vue.session?.let { session ->
                item(key = "filtre") {
                    SortRow(
                        count = null,
                        orders = emptyList(),
                        selected = null,
                        onSelect = {},
                        filtre = vue.filtre,
                        onFiltrer = { actions.onFiltrer(session, it) },
                        modifier = Modifier.padding(horizontal = gouttiere),
                    )
                }
            }
            inviteDeLAppareil?.let { invite -> item(key = "invite") { invite() } }
            val toutMontrer: () -> Unit = {
                vue.session?.let { actions.onFiltrer(it, FiltreDeSource.Tout) }
            }
            vue.message?.let { message(it, "message", gouttiere, boutonDe(it, actions.onRetry, toutMontrer)) }
            resultats(vue.resultats, dessin)
            when (val partie = vue.serveur) {
                PartieDuServeur.Absente -> Unit
                is PartieDuServeur.Proposee -> item(key = "chercher") {
                    SonicPill(
                        text = "Chercher sur le serveur",
                        onClick = { serveur.onChercher(partie.demande) },
                        fullTouchTarget = true,
                        modifier = Modifier.padding(horizontal = gouttiere, vertical = 8.dp),
                    )
                }
                is PartieDuServeur.Montree -> surLeServeur(partie, dessin, serveur.onSuite, toutMontrer)
            }
        }
    }
}

/** Ce que toutes les lignes ont en commun. */
private class Dessin(
    val gouttiere: Dp,
    val tuile: Dp,
    val nowPlayingMediaId: String?,
    val marques: Boolean,
    val actions: LibraryActions,
)

private fun LazyListScope.message(
    message: MessageDeListe,
    cle: String,
    gouttiere: Dp,
    bouton: (@Composable () -> Unit)?,
) = item(key = cle) {
    EmptyState(message.titre, message.detail, horizontalPadding = gouttiere, action = bouton)
}

/** Ce que l'appareil et la copie ont trouvé, ensemble. */
private fun LazyListScope.resultats(trouves: ResultatsMeles, dessin: Dessin) {
    val titres = trouves.titres.sous(FiltreDeSource.Tout)
    val albums = trouves.albums.sous(FiltreDeSource.Tout)
    val artistes = trouves.artistes.sous(FiltreDeSource.Tout)
    if (titres.isNotEmpty()) {
        item(key = "titres") { SearchSection("Titres", "${titres.size}", dessin.gouttiere) }
        items(titres, key = ::cleDeTitre, contentType = { "titre" }) { titre ->
            LigneDeTitre(
                titre,
                trouves.titres,
                dessin.nowPlayingMediaId,
                dessin.marques,
                dessin.actions,
                horizontalPadding = dessin.gouttiere,
            )
        }
    }
    if (albums.isNotEmpty()) {
        item(key = "albums") {
            SearchSection("Albums", "${albums.size}", dessin.gouttiere)
            TileCarousel(albums, key = ::cleDAlbum, gutter = dessin.gouttiere, tileWidth = dessin.tuile) { album, m ->
                TuileDAlbum(album, dessin.marques, dessin.actions, m)
            }
        }
    }
    if (artistes.isNotEmpty()) {
        item(key = "artistes") { SearchSection("Artistes", "${artistes.size}", dessin.gouttiere) }
        items(artistes, key = ::cleDArtiste, contentType = { "artiste" }) {
            LigneDArtiste(it, dessin.marques, dessin.actions, horizontalPadding = dessin.gouttiere)
        }
    }
}

/**
 * Ce que le serveur a trouvé dans les bibliothèques sans copie, dans son ordre
 * à lui. Ses clés sont les siennes : un même titre peut aussi être plus haut,
 * venu de la copie, le temps que la demande se refasse.
 */
private fun LazyListScope.surLeServeur(
    partie: PartieDuServeur.Montree,
    dessin: Dessin,
    onSuite: () -> Unit,
    onToutMontrer: () -> Unit,
) {
    val reponse = partie.reponse
    val trouve = reponse.trouve
    item(key = "serveur") {
        Text(
            "Sur le serveur",
            style = MaterialTheme.typography.headlineSmall,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .padding(start = dessin.gouttiere, end = dessin.gouttiere, top = 24.dp)
                .semantics { heading() },
        )
    }
    partie.message?.let {
        val bouton = if (reponse.erreur != null) retryAction(onSuite) else boutonDe(it, onSuite, onToutMontrer)
        message(it, "serveur-message", dessin.gouttiere, bouton)
    }
    if (trouve.resultats.songs.isNotEmpty()) titresDuServeur(reponse, dessin, onSuite)
    if (trouve.resultats.albums.isNotEmpty()) albumsDuServeur(reponse, dessin, onSuite)
    if (trouve.resultats.artists.isNotEmpty()) artistesDuServeur(reponse, dessin, onSuite)
}

private fun LazyListScope.titresDuServeur(reponse: ReponseDuServeur, dessin: Dessin, onSuite: () -> Unit) {
    val trouve = reponse.trouve
    val titres = trouve.resultats.songs
    item(key = "serveur-titres") {
        SearchSection("Titres", compte(titres, trouve.encoreDesTitres), dessin.gouttiere)
    }
    items(titres, key = { "serveur-titre-${it.id}" }, contentType = { "titre" }) { titre ->
        LigneDuServeur(
            titre,
            file = { titres },
            nowPlayingMediaId = dessin.nowPlayingMediaId,
            actions = dessin.actions,
            horizontalPadding = dessin.gouttiere,
            marque = dessin.marques,
        )
    }
    if (trouve.encoreDesTitres) suite("Plus de titres", "titres", reponse, dessin.gouttiere, onSuite)
}

private fun LazyListScope.albumsDuServeur(reponse: ReponseDuServeur, dessin: Dessin, onSuite: () -> Unit) {
    val trouve = reponse.trouve
    val albums = trouve.resultats.albums
    item(key = "serveur-albums") {
        SearchSection("Albums", compte(albums, trouve.encoreDesAlbums), dessin.gouttiere)
        TileCarousel(albums, key = { it.id }, gutter = dessin.gouttiere, tileWidth = dessin.tuile) { album, m ->
            AlbumTile(
                title = album.title,
                subtitle = album.artist.orUnknownArtist(),
                artworkUri = album.artworkUri,
                onClick = { dessin.actions.onOpenRemoteAlbum(album) },
                modifier = m,
                surLeServeur = dessin.marques,
            )
        }
    }
    if (trouve.encoreDesAlbums) suite("Plus d'albums", "albums", reponse, dessin.gouttiere, onSuite)
}

private fun LazyListScope.artistesDuServeur(reponse: ReponseDuServeur, dessin: Dessin, onSuite: () -> Unit) {
    val trouve = reponse.trouve
    val artistes = trouve.resultats.artists
    item(key = "serveur-artistes") {
        SearchSection("Artistes", compte(artistes, trouve.encoreDesArtistes), dessin.gouttiere)
    }
    items(artistes, key = { "serveur-artiste-${it.id}" }, contentType = { "artiste" }) { artiste ->
        ArtistRow(
            name = artiste.name.orUnknownArtist(),
            artworkUri = artiste.artworkUri,
            albumCount = artiste.albumCount,
            // La recherche du serveur ne compte pas les titres d'un artiste.
            trackCount = null,
            onClick = { dessin.actions.onOpenRemoteArtist(artiste) },
            horizontalPadding = dessin.gouttiere,
            surLeServeur = dessin.marques,
        )
    }
    if (trouve.encoreDesArtistes) suite("Plus d'artistes", "artistes", reponse, dessin.gouttiere, onSuite)
}

/** Le serveur ne dit pas combien il en reste : le compte dit seulement qu'il y en a d'autres. */
private fun compte(lignes: List<*>, encore: Boolean) = if (encore) "${lignes.size}+" else "${lignes.size}"

/** Sous une section qui a une suite : de quoi la demander, qu'elle arrive, ou qu'elle a échoué. */
private fun LazyListScope.suite(
    texte: String,
    cle: String,
    reponse: ReponseDuServeur,
    gouttiere: Dp,
    onSuite: () -> Unit,
) = item(key = "serveur-suite-$cle") {
    Column(Modifier.padding(horizontal = gouttiere, vertical = 8.dp)) {
        val etat = if (reponse.enCours) "Lecture de la suite…" else reponse.erreur
        etat?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = WaveFlowTheme.colors.ink2) }
        if (!reponse.enCours) {
            SonicPill(
                text = if (reponse.erreur != null) "Réessayer" else texte,
                onClick = onSuite,
                fullTouchTarget = true,
            )
        }
    }
}

@Composable
private fun SearchSection(title: String, count: String, gouttiere: Dp) {
    SectionTitle(
        text = "$title · $count",
        modifier = Modifier.padding(start = gouttiere, end = gouttiere, top = 16.dp),
    )
}

/**
 * Le champ de recherche de Sonic : une surface arrondie, la loupe, la saisie,
 * et de quoi l'effacer.
 *
 * Arrivé sur une recherche vide, le champ prend le focus et le clavier monte :
 * chercher est la seule chose à faire ici. Une recherche déjà tapée ne le reprend pas, pour qu'on lise ses
 * résultats sans clavier.
 */
@Composable
private fun SearchBox(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = WaveFlowTheme.colors
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focusRequester.requestFocus() }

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
            placeholder = { Text("Titre, album ou artiste", style = MaterialTheme.typography.bodyLarge) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // La recherche se fait en tapant : la touche du clavier le range.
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
                .focusRequester(focusRequester)
                .semantics { contentDescription = "Rechercher" },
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

/** La colonne de la recherche, au plus : une tablette ne l'étire pas. */
private val SEARCH_MAX_WIDTH = 840.dp
