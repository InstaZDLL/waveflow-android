package app.waveflow.ui.server.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.SORTE_ALBUM
import app.waveflow.data.remote.SORTE_ARTISTE
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteArtistDetail
import app.waveflow.model.RemoteSong
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.albumCountLabel
import app.waveflow.ui.browse.CollectionKind
import app.waveflow.ui.browse.CollectionNotice
import app.waveflow.ui.browse.CollectionPage
import app.waveflow.ui.browse.failureNotice
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.CAROUSEL_SPACING
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.horsligne.BandeauHorsLigne
import app.waveflow.ui.horsligne.BandeauSansServeur
import app.waveflow.ui.horsligne.CibleGardee
import app.waveflow.ui.horsligne.ligneHorsLigne
import app.waveflow.ui.perso.BoutonFavori
import app.waveflow.ui.perso.FeuilleDeNote
import app.waveflow.ui.perso.PersoDe
import app.waveflow.ui.perso.PersoDeLEntite
import app.waveflow.ui.perso.SANS_PERSO
import app.waveflow.ui.perso.libelleDeLaNote
import app.waveflow.ui.perso.menuDePiste
import app.waveflow.ui.perso.rememberNotationDePiste
import app.waveflow.ui.server.SessionStatus
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La page d'un album du serveur : la page de collection du lot 5
 * ([CollectionPage]), sur un détail chargé par le réseau.
 *
 * Elle ne lit l'état du détail que s'il est le sien ([remotePageOf]) : le
 * ViewModel n'en tient qu'un, que l'ouverture d'un autre album remplace.
 *
 * @param albumId l'album de la route, que `NavHost` restaure après la mort du
 *   processus ; la page attend que son détail soit rechargé avant de composer
 *   sa liste, qui retrouve alors sa position.
 * @param session où en est la session : la page attend sa relecture, dit
 *   qu'elle est fermée, ou demande son détail dès qu'elle est là.
 * @param nowPlayingMediaId la piste en lecture, qui prend l'accent.
 * @param onPlay lance la file [queue] — l'album, dans son ordre — à [song].
 * @param onLoad demande le détail de l'album : la page l'appelle d'elle-même
 *   dès qu'il y a une session, puis à chaque Réessayer.
 * @param persoDe le favori et la note de l'album et de ses pistes : le cœur
 *   et « Noter… » dans la barre, et le menu ⋮ de chaque piste
 *   (`docs/donnees-personnelles.md`, D24 et D25).
 * @param garde l'album gardé sur le téléphone : la page le montre tant que le
 *   serveur n'a pas répondu, ou s'il ne répond pas (HO39 de `docs/hors-ligne.md`).
 */
