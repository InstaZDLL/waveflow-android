package app.waveflow.playback

import android.os.Looper
import androidx.media3.common.AdPlaybackState
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.Util
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import app.waveflow.model.RadioStation
import app.waveflow.model.StreamRendering
import app.waveflow.testing.remoteSong
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * L'enveloppe face à un lecteur factice dont on pilote l'état.
 *
 * Robolectric ne décode pas l'Opus : aucune piste n'y joue réellement. Ce qui
 * s'éprouve ici, c'est ce que l'enveloppe fait de ce que le lecteur enveloppé
 * lui dit — et ce qu'elle lui demande. Les renvois R1 à R22 pointent vers
 * `docs/deplacement-dans-un-transcodage.md`.
 */
@RunWith(RobolectricTestRunner::class)
class TranscodeSeekingPlayerTest {

    private val faux = FauxLecteur()
    private val lecteur = TranscodeSeekingPlayer(faux)

    private fun transcode(id: String = "a") =
        remoteSong(id = id, durationMs = DUREE_MS).toMediaItem().withRendering(StreamRendering("opus", 96))

    private fun original(id: String = "b") = remoteSong(id = id, durationMs = DUREE_MS).toMediaItem()

    private fun jouer(vararg items: MediaItem, index: Int = 0) {
        lecteur.setMediaItems(items.toList(), index, 0L)
        ecouler()
    }

