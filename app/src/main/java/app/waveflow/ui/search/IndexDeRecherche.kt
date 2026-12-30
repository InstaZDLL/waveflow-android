package app.waveflow.ui.search

import app.waveflow.data.remote.AlbumDeLaCopie
import app.waveflow.data.remote.ArtisteDeLaCopie
import app.waveflow.data.remote.TitreDeLaCopie
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.Cherchable
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Song
import app.waveflow.model.orUnknownAlbum
import app.waveflow.model.orUnknownArtist
import app.waveflow.model.searchKey
import app.waveflow.model.trouver
import app.waveflow.ui.library.ElementDeListe
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.Rangee
import app.waveflow.ui.library.SortOrder

/**
 * Ce qu'une recherche a trouvé dans l'appareil et dans la copie du serveur, en
 * une seule liste par sorte ; chaque élément garde sa source, et rien n'est
 * dédoublonné (U20 et U22 de `docs/bibliotheque-unifiee.md`).
 */
class ResultatsMeles(
    val titres: Rangee<Song, TitreDeLaCopie> = Rangee(emptyList()),
    val albums: Rangee<Album, AlbumDeLaCopie> = Rangee(emptyList()),
    val artistes: Rangee<Artist, ArtisteDeLaCopie> = Rangee(emptyList()),
) {
    val vide: Boolean = listOf(titres, albums, artistes).all { it.sous(FiltreDeSource.Tout).isEmpty() }
}

/**
 * Les formes comparables de tout ce que [listes] montrent sous [source],
 * calculées une fois et relues à chaque frappe.
 *
 * Les calculer à chaque lettre coûterait bien plus que les comparer : sur
 * 20 000 titres, c'est ce qui se sentirait à la frappe (R2 de « La recherche
 * telle qu'elle est construite »). L'artiste et l'album d'un titre se répètent :
 * leur clé ne se calcule, et ne se garde, qu'une fois.
 *
 * À construire hors du fil principal.
 */
internal class IndexDeRecherche(listes: ListesMelees, source: FiltreDeSource) {

    private val connues = HashMap<String, String>()

    private val titres = listes.titres(SortOrder.Titre).sous(source).map { titre ->
        when (titre) {
            is ElementDeListe.DeLAppareil -> titre.element.let {
                cherchable(titre, it.title.searchKey(), partagee(it.displayArtist), partagee(it.displayAlbum))
            }
            is ElementDeListe.DuServeur -> titre.element.titre.let {
                cherchable(
                    titre,
                    it.title.searchKey(),
                    partagee(it.artist.orUnknownArtist()),
                    partagee(it.album.orUnknownAlbum()),
                )
            }
        }
    }

    private val albums = listes.albums(SortOrder.Titre).sous(source).map { album ->
        when (album) {
            is ElementDeListe.DeLAppareil -> album.element.let {
                cherchable(album, partagee(it.title), partagee(it.displayArtist))
            }
            is ElementDeListe.DuServeur -> album.element.album.let {
                cherchable(album, partagee(it.title), partagee(it.artist.orUnknownArtist()))
            }
        }
    }

    private val artistes = listes.artistes(SortOrder.Nom).sous(source).map { artiste ->
        when (artiste) {
            is ElementDeListe.DeLAppareil -> cherchable(artiste, partagee(artiste.element.name))
            is ElementDeListe.DuServeur ->
                cherchable(artiste, partagee(artiste.element.artiste.name.orUnknownArtist()))
        }
    }

    init {
        connues.clear()
    }

    private fun <T> cherchable(element: T, vararg cles: String) = Cherchable(element, cles.asList())

    private fun partagee(texte: String): String = connues.getOrPut(texte) { texte.searchKey() }

    /** Une requête sans rien à comparer ne trouve rien, comme `Library.search`. */
    fun chercher(requete: String): ResultatsMeles {
        val cle = requete.searchKey()
        if (cle.isEmpty()) return ResultatsMeles()
        return ResultatsMeles(
            titres = Rangee(titres.trouver(cle)),
            albums = Rangee(albums.trouver(cle)),
            artistes = Rangee(artistes.trouver(cle)),
        )
    }
}
