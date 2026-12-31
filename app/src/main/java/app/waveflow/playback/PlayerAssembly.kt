package app.waveflow.playback

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.waveflow.playback.audio.ChaineAudio
import app.waveflow.playback.audio.RenderersAvecTraitements
import kotlin.random.Random

/**
 * Le lecteur que tient [PlaybackService], de l'ExoPlayer à l'enveloppe.
 *
 * Sorti du service pour que les tests éprouvent **le même assemblage** face à un
 * `MockWebServer`, sans session serveur : ce qui se décide ici — la politique
 * de relance, l'enveloppe, le repli — ne dépend pas de la provenance des URL.
 *
 * @param dataSourceFactory la chaîne de lecture, cache et résolveur compris.
 * @param liaisonNonFacturee voir [TranscodeRefusalFallback].
 * @param annoncerRepli voir [TranscodeRefusalFallback].
 * @param hasard la source de la gigue des relances, voir [TranscodeRefusalPolicy].
 * @param horsLigne ce que le téléphone garde, pour se passer du serveur.
 */
@Suppress("LongParameterList") // Ce que la chaîne tient du service, dit pièce par pièce.
internal fun assemblerLeLecteur(
    context: Context,
    dataSourceFactory: DataSource.Factory,
    liaisonNonFacturee: () -> Boolean,
    annoncerRepli: () -> Unit,
    hasard: Random = Random.Default,
    horsLigne: RessourcesHorsLigne = RessourcesHorsLigne(),
): TranscodeSeekingPlayer =
    assemblerLaLecture(context, dataSourceFactory, liaisonNonFacturee, annoncerRepli, hasard, horsLigne).lecteur

/**
 * Ce que tient [PlaybackService] : le lecteur, et de quoi réécrire les pistes à
 * venir quand le réseau change.
 *
 * Les deux sortent d'ici parce que [PistesAVenir] a besoin de l'ExoPlayer, que
 * l'enveloppe ne rend pas, pour l'ordre aléatoire.
 */
internal class LectureAssemblee(
    val lecteur: TranscodeSeekingPlayer,
    val pistesAVenir: PistesAVenir,
    val chaineAudio: ChaineAudio,
    /** Le moteur sous l'enveloppe, pour observer l'ordre réel de ses événements. */
    @get:VisibleForTesting internal val exoPlayer: ExoPlayer,
)

/** [assemblerLeLecteur], avec la réécriture des pistes à venir branchée sur le même ExoPlayer. */
@Suppress("LongParameterList") // Ce que la chaîne tient du service, dit pièce par pièce.
internal fun assemblerLaLecture(
    context: Context,
    dataSourceFactory: DataSource.Factory,
    liaisonNonFacturee: () -> Boolean,
    annoncerRepli: () -> Unit,
    hasard: Random = Random.Default,
    horsLigne: RessourcesHorsLigne = RessourcesHorsLigne(),
): LectureAssemblee {
    // Le ReplayGain et l'égaliseur, dans la sortie audio : tout ce que Media3
    // décode y passe, piste locale ou flux du serveur. Voir
    // `docs/audio-avance.md`, C1.
    val chaineAudio = ChaineAudio()
    val politique = TranscodeRefusalPolicy(hasard)
    val exoPlayer = ExoPlayer.Builder(context, RenderersAvecTraitements(context, chaineAudio))
        .setMediaSourceFactory(
            // Une station charge tout par sa propre source, hors de la chaîne
            // des pistes du serveur (`docs/radios.md`, D6 et D24).
            SourcesParElement(
                radios = DefaultMediaSourceFactory(fluxDesRadios()),
                autres = DefaultMediaSourceFactory(dataSourceFactory),
            )
                // Un transcodage refusé se retente quand le serveur le dit, et
                // pas avant. Voir `docs/deplacement-dans-un-transcodage.md`, R17.
                .setLoadErrorHandlingPolicy(politique),
        )
        // Route audio "musique" + gestion du focus audio (pause si un appel
        // arrive, etc.).
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        // Met en pause quand le casque est débranché.
        .setHandleAudioBecomingNoisy(true)
        .build()

    // Tout ce qui suit parle à l'enveloppe, jamais à l'ExoPlayer : dans un
    // morceau transcodé relancé à 2:13, lui compte depuis zéro, et la
    // notification, la voiture, l'historique ou la boucle A-B s'y
    // tromperaient. Voir R1.
    val enveloppe = TranscodeSeekingPlayer(exoPlayer)

    // Sur l'ExoPlayer, et non sur l'enveloppe : l'erreur doit être réparée
    // avant que l'enveloppe ne la relise et ne l'annonce à la session (R23).
    exoPlayer.addListener(TranscodeRefusalFallback(enveloppe, liaisonNonFacturee, annoncerRepli))
    // Au même titre : une coupure se reprend avant que la session ne la voie
    // (R27).
    exoPlayer.addListener(TranscodeCutRecovery(enveloppe))
    // Une radio reprise après une pause revient au direct (D14 de
    // `docs/radios.md`).
    exoPlayer.addListener(RetourAuDirect(exoPlayer))
    // Un direct HLS laissé filer repart près du direct, avant que la session
    // ne voie l'erreur (D24).
    exoPlayer.addListener(RattrapageDuDirect(exoPlayer))
    // Une radio ne se répète pas ; la répétition revient avec la piste
    // suivante (D12 de `docs/radios.md`).
    exoPlayer.addListener(RepetitionHorsDuDirect(exoPlayer))
    // Une copie gardée illisible repasse au serveur, et l'inverse ; puis, sans
    // réseau, la file passe ce qui ne se joue pas. En dernier : ils ne prennent
    // que l'erreur que les autres ont laissée (HO25 et HO28 de
    // `docs/hors-ligne.md`).
    exoPlayer.addListener(SecoursDesCopies(exoPlayer, enveloppe, horsLigne))
    exoPlayer.addListener(SautHorsLigne(exoPlayer, enveloppe, horsLigne))
    // Le compte des coupures d'une radio appartient à une lecture (D15).
    exoPlayer.addListener(politique.lectures)
    // L'écoute d'un disque en entier, pour le mode Automatique (G7).
    chaineAudio.suivreLEcoute(exoPlayer)

    return LectureAssemblee(enveloppe, PistesAVenir(exoPlayer, enveloppe), chaineAudio, exoPlayer)
}
