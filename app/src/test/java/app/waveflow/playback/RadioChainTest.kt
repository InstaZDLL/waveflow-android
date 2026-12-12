package app.waveflow.playback

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.ResolvingDataSource
import androidx.test.core.app.ApplicationProvider
import app.waveflow.model.RadioStation
import app.waveflow.testing.mkv
import app.waveflow.testing.wav
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import kotlin.math.abs
import kotlin.random.Random

/**
 * Une radio sur la vraie chaîne de lecture, telle que [PlaybackService]
 * l'assemble (`assemblerLeLecteur`), face à une station factice
 * (`MockWebServer`). Les renvois D1 à D17 pointent vers `docs/radios.md`.
 *
 * La station sert du Matroska PCM sans durée ni index : Media3 n'en connaît ni
 * la longueur ni la durée, et le tient pour un direct, comme le MP3 ou l'AAC
 * d'une vraie station, mais le moteur audio le lit sous Robolectric sans
 * décodeur (voir `TranscodeRelaunchChainTest`). La lecture y avance, le tampon
 * s'y vide, et une coupure s'y joue pour de bon.
 */
@RunWith(RobolectricTestRunner::class)
class RadioChainTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private lateinit var server: MockWebServer
    private lateinit var mediaCache: RemoteMediaCache
    private lateinit var lecteur: TranscodeSeekingPlayer

    /** Une demande reçue par la station : son chemin, et l'heure du lecteur à son arrivée. */
    private data class Demande(val chemin: String, val heureMs: Long)

    private val demandes: MutableList<Demande> = CopyOnWriteArrayList()

    /** Ce que la station répond ; un flux sans fin par défaut. */
    @Volatile
    private var repondre: (Demande) -> MockResponse = { flux(LONG_FLUX_S) }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val demande = Demande(request.requestUrl!!.encodedPath, SystemClock.uptimeMillis())
                demandes += demande
                return repondre(demande)
            }
        }
        server.start()

        File(app.cacheDir, "media-serveur").deleteRecursively()
        mediaCache = RemoteMediaCache(app)
        lecteur = assemblerLeLecteur(
            context = app,
            dataSourceFactory = mediaCache.dataSourceFactory(ResolvingDataSource.Resolver { it }),
            liaisonNonFacturee = { false },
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

    private fun station(id: String = STATION) =
        RadioStation(id = id, name = "Station $id", streamUrl = server.url("/radio/$id").toString(), artworkUri = null)

    private fun jouer(item: MediaItem = station().toMediaItem()) {
        lecteur.setMediaItems(listOf(item))
        lecteur.prepare()
        lecteur.play()
    }

    /** Un direct : ni longueur ni plages, servi en morceaux, coupé en son milieu si [coupe]. */
    private fun flux(secondes: Int, coupe: Boolean = false): MockResponse =
        MockResponse()
            .setHeader("Content-Type", "audio/x-matroska")
            .setChunkedBody(Buffer().write(mkv(secondes)), TAILLE_DES_MORCEAUX)
            .apply { if (coupe) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }

    private fun demandesDe(id: String = STATION) = demandes.filter { it.chemin == "/radio/$id" }

    // --- Le flux (D6, D11, D14) ---

    @Test
    fun `le flux d'une radio ne passe pas par le cache, meme quand la station annonce sa longueur`() {
        // D6 : un flux sans fin remplirait le cache des pistes du serveur.
        // Sans longueur, Media3 ne l'y écrit pas de lui-même
        // (FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN) ; c'est la station qui annonce
        // un Content-Length que seule sa propre source tient à l'écart.
        repondre = {
            MockResponse()
                .setHeader("Content-Type", "audio/x-matroska")
                .setBody(Buffer().write(mkv(LONG_FLUX_S)))
        }
        jouer()
        attendre("dix secondes chargées") { lecteur.bufferedPosition > 10_000L }

        // Le cache ne compte un fragment qu'une fois fermé, à 5 Mo : pendant
        // l'écoute, c'est le fichier en cours d'écriture qui trahirait le flux.
        val ecrits = File(app.cacheDir, "media-serveur").walk()
            .filter { it.isFile && it.name.endsWith(".exo") }
            .sumOf { it.length() }
        assertEquals("octets du flux écrits dans le cache", 0L, ecrits)
    }

    @Test
    fun `une adresse http sans identifiant de station n'entre pas dans le cache`() {
        // D6 : un autre contrôleur pose une adresse http sous un identifiant
        // quelconque. L'application n'en pose que pour une station : elle est
        // lue comme une station, et n'écrit rien dans le cache des pistes.
        repondre = {
            MockResponse()
                .setHeader("Content-Type", "audio/x-matroska")
                .setBody(Buffer().write(mkv(LONG_FLUX_S)))
        }
        jouer(MediaItem.Builder().setMediaId("d-un-autre-controleur").setUri(station().streamUrl).build())
        attendre("dix secondes chargées") { lecteur.bufferedPosition > 10_000L }

        val ecrits = File(app.cacheDir, "media-serveur").walk()
            .filter { it.isFile && it.name.endsWith(".exo") }
            .sumOf { it.length() }
        assertEquals("octets écrits dans le cache", 0L, ecrits)
    }

    @Test
    fun `une radio n'offre ni deplacement ni piste voisine, meme dans un format qui s'y prete`() {
        // D11 : un WAV dit sa durée et se déplace ; une radio, jamais.
        repondre = {
            MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(wav(LONG_FLUX_S)))
        }
        jouer()
        attendre("la radio prête") { lecteur.playbackState == Player.STATE_READY }

        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_FORWARD))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_BACK))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM))
        assertTrue("la lecture reste commandable", lecteur.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))

        // Ce qu'un contrôleur enverrait par la session : un déplacement avec
        // rang, vers la station même.
        val avant = lecteur.currentPosition
        val cible = if (avant > DEPLACEMENT_MS) avant - DEPLACEMENT_MS else avant + DEPLACEMENT_MS
        lecteur.seekTo(0, cible)
        ecouler()
        val ecart = abs(lecteur.currentPosition - avant)
        assertTrue("position $avant puis ${lecteur.currentPosition}", ecart < DEPLACEMENT_MS / 2)
    }

    @Test
    fun `une radio reste a x1, meme quand un controleur demande une autre vitesse`() {
        // D12 : la session transmet à l'enveloppe la vitesse qu'un contrôleur
        // demande ; le service ne la reposerait pas, sa préférence n'ayant pas
        // changé.
        jouer()
        attendre("la radio prête") { lecteur.playbackState == Player.STATE_READY }

        lecteur.setPlaybackSpeed(VITESSE_DEMANDEE)
        ecouler()

        assertEquals(VITESSE_DU_DIRECT, lecteur.playbackParameters.speed)
    }

    @Test
    fun `reprendre une radio apres une pause rouvre le flux, et le premier lancement ne l'ouvre qu'une fois`() {
        // D14 : le tampon gardé pendant la pause est du passé.
        jouer()
        attendre("deux secondes lues") { lecteur.currentPosition > 2_000L }
        assertEquals("le premier lancement", 1, demandes.size)

        lecteur.pause()
        avancer(PAUSE_UTILISATEUR_MS)
        lecteur.play()
        attendre("le flux rouvert") { demandes.size >= 2 }

        attendre("la station rejouée") { lecteur.playbackState == Player.STATE_READY }
        laisserArriver()
        assertEquals("la reprise ne l'ouvre qu'une fois", 2, demandes.size)
        assertTrue(lecteur.playWhenReady)
        assertNull(lecteur.playerError)
    }

    @Test
    fun `une station ajoutee a la file pendant la pause n'empeche pas le retour au direct`() {
        // D14 : la file change, la source courante non ; son tampon est du passé.
        jouer()
        attendre("deux secondes lues") { lecteur.currentPosition > 2_000L }

        lecteur.pause()
        lecteur.addMediaItem(station(AUTRE_STATION).toMediaItem())
        avancer(PAUSE_UTILISATEUR_MS)
        lecteur.play()
        attendre("le flux rouvert") { demandesDe().size >= 2 }

        attendre("la station rejouée") { lecteur.playbackState == Player.STATE_READY }
        laisserArriver()
        assertEquals(2, demandesDe().size)
        assertEquals("radio:$STATION", lecteur.currentMediaItem?.mediaId)
    }

    @Test
    fun `la meme station posee de nouveau pendant la pause n'est pas rouverte une seconde fois`() {
        // D14 : posée de nouveau, elle ouvre déjà son flux.
        jouer()
        attendre("deux secondes lues") { lecteur.currentPosition > 2_000L }

        lecteur.pause()
        lecteur.setMediaItem(station().toMediaItem())
        avancer(PAUSE_UTILISATEUR_MS)
        lecteur.play()

        attendre("la station rejouée") { lecteur.playbackState == Player.STATE_READY && demandesDe().size >= 2 }
        laisserArriver()
        assertEquals("le lancement, puis la station posée de nouveau", 2, demandesDe().size)
    }

    @Test
    fun `une radio ne se repete pas, et la repetition revient avec la piste suivante`() {
        // D12 : son flux terminé, une station ne se rouvre pas en boucle, le
        // bouton de la répétition grisé.
        repondre = { flux(COURT_FLUX_S) }
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        ecouler()

        jouer()
        attendre("le flux terminé") { lecteur.playbackState == Player.STATE_ENDED }
        laisserArriver()
        assertEquals("ouverte une seule fois", 1, demandes.size)
        assertEquals(Player.REPEAT_MODE_OFF, lecteur.repeatMode)
        // Un contrôleur ne la règle pas pendant le direct : rien ne se perdrait
        // à la sortie, faute d'un changement annoncé.
        assertFalse(lecteur.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))

        lecteur.setMediaItem(MediaItem.Builder().setMediaId("piste").setUri(server.url("/piste").toString()).build())
        ecouler()
        assertEquals("la piste suivante", Player.REPEAT_MODE_ONE, lecteur.repeatMode)
    }

    @Test
    fun `la repetition choisie file videe apres une radio n'est pas ecrasee par celle d'avant`() {
        // D12 : la file vidée, la radio n'est plus courante ; la commande
        // revient, et ce qu'on y choisit tient à l'ajout d'une piste.
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        jouer()
        attendre("la radio prête") { lecteur.playbackState == Player.STATE_READY }

        lecteur.clearMediaItems()
        ecouler()
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        lecteur.setMediaItem(MediaItem.Builder().setMediaId("piste").setUri(server.url("/piste").toString()).build())
        ecouler()

        assertEquals(Player.REPEAT_MODE_ALL, lecteur.repeatMode)
    }

    @Test
    fun `la repetition choisie dans la foulee de la sortie du direct n'est pas ecrasee`() {
        // D12 : le réglage d'avant revient au moment même où la radio cesse,
        // et non plus tard — sinon il écraserait celui choisi aussitôt après.
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        jouer()
        attendre("la radio prête") { lecteur.playbackState == Player.STATE_READY }

        lecteur.clearMediaItems()
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        ecouler()

        assertEquals(Player.REPEAT_MODE_ONE, lecteur.repeatMode)
    }

    // --- Les coupures (D15, D16) ---

    @Test
    fun `une coupure rouvre le flux sans erreur ni changement de piste`() {
        // D15 : la reprise native de Media3, qu'aucune règle des transcodages
        // (R25) ne doit rendre fatale pour une radio.
        repondre = { if (demandes.size == 1) flux(PREMIER_FLUX_S, coupe = true) else flux(LONG_FLUX_S) }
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
        attendre("la station posée") { transitions.isNotEmpty() }
        transitions.clear()

        attendre("le flux rouvert") { demandes.size == 2 }
        attendre("la station rejouée au-delà de la coupure") {
            lecteur.playbackState == Player.STATE_READY && lecteur.currentPosition > COUPURE_MS
        }
        laisserPartir()

        assertEquals(emptyList<PlaybackException>(), erreurs)
        assertEquals(emptyList<Int>(), transitions)
        assertEquals("une seule réouverture", 2, demandes.size)
        assertTrue(lecteur.playWhenReady)
    }

    @Test
    fun `une station muette apres une coupure finit en panne, en un temps borne`() {
        // D15 : après la coupure, la station ferme chaque liaison sitôt la
        // demande reçue. Media3 la rouvre sept fois (un direct progressif) :
        // une réouverture, puis six relances à 0, 1, 2, 3, 4 et 5 s d'écart,
        // puis la panne, quinze secondes après la première.
        repondre = {
            if (demandes.size == 1) {
                flux(COURT_FLUX_S, coupe = true)
            } else {
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
        jouer()

        attendre("la panne", timeoutS = LONG_TIMEOUT_S) { lecteur.playerError != null }
        val panneMs = SystemClock.uptimeMillis()
        val apresLaPanne = demandes.size
        laisserPartir()

        val relances = demandes.drop(1)
        // Sept réouvertures après la coupée. La pile HTTP retente
        // d'elle-même, une fois, un GET dont la liaison tombe avant la réponse :
        // une tentative peut faire deux demandes, jamais plus.
        val tentatives = REOUVERTURES_D_UN_DIRECT
        assertTrue("${relances.size} demandes après la coupure", relances.size in tentatives..2 * tentatives)
        assertEquals(apresLaPanne, demandes.size)
        val delaiMs = panneMs - relances.first().heureMs
        assertTrue("panne $delaiMs ms après la coupure", delaiMs in DELAI_AVANT_PANNE_MS..DELAI_AVANT_PANNE_MAX_MS)
        assertEquals(PlaybackFailure.Unreachable, lecteur.playerError!!.toPlaybackFailure())
    }

    @Test
    fun `une station qui coupe sans cesse finit en panne, au lieu d'etre rouverte sans fin`() {
        // D15 : chaque liaison livre une seconde de son, puis tombe. Media3
        // remet son compte à zéro dès qu'une liaison a livré du son : sans
        // borne, il rouvrait la station chaque seconde, deux minutes durant,
        // sans jamais rien faire entendre ni rien dire.
        repondre = { flux(COURT_FLUX_S, coupe = true) }
        jouer()

        attendre("la panne", timeoutS = LONG_TIMEOUT_S) { lecteur.playerError != null }
        val apresLaPanne = demandes.size
        laisserPartir()

        val tentatives = TranscodeRefusalPolicy.COUPURES_DE_RADIO_MAX + 1
        assertTrue("${demandes.size} demandes", demandes.size in tentatives..2 * tentatives)
        assertEquals("plus rien après la panne", apresLaPanne, demandes.size)
        assertEquals(PlaybackFailure.Unreachable, lecteur.playerError!!.toPlaybackFailure())
    }

    @Test
    fun `une station epuisee puis choisie de nouveau aussitot se reprend d'une coupure breve`() {
        // D15 : le compte des coupures appartient à une lecture. La station a
        // épuisé le sien ; choisie de nouveau dans la foulée, elle coupe une
        // fois, brièvement, puis tient : Media3 doit la rouvrir.
        repondre = { flux(COURT_FLUX_S, coupe = true) }
        jouer()
        attendre("la panne", timeoutS = LONG_TIMEOUT_S) { lecteur.playerError != null }

        val avant = demandes.size
        repondre = { if (demandes.size == avant + 1) flux(COURT_FLUX_S, coupe = true) else flux(LONG_FLUX_S) }
        jouer()

        attendre("le flux rouvert après la coupure") { demandes.size >= avant + 2 }
        attendre("la station rejouée au-delà de la coupure") {
            lecteur.playbackState == Player.STATE_READY && lecteur.currentPosition > COURT_FLUX_S * 1_000L
        }
        assertNull(lecteur.playerError)
    }

    @Test
    fun `pendant une reprise, le lecteur dit qu'il attend le flux`() {
        // D15 : le tampon vidé, la session est « en chargement », lecture
        // demandée, sans erreur, tant que Media3 retente.
        repondre = {
            if (demandes.size == 1) {
                flux(COURT_FLUX_S, coupe = true)
            } else {
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
        jouer()
        attendre("la première relance") { demandes.size >= 2 }

        attendre("le tampon vidé") { lecteur.playbackState == Player.STATE_BUFFERING }
        assertNull(lecteur.playerError)
        assertTrue(lecteur.playWhenReady)
    }

    @Test
    fun `une radio arretee pendant une reprise ne se relance pas`() {
        // D16 : l'arrêt annule les relances en cours.
        coupeePuisMuette()
        jouer()
        attendre("deux relances en cours") { demandes.size >= 3 }

        lecteur.stop()
        ecouler()
        laisserArriver()
        val alArret = demandes.size
        laisserPartir()

        assertEquals(alArret, demandes.size)
        assertEquals(Player.STATE_IDLE, lecteur.playbackState)
    }

    @Test
    fun `une autre station pendant une reprise ne relance pas la premiere`() {
        // D16 : la reprise suit la station courante, pas celle qu'on a quittée.
        coupeePuisMuette()
        jouer()
        attendre("deux relances en cours") { demandesDe().size >= 3 }

        jouer(station(AUTRE_STATION).toMediaItem())
        ecouler()
        laisserArriver()
        val alArret = demandesDe().size
        attendre("l'autre station jouée") { lecteur.playbackState == Player.STATE_READY }
        laisserPartir()

        assertEquals(alArret, demandesDe().size)
        assertTrue(demandesDe(AUTRE_STATION).isNotEmpty())
        // La première station a quitté la file : rien ne la reprend.
        assertEquals(
            listOf("$RADIO_PREFIX$AUTRE_STATION"),
            List(lecteur.mediaItemCount) {
                lecteur.getMediaItemAt(it).mediaId
            },
        )
    }

    @Test
    fun `une radio mise en pause pendant une reprise ne repart pas quand le flux revient`() {
        // D16 : la reprise rouvre le flux, jamais la lecture.
        coupeePuisMuette()
        jouer()
        attendre("deux relances en cours") { demandes.size >= 3 }

        lecteur.pause()
        repondre = { flux(LONG_FLUX_S) }
        attendre("le flux revenu", timeoutS = LONG_TIMEOUT_S) { lecteur.bufferedPosition > 5_000L }
        laisserPartir()

        assertFalse(lecteur.playWhenReady)
        assertFalse(lecteur.isPlaying)
        assertNull(lecteur.playerError)
    }

    /** Le premier flux se coupe vite ; la station ferme ensuite chaque liaison. */
    private fun coupeePuisMuette() {
        repondre = { demande ->
            if (demandesDe(demande.chemin.substringAfterLast('/')).size == 1) {
                flux(COURT_FLUX_S, coupe = true)
            } else if (demande.chemin.endsWith(AUTRE_STATION)) {
                flux(LONG_FLUX_S)
            } else {
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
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

    /** Voir `TranscodeRelaunchChainTest.laisserPartir`. */
    private fun laisserPartir() {
        repeat(LAISSER_PARTIR_TOURS) {
            avancer(LAISSER_PARTIR_PAS_MS)
            Thread.sleep(LAISSER_PARTIR_PAUSE_MS)
        }
    }

    /**
     * Laisse arriver au serveur, sans avancer l'horloge, les requêtes parties
     * avant l'arrêt : comptées après lui, elles passeraient pour une relance.
     * Une ouverture fautive faite pendant ce calme ne s'y cache pas : la
     * station ferme chaque liaison ([coupeePuisMuette]), une ouverture échoue
     * donc et en appelle une autre, qui attend son délai, que [laisserPartir]
     * laisse écouler.
     */
    private fun laisserArriver() {
        do {
            val avant = demandes.size
            Thread.sleep(CALME_MS)
        } while (demandes.size != avant)
    }

    /**
     * Fait tourner le lecteur, son horloge par petits pas, jusqu'à [condition].
     * Bornée en temps réel : un état qui n'arriverait plus fait échouer le test.
     */
    private fun attendre(quoi: String, timeoutS: Long = TIMEOUT_S, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutS)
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
        const val STATION = "7"
        const val AUTRE_STATION = "8"
        const val SEMENCE = 19
        const val TIMEOUT_S = 20L
        const val LONG_TIMEOUT_S = 40L
        const val PAS_MS = 50L
        const val PAUSE_MS = 5L
        const val LAISSER_PARTIR_TOURS = 40
        const val LAISSER_PARTIR_PAS_MS = 500L
        const val LAISSER_PARTIR_PAUSE_MS = 50L

        /** Le temps sans nouvelle requête qui dit que les requêtes parties sont arrivées. */
        const val CALME_MS = 200L
        const val TAILLE_DES_MORCEAUX = 4_096
        const val PAUSE_UTILISATEUR_MS = 3_000L

        /** Un déplacement franc, dans un sens ou dans l'autre. */
        const val DEPLACEMENT_MS = 30_000L
        const val VITESSE_DEMANDEE = 1.5f

        /** Un flux qui ne s'épuise pas pendant un test. */
        const val LONG_FLUX_S = 120

        /** Coupé en son milieu, à 10 s. */
        const val PREMIER_FLUX_S = 20
        const val COUPURE_MS = PREMIER_FLUX_S * 1_000L / 2

        /** Coupé en son milieu, à 1 s : le tampon se vide avant la fin des relances. */
        const val COURT_FLUX_S = 2

        /**
         * `DefaultLoadErrorHandlingPolicy.DEFAULT_MIN_LOADABLE_RETRY_COUNT_PROGRESSIVE_LIVE`
         * (media3 1.11.1), six, dépassé : l'erreur remonte à la septième réouverture manquée.
         */
        const val REOUVERTURES_D_UN_DIRECT = 7

        /** 0 + 1 + 2 + 3 + 4 + 5 s : les délais de `getRetryDelayMsFor` entre les sept réouvertures. */
        const val DELAI_AVANT_PANNE_MS = 15_000L
        const val DELAI_AVANT_PANNE_MAX_MS = 17_000L
    }
}
