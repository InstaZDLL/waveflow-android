package app.waveflow.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import app.waveflow.model.Library
import app.waveflow.model.Playlist
import app.waveflow.model.PlaylistEntry
import app.waveflow.model.RadioStation
import app.waveflow.model.Song
import app.waveflow.model.VoiceRequest
import app.waveflow.model.knownAlbum
import app.waveflow.model.knownArtist
import app.waveflow.model.voiceSearch

/**
 * Ce qu'un hôte extérieur — Android Auto, Assistant — voit de la bibliothèque.
 *
 * L'arbre sert la bibliothèque de l'appareil. Le catalogue du serveur en est
 * absent à dessein : il se demande par le réseau, page par page, et une
 * branche qui met deux secondes à répondre ou qui se vide hors couverture est
 * pire, au volant, qu'une branche qui n'existe pas. Le local, lui, est déjà en
 * mémoire quand la question arrive.
 *
 * Seules les radios du compte font exception (`docs/radios.md`, D19 à D23) :
 * elles n'existent que sur le serveur. L'arbre en donne la section, les
 * feuilles et le nœud d'erreur ; leur lecture, qui passe par le réseau, est
 * celle de [BrowseCallback].
 *
 * Les identifiants de navigation portent le préfixe [BROWSE_PREFIX], que rien
 * d'autre n'emploie. Celui d'une piste dit aussi sous quel nœud elle est
 * montrée (F1 de `docs/android-auto.md`) : le nœud, puis le `mediaId` que
 * [toMediaItem] lui donne. L'hôte ne renvoie que cet identifiant quand on la
 * touche, et la même piste se montre sous plusieurs nœuds.
 *
 * Chaque nœud dit à l'hôte comment montrer ses enfants (#111) : les albums et
 * les artistes, qu'on reconnaît à leur pochette, en grille ; les playlists et
 * toutes les pistes, qu'on lit à leur titre, en liste. Ce ne sont que des
 * indications : un hôte qui ne les connaît pas montre tout en liste, comme
 * avant. La racine pose la liste par défaut, voir [ROOT_CONTENT_STYLE].
 */
class BrowseTree(private val snapshot: () -> BrowseSnapshot) {

    /**
     * La racine, seule réponse possible tant que la bibliothèque n'est pas lue.
     *
     * Android Auto la demande avant tout le reste et n'attend pas : rendre ici
     * un nœud vide au motif que le chargement n'est pas fini afficherait une
     * voiture sans musique jusqu'au prochain balayage.
     */
    fun root(): MediaItem = browsableNode(ROOT_ID, "Bibliothèque", childrenStyle = ROOT_CONTENT_STYLE)

    /**
     * Les enfants de [parentId], ou une liste vide si le nœud n'existe pas.
     *
     * Une liste vide est aussi ce que rend un nœud réel mais sans contenu — un
     * album dont les fichiers ont disparu, par exemple. L'hôte ne distingue pas
     * les deux, et n'a pas à le faire : dans les deux cas il n'y a rien à
     * montrer.
     */
    fun children(parentId: String): List<MediaItem> {
        val state = snapshot()

        state.songsUnder(parentId)?.let { songs -> return songs.map { it.toBrowsableLeaf("$parentId/${it.mediaId}") } }

        return when (parentId) {
            ROOT_ID -> rootSections(state)
            ALBUMS_ID -> state.library.albums.map(::albumNode)
            ARTISTS_ID -> state.library.artists.map(::artistNode)
            PLAYLISTS_ID -> state.playlists.map(::playlistNode)
            else -> emptyList()
        }
    }

