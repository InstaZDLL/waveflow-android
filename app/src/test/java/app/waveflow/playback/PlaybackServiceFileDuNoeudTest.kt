package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.song
import com.google.common.util.concurrent.ListenableFuture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * Toucher une piste dans la voiture joue aussi la suite de sa liste : F1 à F4
 * de `docs/android-auto.md`, par un vrai `MediaBrowser` lié au vrai
 * [PlaybackService], qui ne renvoie que l'identifiant de la feuille.
 *
 * Ce navigateur parle Media3, là où Android Auto passe par l'ancien protocole.
 * Les deux aboutissent au même `onSetMediaItems` ; la forme exacte de l'appel
 * hérité est éprouvée dans [BrowseCallbackDemandesTest].
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceFileDuNoeudTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private var service: ServiceController<PlaybackService>? = null
    private val connectes = mutableListOf<MediaController>()

    @Before
    fun setUp() {
        // Dans l'ordre des titres, celui de la bibliothèque ; l'album en a un autre.
        FauxMediaStore.installer(
            listOf(
                song(1L, "Allée", albumId = 10L, trackNumber = 3),
                song(2L, "Balade", albumId = 10L, trackNumber = 1),
                song(3L, "Chemin", albumId = 20L),
                song(4L, "Détour", albumId = 10L, trackNumber = 2),
            ),
        )
    }

    @After
    fun tearDown() {
        connectes.forEach(MediaController::release)
        service?.destroy()
        FauxMediaStore.vider()
    }

    @Test
    fun `F2 toucher une piste d'un album pose l'album, a partir d'elle`() {
        val voiture = navigateurConnecte()

        voiture.toucher("Détour", ALBUM)

        attendre("l'album dans la file") { idsDe(voiture) == listOf("local:2", "local:4", "local:1") }
        assertEquals("local:4", voiture.currentMediaItem?.mediaId)
        assertTrue("la suite", voiture.hasNextMediaItem())
        assertTrue("et ce qui la précède", voiture.hasPreviousMediaItem())
    }

    @Test
    fun `F2 la meme piste touchee dans Toutes les pistes pose toute la bibliotheque`() {
        val voiture = navigateurConnecte()

        voiture.toucher("Détour", TOUTES)

        attendre("la bibliothèque dans la file") {
            idsDe(voiture) == listOf("local:1", "local:2", "local:3", "local:4")
        }
        assertEquals("local:4", voiture.currentMediaItem?.mediaId)
    }

    @Test
    fun `F3 une piste disparue depuis l'affichage laisse la file en place`() {
        val voiture = navigateurConnecte()
        voiture.toucher("Chemin", "${BrowseTree.BROWSE_PREFIX}album/20")
        attendre("la file de départ") { idsDe(voiture) == listOf("local:3") }

        voiture.setMediaItem(demande("$ALBUM/local:404"))
        apresSesCommandes(voiture)

        assertEquals(listOf("local:3"), idsDe(voiture))
    }

    @Test
    fun `F3 une playlist disparue depuis l'affichage laisse la file et son etat en place`() {
        // « Allée » est encore sur l'appareil : seule la playlist manque.
        val voiture = navigateurConnecte()
        voiture.toucher("Détour", ALBUM)
        attendre("la file de départ") { idsDe(voiture) == listOf("local:2", "local:4", "local:1") }
        voiture.shuffleModeEnabled = true
        voiture.playWhenReady = true

        voiture.setMediaItem(demande("${BrowseTree.BROWSE_PREFIX}playlist/7/local:1"))
        apresSesCommandes(voiture)

        val temoin = navigateurConnecte()
        assertEquals(listOf("local:2", "local:4", "local:1"), idsDe(temoin))
        assertEquals("local:4", temoin.currentMediaItem?.mediaId)
        assertTrue("l'aléatoire", temoin.shuffleModeEnabled)
        assertTrue("la lecture demandée", temoin.playWhenReady)
    }

    @Test
    fun `F4 une piste dont la playlist a disparu s'ajoute quand meme`() {
        val voiture = navigateurConnecte()
        voiture.toucher("Chemin", "${BrowseTree.BROWSE_PREFIX}album/20")
        attendre("la file de départ") { idsDe(voiture) == listOf("local:3") }

        voiture.addMediaItem(demande("${BrowseTree.BROWSE_PREFIX}playlist/7/local:1"))
        apresSesCommandes(voiture)

        assertEquals(listOf("local:3", "local:1"), idsDe(voiture))
    }

    @Test
    fun `F4 une piste ajoutee a la file s'ajoute seule`() {
        val voiture = navigateurConnecte()
        voiture.toucher("Chemin", "${BrowseTree.BROWSE_PREFIX}album/20")
        attendre("la file de départ") { idsDe(voiture) == listOf("local:3") }

        voiture.addMediaItem(demande(voiture.feuille("Détour", ALBUM).mediaId))
        apresSesCommandes(voiture)

        assertEquals(listOf("local:3", "local:4"), idsDe(voiture))
    }

    // --- Le harnais ---

    /** Ce que l'hôte renvoie : l'identifiant, et rien d'autre. */
    private fun demande(mediaId: String): MediaItem = MediaItem.Builder().setMediaId(mediaId).build()

    private fun MediaBrowser.toucher(titre: String, noeud: String) = setMediaItem(
        demande(feuille(titre, noeud).mediaId),
    )

    /** La feuille [titre] de [noeud], redemandé tant que la bibliothèque n'est pas lue. */
    private fun MediaBrowser.feuille(titre: String, noeud: String): MediaItem {
        var trouvee: MediaItem? = null
        attendre("$titre sous $noeud") {
            trouvee = getChildren(noeud, 0, Int.MAX_VALUE, null)
                .attendu("les enfants de $noeud")
                .value
                .orEmpty()
                .firstOrNull { it.mediaMetadata.title.toString() == titre }
            trouvee != null
        }
        return trouvee!!
    }

    private fun idsDe(controleur: MediaController): List<String> =
        List(controleur.mediaItemCount) { controleur.getMediaItemAt(it).mediaId }

    /**
     * Attend que la session ait traité les commandes envoyées avant. Le mode de
     * répétition en est le témoin, lu par un **autre** contrôleur : celui qui
     * l'envoie se met à jour sans attendre la réponse.
     */
    private fun apresSesCommandes(controleur: MediaController) {
        val temoin = connecter(MediaBrowser.Builder(app, jeton()).buildAsync())
        controleur.repeatMode = Player.REPEAT_MODE_ALL
        attendre("les commandes d'avant traitées") { temoin.repeatMode == Player.REPEAT_MODE_ALL }
        attendre("la file à jour") { idsDe(controleur) == idsDe(temoin) }
    }

    private fun navigateurConnecte(): MediaBrowser = connecter(MediaBrowser.Builder(app, jeton()).buildAsync())

    private fun connecter(liaison: ListenableFuture<MediaBrowser>): MediaBrowser =
        liaison.attendu("la liaison au service").also { connectes += it }

    /** Le jeton du service, créé une fois comme Android le crée. */
    private fun jeton(): SessionToken {
        val composant = ComponentName(app, PlaybackService::class.java)
        if (service == null) {
            val demarre = Robolectric.buildService(PlaybackService::class.java).create()
            service = demarre
            // Robolectric ne démarre pas de vrai service sur `bindService` : on
            // lui donne le `Binder` que le service rend lui-même.
            listOf(MediaLibraryService.SERVICE_INTERFACE, MediaSessionService.SERVICE_INTERFACE).forEach { action ->
                val intent = Intent(action).setComponent(composant)
                shadowOf(app)
                    .setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))
            }
        }
        return SessionToken(app, composant)
    }

    /** Attend un futur en écoulant les messages : la session répond sur la boucle principale. */
    private fun <T> ListenableFuture<T>.attendu(quoi: String): T {
        attendre(quoi) { isDone }
        return get()
    }

    private fun attendre(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (true) {
            ShadowLooper.getAllLoopers()
                .filter { it.thread.isAlive }
                .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
            if (condition()) return
            if (System.nanoTime() >= echeance) break
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    private companion object {
        const val ALBUM = "${BrowseTree.BROWSE_PREFIX}album/10"
        const val TOUTES = "${BrowseTree.BROWSE_PREFIX}songs"
        const val TIMEOUT_S = 15L
        const val PAUSE_MS = 5L
    }
}