    /** Jusqu'au départ d'une relance différée (R9), que `TranscodeRefusalChainTest` éprouve à part. */
    private fun ecouler() =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TranscodeSeekingPlayer.COALESCENCE_MS))

    private val Player.fenetreCourante: Timeline.Window
        get() = currentTimeline.getWindow(currentMediaItemIndex, Timeline.Window())

    private val FauxLecteur.dernierDecalage: Long
        get() = streamOffsetOfRemoteUri(remplacements.last().second.localConfiguration!!.uri)

    @Test
    fun `chaque entree de la file recoit sa propre identite, meme un titre en double`() {
        // #137 : le titre est le même, l'occurrence non. Le lecteur enveloppé
        // les reçoit telles quelles : la timeline qui remonte les porte.
        jouer(original("a"), original("a"), original("b"))

        val identites = (0 until lecteur.mediaItemCount).map { lecteur.getMediaItemAt(it).occurrence }
        assertEquals("$identites", 3, identites.filterNotNull().toSet().size)
    }

    @Test
    fun `un element ajoute, meme relu dans la file, recoit une identite neuve`() {
        jouer(original("a"))

        lecteur.addMediaItem(lecteur.getMediaItemAt(0))
        ecouler()

        assertNotEquals(lecteur.getMediaItemAt(0).occurrence, lecteur.getMediaItemAt(1).occurrence)
    }

    @Test
    fun `une file reposee avec des elements relus recoit des identites neuves`() {
        // Un contrôleur peut renvoyer des éléments copiés de la timeline, qui
        // portent déjà une identité : la garder ferait naître des doublons.
        jouer(original("a"))
        val relu = lecteur.getMediaItemAt(0)
        val avant = relu.occurrence
        assertNotNull(avant)

        jouer(relu, relu)

        val identites = (0 until lecteur.mediaItemCount).map { lecteur.getMediaItemAt(it).occurrence }
        assertEquals("$identites", 2, identites.filterNotNull().toSet().size)
        assertFalse("$identites", avant in identites)
    }

    @Test
    fun `un remplacement garde l'identite du rang, pas celle de l'element recu`() {
        // L'élément reçu porte l'identité d'une autre entrée du même titre :
        // c'est celle du rang remplacé qui reste, sans quoi deux lignes de la
        // file auraient la même.
        jouer(original("a"), original("a"))
        val premiere = lecteur.getMediaItemAt(0).occurrence
        val seconde = lecteur.getMediaItemAt(1).occurrence
        assertNotNull(seconde)

        lecteur.replaceMediaItem(1, lecteur.getMediaItemAt(0))
        ecouler()

        assertEquals(premiere, lecteur.getMediaItemAt(0).occurrence)
        assertEquals(seconde, lecteur.getMediaItemAt(1).occurrence)
    }

    @Test
    fun `une entree remplacee garde son identite`() {
        // La qualité réécrite d'une piste à venir la remplace : c'est la même
        // occurrence, sous un autre rendu.
        jouer(original("a"), original("b"))
        val avant = lecteur.getMediaItemAt(1).occurrence
        assertNotNull(avant)

        lecteur.replaceMediaItem(1, original("b").withRendering(StreamRendering("opus", 96)))
        ecouler()

        assertEquals(avant, lecteur.getMediaItemAt(1).occurrence)
    }

    @Test
    fun `une entree remplacee par un autre titre est une occurrence neuve`() {
        // Un contrôleur peut mettre un autre titre à la place : ce n'est plus
        // la même occurrence, et rien de ce qui suivait l'ancienne (un menu
        // ouvert, un geste) ne doit passer à la nouvelle.
        jouer(original("a"), original("b"))
        val avant = lecteur.getMediaItemAt(1).occurrence
        assertNotNull(avant)

        lecteur.replaceMediaItem(1, original("c"))
        ecouler()

        val apres = lecteur.getMediaItemAt(1).occurrence
        assertNotNull(apres)
        assertNotEquals(avant, apres)
    }

    @Test
    fun `une relance garde l'identite de l'occurrence`() {
        jouer(transcode())
        // Exposée par la timeline logique, qui la réécrit sans décalage : elle
        // doit déjà y garder son identité.
        val avant = lecteur.getMediaItemAt(0).occurrence
        assertNotNull(avant)

        lecteur.seekTo(133_000L)
        ecouler()

        assertEquals(avant, faux.remplacements.single().second.occurrence)
        assertEquals(avant, lecteur.getMediaItemAt(0).occurrence)
    }

    @Test
    fun `un transcodage sans duree annonce celle du catalogue`() {
        // R3 : sans elle, le curseur de l'écran reste désactivé.
        jouer(transcode())

        assertEquals(DUREE_MS, lecteur.duration)
    }

    @Test
    fun `un transcodage est annonce deplacable, commande de saut comprise`() {
        // R4 : sans la commande, la notification et la voiture ne proposent
        // aucun saut, et celui d'un contrôleur est ignoré.
        jouer(transcode())

        assertTrue(lecteur.isCurrentMediaItemSeekable)
        assertTrue(lecteur.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }

    @Test
    fun `l'ordre aleatoire reste celui du lecteur enveloppe`() {
        // R1 : reconstruire la timeline au lieu de l'envelopper perdrait l'ordre
        // aléatoire — « suivant » suivrait l'ordre de la file.
        faux.ordreAleatoire = listOf(0, 2, 1)
        jouer(transcode("a"), transcode("b"), transcode("c"))

        lecteur.shuffleModeEnabled = true
        ecouler()

        assertEquals(2, lecteur.nextMediaItemIndex)
    }

    @Test
    fun `un original se deplace nativement`() {
        faux.deplacable = { true }
        jouer(original())

        lecteur.seekTo(30_000L)
        ecouler()

        assertEquals(listOf(0 to 30_000L), faux.sauts)
        assertEquals(0, faux.remplacements.size)
    }

    @Test
    fun `un transcodage entier en cache se deplace nativement`() {
        // R7 : relancer ce qui se déplace déjà rouvrirait un transcodage pour
        // rien, et contournerait le cache.
        faux.deplacable = { true }
        jouer(transcode())

        lecteur.seekTo(30_000L)
        ecouler()

        assertEquals(listOf(0 to 30_000L), faux.sauts)
        assertEquals(0, faux.remplacements.size)
    }

    @Test
    fun `un transcodage non deplacable se relance au decalage demande`() {
        jouer(transcode())

        lecteur.seekTo(133_000L)
        ecouler()

        val (index, item) = faux.remplacements.single()
        assertEquals(0, index)
        assertEquals(133_000L, streamOffsetOfRemoteUri(item.localConfiguration!!.uri))
        assertEquals(StreamRendering("opus", 96), renderingOfRemoteUri(item.localConfiguration!!.uri))
    }

    @Test
    fun `pendant la relance, la position est deja la cible`() {
        // R6 : le flux décalé n'a encore rien rendu, le curseur ne doit pas
        // revenir en arrière en l'attendant.
        jouer(transcode())

        lecteur.seekTo(133_000L)
        ecouler()

        assertEquals(133_000L, lecteur.currentPosition)
    }

    @Test
    fun `pendant l'attente d'une relance, la cible ne derive pas`() {
        // R9 : l'ancien flux joue encore, et une position posée en nombre
        // s'extrapolerait avec lui — un « avancer » de plus partirait d'une
        // cible déjà dépassée.
        jouer(transcode())

        lecteur.seekTo(60_000L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TranscodeSeekingPlayer.COALESCENCE_MS - 100L))

        assertEquals("la relance attend encore", 0, faux.remplacements.size)
        assertEquals(60_000L, lecteur.currentPosition)
    }

    @Test
    fun `la position est le decalage plus la position dans le flux`() {
        // R2.
        jouer(transcode())
        lecteur.seekTo(133_000L)
        ecouler()

        faux.avancer(5_000L)

        assertEquals(138_000L, lecteur.currentPosition)
    }

    @Test
    fun `un segment annonce la duree du morceau entier`() {
        // R3 : le segment ne connaît que ce qui reste.
        faux.dureeUs = { item ->
            if (streamOffsetOfRemoteUri(item.localConfiguration!!.uri) > 0L) Util.msToUs(112_000L) else C.TIME_UNSET
        }
        jouer(transcode())

        lecteur.seekTo(133_000L)
        ecouler()

        assertEquals(DUREE_MS, lecteur.duration)
    }

    @Test
    fun `une fois un segment en cours, tout saut est une relance`() {
        // R7 : la timeline du segment commence au décalage ; un saut natif y
        // atterrirait d'autant plus loin.
        jouer(transcode())
        lecteur.seekTo(133_000L)
        ecouler()
        faux.deplacable = { true }

        lecteur.seekTo(60_000L)
        ecouler()

        assertEquals(2, faux.remplacements.size)
        assertEquals(60_000L, faux.dernierDecalage)
        assertEquals(0, faux.sauts.size)
    }

    @Test
    fun `un saut au-dela de la fin est borne au morceau`() {
        // R8 : le serveur refuse un décalage au-delà de la durée.
        jouer(transcode())

        lecteur.seekTo(DUREE_MS + 60_000L)
        ecouler()

        assertEquals(DUREE_MS - 1L, faux.dernierDecalage)
    }

    @Test
    fun `une relance n'est pas un changement de piste`() {
        // R5 : l'historique compterait deux fois une piste déjà écoutée.
        jouer(transcode())
        val transitions = mutableListOf<Int>()
        lecteur.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    transitions += reason
                }
            },
        )
        val avant = lecteur.fenetreCourante.uid

        lecteur.seekTo(133_000L)
        ecouler()

        assertEquals("la relance a bien eu lieu", 1, faux.remplacements.size)
        assertEquals(emptyList<Int>(), transitions)
        assertEquals(avant, lecteur.fenetreCourante.uid)
    }

    @Test
    fun `une relance s'annonce comme un saut a la position demandee`() {
        // R5 : le lecteur enveloppé, lui, annonce une piste retirée.
        jouer(transcode())
        val discontinuites = mutableListOf<Pair<Int, Long>>()
        lecteur.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    discontinuites += reason to newPosition.positionMs
                }
            },
        )

        lecteur.seekTo(133_000L)
        ecouler()

        assertEquals(listOf(Player.DISCONTINUITY_REASON_SEEK to 133_000L), discontinuites)
    }

    @Test
    fun `la piste exposee reste le marqueur sans decalage`() {
        // R10 : le décalage ne regarde que la chaîne de lecture.
        jouer(transcode())

        lecteur.seekTo(133_000L)
        ecouler()

        // Sans son identité d'occurrence (#137), qu'un élément neuf n'a pas.
        val expose = lecteur.currentMediaItem?.buildUpon()?.setRequestMetadata(MediaItem.RequestMetadata.EMPTY)?.build()
        assertEquals(transcode(), expose)
    }

    @Test
    fun `precedent, passe le debut d'un segment, revient au debut du morceau`() {
        // R13 : à 2 s d'un segment commencé à 2:10, on est à 2:12. L'ExoPlayer,
        // sur sa position brute, reculerait d'une piste.
        jouer(original(), transcode(), index = 1)
        lecteur.seekTo(130_000L)
        ecouler()
        faux.avancer(2_000L)

        lecteur.seekToPrevious()
        ecouler()

        assertEquals("la piste courante ne change pas", 1, faux.currentMediaItemIndex)
        assertEquals(0L, faux.dernierDecalage)
    }

    @Test
    fun `precedent, au tout debut, recule d'une piste`() {
        // Le pendant du précédent : la réécriture ne doit pas empêcher de
        // reculer quand on est bien au début.
        jouer(original(), transcode(), index = 1)

        lecteur.seekToPrevious()
        ecouler()

        assertEquals(0, faux.currentMediaItemIndex)
    }

    @Test
    fun `reculer se calcule sur la position logique`() {
        // R13 : 2:18 moins cinq secondes, c'est 2:13 — pas le début du segment.
        jouer(transcode())
        lecteur.seekTo(130_000L)
        ecouler()
        faux.avancer(8_000L)

        lecteur.seekBack()
        ecouler()

        assertEquals(133_000L, faux.dernierDecalage)
    }

    @Test
    fun `repeter un titre joue depuis un segment repart du debut du morceau`() {
        // R12 : laisser l'ExoPlayer répéter le flux rejouerait les dernières
        // secondes du morceau sans fin.
        faux.dureeUs = { item ->
            if (streamOffsetOfRemoteUri(item.localConfiguration!!.uri) > 0L) Util.msToUs(112_000L) else C.TIME_UNSET
        }
        jouer(transcode())
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        lecteur.seekTo(133_000L)
        ecouler()

        faux.finirLeFlux()

        assertEquals(0L, faux.dernierDecalage)
        assertEquals(0L, lecteur.currentPosition)
    }

    @Test
    fun `repeter un titre joue depuis le debut ne relance rien`() {
        // Le pendant du précédent : sans segment, la répétition de l'ExoPlayer
        // est la bonne, et la remplacer couperait le son pour rien.
        faux.dureeUs = { Util.msToUs(DUREE_MS) }
        jouer(transcode())
        lecteur.repeatMode = Player.REPEAT_MODE_ONE

        faux.finirLeFlux()

        assertEquals(0, faux.remplacements.size)
    }

    @Test
    fun `un refus pendant l'attente reprend l'original a la cible du saut`() {
        // R9 et R22 : le dernier refus du flux d'avant tombe dans les 300 ms où
        // le saut attend. L'utilisateur a dit où il voulait être ; l'original
        // part de là, et la relance en attente n'a plus d'objet.
        jouer(transcode())
        lecteur.seekTo(133_000L)

        lecteur.revenirAlOriginal()
        ecouler()

        val (index, item) = faux.remplacements.single()
        assertEquals(0, index)
        assertTrue("l'original", renderingOfRemoteUri(item.localConfiguration!!.uri).isOriginal)
        assertEquals(0 to 133_000L, faux.sauts.last())
    }

    @Test
    fun `une repetition annule le saut en attente`() {
        // R9 : le morceau qui recommence est un changement de piste. Le saut
        // demandé dans les 300 ms d'avant la fin ne doit pas tirer la nouvelle
        // écoute au milieu, même sans segment ni repli à défaire.
        faux.dureeUs = { Util.msToUs(DUREE_MS) }
        jouer(transcode())
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        ecouler()
        lecteur.seekTo(133_000L)

        faux.finirLeFlux()
        ecouler()

        assertEquals(0, faux.remplacements.size)
        // L'état publié pendant l'attente annonçait la cible ; il doit être
        // relu, sans quoi le curseur resterait à 2:13 pendant la nouvelle écoute.
        // La nouvelle écoute part de 0:00 et joue depuis les 300 ms écoulées.
        assertTrue(
            "position ${lecteur.currentPosition}",
            lecteur.currentPosition <= TranscodeSeekingPlayer.COALESCENCE_MS,
        )
        assertTrue(
            "tampon ${lecteur.bufferedPosition}",
            lecteur.bufferedPosition <= TranscodeSeekingPlayer.COALESCENCE_MS,
        )
    }

    @Test
    fun `l'original d'un repli repete redemande le rendu choisi`() {
        // R22 : le repli ne vaut que pour l'écoute refusée. Répété, le morceau
        // redemande le rendu choisi — et l'original en données mobiles, jamais.
        faux.dureeUs = { Util.msToUs(DUREE_MS) }
        jouer(transcode())
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        lecteur.revenirAlOriginal()
        ecouler()

        faux.finirLeFlux()

        val (index, item) = faux.remplacements.last()
        assertEquals(0, index)
        assertEquals(StreamRendering("opus", 96), renderingOfRemoteUri(item.localConfiguration!!.uri))
        assertEquals(0L, faux.dernierDecalage)
        assertEquals(0L, lecteur.currentPosition)
    }

    @Test
    fun `une piste relancee qu'on quitte retrouve son marqueur nu`() {
        // R14 : sinon, y revenir — piste suivante, file rejouée — la ferait
        // repartir en plein milieu.
        faux.dureeUs = { item ->
            if (streamOffsetOfRemoteUri(item.localConfiguration!!.uri) > 0L) Util.msToUs(112_000L) else C.TIME_UNSET
        }
        jouer(transcode("a"), transcode("b"))
        lecteur.seekTo(133_000L)
        ecouler()

        faux.finirLeFlux()

        assertEquals("on est passé au morceau suivant", 1, faux.currentMediaItemIndex)
        assertEquals(0, faux.remplacements.last().first)
        assertEquals(0L, faux.dernierDecalage)
    }

    @Test
    fun `une reprise apres une coupure repart de la position logique`() {
        // R25 : le décalage du segment plus ce que son flux a joué, et non le
        // début du segment ni celui du morceau.
        jouer(transcode())
        lecteur.seekTo(133_000L)
        ecouler()
        faux.avancer(5_000L)

        assertTrue(lecteur.reprendreApresCoupure())
        ecouler()

        assertEquals(138_000L, faux.dernierDecalage)
        assertEquals(
            StreamRendering("opus", 96),
            renderingOfRemoteUri(faux.remplacements.last().second.localConfiguration!!.uri),
        )
    }

    @Test
    fun `une reprise pendant l'attente d'un saut part a la cible du saut`() {
        // R28 : l'utilisateur a dit où il voulait être, et le saut en attente
        // n'a plus d'objet — une seule relance, pas deux.
        jouer(transcode())
        lecteur.seekTo(133_000L)

        lecteur.reprendreApresCoupure()
        ecouler()

        val (index, item) = faux.remplacements.single()
        assertEquals(0, index)
        assertEquals(133_000L, streamOffsetOfRemoteUri(item.localConfiguration!!.uri))
    }

    @Test
    fun `une coupure dans l'original ne se reprend pas`() {
        // R26 : l'original accepte les plages ; un refus y est une vraie panne.
        jouer(original())
        faux.avancer(30_000L)

        assertFalse(lecteur.reprendreApresCoupure())
        assertEquals(0, faux.remplacements.size)
    }

    @Test
    fun `trois reprises sans ecoute, la quatrieme coupure remonte`() {
        // R30 : un flux qui coupe toujours au même endroit ne fait pas relancer
        // sans fin.
        jouer(transcode())
        faux.avancer(30_000L)

        repeat(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX) {
            assertTrue("reprise n° ${it + 1}", lecteur.reprendreApresCoupure())
            ecouler()
            faux.avancer(1_000L)
        }

        assertFalse(lecteur.reprendreApresCoupure())
        assertEquals(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX, faux.remplacements.size)
    }

    @Test
    fun `une reprise entendue remet le compte a zero`() {
        // R30 : le pendant du précédent. Une liaison qui coupe de loin en loin
        // se reprend à chaque fois.
        jouer(transcode())
        faux.avancer(30_000L)

        repeat(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX + 2) {
            assertTrue("reprise n° ${it + 1}", lecteur.reprendreApresCoupure())
            ecouler()
            faux.avancer(TranscodeSeekingPlayer.REPRISE_ENTENDUE_MS)
        }
    }

    @Test
    fun `un saut remet le compte des reprises a zero`() {
        // R30 : la lecture repart d'où l'on a voulu.
        jouer(transcode())
        faux.avancer(30_000L)
        repeat(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX) {
            lecteur.reprendreApresCoupure()
            ecouler()
        }

        lecteur.seekTo(20_000L)
        ecouler()

        assertTrue(lecteur.reprendreApresCoupure())
    }

    @Test
    fun `une nouvelle ecoute du meme titre remet le compte des reprises a zero`() {
        // R30 : la piste qui revient — répétée ici, retrouvée par une file qui
        // se répète ailleurs — garde son identifiant logique. Les reprises de
        // l'écoute d'avant ne disent rien de celle-ci.
        faux.dureeUs = { Util.msToUs(DUREE_MS) }
        jouer(transcode())
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        faux.avancer(30_000L)
        repeat(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX) {
            lecteur.reprendreApresCoupure()
            ecouler()
        }

        faux.finirLeFlux()
        ecouler()

        assertTrue(lecteur.reprendreApresCoupure())
    }

    @Test
    fun `revenir a la position par defaut repart du debut du morceau`() {
        // `seekToDefaultPosition()` sans rang, ce qu'un contrôleur envoie pour
        // revenir au début. Laissé à l'ExoPlayer, il revient au début du flux —
        // le milieu du morceau — en gardant le décalage.
        //
        // La variante avec rang, celle de la file, passe par une autre commande,
        // déjà réécrite : viser celle-là rendrait ce test creux.
        jouer(transcode())
        lecteur.seekTo(133_000L)
        ecouler()

        lecteur.seekToDefaultPosition()
        ecouler()

        assertEquals(0L, faux.dernierDecalage)
        assertEquals(0L, lecteur.currentPosition)
    }

    @Test
    fun `une position inconnue reste inconnue`() {
        // R2 : lui ajouter le décalage publierait un instant plausible et faux.
        assertEquals(C.TIME_UNSET, logicalPositionMs(C.TIME_UNSET, 133_000L, DUREE_MS))
    }

    @Test
    fun `une position logique ne depasse pas la fin du morceau`() {
        // R2 : un flux transcodé peut durer un peu plus que le catalogue.
        assertEquals(DUREE_MS, logicalPositionMs(112_400L, 133_000L, DUREE_MS))
    }

    // --- Le titre diffusé d'une radio (D13 de docs/radios.md) ---

    private fun radio(id: String) =
        RadioStation(
            id = id,
            name = "Station $id",
            streamUrl = "http://station.test/$id",
            artworkUri = null,
        ).toMediaItem()

    @Test
    fun `le titre annonce par une radio devient le titre, la station le sous-titre, sans toucher a la lecture`() {
        // La notification et Android Auto lisent ces métadonnées-là. Celles de
        // l'élément l'emporteraient sinon sur le titre ICY, dans ExoPlayer même.
        val emetteur = EmetteurDeMetadonnees(faux)
        val enveloppe = TranscodeSeekingPlayer(emetteur)
        enveloppe.setMediaItems(listOf(radio("a")), 0, 0L)
        ecouler()

        emetteur.annoncer("Groupe - Premier morceau")
        ecouler()
        assertEquals("Groupe - Premier morceau", enveloppe.mediaMetadata.title?.toString())
        assertEquals("Station a", enveloppe.mediaMetadata.artist?.toString())
        assertEquals("Station a", enveloppe.mediaMetadata.station?.toString())

        emetteur.annoncer("Groupe - Second morceau")
        ecouler()
        assertEquals("Groupe - Second morceau", enveloppe.mediaMetadata.title?.toString())
        assertEquals("ni déplacement ni remplacement", emptyList<Any>(), faux.sauts + faux.remplacements)
    }

    @Test
    fun `le titre ID3 d'un flux HLS devient le titre, les autres cadres ne touchent a rien`() {
        // D13 : un flux HLS annonce son titre dans un cadre ID3 (TIT2), et non
        // par ICY. L'artiste (TPE1) seul ne dit rien du titre.
        val emetteur = EmetteurDeMetadonnees(faux)
        val enveloppe = TranscodeSeekingPlayer(emetteur)
        enveloppe.setMediaItems(listOf(radio("a")), 0, 0L)
        ecouler()

        emetteur.annoncerId3("TIT2", " Groupe - Morceau ")
        ecouler()
        assertEquals("Groupe - Morceau", enveloppe.mediaMetadata.title?.toString())
        assertEquals("Station a", enveloppe.mediaMetadata.artist?.toString())

        emetteur.annoncerId3("TPE1", "Groupe")
        ecouler()
        assertEquals("Groupe - Morceau", enveloppe.mediaMetadata.title?.toString())
        assertEquals("ni déplacement ni remplacement", emptyList<Any>(), faux.sauts + faux.remplacements)
    }

    @Test
    fun `un titre vide annonce rend son nom a la station, une annonce sans titre ne touche a rien`() {
        // D13 : `StreamTitle=''` dit que plus rien ne passe, et le morceau fini
        // ne reste pas affiché. Une annonce sans `StreamTitle` (une
        // `StreamUrl` seule) ne dit rien du titre.
        val emetteur = EmetteurDeMetadonnees(faux)
        val enveloppe = TranscodeSeekingPlayer(emetteur)
        enveloppe.setMediaItems(listOf(radio("a")), 0, 0L)
        ecouler()
        emetteur.annoncer("Groupe - Morceau")
        ecouler()

        emetteur.annoncer(null, url = "http://station.test/page")
        ecouler()
        assertEquals("Groupe - Morceau", enveloppe.mediaMetadata.title?.toString())

        emetteur.annoncer("")
        ecouler()
        assertEquals("Station a", enveloppe.mediaMetadata.title?.toString())
    }

    @Test
    fun `le titre annonce par une station ne passe pas a la suivante`() {
        val emetteur = EmetteurDeMetadonnees(faux)
        val enveloppe = TranscodeSeekingPlayer(emetteur)
        enveloppe.setMediaItems(listOf(radio("a")), 0, 0L)
        ecouler()
        emetteur.annoncer("Groupe - Morceau de a")
        ecouler()

        enveloppe.setMediaItems(listOf(radio("b")), 0, 0L)
        ecouler()

        assertEquals("le nom, tant que b n'annonce rien", "Station b", enveloppe.mediaMetadata.title?.toString())
    }

    @Test
    fun `le titre annonce par une station ne passe pas a celle qui la suit dans la file`() {
        // Une radio remplace la file (D10), mais un contrôleur peut y ajouter
        // une seconde station : la première finie, le lecteur passe à elle, et
        // la première reste dans la file, avec le titre qu'elle a annoncé.
        faux.dureeUs = { DUREE_MS * 1_000L }
        val emetteur = EmetteurDeMetadonnees(faux)
        val enveloppe = TranscodeSeekingPlayer(emetteur)
        enveloppe.setMediaItems(listOf(radio("a")), 0, 0L)
        ecouler()
        emetteur.annoncer("Groupe - Morceau de a")
        ecouler()

        enveloppe.addMediaItem(radio("b"))
        ecouler()
        faux.finirLeFlux()
        ecouler()

        assertEquals(
            listOf("radio:a", "radio:b"),
            List(enveloppe.mediaItemCount) {
                enveloppe.getMediaItemAt(it).mediaId
            },
        )
        assertEquals("radio:b", enveloppe.currentMediaItem?.mediaId)
        assertEquals("le nom, tant que b n'annonce rien", "Station b", enveloppe.mediaMetadata.title?.toString())
    }

    private companion object {
        const val DUREE_MS = 245_000L
    }
}

