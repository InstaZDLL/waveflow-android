package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException
import androidx.media3.datasource.HttpDataSource.InvalidContentTypeException
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import app.waveflow.data.remote.ServerException
import app.waveflow.model.StreamRendering

/**
 * Ce que la lecture demande au reste pour se passer du serveur. Les valeurs par
 * défaut sont celles d'un téléphone qui ne garde rien.
 *
 * @property copies les copies du compte ouvert, telles qu'on les connaît.
 * @property rendu le rendu à demander au serveur à cet instant.
 * @property entiereEnCache vrai si le cache de lecture tient cette clé entière.
 * @property signalerIllisible voir `MoteurHorsLigne.signalerIllisible`.
 * @property annoncerLesSauts dit à l'écran combien de titres ont été passés.
 */
internal class RessourcesHorsLigne(
    val copies: () -> CopiesGardees = { CopiesGardees(compte = null) },
    val rendu: () -> StreamRendering = { StreamRendering.ORIGINAL },
    val entiereEnCache: (cle: String) -> Boolean = { false },
    val signalerIllisible: (cle: String, contenu: Boolean) -> Unit = { _, _ -> },
    val annoncerLesSauts: (nombre: Int) -> Unit = {},
)

/**
 * Passe d'une copie gardée au serveur, et du serveur à la copie, quand l'un des
 * deux fait défaut (HO25 et HO28 de `docs/hors-ligne.md`).
 *
 * - La copie ne se lit pas : la piste reprend depuis le serveur, à la même
 *   position. Le moteur apprend qu'il lui manque des octets ; s'ils sont tous là
 *   et que c'est leur contenu qui ne se lit pas, il ne l'apprend qu'une fois le
 *   même original lu depuis le serveur. Sans cette preuve, le fichier lui-même
 *   est peut-être illisible, et le reprendre ne ferait que le retélécharger.
 * - Le serveur ne répond plus, et la copie a fini d'arriver pendant l'écoute :
 *   la piste reprend depuis elle, au lieu d'être sautée.
 *
 * **Écouté sur l'ExoPlayer, pas sur l'enveloppe**, comme les autres réparations
 * (R23 de `docs/deplacement-dans-un-transcodage.md`) : réparée dans ce rappel,
 * l'erreur n'atteint jamais la session.
 */
internal class SecoursDesCopies(
    private val exoPlayer: ExoPlayer,
    private val lecteur: TranscodeSeekingPlayer,
    private val ressources: RessourcesHorsLigne,
) : Player.Listener {

    /**
     * Les copies qui ne se sont pas lues depuis que quelque chose s'est entendu :
     * une panne du serveur n'y ramène pas, sans quoi la piste irait de l'une à
     * l'autre sans fin. Au-delà, la copie a pu être refaite, sous la même clé.
     */
    private val illisibles = mutableSetOf<String>()

    /** L'écoute passée au serveur, et la copie dont elle dira si le contenu est en cause. */
    private var temoin: Pair<String?, String>? = null

    override fun onPlayerError(error: PlaybackException) {
        temoin = null
        // Sous un autre compte, la copie n'y est pour rien, et le serveur
        // refuserait de même.
        if (exoPlayer.playerError == null || error.cause is PisteDUnAutreCompte) return
        val item = exoPlayer.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        val copie = copieOfRemoteUri(uri)
        if (copie != null) quitterLaCopie(item, copie, error) else prendreLaCopie(item, error)
    }

    private fun quitterLaCopie(item: MediaItem, copie: String, error: PlaybackException) {
        illisibles += copie
        val deLaSource = (error as? ExoPlaybackException)?.type == ExoPlaybackException.TYPE_SOURCE
        if (deLaSource) ressources.signalerIllisible(copie, false)

        val uri = checkNotNull(item.localConfiguration).uri
        val rendu = ressources.rendu()
        // Un transcodage qui se lit ne dit rien de l'original gardé.
        if (deLaSource && rendu.isOriginal) temoin = item.occurrence to copie
        lecteur.changerDeSource(item.depuisLeServeur(compteOfRemoteUri(uri), rendu))
    }

    private fun prendreLaCopie(item: MediaItem, error: PlaybackException) {
        if (!error.estUnePanneDeReseau()) return
        val copies = ressources.copies()
        val cle = copies.de(item)?.takeIf { it !in illisibles } ?: return
        lecteur.changerDeSource(item.depuisLaCopie(copies.compte, cle))
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_READY) return
        illisibles.clear()
        val (ecoute, copie) = temoin ?: return
        temoin = null
        if (exoPlayer.currentMediaItem?.occurrence == ecoute) ressources.signalerIllisible(copie, true)
    }
}

