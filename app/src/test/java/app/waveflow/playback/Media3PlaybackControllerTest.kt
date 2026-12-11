package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import app.waveflow.ui.home.listeningKicker
import app.waveflow.ui.player.PlayerUiState
import app.waveflow.ui.player.nextUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Le contrôleur, éprouvé sur la vraie chaîne Media3.
 *
 * Rien ici n'est simulé : un [PlaybackService] est créé comme Android le ferait,
 * un vrai `MediaController` s'y lie, et l'état observé est celui que
 * `syncFrom` projette depuis le lecteur. C'était jusqu'ici la plus grande zone
 * du dépôt qu'aucun test n'atteignait — neutraliser une ligne de la projection
 * ne faisait tomber personne.
 *
 * Le seul artifice est la liaison au service : Robolectric ne démarre pas de
 * vrai service sur `bindService`, on lui fournit donc le `Binder` que le
 * service rend lui-même. Le contrôleur, lui, emprunte son chemin habituel —
 * `SessionToken` déduit du `ComponentName`, connexion asynchrone comprise.
 */
@RunWith(RobolectricTestRunner::class)
class Media3PlaybackControllerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private var service: ServiceController<PlaybackService>? = null
    private var controller: Media3PlaybackController? = null
    private val autres = mutableListOf<MediaController>()
    private val collectes = mutableListOf<Job>()

    @After
    fun tearDown() {
        collectes.forEach { it.cancel() }
        autres.forEach { it.release() }
        controller?.release()
        service?.destroy()
    }

    // ------------------------------------------------------------------
    // Connexion
    // ------------------------------------------------------------------

    @Test
    fun `tant que la liaison n'est pas etablie l'etat reste vierge`() {
        val controleur = Media3PlaybackController(app).also { controller = it }

        assertFalse(controleur.state.value.isConnected)
        assertNull(controleur.state.value.current)
    }

    @Test
    fun `les commandes sont ignorees avant la connexion`() {
        // Les gardes sur `controller` ne sont pas décoratives : l'UI peut
        // appeler n'importe quelle commande pendant que la liaison s'établit
        // encore. Elles y passent toutes, faute de quoi celle qu'on oublierait
        // de garder ne se signalerait qu'à l'usage.
        val controleur = Media3PlaybackController(app).also { controller = it }

        controleur.play(listOf(song(1)), startIndex = 0)
        controleur.playRemote(listOf(remoteSong("uuid-1")), startIndex = 0)
        controleur.playShuffled(listOf(song(1), song(2)))
        controleur.playRemoteShuffled(listOf(remoteSong("uuid-1"), remoteSong("uuid-2")))
        controleur.playPause()
        controleur.skipNext()
        controleur.skipPrevious()
        controleur.seekTo(1_000L)
        controleur.toggleShuffle()
        controleur.cycleRepeatMode()

        assertEquals(PlaybackState(), controleur.state.value)
        // Sans liaison, « Depuis le début » ne se fait pas, et le dit (D29).
        assertFalse(runBlocking { controleur.revenirAuDebut(1L) })
    }

    @Test
    fun `la connexion publie l'etat du lecteur`() {
        val controleur = controleurConnecte()

        assertTrue(controleur.state.value.isConnected)
    }

    // ------------------------------------------------------------------
    // Ce que le lecteur a en main
    // ------------------------------------------------------------------

    @Test
    fun `le morceau courant decrit la piste locale demandee`() {
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(3)), startIndex = 1)
        attendre("la file posée") { controleur.state.value.current != null }

        val courant = controleur.state.value.current
        assertNotNull(courant)
        // Le préfixe est la seule chose qui distingue un identifiant MediaStore
        // d'un UUID de serveur une fois dans la file.
        assertEquals("local:2", courant!!.mediaId)
        assertEquals(2L, courant.localSongId)
        assertEquals(TrackSource.Local, courant.source)
        assertEquals("Titre 2", courant.title)
        assertEquals("Artiste 2", courant.artist)
        assertEquals("Album 2", courant.album)
    }

    @Test
    fun `le morceau courant decrit la piste distante demandee`() {
        val controleur = controleurConnecte()

        controleur.playRemote(listOf(remoteSong("uuid-1")), startIndex = 0)
        attendre("la file posée") { controleur.state.value.current != null }

        val courant = controleur.state.value.current
        assertNotNull(courant)
        assertEquals("remote:uuid-1", courant!!.mediaId)
        // Aucun identifiant MediaStore à souligner : la piste n'est pas d'ici.
        assertNull(courant.localSongId)
        assertEquals(TrackSource.Remote, courant.source)
    }

    @Test
    fun `une duree inconnue vaut zero et non la sentinelle de Media3`() {
        // `C.TIME_UNSET` vaut Long.MIN_VALUE + 1 : laissé tel quel, il
        // traverserait jusqu'à la barre de progression.
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.current != null }

        // Zéro est aussi la valeur d'un état neuf : sans cette première
        // assertion, le test passerait alors même que la file n'aurait jamais
        // été posée. C'est la piste chargée qui rend la seconde probante.
        assertEquals("local:1", controleur.state.value.current?.mediaId)
        assertEquals(0L, controleur.state.value.durationMs)
    }

    // ------------------------------------------------------------------
    // Aléatoire et répétition
    // ------------------------------------------------------------------

    @Test
    fun `demarrer une lecture ordonnee eteint l'aleatoire laisse par la precedente`() {
        // Sans ça, un aléatoire encore actif ferait démarrer la file ailleurs
        // que sur le morceau demandé — le bouton Lecture paraîtrait sans effet.
        val controleur = controleurConnecte()

        controleur.toggleShuffle()
        attendre("l'aléatoire actif") { controleur.state.value.shuffleEnabled }

        controleur.play(listOf(song(1), song(2)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.current != null }

        assertFalse(controleur.state.value.shuffleEnabled)
        assertEquals("local:1", controleur.state.value.current?.mediaId)
    }

    @Test
    fun `la lecture aleatoire s'annonce dans l'etat`() {
        val controleur = controleurConnecte()

        controleur.playShuffled(listOf(song(1), song(2), song(3)))
        attendre("la file posée") { controleur.state.value.current != null }

        assertTrue(controleur.state.value.shuffleEnabled)
    }

    @Test
    fun `le mode de repetition tourne sur trois positions puis reboucle`() {
        val controleur = controleurConnecte()
        assertEquals(RepeatMode.Off, controleur.state.value.repeatMode)

        var precedent = RepeatMode.Off
        val parcours = List(3) {
            controleur.cycleRepeatMode()
            attendre("le mode de répétition change") {
                controleur.state.value.repeatMode != precedent
            }
            controleur.state.value.repeatMode.also { mode -> precedent = mode }
        }

        assertEquals(listOf(RepeatMode.All, RepeatMode.One, RepeatMode.Off), parcours)
    }

    // ------------------------------------------------------------------
    // Attente et panne
    // ------------------------------------------------------------------

    @Test
    fun `l'attente avant le premier son se voit`() {
        // Pour une piste distante, cette attente couvre l'obtention du ticket,
        // qui précède toute requête de diffusion. C'est là que se joue
        // l'essentiel du délai ressenti.
        //
        // Le tampon est ici la condition d'attente et non une assertion : il
        // n'apparaît pas au même instant que la file, et l'exiger d'un coup
        // rendrait le test instable. Une projection muette fait donc échouer
        // sur le délai, avec le libellé pour le dire.
        val controleur = controleurConnecte()

        controleur.playRemote(listOf(remoteSong("uuid-1")), startIndex = 0)
        attendre("le tampon avant le premier son") { controleur.state.value.isBuffering }

        assertFalse(controleur.state.value.isPlaying)
        assertNull(controleur.state.value.failure)
        // La lecture est demandée : ce chargement-là mène au son, et la carte
        // de l'accueil le dit.
        assertTrue(controleur.state.value.playWhenReady)
        assertEquals("EN ÉCOUTE", listeningKicker(controleur.state.value.versUi()))
    }

    @Test
    fun `un morceau que le lecteur n'ouvre pas remonte comme illisible`() {
        // Le `content://` de la fixture ne résout vers aucun fichier : c'est la
        // piste qui est en cause, pas la liaison, et l'écran doit le dire ainsi.
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1)), startIndex = 0)
        attendre("la panne du lecteur", avancerHorloge = true) {
            controleur.state.value.failure != null
        }

        assertEquals(PlaybackFailure.Unplayable, controleur.state.value.failure)
        assertFalse(controleur.state.value.isBuffering)
    }

    // ------------------------------------------------------------------
    // Fin de vie
    // ------------------------------------------------------------------

    @Test
    fun `relacher le controleur remet l'etat a zero`() {
        val controleur = controleurConnecte()
        controleur.play(listOf(song(1)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.current != null }

        controleur.release()

        assertEquals(PlaybackState(), controleur.state.value)
    }

    // ------------------------------------------------------------------
    // Échafaudage
    // ------------------------------------------------------------------

    /** Le service tel qu'Android le crée, et un contrôleur qui s'y est lié. */
    // ------------------------------------------------------------------
    // La file
    // ------------------------------------------------------------------

    @Test
    fun `la file expose ce qui a ete pose, dans l'ordre`() {
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(3)), startIndex = 1)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }

        val etat = controleur.state.value
        assertEquals(listOf("local:1", "local:2", "local:3"), etat.queue.map { it.mediaId })
        assertEquals(1, etat.queueIndex)
    }

    @Test
    fun `la lecture aleatoire ne remanie pas la file affichee`() {
        // Elle change l'ordre de parcours, pas la liste. L'afficher mélangée
        // ferait croire que la file a été remaniée, alors que couper le hasard
        // la rendrait intacte.
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(3)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }
        controleur.toggleShuffle()
        attendre("le hasard actif") { controleur.state.value.shuffleEnabled }

        assertEquals(
            listOf("local:1", "local:2", "local:3"),
            controleur.state.value.queue.map { it.mediaId },
        )
    }

    @Test
    fun `retirer un morceau le fait sortir de la file`() {
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(3)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }
        controleur.removeQueueItem(1)

        attendre("la file raccourcie") { controleur.state.value.queue.size == 2 }
        assertEquals(
            listOf("local:1", "local:3"),
            controleur.state.value.queue.map { it.mediaId },
        )
    }

    @Test
    fun `deplacer un morceau change son rang sans toucher aux autres`() {
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(3)), startIndex = 0)
        attendre("la file posée") { controleur.state.value.queue.size == 3 }
        controleur.moveQueueItem(from = 2, to = 0)

        attendre("le déplacement pris") {
            controleur.state.value.queue.firstOrNull()?.mediaId == "local:3"
        }
        assertEquals(
            listOf("local:3", "local:1", "local:2"),
            controleur.state.value.queue.map { it.mediaId },
        )
    }

    @Test
    fun `deux doublons echanges gardent chacun leur identite`() {
        // #137 : la file publiée suit les occurrences, pas seulement les titres.
        // Les deux Bravo échangés laissent la suite des titres intacte ; seule
        // leur identité dit lequel est passé devant.
        val controleur = controleurConnecte()

        controleur.play(listOf(song(1), song(2), song(2), song(3)), startIndex = 0)
        attendre("la file publiée") { controleur.state.value.queue.publiee(4) }
        val avant = controleur.state.value.queue.map { it.occurrence }
        assertEquals("des identités toutes distinctes : $avant", 4, avant.filterNotNull().toSet().size)

        controleur.moveQueueItem(from = 1, to = 2)

        attendre("l'échange publié") {
            controleur.state.value.queue.map { it.occurrence } == listOf(avant[0], avant[2], avant[1], avant[3])
        }
    }

    @Test
    fun `un element relu dans la file et rajoute par un autre controleur est une occurrence neuve`() {
        // La voiture ou un autre contrôleur peut renvoyer un élément tel qu'il
        // l'a lu, identité comprise : deux lignes de même identité ne doivent
        // pas en sortir.
        val controleur = controleurConnecte()
        controleur.play(listOf(song(1), song(2)), startIndex = 0)
        attendre("la file publiée") { controleur.state.value.queue.publiee(2) }

        val autre = autreControleur()
        val relu = autre.getMediaItemAt(0)
        assertNotNull("l'élément relu porte son identité", relu.occurrence)
        autre.addMediaItem(relu)

        attendre("l'ajout publié") { controleur.state.value.queue.publiee(3) }
        val identites = controleur.state.value.queue.map { it.occurrence }
        assertEquals("$identites", 3, identites.filterNotNull().toSet().size)
    }

    /**
     * La file de [taille] lignes telle que la session l'a publiée : le
     * contrôleur masque d'abord la sienne, aux mêmes titres mais sans
     * identités, le temps que la session réponde.
     */
    private fun List<PlayingTrack>.publiee(taille: Int) = size == taille && all { it.occurrence != null }

    // ------------------------------------------------------------------
    // L'ordre de lecture
    //
    // L'oracle est le lecteur lui-même : partir du premier rang annoncé et
    // passer au suivant jusqu'au bout, comme le ferait l'utilisateur, en notant
    // les rangs joués ([ordreParcouru]). L'ordre annoncé ne tient que s'il est
    // exactement celui-là — un premier rang faux ne laisserait parcourir
    // qu'une partie de la file.
    // ------------------------------------------------------------------

    @Test
    fun `sans aleatoire l'ordre de lecture est celui de la file`() {
        val controleur = controleurConnecte()

        controleur.play(morceaux(5), startIndex = 2)
        attendre("l'ordre lu") { controleur.state.value.playOrder.size == 5 }

        assertEquals(listOf(0, 1, 2, 3, 4), controleur.state.value.playOrder)
    }

    @Test
    fun `en aleatoire l'ordre de lecture est celui que le lecteur parcourt`() {
        val controleur = controleurConnecte()

        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val annonce = ordreStable(controleur, N_ALEATOIRE)

        assertTireAuSort(annonce)
        assertEquals(annonce, ordreParcouru(controleur))
    }

    @Test
    fun `activer l'aleatoire releve l'ordre tire et le couper rend celui de la file`() {
        // Basculer l'aléatoire ne touche pas à la timeline : seul l'événement
        // du mode dit que l'ordre de parcours a changé.
        val controleur = controleurConnecte()
        controleur.play(morceaux(N_ALEATOIRE), startIndex = 0)
        attendre("l'ordre de la file") { controleur.state.value.playOrder == List(N_ALEATOIRE) { it } }

        controleur.toggleShuffle()
        attendre("l'aléatoire actif") { controleur.state.value.shuffleEnabled }
        val tire = ordreStable(controleur, N_ALEATOIRE)
        assertTireAuSort(tire)
        assertEquals(tire, ordreParcouru(controleur))

        controleur.toggleShuffle()
        attendre("l'aléatoire coupé") { !controleur.state.value.shuffleEnabled }
        assertEquals(List(N_ALEATOIRE) { it }, controleur.state.value.playOrder)
    }

    @Test
    fun `en repetition d'un titre l'ordre nomme toute la file une fois`() {
        // Le suivant d'un rang, en « répéter un », est ce rang lui-même : un
        // parcours qui suivrait la répétition rendrait le même rang N fois.
        val controleur = controleurConnecte()
        repeat(2) { controleur.cycleRepeatMode() }
        attendre("répéter un") { controleur.state.value.repeatMode == RepeatMode.One }

        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val annonce = ordreStable(controleur, N_ALEATOIRE)

        assertEquals((0 until N_ALEATOIRE).toSet(), annonce.toSet())
    }

    @Test
    fun `en repetition de la file le dernier de l'ordre est suivi du premier, sans nouveau tirage`() {
        // Ce que `nextUp` affirme de Media3 : au bout de l'ordre tiré, il
        // reprend ce même ordre à son début.
        val controleur = controleurConnecte()
        controleur.cycleRepeatMode()
        attendre("répéter tout") { controleur.state.value.repeatMode == RepeatMode.All }
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val annonce = ordreStable(controleur, N_ALEATOIRE)
        assertTireAuSort(annonce)

        controleur.playQueueItem(annonce.last())
        attendre("le dernier de l'ordre") { controleur.state.value.queueIndex == annonce.last() }
        val suivant = nextUp(controleur.state.value.versUi())
        controleur.skipNext()
        attendre("le saut au suivant") { controleur.state.value.queueIndex != annonce.last() }

        assertEquals(annonce.first(), suivant)
        assertEquals(annonce.first(), controleur.state.value.queueIndex)
        assertEquals(annonce, controleur.state.value.playOrder)
    }

    @Test
    fun `retirer un morceau en aleatoire laisse l'ordre que le lecteur parcourt`() {
        val controleur = controleurConnecte()
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        ordreStable(controleur, N_ALEATOIRE)

        controleur.removeQueueItem(3)
        val annonce = ordreStable(controleur, N_ALEATOIRE - 1)

        assertEquals(annonce, ordreParcouru(controleur))
    }

    @Test
    fun `deplacer un morceau en aleatoire laisse l'ordre que le lecteur parcourt`() {
        val controleur = controleurConnecte()
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val avant = ordreStable(controleur, N_ALEATOIRE)
        val queueAvant = controleur.state.value.queue

        controleur.moveQueueItem(from = 1, to = 6)
        attendre("le déplacement pris") { controleur.state.value.queue != queueAvant }
        val annonce = ordreStable(controleur, N_ALEATOIRE)

        assertEquals(annonce, ordreParcouru(controleur))
        // Sans quoi le test n'aurait rien vu bouger.
        assertTireAuSort(avant)
    }

    @Test
    fun `pendant un deplacement en aleatoire aucun etat publie n'annonce l'ordre de la file`() {
        // Le contrôleur publie le déplacement avant que la session le confirme,
        // sur une timeline qui ne porte pas l'ordre tiré. Le lecteur garde ses
        // rangs tirés : l'ordre ne doit pas bouger d'un bout à l'autre.
        val controleur = controleurConnecte()
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val avant = ordreStable(controleur, N_ALEATOIRE)
        assertTireAuSort(avant)
        val publies = publications(controleur)

        controleur.moveQueueItem(from = 1, to = 6)
        val apres = ordreStable(controleur, N_ALEATOIRE)

        assertEquals(avant, apres)
        assertEquals(listOf(apres), publies.map { it.playOrder }.distinct())
        // Le déplacement a bien été publié, sans quoi rien n'aurait été éprouvé.
        assertTrue(publies.map { it.queue }.distinct().size > 1)
    }

    @Test
    fun `pendant un retrait en aleatoire aucun etat publie n'annonce l'ordre de la file`() {
        val controleur = controleurConnecte()
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        val avant = ordreStable(controleur, N_ALEATOIRE)
        assertTireAuSort(avant)
        val publies = publications(controleur)

        controleur.removeQueueItem(3)
        val apres = ordreStable(controleur, N_ALEATOIRE - 1)

        // Ce que la prévision suppose du lecteur, vérifié sur le vrai.
        assertEquals(ordreApresRetrait(avant, 3), apres)
        val raccourcis = publies.filter { it.queue.size == N_ALEATOIRE - 1 }.map { it.playOrder }
        assertEquals(listOf(apres), raccourcis.distinct())
    }

    @Test
    fun `une lecture aleatoire relancee sur un deplacement ne reprend pas l'ordre prevu pour lui`() {
        val deux = morceaux(2)
        relancerSurUnDeplacement { controleur, inverse ->
            controleur.playShuffled(if (inverse) deux.reversed() else deux)
        }
    }

    @Test
    fun `une lecture aleatoire distante relancee sur un deplacement ne reprend pas l'ordre prevu pour lui`() {
        val deux = listOf(remoteSong("uuid-1"), remoteSong("uuid-2"))
        relancerSurUnDeplacement { controleur, inverse ->
            controleur.playRemoteShuffled(if (inverse) deux.reversed() else deux)
        }
    }

    /**
     * Le déplacement prévoit son ordre ; la relance part avant que la session
     * l'ait confirmé, sur les mêmes morceaux dans le même rang. Quand le
     * nouveau tirage tombe sur l'ordre de la liste, rien ne distingue plus la
     * confirmation d'une timeline de masquage.
     *
     * Sur deux morceaux, il faut un premier tirage hors de l'ordre de la
     * liste, puis un second dessus : une chance sur quatre par essai, et l'on
     * recommence jusqu'à ce que le cas se présente.
     *
     * @param relancer pose les deux morceaux en aléatoire, dans l'ordre où ils
     *   ont été donnés, ou inversés — le rang qu'ils ont après le déplacement.
     */
    private fun relancerSurUnDeplacement(relancer: (Media3PlaybackController, inverse: Boolean) -> Unit) {
        val controleur = controleurConnecte()
        repeat(ESSAIS_TIRAGE) {
            relancer(controleur, false)
            if (ordreStable(controleur, 2) == listOf(0, 1)) return@repeat

            controleur.moveQueueItem(from = 0, to = 1)
            relancer(controleur, true)
            val annonce = ordreStable(controleur, 2)
            val parcouru = ordreParcouru(controleur)

            assertEquals(annonce, parcouru)
            if (parcouru == listOf(0, 1)) return
        }
        fail("le tirage n'est jamais retombé sur l'ordre de la liste")
    }

    @Test
    fun `un ajout venu d'un autre controleur est range dans l'ordre que le lecteur parcourt`() {
        // L'application n'ajoute rien à la file en cours, mais la voiture ou un
        // autre contrôleur de la session le peut : la file change sous nos pieds.
        val controleur = controleurConnecte()
        controleur.playShuffled(morceaux(N_ALEATOIRE))
        ordreStable(controleur, N_ALEATOIRE)

        val autre = autreControleur()
        autre.addMediaItems(listOf(song(100).toMediaItem(), song(101).toMediaItem()))
        val annonce = ordreStable(controleur, N_ALEATOIRE + 2)

        assertEquals(annonce, ordreParcouru(controleur))
    }

    // ------------------------------------------------------------------
    // La position en pause
    // ------------------------------------------------------------------

    /**
     * L'état ne se reconstruit qu'aux tics de position, et aucun ne vient en
     * pause. Ce qui suit la position en pause — la ligne chantée des paroles
     * (P13 de `docs/paroles.md`) — compte sur ce qu'un déplacement publie la
     * sienne, sans attendre la reprise.
     *
     * Un vrai fichier, déplaçable : un WAV de dix secondes de silence, que
     * l'extracteur prépare sans décodeur.
     *
     * Robolectric, d'ordinaire, ne fait rien jouer (voir plus haut) ; un WAV si,
     * le PCM n'ayant pas besoin de codec.
     */
    @Test
    fun `un deplacement en pause publie sa position`() {
        val wav = File.createTempFile("silence", ".wav").apply {
            deleteOnExit()
            writeBytes(wavSilencieux(secondes = 10))
        }
        val controleur = controleurConnecte()
        val morceau = song(1).copy(uri = Uri.fromFile(wav), durationMs = 10_000L)

        controleur.play(listOf(morceau), startIndex = 0)
        // Du PCM se joue sans décodeur : sous Robolectric, celui-ci tourne pour
        // de bon. On attend qu'il tourne, puis on le met en pause. L'horloge
        // avance pendant l'attente, un tic par tour : le lecteur ne se dit prêt
        // qu'au fil de ses tours de travail, que seule elle fait échoir (voir
        // [attendre]). Le morceau dure cinquante tics, et la pause tombe au
        // premier tour où il joue.
        attendre("la lecture", avancerHorloge = true) { controleur.state.value.isPlaying }
        controleur.playPause()
        attendre("la pause") { !controleur.state.value.isPlaying }

        // Le `MediaController` ne croit une position reçue en pause que si elle
        // date d'**après** le dernier `play` ou `pause`
        // (`MediaUtils.getUpdatedCurrentPositionMs`, 1.11.1). L'horloge de
        // Robolectric est figée : sans ce pas, la pause et le déplacement
        // tombent à la même milliseconde et la position masquée est ignorée.
        // Un geste humain les sépare toujours.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        controleur.seekTo(4_000L)

        attendre("la position du déplacement") { controleur.state.value.positionMs == 4_000L }
        assertFalse(controleur.state.value.isPlaying)
    }

    /**
     * « Depuis le début » d'une reprise au signet (D29 de
     * `docs/donnees-personnelles.md`) : le service ne ramène à 0:00 que la
     * lecture que l'avis visait, vérifiée sur son fil au moment du saut.
     */
    @Test
    fun `depuis le debut ne ramene a zero que la lecture visee`() {
        val controleur = controleurConnecte()
        val morceau = song(1).copy(uri = Uri.fromFile(wav(secondes = 10)), durationMs = 10_000L)
        controleur.play(listOf(morceau), startIndex = 0)
        attendre("la lecture", avancerHorloge = true) { controleur.state.value.isPlaying }
        controleur.playPause()
        attendre("la pause") { !controleur.state.value.isPlaying }
        // Voir `un deplacement en pause publie sa position`.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        controleur.seekTo(4_000L)
        attendre("la position du déplacement") { controleur.state.value.positionMs == 4_000L }
        val lecture = (app as WaveFlowApp).container.signetsDuLecteur.lecture.value!!.numero

        // L'avis visait une lecture d'avant : le service refuse, et le dit.
        val perimee = reponseDe { controleur.revenirAuDebut(lecture - 1) }
        attendre("la réponse à l'avis périmé") { perimee.isCompleted }
        assertFalse(runBlocking { perimee.await() })
        assertEquals(4_000L, controleur.state.value.positionMs)

        val visee = reponseDe { controleur.revenirAuDebut(lecture) }
        attendre("la réponse à l'avis") { visee.isCompleted }
        assertTrue(runBlocking { visee.await() })
        attendre("le retour au début") { controleur.state.value.positionMs == 0L }
    }

    /**
     * Lance une commande suspendue sur le fil principal sans le bloquer : sa
     * réponse arrive par les messages que [attendre] écoule.
     */
    private fun <T> reponseDe(commande: suspend () -> T): Deferred<T> =
        CoroutineScope(Dispatchers.Unconfined).async { commande() }

    // ------------------------------------------------------------------
    // La fin de la file (#122)
    // ------------------------------------------------------------------

    @Test
    fun `une file jouee jusqu'au bout s'annonce finie, et l'accueil le dit`() {
        val controleur = controleurConnecte()
        val morceau = song(1).copy(uri = Uri.fromFile(wav(secondes = 1)), durationMs = 1_000L)

        controleur.play(listOf(morceau), startIndex = 0)
        // L'horloge poussée mène le lecteur au bout du morceau, seul de sa file.
        // Une erreur de lecture ne s'y confondrait pas : le lecteur retombe
        // alors à l'arrêt (`STATE_IDLE`), pas à la fin.
        attendre("la fin de la file", avancerHorloge = true) { controleur.state.value.isEnded }

        val etat = controleur.state.value
        assertNull(etat.failure)
        assertEquals("local:1", etat.current?.mediaId)
        assertFalse(etat.isPlaying)
        assertEquals("ÉCOUTE TERMINÉE", listeningKicker(etat.versUi()))
    }

    @Test
    fun `une pause dans la derniere seconde n'est pas une fin`() {
        // L'ancienne règle de l'accueil concluait à la fin à moins d'une
        // seconde du bout d'un dernier morceau à l'arrêt (#122).
        val controleur = controleurConnecte()
        val morceau = song(1).copy(uri = Uri.fromFile(wav(secondes = 10)), durationMs = 10_000L)

        controleur.play(listOf(morceau), startIndex = 0)
        attendre("la lecture", avancerHorloge = true) { controleur.state.value.isPlaying }
        controleur.playPause()
        attendre("la pause") { !controleur.state.value.isPlaying }
        // Voir `un deplacement en pause publie sa position` : la pause et le
        // déplacement ne doivent pas tomber à la même milliseconde.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        val vus = publications(controleur)
        controleur.seekTo(9_500L)
        // Le déplacement recharge le morceau : le lecteur passe par le
        // chargement, en pause, avant d'être prêt. On attend qu'il le soit,
        // pour ne pas lire un état de passage ; l'horloge avance, en pause le
        // lecteur ne bouge pas.
        attendre("la dernière seconde chargée, durée connue", avancerHorloge = true) {
            val etat = controleur.state.value
            etat.positionMs == 9_500L && etat.durationMs == 10_000L && !etat.isBuffering
        }

        val etat = controleur.state.value
        assertFalse(etat.isEnded)
        assertEquals("EN PAUSE", listeningKicker(etat.versUi()))
        // Et pendant le chargement non plus, la carte ne dit pas « en écoute ».
        val charges = vus.filter { it.isBuffering }
        assertTrue("aucun chargement publié : $vus", charges.isNotEmpty())
        charges.forEach { assertEquals("EN PAUSE", listeningKicker(it.versUi())) }
    }

    @Test
    fun `un appui pendant un chargement qui va jouer met en pause`() {
        // Le morceau est retenu à l'ouverture (`MorceauRetenu`) : le lecteur
        // reste en chargement, lecture demandée, aussi longtemps qu'il le
        // faut, quelle que soit la vitesse de la machine. Le bouton basculait
        // sur le son : `play` sur une lecture déjà demandée, qui ne fait rien,
        // et le son partait à la fin du chargement.
        MorceauRetenu.verrou = CountDownLatch(1)
        MorceauRetenu.fichier = wav(secondes = 10)
        Robolectric.setupContentProvider(MorceauRetenu::class.java, MorceauRetenu.AUTORITE)
        val controleur = controleurConnecte()
        val morceau = song(1).copy(uri = Uri.parse("content://${MorceauRetenu.AUTORITE}/1"), durationMs = 10_000L)

        try {
            controleur.play(listOf(morceau), startIndex = 0)
            attendre("le chargement, lecture demandée") {
                controleur.state.value.let { it.isBuffering && it.playWhenReady }
            }
            // Le bouton propose la pause, comme les libellés disent « en lecture ».
            assertFalse(controleur.state.value.showsPlay)

            controleur.playPause()
            attendre("la lecture retirée") { !controleur.state.value.playWhenReady }
            assertTrue(controleur.state.value.showsPlay)
        } finally {
            MorceauRetenu.verrou.countDown()
        }

        // Le chargement fini, la machine à états du lecteur doit encore
        // tourner pour se dire prête, et elle vit sur une boucle dont
        // Robolectric fige l'horloge : sans l'avancer, cette attente a déjà
        // dépassé son délai. L'avancer ne cache rien : en pause, le lecteur
        // ne bouge pas, et un son parti à tort se verrait plus tôt.
        attendre("le morceau prêt", avancerHorloge = true) {
            controleur.state.value.let { !it.isBuffering && it.durationMs == 10_000L }
        }
        // Aucun son ensuite : cinq secondes d'horloge, et rien ne joue.
        repeat(TOURS_SILENCE) {
            ecouler(avancerHorloge = true)
            assertFalse("le son est parti", controleur.state.value.isPlaying)
        }
        assertEquals(0L, controleur.state.value.positionMs)
        assertTrue(controleur.state.value.showsPlay)
    }

    /** Un WAV silencieux de [secondes], dans un fichier temporaire. */
    private fun wav(secondes: Int): File = File.createTempFile("silence", ".wav").apply {
        deleteOnExit()
        writeBytes(wavSilencieux(secondes))
    }

    private fun morceaux(n: Int) = (1..n.toLong()).map { song(it) }

    /**
     * L'ordre annoncé, une fois que plus rien ne bouge : de la taille attendue,
     * et identique sur [TOURS_STABLES] écoulements de suite. Une commande
     * passe par la session avant d'atteindre le lecteur, et chaque étape peut
     * publier sa timeline.
     */
    private fun ordreStable(controleur: Media3PlaybackController, taille: Int): List<Int> {
        var precedent: List<Int>? = null
        var stables = 0
        attendre("un ordre de $taille rangs qui ne bouge plus") {
            val ordre = controleur.state.value.playOrder
            stables = if (ordre.size == taille && ordre == precedent) stables + 1 else 0
            precedent = ordre
            stables >= TOURS_STABLES
        }
        return precedent.orEmpty()
    }

    /**
     * Les rangs que le lecteur joue réellement, du premier rang annoncé jusqu'à
     * ce qu'il n'y ait plus de suivant — en passant au suivant comme
     * l'utilisateur, par la session.
     */
    private fun ordreParcouru(controleur: Media3PlaybackController): List<Int> {
        val premier = controleur.state.value.playOrder.first()
        controleur.playQueueItem(premier)
        attendre("le premier rang annoncé") { controleur.state.value.queueIndex == premier }
        val parcours = mutableListOf(premier)
        while (parcours.size <= controleur.state.value.queue.size) {
            val ici = controleur.state.value.queueIndex
            controleur.skipNext()
            // Plus de suivant : `skipNext` ne fait rien, et le rang ne bouge
            // pas. Quelques tours suffisent à s'en assurer.
            repeat(TOURS_STABLES) { ecouler(avancerHorloge = false) }
            val suivant = controleur.state.value.queueIndex
            if (suivant == ici) break
            parcours += suivant
        }
        return parcours
    }

    /**
     * Garde contre un test creux : si le tirage rendait l'ordre de la file, un
     * ordre lu sans l'aléatoire passerait aussi. Sur dix morceaux, une chance
     * sur 3,6 millions.
     */
    private fun assertTireAuSort(ordre: List<Int>) {
        assertEquals((0 until ordre.size).toSet(), ordre.toSet())
        assertNotEquals("l'ordre tiré est celui de la file", List(ordre.size) { it }, ordre)
    }

    /**
     * Chaque état que le contrôleur publie à partir de maintenant, sans en
     * perdre un : un collecteur sans répartiteur reprend dans l'affectation
     * même, avant la publication suivante.
     */
    private fun publications(controleur: Media3PlaybackController): List<PlaybackState> {
        val vus = mutableListOf<PlaybackState>()
        collectes += CoroutineScope(Dispatchers.Unconfined).launch {
            controleur.state.collect { vus += it }
        }
        return vus
    }

    /** Ce que les règles de la file liraient de cet état. */
    private fun PlaybackState.versUi() = PlayerUiState(
        track = current,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        playWhenReady = playWhenReady,
        showsPlay = showsPlay,
        isEnded = isEnded,
        positionMs = positionMs,
        durationMs = durationMs,
        queue = queue,
        queueIndex = queueIndex,
        playOrder = playOrder,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
    )

    /** Un second contrôleur de la même session, comme celui de la voiture. */
    private fun autreControleur(): MediaController {
        val futur = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
            .setApplicationLooper(Looper.getMainLooper())
            .buildAsync()
        attendre("le second contrôleur") { futur.isDone }
        return futur.get().also { autres += it }
    }

    /** Un WAV PCM 16 bits mono à 8 kHz, tout en silence. */
    private fun wavSilencieux(secondes: Int): ByteArray {
        val donnees = 8_000 * 2 * secondes
        return ByteBuffer.allocate(44 + donnees).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + donnees).put("WAVE".toByteArray())
            put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            putInt(8_000).putInt(8_000 * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(donnees)
        }.array()
    }

    private fun controleurConnecte(): Media3PlaybackController {
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre

        val composant = ComponentName(app, PlaybackService::class.java)
        val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent,
            composant,
            demarre.get().onBind(intent),
        )

        return Media3PlaybackController(app).also {
            controller = it
            it.connect()
            attendre("la liaison au service") { it.state.value.isConnected }
        }
    }

    /**
     * Attend qu'une condition se réalise, en écoulant les messages entre deux
     * essais.
     *
     * Un nombre de tours fixe serait un pari sur la vitesse de la machine :
     * trop court il rend le test instable, trop long il fait payer l'attente à
     * chaque exécution. La condition dit quand s'arrêter, l'échéance quand
     * renoncer — et le libellé dit ce qu'on attendait.
     *
     * @param avancerHorloge nécessaire dès que l'on attend que le lecteur
     *   avance de lui-même : qu'il se dise prêt, qu'il joue, qu'il finisse ou
     *   qu'il renonce. L'ExoPlayer ne travaille que par tours
     *   (`doSomeWork`), chacun replanifié à une échéance de l'horloge
     *   (`scheduleNextWork`, media3 1.11.1) ; Robolectric la fige, et seuls
     *   les messages sans échéance passent alors. Sans avancer le temps,
     *   l'attente ne tient qu'à un réveil de passage : « la lecture » arrivait
     *   en 0,1 s, en 7 s ou jamais, sur la même machine (#138).
     */
    private fun attendre(
        quoi: String,
        avancerHorloge: Boolean = false,
        condition: () -> Boolean,
    ) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (true) {
            // Écouler d'abord : les messages postés pendant la pause doivent
            // être traités avant qu'on interroge l'état.
            ecouler(avancerHorloge)
            if (condition()) return
            if (System.nanoTime() >= echeance) break
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi (${controller?.state?.value})")
    }

    /**
     * Écoule les messages de toutes les boucles encore vivantes.
     *
     * Toutes, et pas seulement la principale : ExoPlayer tient sa machine à
     * états sur un `HandlerThread` à lui.
     *
     * L'horloge, commune à toutes les boucles, avance d'un seul [TICK_MS] par
     * tour, sur la boucle principale : `idleFor` l'avance pour chaque boucle
     * qu'on lui confie, et un tour par boucle la faisait avancer d'autant de
     * tics qu'il y avait de boucles vivantes.
     */
    private fun ecouler(avancerHorloge: Boolean) {
        if (avancerHorloge) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MS))
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle ->
                // `getAllLoopers` ramasse aussi les boucles des tests
                // précédents, dont les fils s'arrêtent — « Looper is quitting ».
                // Le filtre écarte le gros du lot, ce garde-fou couvre la
                // course qui reste.
                val _ = runCatching { shadowOf(boucle).idle() }
            }
    }

    private companion object {
        const val TIMEOUT_S = 15L
        const val PAUSE_MS = 5L
        const val TICK_MS = 200L
        const val TOURS_STABLES = 5

        /** Cinq secondes d'horloge, à [TICK_MS] le tour. */
        const val TOURS_SILENCE = 25
        const val N_ALEATOIRE = 10

        /** Une chance sur quatre par essai : ne jamais tomber juste, (3/4)⁸⁰ ≈ 10⁻¹⁰. */
        const val ESSAIS_TIRAGE = 80
    }
}

/**
 * Un morceau local qui ne s'ouvre qu'une fois [verrou] levé : le lecteur reste
 * en chargement tant que le test le veut. Robolectric appelle le fournisseur
 * sur le fil du chargement d'ExoPlayer, qui attend seul.
 */
class MorceauRetenu : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri) = "audio/wav"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        check(verrou.await(ATTENTE_MAX_S, TimeUnit.SECONDS)) { "morceau jamais rendu" }
        return ParcelFileDescriptor.open(fichier, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        const val AUTORITE = "app.waveflow.test.retenu"
        private const val ATTENTE_MAX_S = 30L

        @Volatile
        var verrou = CountDownLatch(1)

        @Volatile
        lateinit var fichier: File
    }
}