/**
 * Laisse le test parler aux écouteurs de l'enveloppe comme le ferait
 * l'ExoPlayer : un `SimpleBasePlayer` n'émet pas de métadonnées.
 */
private class EmetteurDeMetadonnees(lecteur: Player) : ForwardingPlayer(lecteur) {

    private val ecouteurs = mutableListOf<Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        ecouteurs += listener
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        ecouteurs -= listener
        super.removeListener(listener)
    }

    /**
     * Un bloc ICY portant [titre] et [url], comme `IcyDecoder` le rend :
     * `StreamTitle=''` donne un titre vide, un bloc sans `StreamTitle` un titre nul.
     */
    fun annoncer(titre: String?, url: String? = null) {
        val bloc = Metadata(IcyInfo(ByteArray(0), titre, url))
        ecouteurs.toList().forEach { it.onMetadata(bloc) }
    }

    /** Un cadre ID3 de texte [cadre] portant [texte], comme `Id3Decoder` le rend d'un flux HLS. */
    fun annoncerId3(cadre: String, texte: String) {
        val bloc = Metadata(TextInformationFrame(cadre, null, listOf(texte)))
        ecouteurs.toList().forEach { it.onMetadata(bloc) }
    }
}

/** Une piste du faux lecteur, avec ce que le vrai en saurait. */
private class Piste(val item: MediaItem, val deplacable: Boolean, val dureeUs: Long) {
    /** Neufs à chaque piste, comme ceux que l'ExoPlayer donne à une piste remplacée. */
    val fenetre = Any()
    val periode = Any()
}

