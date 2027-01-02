package app.waveflow.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.waveflow.data.remote.AlbumDeLaCopie
import app.waveflow.data.remote.ArtisteDeLaCopie
import app.waveflow.data.remote.TitreDeLaCopie
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.components.AlbumTile
import app.waveflow.ui.components.ArtistRow
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.horsligne.ligneHorsLigne

/*
 * Un élément de l'une ou l'autre source, tel que le montrent la Bibliothèque
 * et la Recherche : la page et la file de sa source (U17 et U18 de
 * `docs/bibliotheque-unifiee.md`), et le nuage si `marques` (U16).
 */

@Composable
internal fun TuileDAlbum(
    album: ElementDeListe<Album, AlbumDeLaCopie>,
    marques: Boolean,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) = when (album) {
    is ElementDeListe.DeLAppareil -> AlbumTile(
        title = album.element.title,
        subtitle = album.element.displayArtist,
        artworkUri = album.element.artworkUri,
        onClick = { actions.onOpenAlbum(album.element) },
        modifier = modifier,
    )
    is ElementDeListe.DuServeur -> AlbumTile(
        title = album.element.album.title,
        subtitle = album.element.album.artist.orUnknownArtist(),
        artworkUri = album.element.album.artworkUri,
        onClick = { actions.onOpenRemoteAlbum(album.element.album) },
        modifier = modifier,
        surLeServeur = marques,
    )
}

@Composable
internal fun LigneDArtiste(
    artiste: ElementDeListe<Artist, ArtisteDeLaCopie>,
    marques: Boolean,
    actions: LibraryActions,
    horizontalPadding: Dp,
) = when (artiste) {
    is ElementDeListe.DeLAppareil -> ArtistRow(
        artiste.element,
        onClick = { actions.onOpenArtist(artiste.element) },
        horizontalPadding = horizontalPadding,
    )
    is ElementDeListe.DuServeur -> ArtistRow(
        name = artiste.element.artiste.name.orUnknownArtist(),
        artworkUri = artiste.element.artiste.artworkUri,
        albumCount = artiste.element.artiste.albumCount,
        trackCount = artiste.element.titres,
        onClick = { actions.onOpenRemoteArtist(artiste.element.artiste) },
        horizontalPadding = horizontalPadding,
        surLeServeur = marques,
    )
}

/** @param liste la liste montrée : un appui met en file ses titres de la même source, dans leur ordre (U18). */
@Composable
internal fun LigneDeTitre(
    titre: ElementDeListe<Song, TitreDeLaCopie>,
    liste: Rangee<Song, TitreDeLaCopie>,
    nowPlayingMediaId: String?,
    marques: Boolean,
    actions: LibraryActions,
    horizontalPadding: Dp,
) = when (titre) {
    is ElementDeListe.DeLAppareil -> titre.element.let { song ->
        TrackRow(
            title = song.title,
            subtitle = song.displayArtist,
            durationMs = song.durationMs,
            current = song.mediaId == nowPlayingMediaId,
            artworkUri = song.artworkUri,
            // La graine de l'album : sans pochette, la vignette d'un titre a
            // la teinte de la tuile de son album.
            coverSeed = song.album ?: song.title,
            onClick = { actions.onPlay(liste.fileDeLAppareil(), song) },
            menu = actions.songMenu.actionsFor(song),
            horizontalPadding = horizontalPadding,
        )
    }
    is ElementDeListe.DuServeur -> LigneDuServeur(
        titre.element.titre,
        file = { liste.fileDuServeur().map { it.titre } },
        nowPlayingMediaId = nowPlayingMediaId,
        actions = actions,
        horizontalPadding = horizontalPadding,
        marque = marques,
    )
}

/** Un titre du serveur, copié ou non. @param file ce que l'appui met en file, demandé à l'appui. */
@Composable
internal fun LigneDuServeur(
    song: RemoteSong,
    file: () -> List<RemoteSong>,
    nowPlayingMediaId: String?,
    actions: LibraryActions,
    horizontalPadding: Dp,
    marque: Boolean = false,
) {
    val horsLigne = ligneHorsLigne(song)
    TrackRow(
        title = song.title,
        subtitle = song.artist.orUnknownArtist(),
        durationMs = song.durationMs,
        current = song.mediaId == nowPlayingMediaId,
        artworkUri = song.artworkUri,
        coverSeed = song.album ?: song.title,
        onClick = { actions.onPlayRemote(file(), song) },
        menu = actions.menuDuServeur(song) + horsLigne.menu,
        horizontalPadding = horizontalPadding,
        surLeServeur = marque,
        horsLigne = horsLigne.etat,
        introuvable = horsLigne.introuvable,
    )
}

internal fun cleDeTitre(titre: ElementDeListe<Song, TitreDeLaCopie>) = titre.cle("titre", { it.id }, { it.titre.id })

internal fun cleDAlbum(album: ElementDeListe<Album, AlbumDeLaCopie>) = album.cle("album", { it.id }, { it.album.id })

internal fun cleDArtiste(artiste: ElementDeListe<Artist, ArtisteDeLaCopie>) =
    artiste.cle("artiste", { it.id }, { it.artiste.id })

/** La clé d'un élément dans une liste : deux sources, ou deux vues, peuvent porter le même identifiant. */
private inline fun <A, S> ElementDeListe<A, S>.cle(vue: String, appareil: (A) -> Long, serveur: (S) -> String) =
    when (this) {
        is ElementDeListe.DeLAppareil -> "$vue-${appareil(element)}"
        is ElementDeListe.DuServeur -> "$vue-serveur-${serveur(element)}"
    }
