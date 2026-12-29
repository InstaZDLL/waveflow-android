package app.waveflow.ui.library

import app.waveflow.data.remote.AlbumDeLaCopie
import app.waveflow.data.remote.ArtisteDeLaCopie
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.TitreDeLaCopie
import app.waveflow.model.Album
import app.waveflow.model.Artist
import app.waveflow.model.CleFold
import app.waveflow.model.CleNom
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.model.knownAlbum
import app.waveflow.model.knownArtist
import app.waveflow.model.rangesPar

/*
 * Les listes de la bibliothèque, l'appareil et le serveur ensemble
 * (`docs/bibliotheque-unifiee.md`, U10 à U12, U22). Rien n'y est fusionné ni
 * dédoublonné : chaque élément garde sa source.
 */

/** Un élément d'une liste, et sa source : [A] sur l'appareil, [S] sur le serveur. */
sealed interface ElementDeListe<out A, out S> {
    data class DeLAppareil<A>(val element: A) : ElementDeListe<A, Nothing>

    data class DuServeur<S>(val element: S) : ElementDeListe<Nothing, S>
}

/**
 * Une liste rangée. Chaque source y a le même ordre que seule : changer de
 * filtre ne déplace rien.
 *
 * @param serveur ce qu'en montre le filtre « Serveur » : les éléments du
 *   serveur de [tout], sauf pendant qu'une liste attend d'être mêlée.
 * @param appareil de même pour le filtre « Appareil ».
 */
class Rangee<out A, out S>(
    private val tout: List<ElementDeListe<A, S>>,
    private val serveur: List<ElementDeListe<A, S>> = tout.filter { it is ElementDeListe.DuServeur },
    private val appareil: List<ElementDeListe<A, S>> = tout.filter { it is ElementDeListe.DeLAppareil },
) {

    /**
     * Cette liste, qui garde sous « Serveur » ce que [autre] y montrait ; et
     * sous « Tout » aussi avec [sousTout], s'il y avait quelque chose.
     */
    internal fun avecLeServeurDe(autre: Rangee<@UnsafeVariance A, @UnsafeVariance S>, sousTout: Boolean) =
        Rangee(if (sousTout) autre.serveur.ifEmpty { tout } else tout, autre.serveur, appareil)

    /** Ce que [filtre] en montre. */
    fun sous(filtre: FiltreDeSource): List<ElementDeListe<A, S>> = when (filtre) {
        FiltreDeSource.Tout -> tout
        FiltreDeSource.Appareil -> appareil
        FiltreDeSource.Serveur -> serveur
    }

    /** Les seuls éléments de l'appareil, dans l'ordre affiché : la file d'un titre de l'appareil (U18). */
    fun fileDeLAppareil(): List<A> = appareil.mapNotNull { (it as? ElementDeListe.DeLAppareil)?.element }

    /** Les seuls éléments du serveur, dans l'ordre affiché : la file d'un titre du serveur (U18). */
    fun fileDuServeur(): List<S> = serveur.mapNotNull { (it as? ElementDeListe.DuServeur)?.element }
}

/**
 * Les listes d'Albums, d'Artistes et de Titres, dans chacun de leurs ordres.
 *
 * Comme celles de [Library], elles se calculent à la première lecture puis se
 * gardent, et [preparer] les calcule d'avance, hors du fil principal : ni un
 * filtre ni un tri choisi n'a ensuite rien à ranger.
 *
 * @property appareil la bibliothèque de l'appareil, telle que ces listes la montrent.
 * @param serveur la copie du compte ouvert ; `null` sans session, ou tant qu'elle ne se lit pas.
 * @param enAttendant sans [serveur], les listes déjà montrées, dont le filtre
 *   « Serveur » garde les éléments pendant que les deux sources se mêlent.
 * @param apresRelecture vrai si « Tout » les garde aussi : il ne montrait
 *   qu'eux pendant que l'appareil se relisait (E7).
 */
