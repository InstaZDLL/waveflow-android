package app.waveflow.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.AlbumDeLaCopie
import app.waveflow.data.remote.ArtisteDeLaCopie
import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.data.remote.TitreDeLaCopie
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistRow
import app.waveflow.ui.components.CAROUSEL_SPACING
import app.waveflow.ui.components.CategorySelector
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Les gestes de la bibliothèque. Chaque source a les siens : un élément ouvre
 * la page de la sienne, et une file n'en mêle jamais deux (U17 et U18 de
 * `docs/bibliotheque-unifiee.md`).
 *
 * @property onPlay lance la file [queue][onPlay] des titres de l'appareil, dans
 *   l'ordre affiché, à partir d'un titre ; [onPlayRemote] de même pour le serveur.
 * @property menuDuServeur les actions du menu d'un titre du serveur.
 */
class LibraryActions(
    val onSelectTab: (LibraryTab) -> Unit,
    val onPlay: (queue: List<Song>, song: Song) -> Unit,
    val onOpenAlbum: (Album) -> Unit,
    val onOpenArtist: (Artist) -> Unit,
    val songMenu: SongMenu,
    val onRetry: () -> Unit,
    val onPlayRemote: (queue: List<RemoteSong>, song: RemoteSong) -> Unit = { _, _ -> },
    val onOpenRemoteAlbum: (RemoteAlbum) -> Unit = {},
    val onOpenRemoteArtist: (RemoteArtist) -> Unit = {},
    val menuDuServeur: (RemoteSong) -> List<RowAction> = { emptyList() },
    val onFiltrer: (SessionDesignee, FiltreDeSource) -> Unit = { _, _ -> },
    val onReleverMaintenant: () -> Unit = {},
    val onReessayerLeCatalogue: () -> Unit = {},
    val onAccepter: (DemandeDAccord) -> Unit = {},
    val onRefuser: (DemandeDAccord) -> Unit = {},
)

/**
 * La bibliothèque de Sonic Editorial : un vrai navigateur de musique
 * (`docs/design/sonic-editorial.md`, « Bibliothèque »).
 *
 * Le titre d'écran, puis le sélecteur de catégorie — des pastilles qui
 * défilent, celle qui est ouverte pleine d'encre —, la rangée du compte, du
 * filtre de source et du tri, puis la vue : les albums en grille (deux colonnes
 * sur un téléphone, plus sur une tablette), les artistes et les titres en
 * lignes, sur deux colonnes dès qu'une ligne a la place. Une seule surface qui
 * défile, des clés stables : elle tient des milliers de titres.
 *
 * Chaque vue est une route (`LibraryTab`) : la pastille touchée ouvre la
 * sienne, et `NavHost` garde la pile, qu'il restaure après la mort du
 * processus. Le tri choisi est gardé par vue, avec l'état sauvé de sa route ;
 * le filtre, lui, est commun aux trois vues et gardé par compte. Les playlists
 * et le serveur ont leurs propres écrans : leur pastille y mène.
 *
 * @param etat ce qui se montre, déjà rangé : l'écran ne trie rien.
 * @param tab la vue montrée : les albums, les artistes ou les titres.
 * @param inviteDeLAppareil sans la permission audio, l'invite à l'accorder :
 *   elle prend la place de l'appareil, et la copie du serveur se montre
 *   dessous, sans filtre ni marque (U6).
 * @param bottomPadding dégage le mini-lecteur sous la dernière ligne.
 */
