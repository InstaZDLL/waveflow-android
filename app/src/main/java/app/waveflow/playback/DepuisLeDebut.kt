package app.waveflow.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/**
 * La commande de session « Depuis le début » d'une piste reprise à son signet
 * (`docs/donnees-personnelles.md`, D29). Elle porte le numéro de la lecture
 * visée ([LectureEnCours]) : le service ne ramène la piste à 0:00 que si
 * cette lecture est encore en cours quand il l'exécute. Ici et non dans
 * `BrowseCallback.kt`, comme [PLAY_FROM_SEARCH].
 */
internal val DEPUIS_LE_DEBUT = SessionCommand("app.waveflow.DEPUIS_LE_DEBUT", Bundle.EMPTY)

private const val LECTURE_VISEE = "app.waveflow.LECTURE_VISEE"

/** Les arguments de [DEPUIS_LE_DEBUT] pour la lecture [lecture]. */
internal fun argumentsDepuisLeDebut(lecture: Long): Bundle = Bundle().apply { putLong(LECTURE_VISEE, lecture) }

/** La lecture que vise une commande [DEPUIS_LE_DEBUT], ou `null` si elle n'en porte pas. */
internal fun lectureVisee(arguments: Bundle): Long? =
    arguments.takeIf { it.containsKey(LECTURE_VISEE) }?.getLong(LECTURE_VISEE)