class ListesMelees(
    val appareil: Library,
    serveur: ContenuDuCatalogue.Pret? = null,
    private val enAttendant: ListesMelees? = null,
    private val apresRelecture: Boolean = false,
) {

    /**
     * Les bibliothèques du serveur que couvrent ces listes. Pendant qu'elles
     * attendent d'être mêlées, celles d'avant : le filtre « Serveur » les
     * montre encore.
     */
    val copiees: Set<String> = serveur?.bibliotheques ?: enAttendant?.copiees.orEmpty()

    /** Vrai si le mélange se calcule encore : sous « Tout », il manque à ces listes l'une des deux sources. */
    val enMelange: Boolean = serveur == null && enAttendant != null

    /**
     * Les mêmes listes sans rien du serveur : ce qui en reste quand leur
     * session se ferme. L'appareil y garde l'ordre qu'il avait.
     */
    val appareilSeul: ListesMelees by lazy {
        if (serveur == null && enAttendant == null) this else ListesMelees(appareil).preparer()
    }

    private val albumsParTitre by lazy {
        if (serveur == null) {
            seuls(appareil.albums)
        } else {
            meler(appareil.albums, { it.id }, serveur.albums, { it.album.id }).rangesPar { it.cleDeTitre() }
        }
    }

    private val albumsParArtiste by lazy {
        if (serveur == null) seuls(appareil.albumsByArtist) else albumsParTitre.rangesPar { it.cleDArtiste() }
    }

    private val artistesParNom by lazy {
        if (serveur == null) {
            seuls(appareil.artists)
        } else {
            // Un artiste sans aucun titre à lui (un compositeur, un producteur)
            // reste dans la copie, mais ne se montre pas (C3).
            meler(appareil.artists, { it.id }, serveur.artistes.filter { it.titres > 0 }, { it.artiste.id })
                .rangesPar { it.cleDeNom() }
        }
    }

    private val titresParTitre by lazy {
        if (serveur == null) {
            seuls(appareil.songs)
        } else {
            meler(appareil.songs, { it.id }, serveur.titres, { it.titre.id }).rangesPar { it.cleDuTitre() }
        }
    }

    private val titresParArtiste by lazy {
        if (serveur == null) seuls(appareil.songsByArtist) else titresParTitre.rangesPar { it.cleDArtisteDuTitre() }
    }

    /** Cette liste, avec ce que [enAttendant] montrait du serveur, s'il y a lieu. */
    private fun <A, S> Rangee<A, S>.avecLAttente(montree: (ListesMelees) -> Rangee<A, S>): Rangee<A, S> =
        enAttendant?.let { avecLeServeurDe(montree(it), sousTout = apresRelecture) } ?: this

    private val rangeesDAlbums by lazy {
        mapOf(
            SortOrder.Titre to Rangee(albumsParTitre),
            SortOrder.Artiste to Rangee(albumsParArtiste),
            SortOrder.Ajout to Rangee(albumsParTitre.parAjout { it.ajout() }),
        ).mapValues { (ordre, liste) -> liste.avecLAttente { it.albums(ordre) } }
    }

    private val rangeesDArtistes by lazy {
        mapOf(
            SortOrder.Nom to Rangee(artistesParNom),
            SortOrder.Pistes to Rangee(
                artistesParNom.sortedWith(
                    compareBy<ArtisteMele> { it.estInconnu() }.thenByDescending { it.nombreDeTitres() },
                ),
            ),
        ).mapValues { (ordre, liste) -> liste.avecLAttente { it.artistes(ordre) } }
    }

    private val rangeesDeTitres by lazy {
        mapOf(
            SortOrder.Titre to Rangee(titresParTitre),
            SortOrder.Artiste to Rangee(titresParArtiste),
            SortOrder.Ajout to Rangee(titresParTitre.parAjout { it.ajoutDuTitre() }),
        ).mapValues { (ordre, liste) -> liste.avecLAttente { it.titres(ordre) } }
    }

    /**
     * Les albums dans l'ordre [ordre] ; à défaut, par titre. Par ajout, les
     * plus récents d'abord, et ceux d'une même date gardent l'ordre des titres.
     */
    fun albums(ordre: SortOrder?): Rangee<Album, AlbumDeLaCopie> =
        rangeesDAlbums[ordre] ?: rangeesDAlbums.getValue(SortOrder.Titre)

    /**
     * Les artistes dans l'ordre [ordre] ; à défaut, par nom, qui départage
     * aussi ceux qui ont autant de titres. L'artiste inconnu reste en dernier,
     * quel que soit son nombre de titres : c'est l'absence d'un nom (U9).
     */
    fun artistes(ordre: SortOrder?): Rangee<Artist, ArtisteDeLaCopie> =
        rangeesDArtistes[ordre] ?: rangeesDArtistes.getValue(SortOrder.Nom)

    /** Les titres dans l'ordre [ordre], par les mêmes règles que les albums. */
    fun titres(ordre: SortOrder?): Rangee<Song, TitreDeLaCopie> =
        rangeesDeTitres[ordre] ?: rangeesDeTitres.getValue(SortOrder.Titre)

    /** Calcule toutes les listes, et se rend elle-même. À appeler hors du fil principal, avant de publier. */
    fun preparer(): ListesMelees = apply {
        val _ = rangeesDAlbums
        val _ = rangeesDArtistes
        val _ = rangeesDeTitres
        val _ = appareilSeul
    }
}