/**
 * Un lecteur enveloppé dont on pilote l'état, comme l'ExoPlayer le tiendrait.
 *
 * Il se comporte comme le vrai là où l'enveloppe en dépend : une piste sans
 * longueur n'est pas déplaçable et perd ses commandes de saut, une piste
 * remplacée reçoit un **nouvel** identifiant, et sa timeline porte son propre
 * ordre aléatoire.
 */
private class FauxLecteur : SimpleBasePlayer(Looper.getMainLooper()) {

    /** Déplaçable si le vrai lecteur connaissait sa longueur ; un transcodage en direct ne l'est pas. */
    var deplacable: (MediaItem) -> Boolean = { !it.isRemoteTranscode() }
    var dureeUs: (MediaItem) -> Long = { C.TIME_UNSET }

    /** L'ordre de lecture aléatoire, par rangs ; celui de la file s'il n'est pas donné. */
    var ordreAleatoire: List<Int>? = null

    val sauts = mutableListOf<Pair<Int, Long>>()
    val remplacements = mutableListOf<Pair<Int, MediaItem>>()

    private var pistes = listOf<Piste>()
    private var index = 0
    private var positionMs = 0L
    private var melange = false

    /**
     * Avance la lecture, et laisse l'enveloppe l'apprendre.
     *
     * Un saut de position se signale en deux temps : la discontinuité tout de
     * suite, `onEvents` au passage suivant de la boucle. Entre les deux,
     * l'enveloppe tient encore des positions figées à l'ancienne valeur.
     */
    fun avancer(ms: Long) {
        positionMs = ms
        invalidateState()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * Joue le flux courant jusqu'au bout, puis enchaîne comme le vrai lecteur :
     * la même piste si elle se répète, la suivante sinon.
     *
     * C'est le dépassement de la durée qui fait qualifier la discontinuité de
     * transition automatique, et non un drapeau posé à la main.
     */
    fun finirLeFlux() {
        val courante = pistes[index]
        positionMs = Util.usToMs(courante.dureeUs)
        invalidateState()
        if (repetition != Player.REPEAT_MODE_ONE) index += 1
        positionMs = 0L
        invalidateState()
        shadowOf(Looper.getMainLooper()).idle()
    }

    override fun getState(): State {
        val courante = pistes.getOrNull(index)
        val commandes = Player.Commands.Builder().addAllCommands().apply {
            if (courante?.deplacable != true) {
                removeAll(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD)
            }
        }.build()
        return State.Builder()
            .setAvailableCommands(commandes)
            .setPlaylist(TimelineDeTest(pistes, ordreAleatoire ?: pistes.indices.toList()), Tracks.EMPTY, null)
            .setCurrentMediaItemIndex(index)
            .setContentPositionMs(positionMs)
            .setPlaybackState(if (pistes.isEmpty()) STATE_IDLE else STATE_READY)
            .setPlayWhenReady(true, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setShuffleModeEnabled(melange)
            .setRepeatMode(repetition)
            .setMaxSeekToPreviousPositionMs(3_000L)
            .setSeekBackIncrementMs(5_000L)
            .build()
    }

    private var repetition = Player.REPEAT_MODE_OFF

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repetition = repeatMode
        return Futures.immediateVoidFuture()
    }

    private fun piste(item: MediaItem) = Piste(item, deplacable(item), dureeUs(item))

    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        pistes = mediaItems.map(::piste)
        index = startIndex.coerceAtLeast(0)
        positionMs = 0L
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<*> {
        remplacements += fromIndex to mediaItems.single()
        pistes = pistes.toMutableList().apply { this[fromIndex] = piste(mediaItems.single()) }
        if (fromIndex == index) positionMs = 0L
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        pistes = pistes.toMutableList().apply { addAll(index.coerceAtMost(size), mediaItems.map(::piste)) }
        return Futures.immediateVoidFuture()
    }

    /** Le repli prépare le lecteur arrêté sur son erreur ; ce faux n'en a pas, et joue déjà. */
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        melange = shuffleModeEnabled
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (seekCommand == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) {
            index = (index - 1).coerceAtLeast(0)
            this.positionMs = 0L
        } else {
            sauts += mediaItemIndex to positionMs
            index = mediaItemIndex
            this.positionMs = positionMs.takeIf { it != C.TIME_UNSET } ?: 0L
        }
        return Futures.immediateVoidFuture()
    }
}

