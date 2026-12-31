package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import app.waveflow.model.AppPreferences
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamRendering
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/**
 * Fait prendre aux pistes pas encore commencées le rendu d'un nouveau réseau, ou
 * leur copie gardée quand elle finit d'arriver.
 *
 * Les règles sont dans `docs/qualite-automatique.md` ; les renvois Q5 à Q9
 * ci-dessous y pointent, et HO25 à `docs/hors-ligne.md`.
 *
 * Les pistes se lisent et se remplacent **par l'enveloppe**, qui leur garde une
 * identité logique à travers ses propres relances (R5 de
 * `docs/deplacement-dans-un-transcodage.md`) : c'est elle qui dit qu'une piste a
 * déjà été jouée. L'ExoPlayer ne sert qu'à l'ordre aléatoire, que le [Player]
 * ne sait ni lire ni poser.
 *
 * Tout se passe sur la boucle de l'application, celle du lecteur.
 *
 * @param margeEnchainementMs voir [suivanteDejaLue].
 */
internal class PistesAVenir(
    private val exoPlayer: ExoPlayer,
    private val enveloppe: Player,
    private val margeEnchainementMs: Long = MARGE_ENCHAINEMENT_MS,
) {

    /**
     * L'identité logique des pistes qui ont été la courante depuis leur entrée
     * dans la file (Q7), ou la suivante protégée d'une réécriture (Q8). Une
     * piste retirée de la file en sort à la réécriture suivante.
     */
    private val commencees = HashSet<Any>()

    init {
        noterLaCourante()
        enveloppe.addListener(
            object : Player.Listener {
                // `onEvents` et non `onMediaItemTransition` : une file posée
                // d'un bloc rend courante sa première piste sans transition
                // annoncée à tous les coups, et le moindre changement d'état
                // suffit à relire laquelle joue.
                override fun onEvents(player: Player, events: Player.Events) = noterLaCourante()
            },
        )
    }

    /**
     * Pose [rendu] sur chaque piste distante pas encore commencée.
     *
     * La courante n'est jamais touchée (Q6), ni la suivante quand le lecteur
     * peut déjà la lire pour l'enchaîner (Q8) — protégée une fois, elle est
     * tenue pour commencée et le reste. Une piste qui porte déjà le rendu
     * est laissée telle quelle : simple économie, l'ExoPlayer mettant de
     * lui-même à jour sur place un élément identique — **sans effet
     * observable**, donc non éprouvée.
     *
     * L'ordre aléatoire ne bouge à aucune étape des remplacements, et revient
     * tel quel après (Q9).
     *
     * Une piste qui joue sa copie gardée la garde : [withRendering] la rend
     * telle quelle (HO25).
     */
    fun reecrire(rendu: StreamRendering) = remplacerLesAVenir { it.withRendering(rendu) }

    /**
     * Accorde aux [copies] les pistes distantes pas encore commencées, sous les
     * mêmes gardes que [reecrire] : une copie qui vient de finir se jouera, et
     * une piste dont la copie est partie revient au serveur, dans ce [rendu]
     * (HO25). Les pistes d'un autre compte ne changent pas.
     *
     * Quand aucune d'elles n'est à changer, la suivante ne se protège pas : les copies se
     * disent aussi quand elles n'apprennent rien à cette file, et la figer la
     * priverait de la sienne.
     */
    fun marquer(copies: CopiesGardees, rendu: StreamRendering) {
        noterLaCourante()
        val timeline = enveloppe.currentTimeline
        val aChanger = (0 until timeline.windowCount).map { timeline.getWindow(it, Timeline.Window()) }
            .any { it.uid !in commencees && it.mediaItem.marquee(copies, rendu) !== it.mediaItem }
        if (aChanger) remplacerLesAVenir { it.marquee(copies, rendu) }
    }

    private fun MediaItem.marquee(copies: CopiesGardees, rendu: StreamRendering): MediaItem {
        val uri = localConfiguration?.uri
        val piste = uri?.let(::trackIdOfRemoteUri)
        val cle = copies.cles[piste]
        return when {
            uri == null || piste == null || compteOfRemoteUri(uri) != copies.compte -> this
            copieOfRemoteUri(uri) == cle -> this
            cle != null -> depuisLaCopie(copies.compte, cle)
            else -> depuisLeServeur(copies.compte, rendu)
        }
    }

    private fun remplacerLesAVenir(change: (MediaItem) -> MediaItem) {
        noterLaCourante()
        val timeline = enveloppe.currentTimeline
        if (timeline.isEmpty) return
        val courante = enveloppe.currentMediaItemIndex
        val protegee = suivanteDejaLue(timeline, courante)
        if (protegee != C.INDEX_UNSET) commencees += timeline.getWindow(protegee, Timeline.Window()).uid

        val fenetre = Timeline.Window()
        val presentes = HashSet<Any>()
        val aReecrire = ArrayList<Pair<Int, MediaItem>>()
        for (index in 0 until timeline.windowCount) {
            timeline.getWindow(index, fenetre)
            presentes += fenetre.uid
            if (index == courante || fenetre.uid in commencees) continue
            val item = fenetre.mediaItem
            val reecrite = change(item)
            if (reecrite.localConfiguration != item.localConfiguration) aReecrire += index to reecrite
        }
        commencees.retainAll(presentes)
        if (aReecrire.isEmpty()) return

        // Q9 : chaque remplacement ajoute la nouvelle source puis retire
        // l'ancienne, et le fil de lecture reçoit l'ordre de chaque étape.
        // L'ordre par défaut placerait l'ajout à un rang tiré au hasard —
        // parfois entre la courante et la suivante protégée, qu'il retirerait.
        // Le temps des remplacements, l'ordre en place met la nouvelle juste
        // après l'ancienne ; les rangs et la longueur ne changent pas, et
        // l'ordre relevé est rétabli tel quel ensuite, même si un remplacement
        // échoue (garde non éprouvée).
        val ordre = exoPlayer.shuffleOrder
        exoPlayer.setShuffleOrder(OrdreEnPlace.de(ordre))
        try {
            aReecrire.forEach { (index, item) -> enveloppe.replaceMediaItem(index, item) }
        } finally {
            exoPlayer.setShuffleOrder(ordre)
        }
    }

    /**
     * Le rang de la piste que l'ExoPlayer peut déjà lire pour l'enchaîner sans
     * blanc, ou [C.INDEX_UNSET] (Q8).
     *
     * Media3 ne dit pas publiquement laquelle il lit ; on la suppose lue quand
     * il reste à la courante moins de [margeEnchainementMs] d'écoute, vitesse
     * comprise, ou quand on ne sait pas ce qu'il lui reste. La suivante est
     * celle de l'ordre réel — répétition et aléatoire compris —, celle que le
     * lecteur prépare.
     */
    private fun suivanteDejaLue(timeline: Timeline, courante: Int): Int {
        val suivante = timeline.getNextWindowIndex(courante, enveloppe.repeatMode, enveloppe.shuffleModeEnabled)
        if (suivante == C.INDEX_UNSET) return C.INDEX_UNSET

        val dureeMs = enveloppe.duration
        if (dureeMs == C.TIME_UNSET) return suivante
        val restantMs = (dureeMs - enveloppe.currentPosition).coerceAtLeast(0L) / enveloppe.playbackParameters.speed
        return if (restantMs < margeEnchainementMs) suivante else C.INDEX_UNSET
    }

    private fun noterLaCourante() {
        val timeline = enveloppe.currentTimeline
        val index = enveloppe.currentMediaItemIndex
        if (index == C.INDEX_UNSET || index >= timeline.windowCount) return
        commencees += timeline.getWindow(index, Timeline.Window()).uid
    }

    companion object {
        /**
         * Dix secondes : ce que l'ExoPlayer lit d'avance est de l'ordre de la
         * seconde — le tampon de l'`AudioTrack` en PCM plafonne à 750 ms —, et
         * la marge couvre le décodeur et l'imprécision de la position.
         */
        const val MARGE_ENCHAINEMENT_MS = 10_000L
    }
}