    /** Le nœud ou la feuille que désigne [mediaId], `null` s'il n'existe pas. */
    fun item(mediaId: String): MediaItem? {
        if (mediaId == ROOT_ID) return root()
        // En tout temps, et non seulement quand la racine la montre : un hôte
        // qui se réabonne au démarrage, avant que la session ne soit relue,
        // serait refusé. Sans compte, elle dit pourquoi (D20).
        if (mediaId == RADIOS_ID) return radiosNode()

        val state = snapshot()
        return rootSections(state).firstOrNull { it.mediaId == mediaId }
            ?: state.library.albums.firstOrNull { albumId(it.id) == mediaId }?.let(::albumNode)
            ?: state.library.artists.firstOrNull { artistId(it.id) == mediaId }?.let(::artistNode)
            ?: state.playlists.firstOrNull { playlistId(it.id) == mediaId }?.let(::playlistNode)
            ?: state.songOf(mediaId)?.toBrowsableLeaf(mediaId)
    }

    /**
     * Ce qu'il faut mettre dans le lecteur quand l'hôte demande [mediaId].
     *
     * Les [MediaItem] rendus par [children] n'ont **pas** d'URI : l'hôte les
     * affiche, il ne les ouvre pas. C'est ici que la piste retrouve la sienne,
     * par [toMediaItem] — le même chemin que l'application elle-même, donc les
     * mêmes clés de cache et le même résolveur.
     *
     * Un nœud est jouable comme ses feuilles : demander un album, c'est
     * demander ses pistes dans l'ordre. Une feuille, elle, rend sa seule piste,
     * quel que soit son nœud : c'est ce qu'on ajoute à la file (F4). La file
     * que pose un appui est celle de [appuiSur].
     */
    fun resolve(mediaId: String): List<MediaItem> {
        val state = snapshot()

        state.songOf(mediaId)?.let { return listOf(it.toMediaItem()) }

        // Les morceaux du nœud, pas les feuilles que [children] en tirerait :
        // repasser par elles construirait un [MediaItem] par piste pour le
        // jeter aussitôt, et il faudrait ensuite retrouver chaque morceau à
        // partir de son identifiant. Cet appel est synchrone — Media3 attend
        // la file avant de rendre la main à l'hôte.
        return state.songsUnder(mediaId).orEmpty().map { it.toMediaItem() }
    }

    /**
     * Ce que fait un appui sur [mediaId] : poser la file de son nœud à partir
     * de la piste touchée (F2), s'en tenir à l'élément, ou rien (F3).
     *
     * Le nœud se juge à son existence, et non à ce qu'il contient : une
     * playlist vidée depuis l'affichage est encore là.
     */
    fun appuiSur(mediaId: String): Appui {
        val songId = songIdOf(mediaId)
        if (songId == null || !mediaId.startsWith(BROWSE_PREFIX)) return Appui.ElementSeul

        val state = snapshot()
        val noeud = mediaId.substringBeforeLast('/')
        if (!state.contientLeNoeud(noeud)) return Appui.NoeudDisparu

        val songs = state.songsUnder(noeud).orEmpty()
        val rang = songs.indexOfFirst { it.id == songId }
        return if (rang < 0) Appui.ElementSeul else Appui.FileDuNoeud(songs.map { it.toMediaItem() }, rang)
    }

    /**
     * Ce qu'il faut mettre dans le lecteur pour une demande vocale : les
     * pistes que [voiceSearch] retient, jouables comme celles de [resolve].
     *
     * Une liste vide si rien ne correspond — à l'appelant de ne pas vider le
     * lecteur pour autant (R9 de `docs/recherche-vocale.md`).
     */
    fun search(request: VoiceRequest): List<MediaItem> =
        snapshot().library.voiceSearch(request).map { it.toMediaItem() }

    /** La bibliothèque de l'instantané, pour une demande vocale qui lit aussi les stations (R14). */
    fun library(): Library = snapshot().library

    /** Le compte ouvert de l'instantané, `null` sans compte (D19). */
    fun compte(): String? = snapshot().compte

    /**
     * Une station telle que l'hôte la liste (D20) : jouable, sans URI, comme
     * une piste de l'arbre. Elle porte le `mediaId` de l'élément jouable,
     * `radio:<id>`, par lequel la session la retrouve.
     */
    fun stationLeaf(station: RadioStation): MediaItem = MediaItem.Builder()
        .setMediaId(station.mediaId)
        .setMediaMetadata(station.toMediaItem().mediaMetadata)
        .build()