@Composable
fun RemoteAlbumScreen(
    albumId: String,
    state: AlbumDetailState,
    session: SessionStatus,
    nowPlayingMediaId: String?,
    onBack: () -> Unit,
    onPlay: (queue: List<RemoteSong>, song: RemoteSong) -> Unit,
    onShuffle: (List<RemoteSong>) -> Unit,
    onLoad: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    persoDe: PersoDe = SANS_PERSO,
    garde: RemoteAlbumDetail? = null,
) {
    LoadOnSession(albumId, session, onLoad)
    val duServeur = remotePageOf(state, albumId, session)
    val page = duServeur.ouGarde(garde) { it.songs.isEmpty() }
    val detail = (page as? RemotePage.Ready<RemoteAlbumDetail>)?.value
    val songs = detail?.songs.orEmpty()
    val artiste = detail?.album?.artist.orUnknownArtist()
    val notation = rememberNotationDePiste()
    CollectionPage(
        kind = CollectionKind.Album,
        title = detail?.album?.title.orEmpty(),
        subtitle = detail?.let { artiste },
        artworkUri = detail?.album?.artworkUri,
        meta = remoteMetaLine(songs),
        onPlay = songs.firstOrNull()?.let { premier -> { onPlay(songs, premier) } },
        onShuffle = songs.takeIf { it.isNotEmpty() }?.let { { onShuffle(it) } },
        notice = noticeOf(page, ALBUM_WAIT, onLoad),
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
        barActions = {
            // Le partage attend les titres de l'album : chargé et non vide (PL21).
            // Ceux du serveur : une copie du téléphone peut dater.
            val perso = persoDe(EntiteDuServeur(SORTE_ALBUM, albumId))
                ?.let { if (duServeur.aDesTitres()) it else it.copy(onPartager = null) }
            ActionsPerso(detail?.album?.title.orEmpty(), perso)
        },
    ) { gouttiere, _ ->
        when (page) {
            // Rendues par la page, sans liste.
            is RemotePage.Failed, RemotePage.Waiting -> Unit
            is RemotePage.Ready -> if (songs.isEmpty()) {
                item(key = "vide") {
                    EmptyState(
                        title = "Rien à écouter ici.",
                        detail = "Le serveur ne connaît aucune piste de cet album.",
                        horizontalPadding = gouttiere,
                    )
                }
            } else {
                if (duServeur is RemotePage.Failed && duServeur.canRetry) {
                    item(key = "sans-serveur") { BandeauSansServeur(onLoad, gouttiere) }
                }
                item(key = "hors-ligne") {
                    BandeauHorsLigne(
                        CibleGardee(SorteDeGeste.ALBUM, albumId, detail?.album?.title),
                        detail?.album?.artist,
                        songs.map { it.id },
                        gouttiere,
                    )
                }
                items(songs, key = { it.id }) { song ->
                    val horsLigne = ligneHorsLigne(song)
                    TrackRow(
                        title = song.title,
                        // L'artiste seulement s'il n'est pas celui de l'album.
                        subtitle = song.artist?.orUnknownArtist()?.takeIf { it != artiste },
                        durationMs = song.durationMs,
                        current = song.mediaId == nowPlayingMediaId,
                        showArtwork = false,
                        onClick = { onPlay(songs, song) },
                        horizontalPadding = gouttiere,
                        menu = menuDePiste(persoDe(EntiteDuServeur(SORTE_PISTE, song.id))) { compte ->
                            notation.ouvrir(compte, song.id, song.title)
                        } + horsLigne.menu,
                        horsLigne = horsLigne.etat,
                        introuvable = horsLigne.introuvable,
                    )
                }
            }
        }
    }
    notation.Feuille(persoDe, sessionFermee = session == SessionStatus.Closed)
}

/**
 * La page d'un artiste du serveur : son disque, son nom, puis ses albums en
 * tuiles, comme la grille de la bibliothèque.
 *
 * Sans Lire ni Aléatoire, contrairement à la page d'un artiste de l'appareil :
 * le serveur rend ses albums, pas ses pistes, et lancer l'artiste demanderait
 * de charger chacun d'eux d'abord.
 *
 * Comme celle d'un album, elle attend la relecture de la session ([session])
 * et demande son détail ([onLoad]) dès qu'il y en a une. Son cœur et
 * « Noter… » sont dans sa barre ([persoDe], D24).
 */
@Composable
fun RemoteArtistScreen(
    artistId: String,
    state: ArtistDetailState,
    session: SessionStatus,
    onBack: () -> Unit,
    onOpenAlbum: (RemoteAlbum) -> Unit,
    onLoad: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    persoDe: PersoDe = SANS_PERSO,
) {
    LoadOnSession(artistId, session, onLoad)
    val page = remotePageOf(state, artistId, session)
    val detail = (page as? RemotePage.Ready<RemoteArtistDetail>)?.value
    CollectionPage(
        kind = CollectionKind.Artiste,
        title = detail?.artist?.name.orEmpty(),
        subtitle = null,
        artworkUri = detail?.artist?.artworkUri,
        meta = detail?.let {
            "${CollectionKind.Artiste.label} · ${albumCountLabel(it.artist.albumCount ?: it.albums.size)}"
        },
        onPlay = null,
        onShuffle = null,
        notice = noticeOf(page, ARTIST_WAIT, onLoad),
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
        barActions = {
            ActionsPerso(detail?.artist?.name.orEmpty(), persoDe(EntiteDuServeur(SORTE_ARTISTE, artistId)))
        },
    ) { gouttiere, largeur ->
        when (page) {
            // Rendues par la page, sans liste.
            is RemotePage.Failed, RemotePage.Waiting -> Unit
            is RemotePage.Ready -> if (page.value.albums.isEmpty()) {
                item(key = "vide") {
                    EmptyState(
                        title = "Aucun album ici.",
                        detail = "Le serveur ne connaît aucun album de cet artiste.",
                        horizontalPadding = gouttiere,
                    )
                }
            } else {
                albumRows(page.value.albums, albumColumnsFor(largeur, gouttiere), gouttiere, onOpenAlbum)
            }
        }
    }
}

/**
 * Le cœur et « Noter… » d'un album ou d'un artiste du serveur, dans la barre
 * de sa page (D24, D25) ; rien sans session.
 */
