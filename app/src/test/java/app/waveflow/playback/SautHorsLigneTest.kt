package app.waveflow.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.waveflow.model.StreamRendering
import app.waveflow.testing.FREQUENCE
import app.waveflow.testing.OCTETS_PAR_ECHANTILLON
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Sans réseau, passer les titres que le téléphone n'a pas (HO28 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class SautHorsLigneTest : BancDeLectureHorsLigne() {

    @Test
    fun `une file melee saute ce qui manque, en une seule annonce`() {
        preparer(gardees = listOf("a", "d"), autres = listOf("b", "c"))
        couper()

        jouer(distante("a"), distante("b"), distante("c"), distante("d"), locale(1))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertEquals(listOf("a", "b", "d", "local:1"), passages)
        assertEquals(listOf(2), annonces)
        assertTrue("la session n'en voit rien", erreurs.isEmpty())
    }

    @Test
    fun `une piste arrivee a son tour deja en erreur est passee, et non ignoree`() {
        son("a", secondes = 40)
        listOf("b", "c", "d").forEach { son(it) }
        assembler()
        garderEtConnaitre("a", "d")
        couper()
        val avant = requetes

        jouer(distante("a"), distante("b"), distante("c"), distante("d"), locale(1), aMs = 30_000L, enPause = true)
        tourner("« b » demandée d'avance") { requetes > avant }
        val panne = SystemClock.uptimeMillis()
        tourner("ses relances dépassées") { SystemClock.uptimeMillis() > panne + 15_000L }
        // Une panne passée ne fait rien quitter tant que « a » n'est pas finie.
        assertEquals(listOf("a"), passages)
        lecteur.play()
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertEquals(listOf("a", "b", "d", "local:1"), passages)
        assertEquals("depuis « b », et non depuis « a »", listOf(2), annonces)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `une piste entiere dans le cache de lecture n'est pas sautee, dans son rendu seulement`() {
        preparer(gardees = listOf("d"), autres = listOf("b", "c"))
        jouer(distante("b"))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }
        couper()
        passages.clear()

        jouer(distante("c"), distante("b"), distante("d"))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("c", "b", "d"), passages)
        assertEquals(listOf(1), annonces)

        // Le même titre dans une autre qualité n'est pas là.
        rendu = StreamRendering("opus", 96)
        passages.clear()
        jouer(distante("c"), distante("b"), distante("d"))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("c", "d"), passages)
        assertEquals(listOf(1, 2), annonces)
    }

    @Test
    fun `la musique de l'appareil et ses erreurs ne se sautent pas`() {
        preparer(gardees = listOf("a"))
        couper()
        val absente = MediaItem.Builder().setMediaId("local:9")
            .setUri("file:///absente.wav").build()

        jouer(absente, distante("a"))
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, lecteur.playerError?.errorCode)
        assertEquals("local:9", courante)
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `un 404 garde son erreur, meme quand la suite est gardee`() {
        preparer(gardees = listOf("a"))
        serveur.avant = { requete -> MockResponse().setResponseCode(404).takeIf { "/stream" in requete.path!! } }

        jouer(distante("inconnue"), distante("a"))
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals("inconnue", courante)
        assertEquals(1, erreurs.size)
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `un 404 dont le corps se tait garde son erreur aussi`() {
        attenteDuTicket = 300.milliseconds
        preparer(gardees = listOf("a"))
        serveur.avant = { requete ->
            MockResponse().setResponseCode(404).setBody("{}").setBodyDelay(3, TimeUnit.SECONDS)
                .takeIf { "/stream" in requete.path!! }
        }

        jouer(distante("inconnue"), distante("a"))
        tourner("l'erreur") { lecteur.playerError != null || courante == "a" }

        assertEquals("inconnue", courante)
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `avec la repetition, le saut fait le tour de la file`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        couper()

        jouer(distante("b"), distante("a"), distante("b"))
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        tourner("un tour") { passages.size >= 4 && annonces.size >= 2 }

        assertEquals(listOf("b", "a", "b", "a"), passages.take(4))
        assertEquals("« b » en fin puis en tête de file", listOf(1, 2), annonces.take(2))
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `un tour entier sans rien de jouable arrete la lecture avec l'erreur`() {
        preparer(autres = listOf("a", "b", "c"))
        couper()

        jouer(distante("a"), distante("b"), distante("c"))
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals("a", courante)
        assertEquals(listOf(PlaybackException.ERROR_CODE_IO_UNSPECIFIED), erreurs.map { it })
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `des pistes que le systeme a videes du cache ne font pas tourner la file sans fin`() {
        // Crues entières, elles ne le sont plus : sans mémoire de leur panne, la
        // file irait de l'une à l'autre.
        preparer(autres = listOf("a", "b"))
        entiereEnCache = { true }
        couper()

        jouer(distante("a"), distante("b"))
        lecteur.repeatMode = Player.REPEAT_MODE_ALL
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals(listOf("a", "b"), passages)
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `repeter un titre injouable l'arrete, sans passer au suivant`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        couper()

        jouer(distante("b"), distante("a"))
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals("b", courante)
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `en aleatoire, la suivante est celle de l'ordre tire`() {
        val gardees = listOf("a", "c", "e")
        preparer(gardees = gardees, autres = listOf("b", "d", "f"))
        couper()

        jouer(*listOf("a", "b", "c", "d", "e", "f").map(::distante).toTypedArray())
        lecteur.shuffleModeEnabled = true
        val ordre = ordreDeLecture()
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED || lecteur.playerError != null }

        val depuisLaPremiere = ordre.dropWhile { it != "a" }
        assertEquals(depuisLaPremiere.filter { it in gardees }, passages.filter { it in gardees })
    }

    @Test
    fun `precedent vers un titre injouable repart vers le prochain jouable`() {
        preparer(gardees = listOf("a", "c"), autres = listOf("b"))
        couper()
        jouer(distante("a"), distante("b"), distante("c"), depuis = 2)
        entendre("c")

        lecteur.seekToPreviousMediaItem()
        entendre("c")

        assertEquals(listOf("c", "b", "c"), passages)
        assertEquals(listOf(1), annonces)
    }

    @Test
    fun `en pause, rien ne se saute`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        couper()

        jouer(distante("b"), distante("a"))
        lecteur.pause()
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals("b", courante)
        retablir()
        lecteur.prepare()
        lecteur.play()
        entendre("b")
    }

    @Test
    fun `les relances de Media3 passent d'abord, et une coupure breve ne saute rien`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        couper()
        val avant = requetes

        jouer(distante("b"), distante("a"))
        tourner("deux essais") { requetes >= avant + 2 }
        retablir()
        entendre("b")

        assertTrue(annonces.isEmpty())
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `le saut attend les relances de Media3, espacees de quelques secondes`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        couper()

        val debut = SystemClock.uptimeMillis()
        jouer(distante("b"), distante("a"))
        entendre("a")
        val delai = SystemClock.uptimeMillis() - debut

        // Sans borne haute : l'horloge avance aussi pendant les vraies requêtes,
        // d'autant plus que la machine est chargée.
        assertTrue("$delai ms", delai >= 2_500L)
        assertEquals(listOf("b", "a"), passages)
        assertEquals(listOf(1), annonces)
    }

    @Test
    fun `sans aucun reseau, le saut n'attend pas un serveur muet et ne lui demande rien`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        taire()
        sansReseau = true
        val avant = requetes

        jouer(distante("b"), distante("a"))
        entendre("a")

        // Pas de borne sur le délai : l'horloge avance aussi pendant qu'un fil
        // réel attend son tour. Quatre échecs immédiats en font moins de quatre
        // secondes, mesurées au test des relances.
        assertEquals("aucune connexion", avant, requetes)
        assertTrue("${essaisSansReseau.get()} essais", essaisSansReseau.get() in 2..4)
        assertEquals(listOf(1), annonces)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `le reseau revenu pendant l'attente fait jouer la piste`() {
        preparer(gardees = listOf("a"), autres = listOf("b"))
        sansReseau = true

        jouer(distante("b"), distante("a"))
        tourner("deux essais") { essaisSansReseau.get() >= 2 }
        sansReseau = false
        entendre("b")

        assertTrue(annonces.isEmpty())
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `un reseau muet ne se fait pas attendre quatre fois`() {
        attenteDuTicket = 2.seconds
        preparer(gardees = listOf("a"), autres = listOf("b"))
        taire()
        val avant = requetes

        jouer(distante("b"), distante("a"))
        attendreEnSilence(depuis = avant, demandes = 2)
        entendre("a")

        assertTrue("${requetes - avant} demandes", requetes - avant in 1..2)
        assertEquals(listOf(1), annonces)
    }

    @Test
    fun `une premiere attente deja trop longue suffit`() {
        attenteDuTicket = 2.seconds
        preparer(gardees = listOf("a"), autres = listOf("b"))
        taire()
        val avant = requetes

        jouer(distante("b"), distante("a"))
        tourner("la demande") { requetes > avant }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(12))
        entendre("a")

        assertEquals("une seule demande", 1, requetes - avant)
        assertEquals(listOf(1), annonces)
    }

    @Test
    fun `un debut relu du cache a chaque essai ne prolonge pas l'attente`() {
        attenteDuTicket = 2.seconds
        preparer(gardees = listOf("a"), autres = listOf("b"))
        // Trop court pour l'en-tête : chaque essai le reprend au début, depuis le cache.
        serveur.surLeFlux = { _, reponse -> reponse.also { taire() }.coupeeApres(octets = 20) }
        val avant = requetes

        jouer(distante("b"), distante("a"))
        tourner("la coupure") { requetes >= avant + 2 }
        tourner("le début gardé") { runBlocking { cacheDeLecture.usedBytes() } == 20L }
        attendreEnSilence(depuis = avant + 2, demandes = 2)
        entendre("a")

        assertTrue("${requetes - avant - 2} demandes sans réponse", requetes - avant - 2 in 1..2)
        assertEquals(listOf(1), annonces)
    }

    /**
     * Laisse passer sept secondes du lecteur par demande sans réponse. Le ticket,
     * lui, expire en temps réel : sans cela, le nombre d'essais dépendrait de la
     * vitesse de la machine.
     */
    private fun attendreEnSilence(depuis: Int, demandes: Int) = repeat(demandes) { rang ->
        tourner("la demande ${rang + 1}") { requetes > depuis + rang || courante == "a" }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(7))
    }

    @Test
    fun `un reseau muet qui revient fait jouer la piste`() {
        // L'horloge avance de 50 ms toutes les 3 ms au plus : l'essai échoue
        // toujours avant les dix secondes de patience, comme avec le vrai délai.
        attenteDuTicket = 200.milliseconds
        preparer(gardees = listOf("a"), autres = listOf("b"))
        taire()
        val avant = requetes

        jouer(distante("b"), distante("a"))
        tourner("la demande") { requetes > avant }
        retablir()
        entendre("b")

        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `deux coupures eloignees dans un meme titre se reprennent, sans saut`() {
        listOf("a" to 3, "b" to 40).forEach { (piste, secondes) -> son(piste, secondes) }
        assembler()
        garderEtConnaitre("a")
        val demandes = AtomicInteger()
        val seconde = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            when (demandes.incrementAndGet()) {
                1 -> reponse.coupeeApres(octets = 5 * SECONDE)
                2 -> {
                    val _ = seconde.await(10, TimeUnit.SECONDS)
                    // De quoi avancer, pas de quoi remplir le tampon.
                    reponse.coupeeApres(octets = SECONDE / 3)
                }
                else -> reponse
            }
        }

        jouer(distante("b"), distante("a"))
        tourner("la premiere reprise") { demandes.get() == 2 }
        // Bien plus que la patience, d'un bloc : la réponse retenue expire en temps réel.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        tourner("le tampon vide") { lecteur.playbackState == Player.STATE_BUFFERING }
        seconde.countDown()
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertEquals(listOf("b", "a"), passages)
        assertEquals("trois demandes pour « b »", 3, demandes.get())
        assertTrue(annonces.isEmpty())
        assertTrue(erreurs.isEmpty())
    }

    /**
     * Rend [octets] du fichier, puis coupe : le serveur factice s'arrête à la
     * moitié du corps. Par blocs, parce que la JVM prend pour une fin ordinaire
     * la coupure d'un corps de longueur annoncée ; Android la dit dans les deux cas.
     * La taille se dit donc par `Content-Range` : sans elle, le cache de lecture
     * n'écrirait rien.
     */
    private fun MockResponse.coupeeApres(octets: Int): MockResponse {
        val entier = getBody()!!
        if (headers["Content-Range"] == null) {
            setHeader("Content-Range", "bytes 0-${entier.size - 1}/${entier.size}")
        }
        return setChunkedBody(Buffer().apply { write(entier, octets * 2L) }, maxChunkSize = 512)
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
    }

    @Test
    fun `une piste preparee d'avance sans reseau se joue s'il est revenu avant son tour`() {
        // « a » finit bien après que les relances de « b » ont dépassé leur compte.
        son("a", secondes = 40)
        listOf("b", "c").forEach { son(it) }
        assembler()
        garderEtConnaitre("a", "c")
        sansReseau = true

        jouer(distante("a"), distante("b"), distante("c"), aMs = 30_000L, enPause = true)
        tourner("plus d'essais que pour la piste en cours") { essaisSansReseau.get() > 5 }
        assertEquals("a", courante)
        sansReseau = false
        // La relance suivante vient au plus cinq secondes après.
        val retour = SystemClock.uptimeMillis()
        tourner("la relance") { SystemClock.uptimeMillis() > retour + 6_000L }
        lecteur.play()
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED || lecteur.playerError != null }

        assertEquals(listOf("a", "b", "c"), passages)
        assertTrue(annonces.isEmpty())
        assertTrue(erreurs.isEmpty())
    }

    /** Garde [gardees], pose [autres] sur le serveur, et attend que le lecteur connaisse les copies. */
    private fun preparer(gardees: List<String> = emptyList(), autres: List<String> = emptyList()) {
        (gardees + autres).forEach { son(it) }
        assembler()
        if (gardees.isNotEmpty()) garderEtConnaitre(*gardees.toTypedArray())
    }

    private fun ordreDeLecture(): List<String> {
        val timeline = lecteur.currentTimeline
        return generateSequence(timeline.getFirstWindowIndex(true)) { index ->
            timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true).takeIf { it >= 0 }
        }.map { lecteur.getMediaItemAt(it).mediaId.removePrefix(REMOTE_PREFIX) }.toList()
    }

    private companion object {
        /** Une seconde de WAV, en octets. */
        const val SECONDE = FREQUENCE * OCTETS_PAR_ECHANTILLON
    }
}
