package app.waveflow.suggestion

import android.net.Uri
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.model.orUnknownArtist

/**
 * La piste qu'une suggestion propose : un fichier de l'appareil, ou une piste du
 * serveur de la session (S8 de `docs/suggestion-du-jour.md`).
 */
sealed interface PisteSuggeree {
    val titre: String

    /** L'artiste tel que la bande l'écrit, « Artiste inconnu » s'il manque. */
    val artisteAffiche: String
    val album: String?
    val pochette: Uri?

    /**
     * Ce que la piste met dans le choix des tournures (S15) : l'identifiant
     * MediaStore pour l'appareil. Pour le serveur, dont les identifiants sont
     * des chaînes, l'empreinte `String.hashCode`, que Java fixe : la même d'un
     * lancement à l'autre, et donc les mêmes mots toute la journée.
     */
    val cle: Long
}

/** Ce qu'une épinglée garde de sa piste, pour la retrouver (S9 et S23). */
sealed interface PisteEpinglee

/** Un fichier de l'appareil. */
data class PisteDeLAppareil(val song: Song) : PisteSuggeree {
    override val titre: String get() = song.title
    override val artisteAffiche: String get() = song.displayArtist
    override val album: String? get() = song.album
    override val pochette: Uri? get() = song.artworkUri
    override val cle: Long get() = song.id
}

/** Une piste de l'appareil épinglée : son identifiant, relu dans la bibliothèque (S9). */
data class IdDeLAppareil(val songId: Long) : PisteEpinglee

/**
 * Une piste du serveur, sous la clé du compte [serveur] qui l'a tirée
 * ([SourceDuServeur.serveur]). Épinglée, elle est gardée entière : la bande se
 * redessine sans réseau (S23).
 */
data class PisteDuServeur(val serveur: String, val song: RemoteSong) : PisteSuggeree, PisteEpinglee {
    override val titre: String get() = song.title
    override val artisteAffiche: String get() = song.artist.orUnknownArtist()
    override val album: String? get() = song.album
    override val pochette: Uri? get() = song.artworkUri
    override val cle: Long get() = song.id.hashCode().toLong()

    /** La piste avec la clé de son compte, sous laquelle on la vérifie et la retire (S23). */
    val identite: Identite get() = Identite(serveur, song.id)

    /** Une piste du serveur, par la clé de son compte et son identifiant chez lui. */
    data class Identite(val serveur: String, val id: String)
}
