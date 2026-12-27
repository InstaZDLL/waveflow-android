package app.waveflow.playback

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionError
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import app.waveflow.WaveFlowApp
import app.waveflow.model.RadioStation
import app.waveflow.model.VoiceFocus
import app.waveflow.model.VoiceRequest
import app.waveflow.testing.FauxMediaStore
import app.waveflow.testing.mkv
import app.waveflow.testing.song
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Les radios du compte dans la voiture, par un vrai `MediaBrowser` lié au vrai
 * [PlaybackService] : les règles D18 à D23 de `docs/radios.md`, et R13 à R15
 * de `docs/recherche-vocale.md`.
 *
 * Le serveur factice tient tous les rôles : le serveur WaveFlow (connexion,
 * stations) et les stations elles-mêmes, sous `/radio/` ; l'une publie une
 * liste `.pls`. La bibliothèque de l'appareil vient de [FauxMediaStore].
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceRadiosAutoTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container get() = (app as WaveFlowApp).container

    private lateinit var server: MockWebServer
    private val requetes: MutableList<RecordedRequest> = CopyOnWriteArrayList()

    /** La réponse du serveur à la liste des stations ; les stations de [STATIONS] par défaut. */
    @Volatile
    private var reponseDesStations: () -> MockResponse = { MockResponse().setBody(stationsJson()) }

    /** Retient la réponse de la liste `.pls` tant qu'elle n'est pas relâchée. */
    @Volatile
    private var listeRetenue: CountDownLatch? = null

    private var service: ServiceController<PlaybackService>? = null
    private val connectes = mutableListOf<MediaController>()
    private var lecture: Media3PlaybackController? = null

    @Before
    fun setUp() {
        FauxMediaStore.installer(listOf(MORCEAU))
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requetes += request
                val chemin = request.requestUrl!!.encodedPath
                return when {
                    chemin == "/api/v2/auth/login" -> MockResponse().setBody(CONNEXION)
                    chemin == "/api/v2/radio-stations" -> reponseDesStations()
                    chemin == "/autre.pls" ->
                        MockResponse().setHeader("Content-Type", "audio/x-scpls")
                            .setBody("[playlist]\nNumberOfEntries=1\nFile1=${adresse()}/radio/6/flux\n")
                    chemin == "/ecoute.pls" ->
                        MockResponse().also { listeRetenue?.await(TIMEOUT_S, TimeUnit.SECONDS) }
                            .setHeader("Content-Type", "audio/x-scpls")
                            .setBody("[playlist]\nNumberOfEntries=1\nFile1=${adresse()}/radio/5/flux\n")
                    chemin.startsWith("/radio/") ->
                        MockResponse()
                            .setHeader("Content-Type", "audio/x-matroska")
                            .setChunkedBody(Buffer().write(mkv(DUREE_S)), TAILLE_DES_MORCEAUX)
                    else -> MockResponse().setResponseCode(HTTP_NOT_FOUND)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        lecture?.release()
        connectes.forEach(MediaController::release)
        service?.destroy()
        server.shutdown()
        runBlocking { container.serverSessionRepository.disconnect() }
        FauxMediaStore.vider()
    }

    private fun adresse() = server.url("/").toString().trimEnd('/')

    private fun stationsJson(): String = STATIONS.joinToString(",", "[", "]") { (id, nom, chemin) ->
        """{"id":"$id","name":"$nom","stream_url":"${adresse()}$chemin","artwork_hash":null}"""
    }

    private fun ouvrirLeCompte() = runBlocking {
        container.serverSessionRepository.connect(adresse(), "alice", "secret")
    }

    private fun fermerLeCompte() = runBlocking { container.serverSessionRepository.disconnect() }

    private fun lecturesDesStations() = requetes.count { it.requestUrl!!.encodedPath == "/api/v2/radio-stations" }

    private fun cheminsDemandes() = requetes.map { it.requestUrl!!.encodedPath }

    // --- La section (D19, D21, D22) ---

    @Test
    fun `sans compte, la racine n'a pas de section Radios`() {
        val navigateur = navigateurConnecte()

        assertEquals(
            listOf("Albums", "Artistes", "Toutes les pistes"),
            titresDesEnfants(navigateur, BrowseTree.ROOT_ID),
        )
    }

    @Test
    fun `un compte ouvert ajoute la section, avant Toutes les pistes, et le navigateur abonne l'apprend`() {
        val recues = CopyOnWriteArrayList<Annonce>()
        val navigateur = navigateurConnecte(recues)
        navigateur.abonneA(BrowseTree.ROOT_ID, recues)

        ouvrirLeCompte()

        attendre("la racine annoncée à quatre sections") { Annonce(BrowseTree.ROOT_ID, 4) in recues }
        assertEquals(
            listOf("Albums", "Artistes", "Radios", "Toutes les pistes"),
            titresDesEnfants(navigateur, BrowseTree.ROOT_ID),
        )
    }

    @Test
    fun `sans compte, un navigateur peut s'abonner a la section`() {
        // D19 : une voiture qui s'y réabonne au démarrage, avant que la
        // session ne soit relue, n'est pas refusée.
        val navigateur = navigateurConnecte()

        val abonnement = navigateur.subscribe(BrowseTree.RADIOS_ID, null).attendu("l'abonnement")

        assertEquals(LibraryResult.RESULT_SUCCESS, abonnement.resultCode)
    }

    @Test
    fun `la fermeture du compte previent les abonnes de la section`() {
        ouvrirLeCompte()
        val recues = CopyOnWriteArrayList<Annonce>()
        val navigateur = navigateurConnecte(recues)
        attendreLaSection(navigateur)
        navigateur.abonneA(BrowseTree.RADIOS_ID, recues)

        fermerLeCompte()

        attendre("la section annoncée") { recues.any { it.parentId == BrowseTree.RADIOS_ID } }
        assertEquals(listOf("Aucun compte ouvert"), titresDesEnfants(navigateur, BrowseTree.RADIOS_ID))
    }

    @Test
    fun `un compte ouvert annonce la section sans la dire vide`() {
        // D22 : les stations du compte ne sont pas encore lues. Leur nombre
        // est inconnu, et l'annonce ne le fait pas passer pour zéro.
        val recues = CopyOnWriteArrayList<Annonce>()
        val navigateur = navigateurConnecte(recues)
        navigateur.abonneA(BrowseTree.RADIOS_ID, recues)

        ouvrirLeCompte()

        attendre("la section annoncée") { recues.any { it.parentId == BrowseTree.RADIOS_ID } }
        assertEquals(
            listOf(Annonce(BrowseTree.RADIOS_ID, Int.MAX_VALUE)),
            recues.filter {
                it.parentId ==
                    BrowseTree.RADIOS_ID
            },
        )
        assertEquals("aucune relecture pour l'annonce", 0, lecturesDesStations())
    }

    @Test
    fun `un changement de la bibliotheque ne fait pas relire les stations`() {
        // D22 : seule l'ouverture ou la fermeture d'un compte touche la section.
        ouvrirLeCompte()
        val recues = CopyOnWriteArrayList<Annonce>()
        val navigateur = navigateurConnecte(recues)
        attendreLaSection(navigateur)
        navigateur.abonneA(BrowseTree.ROOT_ID, recues)
        navigateur.abonneA(BrowseTree.RADIOS_ID, recues)
        val lecturesAvant = lecturesDesStations()

        runBlocking { container.playlistRepository.create("Sur la route") }

        attendre("la racine annoncée à cinq sections") { Annonce(BrowseTree.ROOT_ID, 5) in recues }
        // Une absence n'a pas de signal de fin : on laisse le temps à une
        // annonce de trop d'arriver.
        repeat(ECOULEMENTS) {
            ecouler()
            Thread.sleep(PAUSE_MS)
        }
        assertTrue("la section des radios annoncée : $recues", recues.none { it.parentId == BrowseTree.RADIOS_ID })
        assertEquals("aucune relecture des stations", lecturesAvant, lecturesDesStations())
    }

    // --- La liste (D20) ---

    @Test
    fun `la section liste les stations du compte, relues a chaque ouverture`() {
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()

        assertEquals(STATIONS.map { it.second }, titresDesEnfants(navigateur, BrowseTree.RADIOS_ID))
        assertEquals(STATIONS.map { it.second }, titresDesEnfants(navigateur, BrowseTree.RADIOS_ID))
        assertEquals("rouverte aussitôt, la section rend la même lecture", 1, lecturesDesStations())
        ShadowSystemClock.advanceBy(Duration.ofMillis(RadiosDuServeur.INTERVALLE_MIN_MS))
        assertEquals(STATIONS.map { it.second }, titresDesEnfants(navigateur, BrowseTree.RADIOS_ID))

        assertEquals(2, lecturesDesStations())
    }

    @Test
    fun `une station est une feuille jouable, sans adresse`() {
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()

        val feuille = enfants(navigateur, BrowseTree.RADIOS_ID).first()

        assertEquals("radio:2", feuille.mediaId)
        assertEquals(true, feuille.mediaMetadata.isPlayable)
        assertEquals(false, feuille.mediaMetadata.isBrowsable)
        assertNull(feuille.localConfiguration)
    }

    @Test
    fun `les pages suivantes se decoupent dans la derniere lecture`() {
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()

        val premiere = enfants(navigateur, BrowseTree.RADIOS_ID, page = 0, taille = 2)
        val seconde = enfants(navigateur, BrowseTree.RADIOS_ID, page = 1, taille = 2)
        val horsBornes = enfants(navigateur, BrowseTree.RADIOS_ID, page = 5, taille = 2)

        assertEquals(listOf("radio:2", "radio:3"), premiere.map { it.mediaId })
        assertEquals(listOf("radio:5"), seconde.map { it.mediaId })
        assertEquals(emptyList<String>(), horsBornes.map { it.mediaId })
        assertEquals("une seule lecture pour trois pages", 1, lecturesDesStations())
    }

    @Test
    fun `apres une ouverture en echec, les pages suivantes sont vides`() {
        // La lecture réussie d'avant ne se découpe pas sous le nœud d'échec.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        enfants(navigateur, BrowseTree.RADIOS_ID, page = 0, taille = 2)
        reponseDesStations = { MockResponse().setResponseCode(HTTP_PANNE) }
        ShadowSystemClock.advanceBy(Duration.ofMillis(RadiosDuServeur.INTERVALLE_MIN_MS))

        val premiere = enfants(navigateur, BrowseTree.RADIOS_ID, page = 0, taille = 2)
        val seconde = enfants(navigateur, BrowseTree.RADIOS_ID, page = 1, taille = 2)

        assertEquals(listOf("Le serveur n'a pas pu répondre."), premiere.map { it.mediaMetadata.title.toString() })
        assertEquals(emptyList<String>(), seconde.map { it.mediaId })
    }

    @Test
    fun `un serveur en panne rend un seul noeud qui dit pourquoi`() {
        ouvrirLeCompte()
        reponseDesStations = { MockResponse().setResponseCode(HTTP_PANNE) }
        val navigateur = navigateurConnecte()

        val noeuds = enfants(navigateur, BrowseTree.RADIOS_ID)

        assertEquals(listOf("Le serveur n'a pas pu répondre."), noeuds.map { it.mediaMetadata.title.toString() })
        assertEquals(false, noeuds.single().mediaMetadata.isPlayable)
        assertEquals(false, noeuds.single().mediaMetadata.isBrowsable)
    }

    @Test
    fun `sans compte, la section dit qu'aucun compte n'est ouvert`() {
        val navigateur = navigateurConnecte()

        val noeud = enfants(navigateur, BrowseTree.RADIOS_ID).single()

        assertEquals("Aucun compte ouvert", noeud.mediaMetadata.title.toString())
        assertEquals(0, lecturesDesStations())
    }

    // --- Le lancement (D10, D18, D20) ---

    @Test
    fun `une station touchee dans la voiture remplace la file et se joue`() {
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        navigateur.setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }

        navigateur.setMediaItem(MediaItem.Builder().setMediaId("radio:3").build())
        navigateur.prepare()
        navigateur.play()

        attendre("la station seule dans la file") { idsDe(temoin()) == listOf("radio:3") }
        attendre("son flux ouvert") { "/radio/3" in cheminsDemandes() }
    }

    @Test
    fun `une station touchee dans la voiture joue le flux de sa liste`() {
        // D18 : la session lit la liste avant de poser la file.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()

        navigateur.setMediaItem(MediaItem.Builder().setMediaId("radio:5").build())
        navigateur.prepare()

        attendre("le flux de la liste ouvert") { "/radio/5/flux" in cheminsDemandes() }
        val temoin = temoin()
        attendre("la station dans la file") { idsDe(temoin) == listOf("radio:5") }
        assertEquals("${adresse()}/radio/5/flux", temoin.currentMediaItem?.localConfiguration?.uri.toString())
    }

    @Test
    fun `une station de l'application joue le flux de sa liste, sans jeton`() {
        // D18, par le contrôleur de l'application : la station porte son URI.
        ouvrirLeCompte()
        val controleur = lectureConnectee()

        controleur.playRadio(RadioStation("5", "Ma Liste", "${adresse()}/ecoute.pls", artworkUri = null))

        attendre("le flux de la liste ouvert") { "/radio/5/flux" in cheminsDemandes() }
        requetes.filter { it.requestUrl!!.encodedPath in setOf("/ecoute.pls", "/radio/5/flux") }.forEach {
            assertNull("Authorization vers ${it.path}", it.getHeader("Authorization"))
        }
        assertFalse("la liste n'est pas lue comme un flux", cheminsDemandes().count { it == "/ecoute.pls" } > 1)
    }

    @Test
    fun `une station disparue ne change pas la file`() {
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        navigateur.setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }

        navigateur.setMediaItem(MediaItem.Builder().setMediaId("radio:99").build())
        apresSesCommandes(navigateur)

        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
    }

    @Test
    fun `une station dont la liste se lit encore ne joue pas si son compte se ferme`() {
        // D20 : la station est touchée sous le compte, qui se ferme pendant
        // que sa liste se lit. Elle ne remplace pas la file.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        navigateur.setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
        val retenue = CountDownLatch(1).also { listeRetenue = it }

        navigateur.setMediaItem(MediaItem.Builder().setMediaId("radio:5").build())
        attendre("la liste en lecture") { "/ecoute.pls" in cheminsDemandes() }
        fermerLeCompte()
        retenue.countDown()
        apresSesCommandes(navigateur)

        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
        assertFalse("le flux de la liste n'est pas ouvert", "/radio/5/flux" in cheminsDemandes())
    }

    @Test
    fun `une station de l'application dont le compte se ferme pendant sa liste ne vide pas la file`() {
        // La même, posée par l'application avec son adresse : rien ne la
        // remplace, et la file n'est pas vidée non plus (R9).
        ouvrirLeCompte()
        val controleur = lectureConnectee()
        temoin().setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
        val retenue = CountDownLatch(1).also { listeRetenue = it }

        controleur.playRadio(RadioStation("5", "Ma Liste", "${adresse()}/ecoute.pls", artworkUri = null))
        attendre("la liste en lecture") { "/ecoute.pls" in cheminsDemandes() }
        fermerLeCompte()
        retenue.countDown()
        controleur.cycleRepeatMode()
        attendre("les commandes d'avant traitées") { temoin().repeatMode != Player.REPEAT_MODE_OFF }

        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
    }

    @Test
    fun `une station ajoutee a la file ne s'ajoute pas si son compte se ferme pendant sa liste`() {
        // D20, par un ajout : gardé sur le fil du lecteur, comme une file posée.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        navigateur.setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
        val retenue = CountDownLatch(1).also { listeRetenue = it }

        navigateur.addMediaItem(MediaItem.Builder().setMediaId("radio:5").build())
        attendre("la liste en lecture") { "/ecoute.pls" in cheminsDemandes() }
        fermerLeCompte()
        retenue.countDown()
        apresSesCommandes(navigateur)

        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
    }

    @Test
    fun `une station demandee de la voix du telephone ne se pose pas si son compte se ferme pendant sa liste`() {
        ouvrirLeCompte()
        val telephone = temoin()
        telephone.setMediaItem(song(1L).toMediaItem())
        attendre("la file de départ") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
        val retenue = CountDownLatch(1).also { listeRetenue = it }

        val reponse = telephone.sendCustomCommand(
            PLAY_FROM_SEARCH,
            VoiceRequest("ma liste", VoiceFocus.Radio).toExtras(),
        )
        attendre("la liste en lecture") { "/ecoute.pls" in cheminsDemandes() }
        fermerLeCompte()
        retenue.countDown()

        assertEquals(SessionError.INFO_CANCELLED, reponse.attendu("la réponse à la phrase").resultCode)
        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
    }

    @Test
    fun `une file de stations ne lit que deux listes a la fois`() {
        // D18 : un contrôleur quelconque peut poser des centaines de stations,
        // dont chaque liste peut faire attendre son fil. Deux seulement se
        // lisent à la fois, les autres attendent leur tour. Aucun signal ne dit
        // qu'une troisième ne viendra pas : on lui en laisse le temps.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        val retenue = CountDownLatch(1).also { listeRetenue = it }

        navigateur.setMediaItems(List(STATIONS_EN_FILE) { MediaItem.Builder().setMediaId("radio:5").build() })
        attendre("deux listes en lecture") { cheminsDemandes().count { it == "/ecoute.pls" } >= 2 }
        repeat(ECOULEMENTS) {
            ecouler()
            Thread.sleep(PAUSE_MS)
        }
        val enMemeTemps = cheminsDemandes().count { it == "/ecoute.pls" }
        retenue.countDown()

        assertEquals("listes lues à la fois", 2, enMemeTemps)
        attendre("toutes les listes lues") { cheminsDemandes().count { it == "/ecoute.pls" } == STATIONS_EN_FILE }
    }

    @Test
    fun `les listes d'une demande remplacee ne prennent pas leur tour`() {
        // D18 : six stations posées, deux listes en lecture, quatre qui
        // attendent leur tour. La demande d'un autre contrôleur les remplace
        // (celle du même attendrait que Media3 les résolve) : celles qui
        // attendaient ne se lisent plus. Les listes se lisent dans l'ordre où
        // elles sont demandées : celle d'une troisième demande ne passerait
        // qu'après elles.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        val controleur = lectureConnectee()
        val retenue = CountDownLatch(1).also { listeRetenue = it }
        navigateur.setMediaItems(List(STATIONS_EN_FILE) { MediaItem.Builder().setMediaId("radio:5").build() })
        attendre("deux listes en lecture") { cheminsDemandes().count { it == "/ecoute.pls" } == 2 }

        controleur.playRadio(RadioStation("3", "Nova", "${adresse()}/radio/3", artworkUri = null))
        attendre("la station de la seconde demande") { idsDe(temoin()) == listOf("radio:3") }
        retenue.countDown()
        controleur.playRadio(RadioStation("6", "Autre liste", "${adresse()}/autre.pls", artworkUri = null))
        attendre("la station de la troisième demande") { idsDe(temoin()) == listOf("radio:6") }

        assertEquals("listes lues pour la demande remplacée", 2, cheminsDemandes().count { it == "/ecoute.pls" })
    }

    @Test
    fun `un ajout d'un autre controleur remplace une pose dont les listes attendent`() {
        // D18 : un ajout est une demande. Six stations posées, deux listes en
        // lecture ; un autre contrôleur ajoute une station : les quatre qui
        // attendaient ne prennent pas leur tour devant la sienne.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        val retenue = CountDownLatch(1).also { listeRetenue = it }
        navigateur.setMediaItems(List(STATIONS_EN_FILE) { MediaItem.Builder().setMediaId("radio:5").build() })
        attendre("deux listes en lecture") { cheminsDemandes().count { it == "/ecoute.pls" } == 2 }

        temoin().addMediaItem(
            MediaItem.Builder().setMediaId("radio:6").setUri("${adresse()}/autre.pls").build(),
        )
        ecouler()
        retenue.countDown()
        attendre("la station ajoutée") { idsDe(temoin()) == listOf("radio:6") }

        assertEquals("listes lues pour la pose remplacée", 2, cheminsDemandes().count { it == "/ecoute.pls" })
    }

    @Test
    fun `une demande qui en remplace une autre laisse passer la suivante de son controleur`() {
        // Annuler la station du navigateur fait passer aussitôt, pendant
        // l'annulation, la file qu'il avait envoyée ensuite. La demande de
        // l'application, arrivée après, l'emporte, et les listes de cette file
        // ne se lisent pas. Aucun signal ne dit qu'elles ne viendront pas : on
        // leur en laisse le temps.
        ouvrirLeCompte()
        val navigateur = navigateurConnecte()
        val controleur = lectureConnectee()
        val retenue = CountDownLatch(1).also { listeRetenue = it }
        navigateur.setMediaItem(MediaItem.Builder().setMediaId("radio:5").build())
        attendre("la liste en lecture") { "/ecoute.pls" in cheminsDemandes() }
        navigateur.setMediaItems(List(STATIONS_EN_FILE) { MediaItem.Builder().setMediaId("radio:5").build() })
        ecouler()

        controleur.playRadio(RadioStation("3", "Nova", "${adresse()}/radio/3", artworkUri = null))
        attendre("la station de l'application") { idsDe(temoin()) == listOf("radio:3") }
        retenue.countDown()
        apresSesCommandes(navigateur)
        // Une absence n'a pas de signal de fin : on laisse le temps aux
        // listes de la file annulée de se lire, si elles le devaient.
        repeat(ECOULEMENTS) {
            ecouler()
            Thread.sleep(PAUSE_MS)
        }

        assertEquals(listOf("radio:3"), idsDe(temoin()))
        // La liste de la station, et au plus une de la file, partie avant
        // son annulation.
        assertTrue("listes lues : ${cheminsDemandes()}", cheminsDemandes().count { it == "/ecoute.pls" } <= 2)
    }

    /**
     * Attend que la session ait traité les commandes que [controleur] a
     * envoyées avant : elle les exécute dans l'ordre, chacune une fois la
     * précédente résolue, acceptée ou non. Le témoin est `playWhenReady`,
     * basculé : la commande est permise pour une station comme pour une
     * piste, la répétition ne l'est pas pour une station (D10).
     */
    private fun apresSesCommandes(controleur: MediaController) {
        val voulu = !temoin().playWhenReady
        controleur.playWhenReady = voulu
        attendre("les commandes d'avant traitées") { temoin().playWhenReady == voulu }
    }

    // --- La voix (R13 à R15) ---

    @Test
    fun `une station demandee de la voix se joue seule`() {
        ouvrirLeCompte()
        val voiture = navigateurConnecte()

        voiture.setMediaItem(VoiceRequest("fip", VoiceFocus.Radio).toSearchItem())

        attendre("la station dans la file") { idsDe(temoin()) == listOf("radio:2") }
    }

    @Test
    fun `une station mal entendue d'une lettre se joue sans que la phrase dise radio`() {
        // R14 : la phrase relevée au micro du Desktop Head Unit, le 25/12. Elle
        // nomme une station, et arrive pourtant sans focus radio.
        ouvrirLeCompte()
        reponseDesStations = {
            MockResponse().setBody(
                """[{"id":"9","name":"RTS La Première","stream_url":"${adresse()}/radio/9","artwork_hash":null}]""",
            )
        }
        val voiture = navigateurConnecte()

        voiture.setMediaItem(VoiceRequest("RTL La Première").toSearchItem())

        attendre("la station dans la file") { idsDe(temoin()) == listOf("radio:9") }
    }

    @Test
    fun `un artiste et un titre dans la meme phrase jouent le morceau avec un compte ouvert`() {
        // R17 : aucune station ne porte cette phrase.
        ouvrirLeCompte()
        val voiture = navigateurConnecte()

        voiture.setMediaItem(VoiceRequest(MORCEAU_ET_ARTISTE).toSearchItem())

        attendre("le morceau dans la file") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
    }

    @Test
    fun `un artiste et un titre dans la meme phrase attendent les stations`() {
        // R14 : la station qui porte exactement la phrase passe devant R17. Une
        // phrase partagée sans attendre la réponse jouerait le morceau.
        ouvrirLeCompte()
        reponseDesStations = {
            MockResponse().setBody(
                """[{"id":"9","name":"$MORCEAU_ET_ARTISTE","stream_url":"${adresse()}/radio/9","artwork_hash":null}]""",
            )
        }
        val voiture = navigateurConnecte()

        voiture.setMediaItem(VoiceRequest(MORCEAU_ET_ARTISTE).toSearchItem())

        attendre("la station dans la file") { idsDe(temoin()) == listOf("radio:9") }
    }

    @Test
    fun `une file posee pendant que la phrase attend les stations l'emporte`() {
        // R15 : la phrase de la voiture attend le serveur ; le téléphone joue
        // un morceau entre-temps. La phrase résolue ne le remplace pas.
        ouvrirLeCompte()
        val retenue = CountDownLatch(1)
        reponseDesStations = {
            retenue.await(TIMEOUT_S, TimeUnit.SECONDS)
            MockResponse().setBody(stationsJson())
        }
        val voiture = navigateurConnecte()
        val telephone = temoin()

        voiture.setMediaItem(VoiceRequest("fip", VoiceFocus.Radio).toSearchItem())
        attendre("la phrase partie chercher les stations") { lecturesDesStations() == 1 }
        telephone.setMediaItem(song(1L).toMediaItem())
        attendre("le morceau dans la file") { idsDe(temoin()) == listOf(MORCEAU.toMediaItem().mediaId) }
        retenue.countDown()
        apresSesCommandes(voiture)

        assertEquals(listOf(MORCEAU.toMediaItem().mediaId), idsDe(temoin()))
    }

    // --- Le harnais ---

    /** Le service tel qu'Android le crée, une fois ; puis un navigateur qui s'y lie. */
    private fun navigateurConnecte(recues: MutableList<Annonce> = mutableListOf()): MediaBrowser {
        val composant = demarrerLeService()
        val ecouteur = object : MediaBrowser.Listener {
            override fun onChildrenChanged(
                browser: MediaBrowser,
                parentId: String,
                itemCount: Int,
                params: MediaLibraryService.LibraryParams?,
            ) {
                recues += Annonce(parentId, itemCount)
            }
        }
        return MediaBrowser.Builder(app, SessionToken(app, composant))
            .setListener(ecouteur)
            .buildAsync()
            .attendu("la liaison du navigateur")
            .also { connectes += it }
    }

    /** Un contrôleur de plus, qui lit l'état de la session elle-même. */
    private fun temoin(): MediaController =
        MediaController.Builder(app, SessionToken(app, demarrerLeService()))
            .buildAsync()
            .attendu("la liaison du témoin")
            .also { connectes += it }

    /** Le contrôleur de l'application, lié au service. */
    private fun lectureConnectee(): Media3PlaybackController {
        demarrerLeService()
        return Media3PlaybackController(app).also {
            lecture = it
            it.connect()
            attendre("la liaison de l'application") { it.state.value.isConnected }
        }
    }

    private fun demarrerLeService(): ComponentName {
        val composant = ComponentName(app, PlaybackService::class.java)
        if (service != null) return composant
        val demarre = Robolectric.buildService(PlaybackService::class.java).create()
        service = demarre
        // Robolectric ne démarre pas de vrai service sur `bindService` : on lui
        // donne le `Binder` que le service rend lui-même, pour les deux actions.
        listOf(MediaLibraryService.SERVICE_INTERFACE, MediaSessionService.SERVICE_INTERFACE).forEach { action ->
            val intent = Intent(action).setComponent(composant)
            shadowOf(
                app,
            ).setComponentNameAndServiceForBindServiceForIntent(intent, composant, demarre.get().onBind(intent))
        }
        return composant
    }

    /**
     * Attend que la racine montre la section : le service a lu le compte, et
     * l'annonce de son ouverture ne peut plus passer pour celle d'un changement.
     */
    private fun attendreLaSection(navigateur: MediaBrowser) {
        attendre("la section à la racine") { "Radios" in titresDesEnfants(navigateur, BrowseTree.ROOT_ID) }
    }

    /** S'abonne à [parentId] et attend l'état initial, qui ne doit pas passer pour un changement. */
    private fun MediaBrowser.abonneA(parentId: String, recues: MutableList<Annonce>) {
        subscribe(parentId, null).attendu("l'abonnement à $parentId")
        attendre("l'état initial de $parentId") { recues.any { it.parentId == parentId } }
        recues.clear()
    }

    private fun enfants(navigateur: MediaBrowser, parentId: String, page: Int = 0, taille: Int = TAILLE_DE_PAGE) =
        navigateur.getChildren(parentId, page, taille, null).attendu("les enfants de $parentId").value.orEmpty()

    private fun titresDesEnfants(navigateur: MediaBrowser, parentId: String) =
        enfants(navigateur, parentId).map { it.mediaMetadata.title.toString() }

    private fun idsDe(controleur: MediaController): List<String> =
        (0 until controleur.mediaItemCount).map { controleur.getMediaItemAt(it).mediaId }

    /** Attend un futur en écoulant les messages : un `get()` bloquant figerait la boucle principale. */
    private fun <T> ListenableFuture<T>.attendu(quoi: String): T {
        attendre(quoi) { isDone }
        return get()
    }

    private fun attendre(quoi: String, condition: () -> Boolean) {
        val echeance = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_S)
        while (true) {
            ecouler()
            if (condition()) return
            if (System.nanoTime() >= echeance) break
            Thread.sleep(PAUSE_MS)
        }
        fail("Délai dépassé en attendant : $quoi")
    }

    /** Écoule les messages de toutes les boucles encore vivantes, ExoPlayer compris. */
    private fun ecouler() {
        ShadowLooper.getAllLoopers()
            .filter { it.thread.isAlive }
            .forEach { boucle -> val _ = runCatching { shadowOf(boucle).idle() } }
    }

    /** Ce qu'un navigateur apprend d'un nœud qui a changé, compte compris. */
    private data class Annonce(val parentId: String, val itemCount: Int)

    private companion object {
        val MORCEAU = song(1L, "Morceau")

        /** Ce que R17 partage entre [MORCEAU] et son artiste. */
        const val MORCEAU_ET_ARTISTE = "Morceau de Artiste 1"

        /** L'identifiant, le nom et le chemin du flux, dans l'ordre du serveur. */
        val STATIONS = listOf(
            Triple("2", "FIP", "/radio/2"),
            Triple("3", "Nova", "/radio/3"),
            Triple("5", "Ma Liste", "/ecoute.pls"),
        )

        const val TAILLE_DE_PAGE = 50
        const val STATIONS_EN_FILE = 6
        const val HTTP_NOT_FOUND = 404
        const val HTTP_PANNE = 500
        const val DUREE_S = 60
        const val TAILLE_DES_MORCEAUX = 4_096
        const val TIMEOUT_S = 15L
        const val PAUSE_MS = 5L

        /** Une demi-seconde d'écoulement, pour laisser la session répondre. */
        const val ECOULEMENTS = 100

        /** Voir `PlaybackServiceEcoutesTest.CONNEXION`. */
        val CONNEXION = """
            {
              "access_token": "wfa_alice",
              "refresh_token": "wfr_rafraichir",
              "token_type": "Bearer",
              "expires_in": 900,
              "user": {"id": "10cafbdc-282f-4783-98c1-7a4139c269d6", "username": "alice", "role": "user"},
              "device_id": "da5adeb0-2eb7-4904-94fd-97c1e5534be2"
            }
        """.trimIndent()
    }
}