    /**
     * Ce que la section des radios montre quand elle ne peut rien lister
     * (D20) : un nœud ni navigable ni jouable, qui dit pourquoi.
     */
    fun radiosEnEchec(raison: RadiosDuServeur.Raison): MediaItem {
        val (titre, detail) = when (raison) {
            RadiosDuServeur.Raison.AucunCompte ->
                "Aucun compte ouvert" to
                    "Connectez-vous à votre serveur depuis le téléphone."
            RadiosDuServeur.Raison.SessionExpiree -> "Session expirée. Reconnectez-vous." to null
            RadiosDuServeur.Raison.Injoignable -> "Serveur injoignable." to null
            RadiosDuServeur.Raison.Refus -> "Le serveur n'a pas pu répondre." to null
        }
        return MediaItem.Builder()
            .setMediaId(RADIOS_EN_ECHEC_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(titre)
                    .setSubtitle(detail)
                    .setIsBrowsable(false)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MIXED)
                    .build(),
            )
            .build()
    }

    private fun rootSections(state: BrowseSnapshot): List<MediaItem> = buildList {
        add(browsableNode(ALBUMS_ID, "Albums", childrenStyle = GRILLE_DE_POCHETTES))
        add(browsableNode(ARTISTS_ID, "Artistes", childrenStyle = GRILLE_DE_POCHETTES))
        // Une section de playlists vide n'apprend rien et occupe une place que
        // la voiture n'a pas. Une playlist n'a pas de pochette à elle : en liste.
        if (state.playlists.isNotEmpty()) {
            add(browsableNode(PLAYLISTS_ID, "Playlists", childrenStyle = LISTE_DE_NOEUDS))
        }
        // D19 : les radios du compte, tant qu'il y en a un. Avant « Toutes les
        // pistes », dernier de la racine : au-delà de la limite de l'hôte,
        // c'est lui qui en pâtit (D21).
        if (state.compte != null) add(radiosNode())
        add(browsableNode(SONGS_ID, "Toutes les pistes", childrenStyle = LISTE_DE_PISTES))
    }

    private fun radiosNode(): MediaItem = browsableNode(RADIOS_ID, "Radios", childrenStyle = LISTE_DE_PISTES)

    private fun albumNode(album: app.waveflow.model.Album): MediaItem = browsableNode(
        mediaId = albumId(album.id),
        title = album.title,
        childrenStyle = LISTE_DE_PISTES,
        mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
    ) {
        setSubtitle(album.displayArtist)
        setArtworkUri(album.artworkUri)
    }

    private fun artistNode(artist: app.waveflow.model.Artist): MediaItem = browsableNode(
        mediaId = artistId(artist.id),
        title = artist.name,
        childrenStyle = LISTE_DE_PISTES,
        mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
    ) {
        setArtworkUri(artist.artworkUri)
    }

    private fun playlistNode(playlist: Playlist): MediaItem = browsableNode(
        mediaId = playlistId(playlist.id),
        title = playlist.name,
        childrenStyle = LISTE_DE_PISTES,
        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
    )

    /**
     * Un nœud navigable. [details] ajoute ce que seuls certains nœuds ont : le
     * sous-titre d'un album, la pochette d'un album ou d'un artiste.
     */
    private fun browsableNode(
        mediaId: String,
        title: String,
        childrenStyle: ContentStyle,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        details: MediaMetadata.Builder.() -> Unit = {},
    ): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .apply(details)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .setExtras(childrenStyle.toExtras())
                .build(),
        )
        .build()

    /**
     * Une piste telle que l'hôte la liste : sans URI, sous l'identifiant
     * [feuilleId] par lequel [resolve] et [appuiSur] la retrouvent quand
     * l'hôte la redemande pour la lire.
     */
    private fun Song.toBrowsableLeaf(feuilleId: String): MediaItem = MediaItem.Builder()
        .setMediaId(feuilleId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist.knownArtist())
                .setAlbumTitle(album.knownAlbum())
                .setArtworkUri(artworkUri)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build(),
        )
        .build()

    /**
     * Les morceaux que contient ce nœud, `null` s'il n'en contient pas.
     *
     * `null` et liste vide se distinguent : le premier dit « ce n'est pas un
     * nœud de pistes » — la racine, la section des albums — le second « ce nœud
     * en contient zéro ». [resolve] s'appuie sur cette différence, faute de quoi
     * demander la section Albums mettrait toute la bibliothèque dans le lecteur.
     */
    private fun BrowseSnapshot.songsUnder(parentId: String): List<Song>? = when {
        parentId == SONGS_ID -> library.songs
        parentId.startsWith(ALBUM_PREFIX) -> songsOfAlbum(parentId.idAfter(ALBUM_PREFIX))
        parentId.startsWith(ARTIST_PREFIX) -> songsOfArtist(parentId.idAfter(ARTIST_PREFIX))
        parentId.startsWith(PLAYLIST_PREFIX) -> songsOfPlaylist(parentId.idAfter(PLAYLIST_PREFIX))
        else -> null
    }

    /** Vrai si ce nœud de pistes existe, même vide. */
    private fun BrowseSnapshot.contientLeNoeud(noeud: String): Boolean = when {
        noeud == SONGS_ID -> true
        noeud.startsWith(ALBUM_PREFIX) -> library.albums.any { albumId(it.id) == noeud }
        noeud.startsWith(ARTIST_PREFIX) -> library.artists.any { artistId(it.id) == noeud }
        noeud.startsWith(PLAYLIST_PREFIX) -> playlists.any { playlistId(it.id) == noeud }
        else -> false
    }

    private fun BrowseSnapshot.songsOfAlbum(id: Long?): List<Song> =
        id?.let(library::songsOfAlbum).orEmpty()

    private fun BrowseSnapshot.songsOfArtist(id: Long?): List<Song> =
        id?.let(library::songsOfArtist).orEmpty()

    /**
     * Les pistes d'une playlist, dans l'ordre voulu.
     *
     * Une entrée dont le fichier a disparu de l'appareil est ignorée : la
     * playlist garde la mémoire d'un morceau que le MediaStore ne connaît plus.
     */
    private fun BrowseSnapshot.songsOfPlaylist(id: Long?): List<Song> = playlistEntries
        .filter { it.playlistId == id }
        .sortedBy(PlaylistEntry::position)
        .mapNotNull { library.songsById[it.songId] }

    /**
     * Le morceau que désigne ce `mediaId`, `null` si c'est autre chose : celui
     * d'une feuille, avec son nœud, ou celui d'une piste seule.
     *
     * Par l'index de la bibliothèque : l'hôte peut demander la résolution d'une
     * section entière, et un balayage par identifiant y coûterait un parcours
     * complet par piste.
     */
    private fun BrowseSnapshot.songOf(mediaId: String): Song? =
        songIdOf(mediaId)?.let { library.songsById[it] }

    /** L'identifiant MediaStore que porte ce `mediaId`, avec ou sans nœud devant. */
    private fun songIdOf(mediaId: String): Long? = localSongIdOf(
        if (mediaId.startsWith(BROWSE_PREFIX)) mediaId.substringAfterLast('/') else mediaId,
    )

    private fun String.idAfter(prefix: String): Long? = removePrefix(prefix).toLongOrNull()

    private fun albumId(id: Long) = "$ALBUM_PREFIX$id"

    private fun artistId(id: Long) = "$ARTIST_PREFIX$id"

    private fun playlistId(id: Long) = "$PLAYLIST_PREFIX$id"

    companion object {
        /**
         * Préfixe de tout ce que l'arbre nomme : ses nœuds, et ses feuilles qui
         * portent leur nœud.
         *
         * Distinct de ceux des pistes d'une file (`local:`, `remote:`), pour
         * qu'un identifiant de l'arbre n'y soit jamais pris pour une piste.
         */
        const val BROWSE_PREFIX = "browse:"

        const val ROOT_ID = "${BROWSE_PREFIX}root"

        private const val ALBUMS_ID = "${BROWSE_PREFIX}albums"
        private const val ARTISTS_ID = "${BROWSE_PREFIX}artists"
        private const val PLAYLISTS_ID = "${BROWSE_PREFIX}playlists"
        private const val SONGS_ID = "${BROWSE_PREFIX}songs"

        /** La section des radios du compte (D19). */
        const val RADIOS_ID = "${BROWSE_PREFIX}radios"

        /** Le nœud qui dit pourquoi la section des radios ne liste rien (D20). */
        const val RADIOS_EN_ECHEC_ID = "${BROWSE_PREFIX}radios/echec"

        private const val ALBUM_PREFIX = "${BROWSE_PREFIX}album/"
        private const val ARTIST_PREFIX = "${BROWSE_PREFIX}artist/"
        private const val PLAYLIST_PREFIX = "${BROWSE_PREFIX}playlist/"

        /**
         * Le style par défaut de tout l'arbre : la liste, pour les nœuds comme
         * pour les pistes. La racine le porte, et [BrowseCallback] le joint aux
         * extras de la racine, seul endroit où l'ancien protocole d'Android
         * Auto le lit : il n'y voit pas les métadonnées de la racine.
         */
        val ROOT_CONTENT_STYLE = ContentStyle(
            browsable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            playable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        )

        /** Les albums et les artistes : leurs enfants navigables en grille. */
        private val GRILLE_DE_POCHETTES = ContentStyle(browsable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)

        /** Les playlists : leurs enfants navigables en liste. */
        private val LISTE_DE_NOEUDS = ContentStyle(browsable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)

        /** Un nœud de pistes : ses pistes en liste, lues à leur titre. */
        private val LISTE_DE_PISTES = ContentStyle(playable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
    }
}