private typealias AlbumMele = ElementDeListe<Album, AlbumDeLaCopie>
private typealias ArtisteMele = ElementDeListe<Artist, ArtisteDeLaCopie>
private typealias TitreMele = ElementDeListe<Song, TitreDeLaCopie>

/** L'appareil seul, dans l'ordre que [Library] lui a déjà donné : la même règle, sans rien recalculer. */
private fun <A> seuls(elements: List<A>): List<ElementDeListe<A, Nothing>> =
    elements.map { ElementDeListe.DeLAppareil(it) }

/**
 * Les deux sources à la suite : l'appareil, puis le serveur, chacune par
 * identifiant. C'est le départage des égalités (U10), que garde [rangesPar],
 * dont le tri est stable.
 */
private fun <A, S> meler(
    appareil: List<A>,
    idDeLAppareil: (A) -> Long,
    serveur: List<S>,
    idDuServeur: (S) -> String,
): List<ElementDeListe<A, S>> =
    appareil.sortedBy(idDeLAppareil).map { ElementDeListe.DeLAppareil(it) } +
        serveur.sortedBy(idDuServeur).map { ElementDeListe.DuServeur(it) }

/** Les plus récents d'abord ; un ajout que le serveur ne dit pas en dernier (U9). */
private fun <T> List<T>.parAjout(ajout: (T) -> Long?): List<T> =
    sortedWith(compareBy(nullsLast(reverseOrder<Long>())) { ajout(it) })

private fun AlbumMele.cleDeTitre(): CleNom? = when (this) {
    is ElementDeListe.DeLAppareil -> element.title.takeUnless { element.isUnknown }
    is ElementDeListe.DuServeur -> element.album.title.knownAlbum()
}?.let(::CleNom)

private fun AlbumMele.cleDArtiste(): CleNom? = when (this) {
    is ElementDeListe.DeLAppareil -> element.artist
    is ElementDeListe.DuServeur -> element.album.artist
}.knownArtist()?.let(::CleNom)

private fun AlbumMele.ajout(): Long? = when (this) {
    is ElementDeListe.DeLAppareil -> element.addedAtMs
    is ElementDeListe.DuServeur -> element.ajouteLeMs
}

private fun ArtisteMele.nomConnu(): String? = when (this) {
    is ElementDeListe.DeLAppareil -> element.name.takeUnless { element.isUnknown }
    is ElementDeListe.DuServeur -> element.artiste.name.knownArtist()
}

private fun ArtisteMele.cleDeNom(): CleNom? = nomConnu()?.let(::CleNom)

private fun ArtisteMele.estInconnu(): Boolean = nomConnu() == null

private fun ArtisteMele.nombreDeTitres(): Int = when (this) {
    is ElementDeListe.DeLAppareil -> element.trackCount
    is ElementDeListe.DuServeur -> element.titres
}

private fun TitreMele.cleDuTitre(): CleFold = CleFold(
    when (this) {
        is ElementDeListe.DeLAppareil -> element.title
        is ElementDeListe.DuServeur -> element.titre.title
    },
)

private fun TitreMele.cleDArtisteDuTitre(): CleNom? = when (this) {
    is ElementDeListe.DeLAppareil -> element.artist
    is ElementDeListe.DuServeur -> element.titre.artist
}.knownArtist()?.let(::CleNom)

private fun TitreMele.ajoutDuTitre(): Long? = when (this) {
    is ElementDeListe.DeLAppareil -> element.addedAtMs
    is ElementDeListe.DuServeur -> element.titre.addedAtMs
}