/** La timeline du faux lecteur : une période par piste, et l'ordre aléatoire qu'on lui donne. */
private class TimelineDeTest(private val pistes: List<Piste>, private val ordre: List<Int>) : Timeline() {

    override fun getWindowCount(): Int = pistes.size

    override fun getPeriodCount(): Int = pistes.size

    override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        if (shuffleModeEnabled && repeatMode == Player.REPEAT_MODE_OFF) {
            ordre.getOrNull(ordre.indexOf(windowIndex) + 1) ?: C.INDEX_UNSET
        } else {
            super.getNextWindowIndex(windowIndex, repeatMode, shuffleModeEnabled)
        }

    override fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        if (shuffleModeEnabled && repeatMode == Player.REPEAT_MODE_OFF) {
            ordre.getOrNull(ordre.indexOf(windowIndex) - 1) ?: C.INDEX_UNSET
        } else {
            super.getPreviousWindowIndex(windowIndex, repeatMode, shuffleModeEnabled)
        }

    override fun getFirstWindowIndex(shuffleModeEnabled: Boolean): Int =
        if (shuffleModeEnabled && ordre.isNotEmpty()) ordre.first() else super.getFirstWindowIndex(false)

    override fun getLastWindowIndex(shuffleModeEnabled: Boolean): Int =
        if (shuffleModeEnabled && ordre.isNotEmpty()) ordre.last() else super.getLastWindowIndex(false)

