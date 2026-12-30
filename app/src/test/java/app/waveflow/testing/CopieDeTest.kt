package app.waveflow.testing

import app.waveflow.data.remote.AlbumDeLaCopie
import app.waveflow.data.remote.ArtisteDeLaCopie
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.data.remote.TitreDeLaCopie
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteSong

/*
 * Des lignes de la copie du catalogue, sans serveur ni base, pour les tests
 * des listes qui la mêlent à l'appareil.
 */

val SESSION_DE_TEST = SessionDesignee("https://musique.test#alice", ouvertures = 1)

fun titreCopie(id: String, titre: String, artiste: String? = null, ajouteLeMs: Long? = 0L, album: String? = null) =
    TitreDeLaCopie(
        titre = RemoteSong(
            id = id,
            title = titre,
            album = album,
            albumId = null,
            artist = artiste,
            trackNumber = null,
            durationMs = 60_000L,
            artworkUri = null,
            addedAtMs = ajouteLeMs,
        ),
        bibliotheque = "b1",
        fullHash = null,
    )

fun albumCopie(id: String, titre: String, artiste: String? = null, ajouteLeMs: Long? = 0L) = AlbumDeLaCopie(
    album = RemoteAlbum(id, titre, artiste, artistId = null, year = null, artworkUri = null),
    bibliotheque = "b1",
    ajouteLeMs = ajouteLeMs,
    titres = 1,
)

fun artisteCopie(id: String, nom: String, titres: Int = 1, bibliotheque: String = "b1") =
    ArtisteDeLaCopie(RemoteArtist(id, nom, albumCount = 1, artworkUri = null), bibliotheque, titres)

fun copieDe(
    titres: List<TitreDeLaCopie> = emptyList(),
    albums: List<AlbumDeLaCopie> = emptyList(),
    artistes: List<ArtisteDeLaCopie> = emptyList(),
    session: SessionDesignee = SESSION_DE_TEST,
    bibliotheques: Set<String> = setOf("b1"),
) = ContenuDuCatalogue.Pret(session, titres, albums, artistes, bibliotheques)