/**
 * Comment un nœud demande à l'hôte de montrer ses enfants : les navigables
 * ([browsable]) et les jouables ([playable]), chacun par une valeur
 * `EXTRAS_VALUE_CONTENT_STYLE_*` de [MediaConstants]. `null` laisse le choix à
 * l'hôte, ou au style hérité d'un parent.
 */
data class ContentStyle(val browsable: Int? = null, val playable: Int? = null) {

    /** Les extras qui portent ce style, dans les clés que lit Android Auto. */
    fun toExtras(): Bundle = Bundle().apply {
        browsable?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, it) }
        playable?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, it) }
    }
}

/** Ce que fait un appui dans l'arbre : voir [BrowseTree.appuiSur]. */
sealed interface Appui {

    /** Les pistes jouables du nœud, et le [rang] de celle par où commencer. */
    class FileDuNoeud(val pistes: List<MediaItem>, val rang: Int) : Appui

    /**
     * L'élément désigné et rien d'autre, tel que [BrowseTree.resolve] le rend :
     * ce n'est pas une feuille, ou la piste a quitté son nœud.
     */
    data object ElementSeul : Appui

    /** Une feuille dont le nœud n'existe plus : l'appui ne change rien (F3). */
    data object NoeudDisparu : Appui
}

/**
 * L'état de la bibliothèque à l'instant où l'hôte pose sa question.
 *
 * Un instantané plutôt que des flux : [BrowseTree] répond de façon synchrone, et
 * la question vient d'un processus extérieur qui n'attendra pas.
 */
data class BrowseSnapshot(
    val library: Library = Library(),
    val playlists: List<Playlist> = emptyList(),
    val playlistEntries: List<PlaylistEntry> = emptyList(),
    /** La clé du compte ouvert, `null` sans compte : la section des radios en dépend (D19). */
    val compte: String? = null,
)
