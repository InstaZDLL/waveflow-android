package app.waveflow.playback

import android.content.Context
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.RadioStation
import app.waveflow.model.StreamRendering
import app.waveflow.testing.FREQUENCE
import app.waveflow.testing.OCTETS_PAR_ECHANTILLON
import app.waveflow.testing.TAILLE_ENTETE
import app.waveflow.testing.mkv
import app.waveflow.testing.remoteSong
import app.waveflow.testing.wav
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Les relances sur la vraie chaîne de lecture, telle que [PlaybackService]
 * l'assemble (`assemblerLeLecteur`), face à un `MockWebServer`.
 *
 * Le lecteur factice de `TranscodeSeekingPlayerTest` remplace une piste « sur
 * place » ; l'ExoPlayer, lui, ajoute la nouvelle source puis retire l'ancienne,
 * et c'est ce geste qui dérange l'ordre aléatoire. Il ne se voit qu'ici.
 *
 * La coupure réseau s'y joue pour de bon. Robolectric ne décode pas l'Opus, mais
 * le moteur audio lit du PCM sans décodeur : le serveur factice sert donc ses
 * « transcodages » en Matroska PCM, que la chaîne aiguille comme un transcodage
 * puisque c'est le marqueur qui en décide. Sans durée ni index, et en morceaux :
 * Media3 n'en connaît ni la longueur ni la durée, comme d'un Opus en direct, et
 * c'est ce qui décide de son geste après une coupure — un WAV, dont l'en-tête
 * dit la durée, le lui faisait rouvrir à l'octet atteint, chemin que la
 * production ne prend pas. La lecture y avance, le tampon s'y vide, et l'erreur
 * tombe là où elle tomberait sur un appareil. L'original est servi en WAV.
 *
 * Les renvois R1 à R30 pointent vers `docs/deplacement-dans-un-transcodage.md`.
 */