/**
 * Tient [rendu] à jour selon la qualité choisie et le réseau, et réécrit les
 * pistes à venir quand le réseau change sous la qualité automatique.
 *
 * Seul un **changement de réseau** réécrit la file (Q5) : changer le réglage
 * lui-même vaut pour les pistes lancées ensuite, comme l'écran le dit. Le
 * premier réseau reçu n'est pas un changement — la file présente l'a déjà pris
 * en entrant (Q4).
 *
 * Ne se termine qu'avec la portée qui l'appelle.
 *
 * @param rendu le rendu que prendra la prochaine file, lu par `BrowseCallback`.
 * @param reecrire voir [PistesAVenir.reecrire] ; appelé dans le fil du collecteur.
 */
internal suspend fun suivreLaQualite(
    preferences: Flow<AppPreferences>,
    reseaux: Flow<StreamNetwork>,
    rendu: MutableStateFlow<StreamRendering?>,
    reecrire: (StreamRendering) -> Unit,
) {
    var reseauPrecedent: StreamNetwork? = null
    combine(preferences, reseaux, ::Pair).collect { (choix, reseau) ->
        val renduDuReseau = choix.renderingOn(reseau)
        rendu.value = renduDuReseau
        val change = reseauPrecedent != null && reseau != reseauPrecedent
        reseauPrecedent = reseau
        if (change && choix.automaticQuality) reecrire(renduDuReseau)
    }
}