@Composable
private fun ActionsPerso(titre: String, perso: PersoDeLEntite?) {
    perso ?: return
    var noter by rememberSaveable { mutableStateOf(false) }
    BoutonFavori(favori = perso.favori, onClick = perso.onBasculerFavori, teinte = WaveFlowTheme.colors.ink)
    IconButton(onClick = { noter = true }) {
        Icon(
            imageVector = if (perso.note > 0) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            contentDescription = "Noter…",
            tint = if (perso.note > 0) WaveFlowTheme.colors.accent else WaveFlowTheme.colors.ink,
            modifier = Modifier.semantics { stateDescription = libelleDeLaNote(perso.note) },
        )
    }
    // Le lien de partage de la page (`docs/playlists-du-serveur.md`, PL19).
    perso.onPartager?.let { partager ->
        IconButton(onClick = partager) {
            Icon(Icons.Rounded.Share, contentDescription = "Partager le lien", tint = WaveFlowTheme.colors.ink)
        }
    }
    if (noter) FeuilleDeNote(titre = titre, note = perso.note, onNoter = perso.onNoter, onDismiss = { noter = false })
}

/** La réponse du serveur d'abord ; à défaut, ou s'il n'a plus rien, ce que garde le téléphone. */
private fun <T> RemotePage<T>.ouGarde(garde: T?, vide: (T) -> Boolean): RemotePage<T> = when {
    garde == null -> this
    this is RemotePage.Ready && !vide(value) -> this
    else -> RemotePage.Ready(garde)
}

private fun RemotePage<RemoteAlbumDetail>.aDesTitres() = this is RemotePage.Ready && value.songs.isNotEmpty()

/**
 * Demande le détail de [id] dès qu'il y a une session : à l'ouverture de la
 * page, quand la relecture de la session aboutit après la mort du processus,
 * ou à la reconnexion. Rien pendant la relecture : le dépôt ne connaît pas
 * encore de jeton.
 */
@Composable
private fun LoadOnSession(id: String, session: SessionStatus, onLoad: () -> Unit) {
    val charger by rememberUpdatedState(onLoad)
    val connectee = session == SessionStatus.Connected
    LaunchedEffect(id, connectee) { if (connectee) charger() }
}

/**
 * Les albums d'un artiste en rangées de tuiles. La page est une liste, pas
 * une grille : chaque rangée en est un élément, clé tirée de son premier
 * album.
 *
 * Un écart les sépare de l'en-tête : une piste porte sa propre marge, pas une
 * tuile, dont la pochette toucherait sinon le bas de la nappe.
 */
private fun LazyListScope.albumRows(
    albums: List<RemoteAlbum>,
    columns: Int,
    gouttiere: Dp,
    onOpenAlbum: (RemoteAlbum) -> Unit,
) {
    item(key = "avant-albums") { Spacer(Modifier.height(ALBUMS_TOP_GAP)) }
    val rangees = albums.chunked(columns)
    items(rangees, key = { "albums-${it.first().id}" }) { rangee ->
        Row(
            horizontalArrangement = Arrangement.spacedBy(CAROUSEL_SPACING),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = gouttiere),
        ) {
            rangee.forEach { album ->
                AlbumTile(
                    title = album.title,
                    subtitle = album.year?.toString().orEmpty(),
                    artworkUri = album.artworkUri,
                    onClick = { onOpenAlbum(album) },
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 16.dp),
                )
            }
            // La dernière rangée garde la largeur de tuile des autres.
            repeat(columns - rangee.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * Ce que dit la page sans sa liste : l'attente, ou l'échec et Réessayer.
 *
 * L'échec aussi se dit hors de la liste : une page restaurée après la mort du
 * processus dont la première réponse échoue aurait composé sa liste sur son
 * seul en-tête, qui y perdait sa position. Réessayer la rendait en haut.
 */
private fun noticeOf(page: RemotePage<*>, wait: CollectionNotice, onRetry: () -> Unit): CollectionNotice? =
    when (page) {
        RemotePage.Waiting -> wait
        is RemotePage.Failed -> failureNotice(page.message, onRetry.takeIf { page.canRetry })
        is RemotePage.Ready -> null
    }

/** L'écart entre l'en-tête et la première rangée : celui qui sépare deux rangées. */
private val ALBUMS_TOP_GAP = 16.dp

private val ALBUM_WAIT = CollectionNotice("Chargement de l'album…", "Le serveur envoie ses pistes.")

private val ARTIST_WAIT = CollectionNotice("Chargement de l'artiste…", "Le serveur envoie ses albums.")