    override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
        val piste = pistes[windowIndex]
        return window.set(
            /* uid = */ piste.fenetre,
            /* mediaItem = */ piste.item,
            /* manifest = */ null,
            /* presentationStartTimeMs = */ C.TIME_UNSET,
            /* windowStartTimeMs = */ C.TIME_UNSET,
            /* elapsedRealtimeEpochOffsetMs = */ C.TIME_UNSET,
            /* isSeekable = */ piste.deplacable,
            /* isDynamic = */ false,
            /* liveConfiguration = */ null,
            /* defaultPositionUs = */ 0L,
            /* durationUs = */ piste.dureeUs,
            /* firstPeriodIndex = */ windowIndex,
            /* lastPeriodIndex = */ windowIndex,
            /* positionInFirstPeriodUs = */ 0L,
        )
    }

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
        val piste = pistes[periodIndex]
        return period.set(
            /* id = */ piste.periode,
            /* uid = */ piste.periode,
            /* windowIndex = */ periodIndex,
            /* durationUs = */ piste.dureeUs,
            /* positionInWindowUs = */ 0L,
            /* adPlaybackState = */ AdPlaybackState.NONE,
            /* isPlaceholder = */ false,
        )
    }

    override fun getIndexOfPeriod(uid: Any): Int = pistes.indexOfFirst { it.periode == uid }

    override fun getUidOfPeriod(periodIndex: Int): Any = pistes[periodIndex].periode
}