/**
 * Sans réseau, passe la piste qui ne peut pas se jouer, jusqu'à la prochaine que
 * le téléphone a : une piste de l'appareil, une copie gardée, ou une piste
 * entière dans le cache de lecture (HO28 de `docs/hors-ligne.md`).
 *
 * Posé **après** les autres réparations, sur l'ExoPlayer comme elles : il n'agit
 * que sur une erreur qu'elles ont laissée, une fois épuisées les relances de
 * Media3. Une réponse du serveur, un fichier illisible, une radio ou une piste
 * de l'appareil gardent leur erreur ; un lecteur en pause aussi, puisque rien ne
 * presse et que le réseau peut revenir avant la reprise.
 *
 * La suivante est celle de l'ordre réel, aléatoire et répétition compris. Si un
 * tour ne rend rien de jouable, l'erreur suit son cours ; répéter un titre fait
 * un tour de ce seul titre.
 */
internal class SautHorsLigne(
    private val exoPlayer: ExoPlayer,
    private val lecteur: TranscodeSeekingPlayer,
    private val ressources: RessourcesHorsLigne,
) : Player.Listener {

    /** Les titres passés depuis la dernière piste entendue : une seule annonce pour tous. */
    private var passes = 0

    /** L'écoute vers laquelle on vient de sauter. */
    private var visee: String? = null

    /**
     * Les écoutes tombées en panne depuis la dernière piste entendue. Une piste
     * jugée jouable peut échouer quand même — le système vide le cache de
     * lecture quand il veut — et la file tournerait autour d'elle.
     */
    private val tombees = mutableSetOf<String?>()

    override fun onPlayerError(error: PlaybackException) {
        if (exoPlayer.playerError == null) return
        val item = exoPlayer.currentMediaItem
        val cible = if (item?.estUnePisteDuServeur == true && exoPlayer.playWhenReady && error.estUnePanneDeReseau()) {
            if (item.occurrence != visee) oublier()
            tombees += item.occurrence
            prochaineJouable()
        } else {
            null
        }
        if (cible == null) return oublier()
        passes += cible.pas
        visee = exoPlayer.getMediaItemAt(cible.index).occurrence
        lecteur.passerA(cible.index)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_READY) return
        val nombre = passes.takeIf { exoPlayer.currentMediaItem?.occurrence == visee } ?: 0
        oublier()
        if (nombre > 0) ressources.annoncerLesSauts(nombre)
    }

    private fun oublier() {
        passes = 0
        visee = null
        tombees.clear()
    }

    /** Une piste où aller, et combien il en faut quitter pour l'atteindre. */
    private class Cible(val index: Int, val pas: Int)

    private fun prochaineJouable(): Cible? {
        val timeline = exoPlayer.currentTimeline
        val copies = ressources.copies()
        val depart = exoPlayer.currentMediaItemIndex
        var index = depart
        for (pas in 1..timeline.windowCount) {
            // La répétition est celle de l'enveloppe : l'ExoPlayer ne tient pas
            // toujours la sienne (R12).
            index = timeline.getNextWindowIndex(index, lecteur.repeatMode, lecteur.shuffleModeEnabled)
            if (index == C.INDEX_UNSET || index == depart) return null
            if (jouable(timeline.getWindow(index, Timeline.Window()).mediaItem, copies)) return Cible(index, pas)
        }
        return null
    }

    private fun jouable(item: MediaItem, copies: CopiesGardees): Boolean {
        val configuration = item.localConfiguration ?: return false
        return when {
            item.occurrence in tombees -> false
            // Une radio, ou une adresse qu'un autre contrôleur a donnée.
            configuration.uri.scheme in SCHEMAS_DU_RESEAU -> false
            !item.estUnePisteDuServeur -> true
            compteOfRemoteUri(configuration.uri) != copies.compte -> false
            copies.de(item) != null -> true
            else -> configuration.customCacheKey?.let(ressources.entiereEnCache) == true
        }
    }

    private companion object {
        val SCHEMAS_DU_RESEAU = setOf("http", "https")
    }
}

/** La copie de cette piste, si le compte sous lequel elle est en file en garde une. */
private fun CopiesGardees.de(item: MediaItem): String? {
    val uri = item.localConfiguration?.uri ?: return null
    if (compte == null || compteOfRemoteUri(uri) != compte) return null
    return trackIdOfRemoteUri(uri)?.let(cles::get)
}

/**
 * Vrai si cette erreur dit que le serveur ne se joint pas : ni connexion, ni
 * réponse. Un code HTTP, quel qu'il soit, est une réponse.
 */
internal fun Throwable.estUnePanneDeReseau(): Boolean {
    val causes = generateSequence(this) {
        it.cause.takeIf { suivante -> suivante !== it }
    }.take(PROFONDEUR_MAX).toList()
    if (causes.any { it is InvalidResponseCodeException || it is InvalidContentTypeException }) return false
    return causes.any {
        it is ServerException.Unreachable || (it is HttpDataSourceException && it.reason in PANNES_DU_RESEAU)
    }
}

/** Garde-fou : une chaîne de causes circulaire ne doit pas figer le lecteur. */
private const val PROFONDEUR_MAX = 10

private val PANNES_DU_RESEAU = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
)