@Composable
fun LibraryScreen(
    etat: EtatDeLaBibliotheque,
    tab: LibraryTab,
    nowPlayingMediaId: String?,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
    inviteDeLAppareil: (@Composable () -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
) {
    var choisi by rememberSaveable(tab) { mutableStateOf<SortOrder?>(null) }
    val ordre = sortOrderOf(tab, choisi)
    val vue = remember(etat, tab, ordre, inviteDeLAppareil != null) {
        vueDe(etat, tab, ordre, sansPermission = inviteDeLAppareil != null)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        val entete: @Composable (Dp) -> Unit = { marge ->
            LibraryHeader(tab, vue, ordre, actions, onSort = { choisi = it }, gouttiere, marge)
        }

        // Tant que la bibliothèque se lit, pas de grille. Une page restaurée
        // après la mort du processus s'ouvre avant que le MediaStore soit
        // relu : composée sur trois éléments, la grille ramenait la position
        // de défilement restaurée en haut, et la page repartait du début une
        // fois les titres arrivés. Composée seulement maintenant, son état
        // sauvé est relu quand ses éléments sont là.
        if (vue.enLecture) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                entete(0.dp)
                inviteDeLAppareil?.invoke()
                if (vue.filtre == FiltreDeSource.Serveur) {
                    EmptyState("Lecture de la bibliothèque…", "Un instant : la copie du serveur s'ouvre.")
                } else {
                    EmptyState("Lecture de la bibliothèque…", "Un instant : l'appareil compte ses morceaux.")
                }
            }
            return@BoxWithConstraints
        }

        val tuiles = tab == LibraryTab.Albums
        // Les tuiles tiennent leur gouttière par la grille ; les lignes la
        // portent elles-mêmes, pour que leur fond touché aille jusqu'au bord.
        val marge = if (tuiles) gouttiere else 0.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (tuiles) ALBUM_MIN_WIDTH else ROW_MIN_WIDTH),
            contentPadding = PaddingValues(start = marge, end = marge, bottom = bottomPadding + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(if (tuiles) CAROUSEL_SPACING else 0.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "entete", span = { GridItemSpan(maxLineSpan) }) {
                entete(marge)
            }
            inviteDeLAppareil?.let { invite ->
                item(key = "invite", span = { GridItemSpan(maxLineSpan) }) { invite() }
            }
            vue.avis?.let { avis ->
                item(key = "avis", span = { GridItemSpan(maxLineSpan) }) {
                    LigneDAvis(
                        avis,
                        onAction = {
                            when (it) {
                                ActionDeLAvis.RELEVER -> actions.onReleverMaintenant()
                                ActionDeLAvis.REESSAYER -> actions.onReessayerLeCatalogue()
                            }
                        },
                        horizontalPadding = gouttiere - marge,
                    )
                }
            }
            vue.message?.let { message ->
                message(message, onRetry = actions.onRetry, onToutMontrer = {
                    vue.session?.let { actions.onFiltrer(it, FiltreDeSource.Tout) }
                })
            }
            when (val liste = vue.liste) {
                is LibraryView.Albums -> albums(liste.liste.sous(vue.montre), vue.marques, actions)
                is LibraryView.Artists -> artists(liste.liste.sous(vue.montre), vue.marques, gouttiere, actions)
                is LibraryView.Songs -> songs(liste.liste, vue, nowPlayingMediaId, gouttiere, actions)
                null -> Unit
            }
        }
    }

    etat.catalogue?.demande?.let { demande ->
        ConfirmationDuReleve(
            demande,
            onAccepter = { actions.onAccepter(demande) },
            onRefuser = { actions.onRefuser(demande) },
        )
    }
}

/**
 * L'en-tête de la bibliothèque : le titre d'écran, le sélecteur, la rangée du
 * compte, du filtre et du tri. Le même, que la grille soit là ou que la
 * bibliothèque se lise encore.
 */
@Composable
private fun LibraryHeader(
    tab: LibraryTab,
    vue: VueDeLaBibliotheque,
    ordre: SortOrder?,
    actions: LibraryActions,
    onSort: (SortOrder) -> Unit,
    gouttiere: Dp,
    marge: Dp,
) {
    // `marge` : la gouttière que la grille pose déjà autour de l'en-tête (les
    // tuiles d'albums). Le titre et le tri ne la reprennent pas, et les
    // pastilles la débordent pour défiler jusqu'au bord de l'écran.
    Column {
        Text(
            "Bibliothèque",
            style = MaterialTheme.typography.displaySmall,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .padding(start = gouttiere - marge, top = 20.dp)
                .semantics { heading() },
        )
        CategorySelector(
            entries = LIBRARY_SELECTOR,
            selected = tab,
            label = { it.label },
            onSelect = actions.onSelectTab,
            gutter = gouttiere,
            modifier = Modifier
                .bleed(marge)
                .padding(vertical = 4.dp),
        )
        SortRow(
            count = countLabelOf(tab, vue.nombre),
            orders = sortOrdersFor(tab),
            selected = ordre,
            onSelect = onSort,
            filtre = vue.filtre.takeIf { vue.session != null },
            onFiltrer = { filtre -> vue.session?.let { actions.onFiltrer(it, filtre) } },
            modifier = Modifier.padding(horizontal = gouttiere - marge),
        )
    }
}

private fun LazyGridScope.message(message: MessageDeListe, onRetry: () -> Unit, onToutMontrer: () -> Unit) {
    item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
        EmptyState(
            message.titre,
            message.detail,
            action = when (message.action) {
                ActionDuMessage.RELIRE_L_APPAREIL -> retryAction(onRetry)
                ActionDuMessage.TOUT_MONTRER -> {
                    { SonicPill(text = "Revenir à « Tout »", onClick = onToutMontrer) }
                }
                null -> null
            },
        )
    }
}

