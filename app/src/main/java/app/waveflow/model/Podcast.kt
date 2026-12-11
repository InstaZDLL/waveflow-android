package app.waveflow.model

import android.net.Uri

/*
 * Les podcasts du serveur (`docs/podcasts.md`). Une liste par instance : un
 * administrateur s'abonne, et tous les comptes lisent et jouent ce qui est
 * téléchargé sur le serveur.
 */

/**
 * Ce que la vue des podcasts montre d'un serveur.
 *
 * @property active la fonction est allumée sur le serveur (P3). Éteinte, ce
 *   qui a été gardé reste lisible.
 * @property gestion ce compte peut s'abonner, actualiser, télécharger et se
 *   désabonner (P11).
 */
data class PodcastsDuServeur(
    val active: Boolean,
    val gestion: Boolean,
    val abonnements: List<PodcastChannel>,
)

/**
 * Un abonnement.
 *
 * @property artworkUri sa pochette, que le serveur a téléchargée ; nulle sans
 *   image (P4).
 * @property enErreur la dernière lecture de son flux a échoué.
 */
data class PodcastChannel(
    val id: String,
    val title: String,
    val description: String?,
    val artworkUri: Uri?,
    val enErreur: Boolean,
    val episodeCount: Int,
)

/** Un abonnement et ses épisodes, du plus récent au plus ancien (P1). */
data class PodcastChannelDetail(
    val abonnement: PodcastChannel,
    val episodes: List<PodcastEpisode>,
)

/** Où en est un épisode sur le serveur (P4). */
enum class EtatDEpisode {
    /** Pas encore téléchargé (`new`), ou son fichier a été supprimé (`deleted`). */
    Absent,

    /** Le serveur le télécharge (`downloading`). */
    EnTelechargement,

    /** Téléchargé : il se joue (`completed`). */
    Pret,

    /** Le téléchargement a échoué (`error`). */
    EnEchec,
    ;

    companion object {
        /** L'état que dit [status] ; un état inconnu se lit comme un épisode absent. */
        fun de(status: String): EtatDEpisode = when (status) {
            "downloading" -> EnTelechargement
            "completed" -> Pret
            "error" -> EnEchec
            else -> Absent
        }
    }
}

/**
 * Un épisode, et la position de ce compte dans lui.
 *
 * @property durationMs celle que le flux annonce ; nulle s'il n'en dit rien.
 * @property positionMs où ce compte s'est arrêté, d'après son signet ; nulle
 *   sans signet (P10).
 * @property artworkUri la pochette de son abonnement (P4).
 */
data class PodcastEpisode(
    val id: String,
    val channelId: String,
    val channelTitle: String,
    val title: String,
    val publishedAtMs: Long?,
    val durationMs: Long?,
    val etat: EtatDEpisode,
    val positionMs: Long?,
    val artworkUri: Uri?,
) {
    /** Seul un épisode téléchargé sur le serveur se joue (P4). */
    val jouable: Boolean get() = etat == EtatDEpisode.Pret
}