@RunWith(RobolectricTestRunner::class)
class TranscodeRelaunchChainTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private lateinit var server: MockWebServer
    private lateinit var mediaCache: RemoteMediaCache
    private lateinit var lecteur: TranscodeSeekingPlayer

    /** Une demande de flux reçue par le serveur factice, avec la plage demandée s'il y en a une. */
    private data class Demande(val piste: String, val format: String?, val decalageMs: Long, val plage: String?)

    private val demandes: MutableList<Demande> = CopyOnWriteArrayList()

    /** Ce que le serveur répond à une demande de flux ; ne répond jamais par défaut. */
    @Volatile
    private var repondre: (Demande) -> MockResponse = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }

    @Volatile
    private var nonFacturee = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val demande = Demande(
                    piste = url.pathSegments.last().removePrefix("ticket-"),
                    format = url.queryParameter("format"),
                    decalageMs = url.queryParameter("offset_ms")?.toLong() ?: 0L,
                    plage = request.getHeader("Range"),
                )
                demandes += demande
                return repondre(demande)
            }
        }
        server.start()

        File(app.cacheDir, "media-serveur").deleteRecursively()
        mediaCache = RemoteMediaCache(app)
        lecteur = assemblerLeLecteur(
            context = app,
            dataSourceFactory = mediaCache.dataSourceFactory(resolveur),
            liaisonNonFacturee = { nonFacturee },
            annoncerRepli = {},
            hasard = Random(SEMENCE),
        )
    }

    @After
    fun tearDown() {
        lecteur.release()
        ecouler()
        mediaCache.release()
        server.shutdown()
    }

    /** Le marqueur vers le serveur factice, rendu et décalage compris, comme le vrai résolveur. */
    private val resolveur = ResolvingDataSource.Resolver { dataSpec ->
        val trackId = trackIdOfRemoteUri(dataSpec.uri) ?: return@Resolver dataSpec
        val rendu = dataSpec.uri.query?.let { "?$it" }.orEmpty()
        dataSpec.withUri(server.url("/api/v2/stream/ticket-$trackId$rendu").toString().toUri())
    }

    private fun transcode(id: String = PISTE): MediaItem =
        remoteSong(id = id, durationMs = DUREE_MS).toMediaItem().withRendering(StreamRendering("opus", 96))

    private fun original(id: String = PISTE): MediaItem = remoteSong(id = id, durationMs = DUREE_MS).toMediaItem()

    private val transcodees get() = demandes.toList().filter { it.format != null }

    /** Les demandes de reprise, sans les réouvertures à l'octet atteint que Media3 y ajoute. */
    private val reprises get() = transcodees.filter { it.decalageMs > 0L && it.plage == null }

    // --- L'ordre aléatoire (#86) ---

    /**
     * Une file assez longue pour qu'un ordre dérangé ne retombe pas sur l'ancien
     * par hasard : l'ExoPlayer insère la nouvelle source à une place tirée
     * parmi `n + 1`, et l'ordre ne survit que si elle tombe juste avant ou juste
     * après l'ancienne — 2 chances sur 31 par remplacement.
     */
    private fun jouerEnAleatoire() {
        lecteur.setMediaItems(listOf(transcode()) + List(FILE - 1) { transcode("autre-$it") })
        lecteur.shuffleModeEnabled = true
        lecteur.prepare()
        lecteur.play()
        attendre("la première demande") { demandes.isNotEmpty() }
    }

    /** L'ordre de lecture aléatoire tel que le voit la session, par identifiant de piste. */
    private fun ordreAleatoire(): List<String> {
        val timeline = lecteur.currentTimeline
        val ordre = mutableListOf<String>()
        var index = timeline.getFirstWindowIndex(true)
        while (index != C.INDEX_UNSET) {
            ordre += timeline.getWindow(index, Timeline.Window()).mediaItem.mediaId
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true)
        }
        return ordre
    }

    @Test
    fun `une relance en aleatoire garde l'ordre tire`() {
        // R1 et R12 : la relance reste sur la piste, et ce qui la suit reste
        // ce qui la suivait. Trois relances, pour qu'un tirage chanceux ne
        // fasse pas passer le test sans le correctif.
        jouerEnAleatoire()
        val avant = ordreAleatoire()

        for (cible in listOf(60_000L, 133_000L, 200_000L)) {
            lecteur.seekTo(cible)
            avancer(TranscodeSeekingPlayer.COALESCENCE_MS)
            attendre("la relance à $cible") { demandes.any { it.piste == PISTE && it.decalageMs == cible } }

            assertEquals("après la relance à $cible", avant, ordreAleatoire())
        }
    }

    @Test
    fun `une piste relancee qu'on quitte garde sa place dans l'ordre tire`() {
        // R14 : la piste quittée retrouve son marqueur nu par un remplacement,
        // qui dérangeait l'ordre comme une relance. Trois pistes quittées.
        jouerEnAleatoire()
        val avant = ordreAleatoire()

        repeat(3) { tour ->
            val piste = lecteur.currentMediaItem!!.mediaId.removePrefix("remote:")
            lecteur.seekTo(133_000L)
            avancer(TranscodeSeekingPlayer.COALESCENCE_MS)
            attendre("la relance de $piste") { demandes.any { it.piste == piste && it.decalageMs == 133_000L } }

            lecteur.seekToNextMediaItem()
            ecouler()

            assertEquals("après avoir quitté la piste n° ${tour + 1}", avant, ordreAleatoire())
        }
    }

    @Test
    fun `a chaque etape d'un remplacement, la nouvelle source prend la place de l'ancienne`() {
        // R1, R12 et R14 : l'ExoPlayer envoie au fil de lecture l'ordre de
        // l'étape intermédiaire — la nouvelle source ajoutée, l'ancienne pas
        // encore retirée. Glissée entre la courante et la suivante, la
        // nouvelle fait retirer la suivante qu'il préparait ou lisait déjà ;
        // l'ordre reposé à la fin ne rattrape pas cette coupure, et les deux
        // tests qui précèdent, qui ne voient que l'ordre final, non plus.
        //
        // L'ordre tiré est posé à la main, avec une graine : le résultat ne
        // dépend pas du hasard. L'espion tire lui-même dans l'ordre en vigueur,
        // ce qui avance son hasard : il juge cet ordre, non le tirage exact
        // que fera l'ExoPlayer.
        lecteur.release()
        val exoPlayer = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.dataSourceFactory(resolveur)))
            .build()
        val espion = EspionDOrdre(exoPlayer)
        lecteur = TranscodeSeekingPlayer(espion)
        lecteur.setMediaItems(listOf(transcode()) + List(ORDRE_TIRE.size - 1) { transcode("autre-$it") })
        exoPlayer.setShuffleOrder(DefaultShuffleOrder(ORDRE_TIRE, SEMENCE_ORDRE))
        lecteur.shuffleModeEnabled = true
        lecteur.prepare()
        lecteur.play()
        attendre("la première demande") { demandes.isNotEmpty() }

        // Une relance de la courante, puis la piste quittée remise à nu (R14).
        lecteur.seekTo(133_000L)
        avancer(TranscodeSeekingPlayer.COALESCENCE_MS)
        attendre("la relance") { demandes.any { it.piste == PISTE && it.decalageMs == 133_000L } }
        lecteur.seekToNextMediaItem()
        attendre("la piste quittée remise à nu") { espion.intermediaires.size >= 2 }

        espion.intermediaires.forEach { (index, ordre) ->
            assertEquals("la nouvelle source du rang $index suit l'ancienne", index + 1, ordre.getNextIndex(index))
        }
    }

    // --- La coupure réseau (#60) ---

    /** Un transcodage en direct : ni longueur ni plages, comme le serveur. */
    private fun flux(secondes: Int, coupe: Boolean): MockResponse =
        MockResponse()
            .setHeader("Accept-Ranges", "none")
            .setChunkedBody(Buffer().write(mkv(secondes)), TAILLE_DES_MORCEAUX)
            .apply { if (coupe) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }

    /** Ce que le serveur répond à une plage sur un transcodage en cours (`src/media/mod.rs`). */
    private fun plageRefusee(): MockResponse = MockResponse().setResponseCode(416).setHeader("Accept-Ranges", "none")

    private fun Demande.rouvreEnRoute(): Boolean = plage != null && plage != "bytes=0-"

    /**
     * Le premier flux de la piste se coupe en son milieu, à 30 s, chaque fois
     * qu'on le redemande du début ; une plage sur un transcodage est refusée,
     * comme le fait le serveur. [reprise] dit ce que reçoivent les demandes
     * décalées et l'original.
     */
    private fun couperPuis(reprise: (Demande) -> MockResponse) {
        repondre = { demande ->
            when {
                demande.format != null && demande.rouvreEnRoute() -> plageRefusee()
                demande.decalageMs == 0L && demande.format != null -> flux(PREMIER_FLUX_S, coupe = true)
                else -> reprise(demande)
            }
        }
    }

    private fun jouer(item: MediaItem = transcode()) {
        lecteur.setMediaItems(listOf(item))
        lecteur.prepare()
        lecteur.play()
    }

    @Test
    fun `une coupure dans un transcodage reprend la ou le son s'est tu`() {
        // R25 : sans reprise, Media3 rechargeait le flux depuis le début — et,
        // le serveur factice coupant de nouveau, sans fin.
        couperPuis { flux(PREMIER_FLUX_S, coupe = false) }
        jouer()

        attendre("la reprise") { reprises.isNotEmpty() }
        val reprise = reprises.single()
        assertTrue(
            "reprise à ${reprise.decalageMs} ms, la coupure est à 30 s",
            reprise.decalageMs in (COUPURE_MS - 1_000L)..COUPURE_MS,
        )
        assertEquals("même rendu", "opus", reprise.format)

        attendre("la lecture au-delà de la reprise") { lecteur.currentPosition > reprise.decalageMs + 5_000L }
        assertNull(lecteur.playerError)
        assertEquals(
            "le début n'a été demandé qu'une fois",
            1,
            transcodees.count {
                it.decalageMs == 0L &&
                    it.plage == null
            },
        )
    }

    @Test
    fun `une reprise ne passe ni par une erreur annoncee ni par un changement de piste`() {
        // R27 : l'écran dirait « injoignable » avant de reprendre, et
        // l'historique compterait deux fois le morceau (R5).
        couperPuis { flux(PREMIER_FLUX_S, coupe = false) }
        val erreurs = mutableListOf<PlaybackException>()
        val transitions = mutableListOf<Int>()
        lecteur.addListener(
            object : Player.Listener {
                override fun onPlayerErrorChanged(error: PlaybackException?) {
                    error?.let(erreurs::add)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    transitions += reason
                }
            },
        )
        jouer()
        attendre("la piste posée") { transitions.isNotEmpty() }
        transitions.clear()

        attendre("la lecture au-delà de la reprise") { reprises.isNotEmpty() && lecteur.currentPosition > COUPURE_MS }
        ecouler()

        assertEquals(emptyList<PlaybackException>(), erreurs)
        assertEquals(emptyList<Int>(), transitions)
    }

    /**
     * Un fichier entier, qui accepte les plages : coupé en son milieu la
     * première fois, rouvert à l'octet atteint ensuite.
     *
     * Servi en morceaux, comme le transcodage : un corps à longueur fixe coupé
     * en son milieu n'a pas fait rouvrir le flux sur ce banc — une seule
     * demande, la lecture menée jusqu'à la fin —, cause non élucidée.
     */
    private fun servirEnFichierCoupe() {
        val octets = wav(PREMIER_FLUX_S)
        repondre = { demande ->
            val debut = demande.plage?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
            val reponse = MockResponse()
                .setHeader("Accept-Ranges", "bytes")
                .setChunkedBody(Buffer().write(octets, debut, octets.size - debut), TAILLE_DES_MORCEAUX)
            if (debut == 0) {
                reponse.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                reponse.setResponseCode(206)
                    .setHeader("Content-Range", "bytes $debut-${octets.size - 1}/${octets.size}")
            }
        }
    }

    /**
     * Le flux rouvert à l'octet atteint, puis lu au-delà de la coupure.
     *
     * Le témoin est ce que le lecteur a chargé, pas sa position : seule la
     * plage peut lui avoir apporté le son d'après la coupure, le premier flux
     * s'arrêtant à elle. Sa position ne dit rien de tel sous Robolectric. La
     * tête de lecture d'un `AudioTrack` y compte les octets reçus, et
     * `AudioTrackPositionTracker` (media3 1.11.1) extrapole la position sur
     * `Clock.nanoTime`, le temps réel, quand la boucle du lecteur suit une
     * horloge que le test pousse. Selon la charge, la position bondit au bout
     * de ce qui est chargé, ou avance au pas du temps réel : il fallait alors
     * trente-cinq secondes réelles pour dépasser la coupure, plus que le délai
     * de [attendre], le flux étant lu en entier dès les premiers tours (#138).
     */
    private fun assertRouvertALOctetAtteint() {
        attendre("le flux lu au-delà de la coupure") { lecteur.bufferedPosition > COUPURE_MS + 5_000L }

        assertTrue("rouvert par une plage", demandes.any { it.rouvreEnRoute() })
        assertEquals("aucune relance", emptyList<Demande>(), demandes.filter { it.decalageMs > 0L })
        assertNull(lecteur.playerError)
    }

    @Test
    fun `une coupure dans l'original se rouvre a l'octet atteint, comme avant`() {
        // R26 : l'original accepte les plages. Rien à relancer, et rien ne doit
        // l'être.
        servirEnFichierCoupe()
        jouer(original())

        assertRouvertALOctetAtteint()
    }

    @Test
    fun `une coupure dans un transcodage servi entier se rouvre a l'octet atteint`() {
        // R25 : le serveur avait le transcodage entier, et l'a servi comme un
        // fichier. La plage marche ; relancer coûterait un transcodage, et un
        // 429 si le compte est déjà au plafond.
        servirEnFichierCoupe()
        jouer()

        assertRouvertALOctetAtteint()
    }

    @Test
    fun `une coupure qui dure finit en panne du reseau, sans boucler`() {
        // R30 : la demande de reprise reste sans réponse — la liaison tombe
        // sitôt la demande partie. Media3 la retente jusqu'à son seuil, puis
        // rend une panne du réseau ; la reprise ne s'en mêle plus.
        couperPuis { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        jouer()

        attendre("la panne") { lecteur.playerError != null }
        val apresLaPanne = demandes.size
        laisserPartir()

        assertEquals("une seule reprise", 1, reprises.map { it.decalageMs }.distinct().size)
        assertEquals("plus rien après la panne", apresLaPanne, demandes.size)
        assertEquals(PlaybackFailure.Unreachable, lecteur.playerError!!.toPlaybackFailure())
    }

    @Test
    fun `un flux qui coupe sans cesse s'arrete a la troisieme reprise`() {
        // R30 : chaque reprise ne rend qu'une seconde avant de couper de
        // nouveau ; trois reprises sans écoute, et la quatrième coupure remonte.
        couperPuis { flux(2, coupe = true) }
        jouer()

        attendre("la panne") { lecteur.playerError != null }
        laisserPartir()

        assertEquals(TranscodeSeekingPlayer.REPRISES_SANS_ECOUTE_MAX, reprises.size)
        assertEquals(PlaybackFailure.Unreachable, lecteur.playerError!!.toPlaybackFailure())
    }

    @Test
    fun `une reprise refusee jusqu'au bout reprend l'original a la position de la coupure`() {
        // R29 : la reprise est une demande de transcodage ; refusée, elle suit
        // les règles du 429, repli compris, à la position où le son s'est tu.
        nonFacturee = true
        val octets = wav(DUREE_MS.toInt() / 1_000)
        couperPuis { demande ->
            if (demande.format == null) {
                // L'original, plages comprises, comme le serveur.
                val debut = demande.plage?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                MockResponse()
                    .setResponseCode(if (debut == 0) 200 else 206)
                    .setHeader("Accept-Ranges", "bytes")
                    .setHeader("Content-Range", "bytes $debut-${octets.size - 1}/${octets.size}")
                    .setBody(Buffer().write(octets, debut, octets.size - debut))
                    // Le lecteur ouvre l'original au début, le temps d'en lire
                    // l'en-tête, puis se place à la coupure. Servi d'un bloc,
                    // ce début arrivait parfois assez vite pour que la coupure
                    // tombe dans ce qui était déjà chargé : le lecteur s'y
                    // plaçait sans plage, et l'attente qui suit dépassait son
                    // délai (#138). Au compte-gouttes, l'en-tête arrive, la
                    // coupure jamais.
                    .apply { if (debut == 0) throttleBody(DEBUT_LENT_OCTETS, 1L, TimeUnit.SECONDS) }
            } else {
                MockResponse().setResponseCode(429).setHeader("Retry-After", "1")
            }
        }
        jouer()

        // L'original se déplace nativement : la plage demandée dit l'instant
        // d'où il repart, à l'octet près.
        attendre("l'original rouvert à la coupure") { demandes.any { it.format == null && it.plage != null } }
        val reprise = reprises.first()
        val debut = demandes.first { it.format == null && it.plage != null }.plage!!
            .removePrefix("bytes=").substringBefore('-').toLong()
        attendre("la lecture de l'original") { lecteur.currentPosition > reprise.decalageMs + 1_000L }

        assertEquals("quatre demandes de reprise refusées", TranscodeRefusalPolicy.RELANCES_MAX + 1, reprises.size)
        assertEquals(
            "l'original repart de la coupure",
            TAILLE_ENTETE + reprise.decalageMs * FREQUENCE * OCTETS_PAR_ECHANTILLON / 1_000L,
            debut,
        )
        assertNull(lecteur.playerError)
    }

    // --- Un segment qui finit, ou qu'on redemande (#61) ---

    /**
     * Le serveur rend le morceau, ou ce qu'il en reste à partir du décalage
     * demandé ; redemandé depuis le début, il se tait. Le retour au début se lit
     * ainsi sur un lecteur arrêté là, qui attend : la position bondit sur ce
     * banc (voir [assertRouvertALOctetAtteint]), et une lecture qui repartirait
     * pourrait finir une seconde fois avant qu'on l'ait vue.
     */
    private fun servirLeMorceau() {
        repondre = { demande ->
            if (demande.decalageMs == 0L && fluxDemandes(0L, demande.piste) > 1) {
                MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            } else {
                flux(((DUREE_MS - demande.decalageMs) / 1_000L).toInt(), coupe = false)
            }
        }
    }

    /** Le début du morceau redemandé une seule fois, et le lecteur qui l'attend pour jouer. */
    private fun assertRepartDuDebut() {
        attendre("le début redemandé") { fluxDemandes(0L) == 2 }
        laisserPartir()

        assertEquals("à l'ouverture, puis au retour", 2, fluxDemandes(0L))
        assertEquals(0L, lecteur.currentPosition)
        assertEquals(Player.STATE_BUFFERING, lecteur.playbackState)
        assertTrue(lecteur.playWhenReady)
    }

    /** Les flux demandés pour [piste] à partir de [decalageMs]. */
    private fun fluxDemandes(decalageMs: Long, piste: String = PISTE): Int =
        demandes.count { it.piste == piste && it.decalageMs == decalageMs }

    private fun sauterA(cibleMs: Long) {
        lecteur.seekTo(cibleMs)
        attendre("la relance à $cibleMs") { fluxDemandes(cibleMs) == 1 }
        attendre("la lecture après $cibleMs") { lecteur.currentPosition > cibleMs + 500L }
    }

    /** Joue le dernier morceau de la file, relancé près de sa fin, jusqu'au bout. */
    private fun finirSurUnSegment() {
        servirLeMorceau()
        jouer()
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }
        sauterA(PRES_DE_LA_FIN_MS)
        attendre("la fin de la file") { lecteur.playbackState == Player.STATE_ENDED }
    }

    @Test
    fun `repeter un titre depuis un segment ne redemande que le debut du morceau`() {
        // R12 : l'ExoPlayer préparait d'avance la répétition du segment,
        // plusieurs fois, autant de transcodages pour rien.
        servirLeMorceau()
        lecteur.setMediaItems(listOf(transcode(), transcode("suivante")))
        lecteur.prepare()
        lecteur.play()
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }
        val modes = mutableListOf<Int>()
        val transitions = mutableListOf<Int>()
        val pauses = mutableListOf<Boolean>()
        lecteur.addListener(
            object : Player.Listener {
                override fun onRepeatModeChanged(repeatMode: Int) {
                    modes += repeatMode
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    transitions += reason
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    pauses += playWhenReady
                }
            },
        )

        lecteur.seekTo(PRES_DE_LA_FIN_MS)

        assertRepartDuDebut()
        assertEquals("le segment, une seule fois", 1, fluxDemandes(PRES_DE_LA_FIN_MS))
        assertEquals("la même piste", 0, lecteur.currentMediaItemIndex)
        assertEquals("la répétition choisie", Player.REPEAT_MODE_ONE, lecteur.repeatMode)
        assertEquals("elle n'a jamais paru changer", emptyList<Int>(), modes)
        assertEquals("aucune pause publiée", emptyList<Boolean>(), pauses)
        // L'historique compte une écoute par répétition : une et une seule.
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT), transitions)
    }

    @Test
    fun `une file d'un seul titre qui se repete ne redemande pas le segment non plus`() {
        // R12 : sous « tout répéter », la suivante d'un titre seul est lui-même.
        servirLeMorceau()
        jouer()
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }

        lecteur.seekTo(PRES_DE_LA_FIN_MS)
        avancer(TranscodeSeekingPlayer.COALESCENCE_MS)
        assertEquals(Player.REPEAT_MODE_ALL, lecteur.repeatMode)
        assertTrue("« suivant » reste offert", lecteur.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))

        assertRepartDuDebut()
        assertEquals("le segment, une seule fois", 1, fluxDemandes(PRES_DE_LA_FIN_MS))
    }

    @Test
    fun `suivant, dans un segment d'une file d'un seul titre qui se repete, revient au debut`() {
        servirLeMorceau()
        jouer()
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }
        sauterA(MILIEU_MS)

        lecteur.seekToNext()

        assertRepartDuDebut()
        assertEquals("le segment, une seule fois", 1, fluxDemandes(MILIEU_MS))
    }

    @Test
    fun `la repetition suspendue par un segment suit la file, radio comprise`() {
        // R12, et D12 de docs/radios.md : une radio ne se répète pas, et la
        // répétition choisie revient avec la piste d'après.
        servirLeMorceau()
        lecteur.release()
        val exoPlayer = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.dataSourceFactory(resolveur)))
            .build()
        lecteur = TranscodeSeekingPlayer(exoPlayer)
        exoPlayer.addListener(RepetitionHorsDuDirect(exoPlayer))
        lecteur.setMediaItems(listOf(transcode(), transcode("suivante")))
        lecteur.prepare()
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        ecouler()
        lecteur.seekTo(MILIEU_MS)
        attendre("la relance") { fluxDemandes(MILIEU_MS) == 1 }
        assertEquals("suspendue", Player.REPEAT_MODE_OFF, exoPlayer.repeatMode)
        assertTrue(exoPlayer.pauseAtEndOfMediaItems)

        lecteur.seekToNextMediaItem()
        ecouler()
        assertEquals("rendue à la piste suivante", Player.REPEAT_MODE_ONE, exoPlayer.repeatMode)
        assertEquals(false, exoPlayer.pauseAtEndOfMediaItems)

        lecteur.seekTo(MILIEU_MS)
        attendre("la seconde relance") { fluxDemandes(MILIEU_MS, "suivante") == 1 }
        lecteur.setMediaItems(listOf(RadioStation("a", "Station", server.url("/radio").toString(), null).toMediaItem()))
        ecouler()
        assertEquals("aucune pendant la radio", Player.REPEAT_MODE_OFF, lecteur.repeatMode)
        assertEquals(Player.REPEAT_MODE_OFF, exoPlayer.repeatMode)

        lecteur.setMediaItems(listOf(transcode()))
        ecouler()
        assertEquals("de retour avec la piste", Player.REPEAT_MODE_ONE, lecteur.repeatMode)
        assertEquals(Player.REPEAT_MODE_ONE, exoPlayer.repeatMode)
    }

    /** Un segment répété, suivi d'une autre piste, sur un ExoPlayer que le test tient. */
    private fun repeterUnSegment(decalageMs: Long): EspionDEcouteurs {
        servirLeMorceau()
        lecteur.release()
        val espion = EspionDEcouteurs(
            ExoPlayer.Builder(app)
                .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.dataSourceFactory(resolveur)))
                .build(),
        )
        lecteur = TranscodeSeekingPlayer(espion)
        lecteur.setMediaItems(listOf(transcode(), transcode("suivante")))
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        lecteur.prepare()
        ecouler()
        lecteur.seekTo(decalageMs)
        attendre("la relance") { fluxDemandes(decalageMs) == 1 }
        return espion
    }

    @Test
    fun `une pause demandee quand le segment repete finit n'est pas perdue`() {
        // R12 : l'ExoPlayer annonce le bout même en pause ; la minuterie de
        // veille, tombée là, ne doit pas voir la lecture repartir.
        val espion = repeterUnSegment(MILIEU_MS)
        lecteur.play()
        ecouler()
        lecteur.pause()
        ecouler()

        espion.annoncerLeBout()

        attendre("le début redemandé") { fluxDemandes(0L) == 2 }
        assertEquals(false, lecteur.playWhenReady)
        assertEquals(0L, lecteur.currentPosition)
    }

    @Test
    fun `un segment repete que l'ExoPlayer quitte malgre tout repart du debut`() {
        // R12 : une pause demandée à l'instant du bout masque celle de
        // l'ExoPlayer, et la reprise passe à la suivante.
        val espion = repeterUnSegment(PRES_DE_LA_FIN_MS)
        espion.ignorerLArretAuBout()

        lecteur.play()

        assertRepartDuDebut()
        assertEquals("la même piste", 0, lecteur.currentMediaItemIndex)
        assertEquals(Player.REPEAT_MODE_ONE, lecteur.repeatMode)
    }

    @Test
    fun `la repetition retiree pendant un segment laisse passer a la suivante`() {
        servirLeMorceau()
        lecteur.setMediaItems(listOf(transcode(), transcode("suivante")))
        lecteur.prepare()
        lecteur.play()
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }
        lecteur.seekTo(MILIEU_MS)
        attendre("la relance") { fluxDemandes(MILIEU_MS) == 1 }

        lecteur.repeatMode = Player.REPEAT_MODE_OFF
        lecteur.seekTo(PRES_DE_LA_FIN_MS)
        attendre("la suivante jouée") { lecteur.currentMediaItemIndex == 1 && lecteur.currentPosition > 500L }

        assertEquals(Player.REPEAT_MODE_OFF, lecteur.repeatMode)
        assertTrue(lecteur.playWhenReady)
    }

    @Test
    fun `revenir plusieurs fois au meme instant repart a chaque fois`() {
        // R7 et R15 : la boucle A-B revient toujours en A, début du segment dès
        // son premier tour. Le relancer là ne rechargeait rien : même URI.
        servirLeMorceau()
        jouer()
        attendre("le morceau ouvert") { lecteur.bufferedPosition > 500L }
        sauterA(MILIEU_MS)

        for (tour in 2..4) {
            attendre("B, au tour $tour") { lecteur.currentPosition > MILIEU_MS + 2_000L }
            lecteur.seekTo(MILIEU_MS)
            assertTrue("en A : ${lecteur.currentPosition}", lecteur.currentPosition in MILIEU_MS..MILIEU_MS + 1_000L)

            attendre("le flux redemandé, au tour $tour") { fluxDemandes(MILIEU_MS) == tour }
        }
        laisserPartir()
        assertEquals("un flux par tour", 4, fluxDemandes(MILIEU_MS))
    }

    @Test
    fun `lecture, sur un segment fini, repart du debut d'un seul appui`() {
        // R9 : la relance remplaçait la piste d'un lecteur fini, qui le restait.
        finirSurUnSegment()

        Util.handlePlayButtonAction(lecteur)

        assertRepartDuDebut()
    }

    @Test
    fun `un saut au curseur, sur un segment fini, repart de la cible`() {
        finirSurUnSegment()

        sauterA(MILIEU_MS)
    }

    @Test
    fun `un saut au curseur, sur un morceau fini sans segment, repart de la cible`() {
        repondre = { flux(2, coupe = false) }
        jouer()
        attendre("la fin de la file") { lecteur.playbackState == Player.STATE_ENDED }

        servirLeMorceau()
        sauterA(MILIEU_MS)
    }

    @Test
    fun `precedent, sur un segment fini, repart du debut`() {
        finirSurUnSegment()

        lecteur.seekToPrevious()

        assertRepartDuDebut()
    }

    /**
     * Écoule les messages de toutes les boucles encore vivantes, sans avancer
     * l'horloge : ExoPlayer tient sa machine à états sur un fil à lui.
     */
    private fun ecouler() {
        shadowOf(Looper.getMainLooper()).idle()
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    /** Avance l'horloge du lecteur, puis écoule ce qu'elle a rendu dû. */
    private fun avancer(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        ecouler()
    }

    /**
     * Laisse au lecteur et aux fils réels le temps d'agir encore : une demande
     * de trop arriverait là. Vingt secondes d'horloge du lecteur — au-delà du
     * plus long délai de relance de Media3 (5 s) — et deux secondes réelles,
     * pour que le réseau ait le temps de porter une demande partie au dernier
     * pas. Une borne de temps, pas un signal : une demande plus lente encore
     * échapperait à l'assertion.
     */
    private fun laisserPartir() {
        repeat(LAISSER_PARTIR_TOURS) {
            avancer(LAISSER_PARTIR_PAS_MS)
            Thread.sleep(LAISSER_PARTIR_PAUSE_MS)
        }
    }

    /**
     * Fait tourner le lecteur, son horloge par petits pas, jusqu'à [condition].
     * Bornée en temps réel : un état qui n'arriverait plus fait échouer le test.
     */
    private fun attendre(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (System.nanoTime() < echeance) {
            avancer(PAS_MS)
            if (condition()) return
            Thread.sleep(PAUSE_MS)
        }
        fail(
            "Délai dépassé en attendant : $quoi (position ${lecteur.currentPosition}, " +
                "chargé jusqu'à ${lecteur.bufferedPosition}, état ${lecteur.playbackState}, " +
                "erreur ${lecteur.playerError}, demandes : ${demandes.toList()})",
        )
    }

    private companion object {
        const val DUREE_MS = 245_000L
        const val PISTE = "c07f8d98"
        const val FILE = 30
        val ORDRE_TIRE = intArrayOf(3, 0, 6, 1, 7, 2, 5, 4)
        const val SEMENCE_ORDRE = 86L
        const val SEMENCE = 60
        const val TIMEOUT_S = 20L
        const val PAS_MS = 50L
        const val PAUSE_MS = 5L
        const val LAISSER_PARTIR_TOURS = 40
        const val LAISSER_PARTIR_PAS_MS = 500L
        const val LAISSER_PARTIR_PAUSE_MS = 50L

        const val MILIEU_MS = 70_000L

        /** Trois secondes avant la fin : le segment est chargé en entier bien avant de finir. */
        const val PRES_DE_LA_FIN_MS = DUREE_MS - 3_000L

        /** Le premier flux dure une minute, et se coupe en son milieu. */
        const val PREMIER_FLUX_S = 60
        const val COUPURE_MS = PREMIER_FLUX_S * 1_000L / 2
        const val TAILLE_DES_MORCEAUX = 4_096

        /** Un kilo-octet par seconde : l'en-tête d'un WAV, et un seizième de seconde de son. */
        const val DEBUT_LENT_OCTETS = 1_024L
    }
}

