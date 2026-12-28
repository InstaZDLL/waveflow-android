package app.waveflow.model

import android.net.Uri

/**
 * Un album, tel que déduit des morceaux de la bibliothèque.
 *
 * @property id identifiant MediaStore de l'album.
 * @property artist l'artiste qui nomme l'album : son artiste d'album, sinon
 *   l'artiste commun à ses pistes, sinon [VARIOUS_ARTISTS] ; `null` quand
 *   aucune piste n'a d'artiste. Voir `albumArtistOf`.
 * @property trackCount nombre de morceaux présents sur l'appareil, pas le
 *   nombre de pistes de l'album original.
 * @property isUnknown aucun titre d'album n'est tagué : [title] n'est qu'un
 *   libellé, et l'album se range après tous ceux qui en ont un.
 */
data class Album(
    val id: Long,
    val title: String,
    val artist: String?,
    val artworkUri: Uri?,
    val trackCount: Int,
    val durationMs: Long,
    /**
     * La plus récente des dates d'ajout de ses pistes.
     *
     * La plus récente et non la plus ancienne : ce que l'accueil appelle un
     * ajout récent, c'est ce que l'utilisateur vient de mettre sur son
     * appareil. Un album copié d'un coup a de toute façon des dates voisines ;
     * un vieil album qu'on complète remonte, ce qui est encore ce qu'on
     * attend d'une liste des derniers arrivés.
     */
    val addedAtMs: Long = 0L,
    val isUnknown: Boolean = false,
) {
    val displayArtist: String
        get() = artist.orUnknownArtist()
}