private fun LazyGridScope.albums(
    albums: List<ElementDeListe<Album, AlbumDeLaCopie>>,
    marques: Boolean,
    actions: LibraryActions,
) {
    // L'écart entre deux rangées vit dans la tuile : posé sur la grille, il
    // s'appliquait aussi au titre et au sélecteur.
    val ecart = Modifier.padding(bottom = 16.dp)
    items(albums, key = { it.cle("album", { a -> a.id }, { s -> s.album.id }) }, contentType = { "album" }) {
        when (it) {
            is ElementDeListe.DeLAppareil -> AlbumTile(
                title = it.element.title,
                subtitle = it.element.displayArtist,
                artworkUri = it.element.artworkUri,
                onClick = { actions.onOpenAlbum(it.element) },
                modifier = ecart,
            )
            is ElementDeListe.DuServeur -> AlbumTile(
                title = it.element.album.title,
                subtitle = it.element.album.artist.orUnknownArtist(),
                artworkUri = it.element.album.artworkUri,
                onClick = { actions.onOpenRemoteAlbum(it.element.album) },
                modifier = ecart,
                surLeServeur = marques,
            )
        }
    }
}

private fun LazyGridScope.artists(
    artists: List<ElementDeListe<Artist, ArtisteDeLaCopie>>,
    marques: Boolean,
    gouttiere: Dp,
    actions: LibraryActions,
) {
    items(artists, key = { it.cle("artiste", { a -> a.id }, { s -> s.artiste.id }) }, contentType = { "artiste" }) {
        when (it) {
            is ElementDeListe.DeLAppareil -> ArtistRow(
                it.element,
                onClick = { actions.onOpenArtist(it.element) },
                horizontalPadding = gouttiere,
            )
            is ElementDeListe.DuServeur -> ArtistRow(
                name = it.element.artiste.name.orUnknownArtist(),
                artworkUri = it.element.artiste.artworkUri,
                albumCount = it.element.artiste.albumCount ?: 0,
                trackCount = it.element.titres,
                onClick = { actions.onOpenRemoteArtist(it.element.artiste) },
                horizontalPadding = gouttiere,
                surLeServeur = marques,
            )
        }
    }
}

private fun LazyGridScope.songs(
    songs: Rangee<Song, TitreDeLaCopie>,
    vue: VueDeLaBibliotheque,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: LibraryActions,
) {
    items(
        songs.sous(vue.montre),
        key = { it.cle("titre", { a -> a.id }, { s -> s.titre.id }) },
        contentType = { "titre" },
    ) {
        when (it) {
            is ElementDeListe.DeLAppareil -> it.element.let { song ->
                TrackRow(
                    title = song.title,
                    subtitle = song.displayArtist,
                    durationMs = song.durationMs,
                    current = song.mediaId == nowPlayingMediaId,
                    artworkUri = song.artworkUri,
                    // La graine de l'album : sans pochette, la vignette d'un titre a
                    // la teinte de la tuile de son album.
                    coverSeed = song.album ?: song.title,
                    // La file suit l'ordre affiché : on lance la liste qu'on
                    // voit, sans les titres de l'autre source (U18).
                    onClick = { actions.onPlay(songs.fileDeLAppareil(), song) },
                    menu = actions.songMenu.actionsFor(song),
                    horizontalPadding = gouttiere,
                )
            }
            is ElementDeListe.DuServeur -> it.element.titre.let { song ->
                TrackRow(
                    title = song.title,
                    subtitle = song.artist.orUnknownArtist(),
                    durationMs = song.durationMs,
                    current = song.mediaId == nowPlayingMediaId,
                    artworkUri = song.artworkUri,
                    coverSeed = song.album ?: song.title,
                    onClick = { actions.onPlayRemote(songs.fileDuServeur().map { copie -> copie.titre }, song) },
                    menu = actions.menuDuServeur(song),
                    horizontalPadding = gouttiere,
                    surLeServeur = vue.marques,
                )
            }
        }
    }
}

/** La clé d'un élément dans la grille : deux sources peuvent porter le même identifiant. */
private inline fun <A, S> ElementDeListe<A, S>.cle(vue: String, appareil: (A) -> Long, serveur: (S) -> String) =
    when (this) {
        is ElementDeListe.DeLAppareil -> "$vue-${appareil(element)}"
        is ElementDeListe.DuServeur -> "$vue-serveur-${serveur(element)}"
    }

/** Sous cette largeur de tuile, la grille perd une colonne : deux sur un téléphone. */
private val ALBUM_MIN_WIDTH = 150.dp

/** Une ligne a besoin de cette largeur : deux colonnes de lignes dès 680 dp. */
private val ROW_MIN_WIDTH = 340.dp