/**
 * Un ExoPlayer qui relève, à chaque remplacement, l'ordre que l'ExoPlayer
 * tirera de l'ordre en vigueur pour l'étape intermédiaire : la nouvelle source
 * ajoutée juste derrière l'ancienne (`cloneAndInsert(index + 1, 1)`), comme le
 * fait `ExoPlayerImpl.replaceMediaItems` en 1.11.1.
 */
private class EspionDOrdre(private val exoPlayer: ExoPlayer) : ExoPlayer by exoPlayer {

    /** Le rang remplacé, et l'ordre intermédiaire qu'en aurait tiré l'ExoPlayer. */
    val intermediaires = mutableListOf<Pair<Int, ShuffleOrder>>()

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) {
        intermediaires += index to exoPlayer.shuffleOrder.cloneAndInsert(index + 1, 1)
        exoPlayer.replaceMediaItem(index, mediaItem)
    }
}

/**
 * Un ExoPlayer dont le test provoque les deux issues d'une pause tombée au bout
 * d'une piste : ce bout annoncé quand même, ou passé sans arrêt.
 */
private class EspionDEcouteurs(private val exoPlayer: ExoPlayer) : ExoPlayer by exoPlayer {

    private val ecouteurs = mutableListOf<Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        ecouteurs += listener
        exoPlayer.addListener(listener)
    }

    private var sansArret = false

    /** L'enveloppe redemande l'arrêt à chaque changement de la file : il faut le refuser, pas seulement l'ôter. */
    fun ignorerLArretAuBout() {
        sansArret = true
        exoPlayer.pauseAtEndOfMediaItems = false
    }

    override fun setPauseAtEndOfMediaItems(pauseAtEndOfMediaItems: Boolean) {
        exoPlayer.pauseAtEndOfMediaItems = pauseAtEndOfMediaItems && !sansArret
    }

    fun annoncerLeBout() = ecouteurs.toList().forEach {
        it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
    }
}
