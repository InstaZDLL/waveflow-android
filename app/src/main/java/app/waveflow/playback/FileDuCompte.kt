package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

/**
 * Tient la file au compte ouvert (HO35 de `docs/hors-ligne.md`).
 *
 * Une session fermée laisse finir la piste en cours. Les autres pistes du
 * serveur sortent de la file, gardées, dans le cache de lecture ou à diffuser :
 * celles qui suivent, et celles d'avant, que « Précédent », la répétition ou
 * l'ordre aléatoire ramèneraient. La piste en cours les suit une fois finie,
 * sans se répéter. Si un autre compte s'ouvre avant, elle s'arrête.
 *
 * La musique de l'appareil, les radios et les podcasts ne bougent pas.
 *
 * Tout se passe sur la boucle du lecteur.
 *
 * @param compteOuvert le compte de la session à l'instant, haché ; `null` sans
 *   session. Relu à chaque fois : une file posée sous une session toute neuve ne
 *   se juge pas sur la précédente.
 * @param quitterLeCompte la file n'est plus celle du compte ouvert, même s'il
 *   n'en sort encore rien : elle n'a plus à remplacer la sienne sur le serveur.
 */
internal class FileDuCompte(
    private val lecteur: Player,
    private val compteOuvert: () -> String?,
    private val quitterLeCompte: () -> Unit = {},
) : Player.Listener {

    /** Faux tant que la session n'est pas relue : elle se dit fermée sans qu'on en sache rien. */
    private var connu = false

    /** Un retrait en annonce un autre : les rangs qu'il tient ne vaudraient plus. */
    private var enCours = false

    /** La session est relue, ou vient de changer. */
    fun sessionChangee() {
        connu = true
        ranger(finie = lecteur.playbackState == Player.STATE_ENDED)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
        ranger(finie = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) ranger(finie = true)
    }

    /** @param finie la piste en cours est arrivée à sa fin. */
    private fun ranger(finie: Boolean) {
        if (!connu || enCours) return
        val ouvert = compteOuvert()
        val courante = lecteur.currentMediaItemIndex
        val quittees = (0 until lecteur.mediaItemCount).filter { lecteur.getMediaItemAt(it).estDUnAutreCompte(ouvert) }
        if (quittees.isEmpty()) return
        quitterLeCompte()
        val aRetirer = quittees.filter { it != courante || finie || ouvert != null }
        if (aRetirer.isEmpty()) return
        enCours = true
        try {
            // Sans quoi la lecture passerait d'elle-même à la musique de l'appareil qui suit.
            if (courante in aRetirer && !finie) lecteur.pause()
            aRetirer.parSuites().asReversed().forEach { lecteur.removeMediaItems(it.first, it.last + 1) }
        } finally {
            enCours = false
        }
    }

    private fun MediaItem.estDUnAutreCompte(ouvert: String?): Boolean {
        val uri = localConfiguration?.uri?.takeIf { trackIdOfRemoteUri(it) != null } ?: return false
        val compte = compteOfRemoteUri(uri)
        // Entrée sans session, une piste n'est à aucun compte : il n'y en a pas un qui vient de se fermer.
        return if (ouvert == null) compte != null else compte != ouvert
    }

    /** Les rangs qui se suivent, ensemble : une longue file part en deux retraits, pas en mille. */
    private fun List<Int>.parSuites(): List<IntRange> = buildList {
        for (rang in this@parSuites) {
            val derniere = lastOrNull()
            if (derniere != null && derniere.last + 1 == rang) {
                this[lastIndex] = derniere.first..rang
            } else {
                add(rang..rang)
            }
        }
    }
}

/**
 * Dit quelles copies gardées le lecteur tient : celle de la piste en cours, et
 * celle de la suivante, qu'il a pu ouvrir d'avance. Retirées, leurs fichiers ne
 * s'effacent qu'une fois qu'il les a quittées (HO36 de `docs/hors-ligne.md`).
 */
internal class CopiesTenues(
    private val lecteur: Player,
    private val tenir: (cles: Set<String>) -> Unit,
) : Player.Listener {

    private var tenues = emptySet<String>()

    override fun onEvents(player: Player, events: Player.Events) {
        val timeline = lecteur.currentTimeline
        val courante = lecteur.currentMediaItemIndex
        if (timeline.isEmpty || courante >= timeline.windowCount) return dire(emptySet())
        val suivante = timeline.getNextWindowIndex(courante, lecteur.repeatMode, lecteur.shuffleModeEnabled)
        val rangs = setOf(courante, suivante) - C.INDEX_UNSET
        dire(rangs.mapNotNullTo(mutableSetOf()) { timeline.copie(it) })
    }

    /** Le lecteur est relâché : il ne tient plus rien. */
    fun lacher() = dire(emptySet())

    private fun Timeline.copie(rang: Int): String? =
        getWindow(rang, Timeline.Window()).mediaItem.localConfiguration?.uri?.let(::copieOfRemoteUri)

    private fun dire(cles: Set<String>) {
        if (cles == tenues) return
        tenues = cles
        tenir(cles)
    }
}
