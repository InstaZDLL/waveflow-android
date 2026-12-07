package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.media.browse.MediaBrowser
import android.os.Bundle
import android.service.media.MediaBrowserService
import androidx.media3.session.MediaConstants
import androidx.test.core.app.ApplicationProvider
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.song
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Le style d'affichage qu'Android Auto lit dans l'arbre (#111).
 *
 * Android Auto ne parle pas Media3 : il se lie au service par l'ancien
 * protocole, `android.media.browse.MediaBrowserService`, que Media3 traduit.
 * C'est donc par ce protocole, avec le `MediaBrowser` du cadre Android, que ce
 * test lit les styles : ce qu'il voit est ce que la voiture reçoit, après la
 * traduction de Media3, et pas seulement ce que [BrowseTree] construit.
 *
 * Ce qu'il ne montre pas : le rendu. Que la voiture dessine bien une grille
 * se vérifie sur la Desktop Head Unit.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidAutoContentStyleTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private var service: ServiceController<PlaybackService>? = null
    private var navigateur: MediaBrowser? = null

    @Before
    fun setUp() {
        FauxMediaStore.installer(listOf(song(id = 1L, album = "Bleu", albumId = 10L)))
    }

    @After
    fun tearDown() {
        navigateur?.disconnect()
        service?.destroy()
        FauxMediaStore.vider()
    }

    @Test
    fun `la racine propose la liste par defaut`() {
        val extras = connecte().extras

        assertEquals(LISTE, extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE))
        assertEquals(LISTE, extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE))
    }

    @Test
    fun `les albums et les artistes montrent leurs enfants en grille`() {
        val sections = enfants(connecte(), BrowseTree.ROOT_ID).associateBy { it.description.title.toString() }

        assertEquals(GRILLE, sections.styleNavigable("Albums"))
        assertEquals(GRILLE, sections.styleNavigable("Artistes"))
    }

    @Test
    fun `toutes les pistes restent en liste`() {
        val sections = enfants(connecte(), BrowseTree.ROOT_ID).associateBy { it.description.title.toString() }

        assertEquals(LISTE, sections.getValue("Toutes les pistes").description.extras?.styleJouable())
    }

    @Test
    fun `les pistes d un album s affichent en liste`() {
        val navigateur = connecte()
        val sectionAlbums = enfants(navigateur, BrowseTree.ROOT_ID).first {
            it.description.title.toString() == "Albums"
        }
        val album = enfants(navigateur, checkNotNull(sectionAlbums.mediaId)).single()

        assertEquals(LISTE, album.description.extras?.styleJouable())
    }

    private fun Map<String, MediaBrowser.MediaItem>.styleNavigable(titre: String): Int? =
        getValue(titre).description.extras?.let {
            if (it.containsKey(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE)) {
                it.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE)
            } else {
                null
            }
        }

    private fun Bundle.styleJouable(): Int? =
        if (containsKey(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE)) {
            getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE)
        } else {
            null
        }

    /** Le service tel qu'Android le crée, et un navigateur de l'ancien protocole qui s'y lie. */
    private fun connecte(): MediaBrowser {
        val composant = ComponentName(app, PlaybackService::class.java)
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre
        val intent = Intent(MediaBrowserService.SERVICE_INTERFACE).setComponent(composant)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent,
            composant,
            demarre.get().onBind(intent),
        )

        var connecte = false
        val rappels = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                connecte = true
            }
        }
        val browser = MediaBrowser(app, composant, rappels, null)
        navigateur = browser
        browser.connect()
        attendre("la connexion du navigateur") { connecte }
        return browser
    }

    /**
     * Les enfants de [parentId], redemandés tant qu'ils sont vides.
     *
     * L'arbre suit la bibliothèque avec un temps de retard, et ce navigateur
     * n'est pas prévenu quand elle arrive : le `MediaBrowser` du cadre
     * s'abonne sans passer par `onSubscribe`, que seul le messager de
     * `MediaBrowserCompat` appelle. Il redemande donc, comme le ferait un hôte
     * qu'on rouvre.
     */
    private fun enfants(browser: MediaBrowser, parentId: String): List<MediaBrowser.MediaItem> {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (System.nanoTime() < echeance) {
            val recus = chargerUneFois(browser, parentId)
            if (recus.isNotEmpty()) return recus
        }
        fail("Toujours aucun enfant sous $parentId")
        return emptyList()
    }

    private fun chargerUneFois(browser: MediaBrowser, parentId: String): List<MediaBrowser.MediaItem> {
        var recus: List<MediaBrowser.MediaItem>? = null
        val rappel = object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: List<MediaBrowser.MediaItem>) {
                recus = children
            }
        }
        browser.subscribe(parentId, rappel)
        attendre("les enfants de $parentId") { recus != null }
        browser.unsubscribe(parentId, rappel)
        return recus.orEmpty()
    }

    /**
     * Fait tourner chaque boucle jusqu'à [condition], ou échoue passé le délai.
     * Une boucle peut lever en se vidant pendant qu'un autre fil la remplit :
     * on réessaie au tour suivant, et l'échec dit la dernière erreur vue, qui
     * explique souvent l'attente.
     */
    private fun attendre(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        var derniere: Throwable? = null
        while (true) {
            ShadowLooper.getAllLoopers()
                .filter { it.thread.isAlive }
                .forEach { boucle -> runCatching { shadowOf(boucle).idle() }.onFailure { derniere = it } }
            if (condition()) return
            if (System.nanoTime() >= echeance) break
            Thread.sleep(PAUSE_MS)
        }
        throw AssertionError("Délai dépassé en attendant : $quoi", derniere)
    }

    private companion object {
        const val GRILLE = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        const val LISTE = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        const val TIMEOUT_S = 15L
        const val PAUSE_MS = 5L
    }
}
