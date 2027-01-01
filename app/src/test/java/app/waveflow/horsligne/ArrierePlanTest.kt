package app.waveflow.horsligne

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.ServerHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

/** L'application de ces essais : elle ne porte que l'arrière-plan. */
internal class ApplicationDEssai : Application(), PorteurDArrierePlan {
    override lateinit var arrierePlan: ArrierePlan
}

/**
 * Le service, le travail de fond et la notification, autour du vrai moteur (HO19
 * à HO21 de `docs/hors-ligne.md`). Robolectric ne lève pas un service tout seul :
 * [lever] joue le système, et un test qui ne l'appelle pas éprouve un service
 * qui n'arrive jamais.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ApplicationDEssai::class)
internal class ArrierePlanTest : BancHorsLigne() {

    private class FauxReveils : Reveils {
        val prevus: MutableList<Pair<Boolean, Boolean>> = CopyOnWriteArrayList()

        @Volatile
        var enPanne = false
        val refus = AtomicInteger()
        val oublis = AtomicInteger()

        override suspend fun prevoir(surMobiles: Boolean, aNeuf: Boolean): Boolean {
            if (enPanne) {
                refus.incrementAndGet()
                return false
            }
            prevus += surMobiles to aNeuf
            return true
        }

        /** Ce que fait WorkManager une fois le travail oublié, avant de répondre. */
        @Volatile
        var apresLOubli: suspend () -> Unit = {}

        override suspend fun oublier(): Boolean {
            if (enPanne) {
                refus.incrementAndGet()
                return false
            }
            oublis.incrementAndGet()
            apresLOubli()
            return true
        }
    }

    private val application = context as ApplicationDEssai
    private val ombre = shadowOf(application)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var liaisons = MutableStateFlow(EtatDeLiaison(Liaison.LIBRE, 1))
    private val inscriptions: Int get() = liaisons.subscriptionCount.value
    private var reveils = FauxReveils()

    /** La session est relue, et Android annonce le réseau. */
    private val relue = MutableStateFlow(true)
    private val annonce = MutableStateFlow(true)
    private lateinit var causes: DroitSelonLesCauses
    private lateinit var autour: CoroutineScope
    private val arrierePlan get() = application.arrierePlan
    private var ecran: ActivityController<Activity>? = null
    private var service: ServiceController<ServiceDeTelechargement>? = null

    /** Un processus neuf, avec ses fichiers d'avant. */
    private fun lancer(sur: Liaison = Liaison.LIBRE) {
        liaisons = MutableStateFlow(EtatDeLiaison(sur, 1))
        reveils = FauxReveils()
        causes = DroitSelonLesCauses { liaisons.value }
        demarrer(causes)
        autour = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        application.arrierePlan = ArrierePlan(
            context = context,
            moteur = moteur,
            droit = causes,
            reveils = reveils,
            relue = relue,
            liaisons = flow {
                val _ = annonce.first { it }
                emitAll(liaisons)
            },
            portee = autour,
            principal = Handler(Looper.getMainLooper()).asCoroutineDispatcher(),
        ).also { it.suivreLesEcrans(application) }
        val _ = autour.launch { arrierePlan.veiller() }
    }

    private fun tuer() {
        autour.cancel()
        arreter()
        service = null
        ecran = null
        ombre.clearStartedServices()
        do {
            val arrete = ombre.nextStoppedService
        } while (arrete != null)
    }

    @After
    fun arreterAutour() {
        if (::autour.isInitialized) autour.cancel()
    }

    private fun ouvrirLEcran() {
        val activite = ecran ?: Robolectric.buildActivity(Activity::class.java).create().also { ecran = it }
        activite.start()
    }

    private fun quitterLEcran() {
        ecran!!.stop()
    }

    /** Joue le système qui lève le service demandé ; [refus] est ce que lève alors `startForeground`. */
    private fun lever(refus: Exception? = null): ServiceDeTelechargement {
        attendre("la demande du service") { ombre.peekNextStartedService() != null }
        val demande = ombre.nextStartedService
        assertEquals(ServiceDeTelechargement::class.java.name, demande.component!!.className)
        val controle = Robolectric.buildService(ServiceDeTelechargement::class.java, demande).create()
        refus?.let { shadowOf(controle.get()).setThrowInStartForeground(it) }
        service = controle.startCommand(0, 1)
        return controle.get()
    }

    /** Attend que l'application arrête son service, et joue le système qui le retire. */
    private fun attendreLeServiceArrete() {
        attendre("l'arrêt du service") { ombre.nextStoppedService != null }
        val _ = service!!.destroy()
    }

    private fun travailler(): Deferred<Boolean> = autour.async { arrierePlan.travailler() }

    private fun finir(travail: Deferred<Boolean>): Boolean {
        attendre("la fin du travail") { travail.isCompleted }
        return runBlocking { travail.await() }
    }

    /** Un flux qui n'avance que goutte à goutte, jusqu'à [ouvrirLeRobinet]. */
    private fun fermerLeRobinet() {
        serveur.surLeFlux = { _, reponse -> reponse.throttleBody(20_000, 50, TimeUnit.MILLISECONDS) }
    }

    private fun ouvrirLeRobinet() {
        serveur.surLeFlux = { _, reponse -> reponse }
    }

    private fun attendreLeFlux(combien: Int = 1) =
        attendre("le flux $combien") { serveur.flux.size >= combien }

    private fun notification(): Notification? =
        shadowOf(notifications).getNotification(NotificationDesTelechargements.ID)

    private fun texte(notification: Notification?) =
        notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun enPause(id: String) = attendre("$id arrêtée") {
        piste(id).etatLu == EtatDePiste.EN_ATTENTE && !moteur.activite.value.enCours
    }

    @Test
    fun `tant que rien n'est garde, rien ne s'inscrit, ne part ni ne s'affiche`() {
        lancer()
        ouvrirLEcran()
        faire { moteur.reveillerEtAttendre() }

        assertEquals(0, inscriptions)
        assertNull(ombre.peekNextStartedService())
        assertTrue(reveils.prevus.isEmpty())
        assertTrue(notifications.notificationChannels.isEmpty())
        assertFalse(finir(travailler()))

        // La même application surveille dès le premier geste.
        serveur.poser("t1")
        garder("t1")
        attendre("le réseau suivi") { inscriptions == 1 }
        attendreGardees("t1")
    }

    @Test
    fun `le service se leve pour telecharger et redescend quand il ne reste rien`() {
        serveur.poser("t1", taille = 200_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        val leve = lever()

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, leve.foregroundServiceType)
        assertEquals(NotificationDesTelechargements.ID, shadowOf(leve).lastForegroundNotificationId)
        quitterLEcran()
        attendreGardees("t1")
        attendreLeServiceArrete()
        assertEquals(1, serveur.flux.size)
        attendre("la notification partie") { notification() == null }
    }

    @Test
    fun `le service descend quand le reseau permis manque, et reprend a l'octet atteint`() {
        val octets = serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreLeFlux()

        liaisons.value = EtatDeLiaison(Liaison.FACTUREE, 2)
        attendreLeServiceArrete()
        enPause("t1")
        val demandes = serveur.appels.size
        faire { moteur.reveillerEtAttendre() }
        assertEquals(demandes, serveur.appels.size)
        assertNull("pas de service pour attendre", ombre.peekNextStartedService())

        ouvrirLeRobinet()
        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 3)
        lever()
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `un reseau present mais muet ne tient pas le service debout`() {
        serveur.poser("t1")
        http = ServerHttp().avecUnPlafondDe(300.milliseconds)
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) {
                MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            } else {
                null
            }
        }
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()

        attendreLeServiceArrete()

        assertEquals(RaisonDEchec.SERVEUR_INJOIGNABLE.name, piste("t1").cause)
        assertEquals(Suite(surMobiles = false), moteur.activite.value.suite)
    }

    @Test
    fun `le quota epuise au lever ne fait pas tomber l'application`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        val refuse = lever(ForegroundServiceStartNotAllowedException("Time limit already exhausted"))

        assertTrue(shadowOf(refuse).isStoppedBySelf)
        val _ = service!!.destroy()
        // L'écran tient encore l'application : la piste continue, sans insister.
        attendreLeFlux()
        faire { moteur.reveillerEtAttendre() }
        assertNull(ombre.peekNextStartedService())
        assertEquals(EtatDePiste.EN_COURS, piste("t1").etatLu)

        // Sans écran ni service, elle s'arrête, et un travail prend la suite.
        quitterLEcran()
        enPause("t1")
        attendre("un travail à neuf") { reveils.prevus.lastOrNull() == (false to true) }

        // Rouvrir l'application redonne sa chance au service.
        ouvrirLEcran()
        lever()
    }

    @Test
    fun `le temps epuise suspend, prevoit la suite, et le travail reprend a l'octet atteint`() {
        val octets = serveur.poser("t1", taille = 6_500_000)
        // Le premier morceau de Media3 (5 Mo) se range, la suite traîne.
        serveur.surLeFlux = { demande, reponse ->
            if (demande.debut == 0L) reponse.throttleBody(5_300_000, 60, TimeUnit.SECONDS) else reponse
        }
        lancer()
        ouvrirLEcran()
        garder("t1")
        val leve = lever()
        attendre("le premier morceau") { (moteur.cache?.cacheSpace ?: 0) >= 5_000_000 }
        quitterLEcran()

        leve.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        assertFalse("le service ne tient plus rien", Tenant.SERVICE in causes.tenants.value)
        assertTrue(shadowOf(leve).isForegroundStopped)
        assertTrue(shadowOf(leve).isStoppedBySelf)
        val _ = service!!.destroy()
        enPause("t1")
        attendre("un travail à neuf") { reveils.prevus.lastOrNull() == (false to true) }

        assertFalse("rien ne reste", finir(travailler()))
        verifierLaCopie("t1", octets)
        assertTrue("reprise à ${serveur.flux.last().debut}", serveur.flux.last().debut >= 5_000_000)
        assertNull("jamais un service depuis l'arrière-plan", ombre.peekNextStartedService())
    }

    @Test
    fun `le travail laisse la main au service deja debout`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreLeFlux()

        assertTrue("à reprendre plus tard", finir(travailler()))
        assertFalse(Tenant.TRAVAIL in causes.tenants.value)

        quitterLEcran()
        attendreGardees("t1")
        assertEquals("un seul transfert", 1, serveur.flux.size)
    }

    @Test
    fun `le service qui se leve pendant le travail prend sa suite sans couper le transfert`() {
        serveur.poser("t1", taille = 400_000)
        lancer()
        garder("t1")
        fermerLeRobinet()
        val travail = travailler()
        attendreLeFlux()
        ouvrirLEcran()
        lever()

        assertTrue(finir(travail))
        quitterLEcran()
        attendreGardees("t1")
        assertEquals(1, serveur.flux.size)
    }

    @Test
    fun `un travail coupe par le systeme arrete le transfert`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        garder("t1")
        val travail = travailler()
        attendreLeFlux()
        attendre("la notification du travail") { notification() != null }
        assertTrue("elle s'efface seule", notification()!!.timeoutAfter > 0)

        travail.cancel()

        enPause("t1")
        attendre("la notification partie") { notification() == null }
        assertEquals(emptySet<Tenant>(), causes.tenants.value)
    }

    @Test
    fun `un processus relance par un travail sur un reseau facture ne telecharge rien`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreLeFlux()
        tuer()
        val demandes = serveur.appels.size

        lancer(sur = Liaison.FACTUREE)
        assertTrue("à reprendre en Wi-Fi", finir(travailler()))

        assertEquals(demandes, serveur.appels.size)
        attendre("un travail en Wi-Fi") { reveils.prevus.isNotEmpty() }
        assertTrue(reveils.prevus.none { (surMobiles, _) -> surMobiles })
    }

    @Test
    fun `un processus relance par un travail attend la session, et lit le reseau sans attendre son annonce`() {
        serveur.poser("t1")
        lancer(sur = Liaison.ABSENTE)
        garder("t1")
        faire { moteur.reveillerEtAttendre() }
        tuer()

        faire { session.disconnect() }
        relue.value = false
        annonce.value = false
        lancer()
        val travail = travailler()
        laisserPasser()
        faire { session.connect(serveur.adresse, "alice", "secret") }
        relue.value = true

        assertFalse("tout est fait", finir(travail))
        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
    }

    @Test
    fun `un travail ne donne qu'un essai a une piste en echec, meme ecran ouvert`() {
        serveur.poser("t1")
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) MockResponse().setResponseCode(404) else null
        }
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreEnPanne("t1", RaisonDEchec.INTROUVABLE, essais = 1)
        attendreLeServiceArrete()

        assertTrue(finir(travailler()))

        attendreEnPanne("t1", RaisonDEchec.INTROUVABLE, essais = 2)
        laisserPasser()
        assertEquals(2, piste("t1").essais)
    }

    @Test
    fun `un travail qui trouve le service debout ne redonne pas d'essai a ce qui a echoue`() {
        serveur.poser("t1")
        serveur.poser("t2", taille = 400_000)
        fermerLeRobinet()
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/t1/stream-ticket")) MockResponse().setResponseCode(404) else null
        }
        lancer()
        ouvrirLEcran()
        garder("t1", "t2")
        lever()
        attendreEnPanne("t1", RaisonDEchec.INTROUVABLE, essais = 1)
        attendreLeFlux()

        assertTrue(finir(travailler()))

        attendreGardees("t2")
        assertEquals(1, piste("t1").essais)
    }

    @Test
    fun `un autre reseau permis retente ce qui avait arrete la file`() {
        serveur.poser("t1")
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) MockResponse().setResponseCode(503) else null
        }
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreLeServiceArrete()
        attendreEnPanne("t1", RaisonDEchec.SERVEUR_INJOIGNABLE)
        serveur.avant = { null }

        // D'un Wi-Fi à l'autre : aucune cause ne change, mais ce serveur-ci répond.
        liaisons.value = EtatDeLiaison(Liaison.LIBRE, 2)

        attendreGardees("t1")
    }

    @Test
    fun `un travail que WorkManager refuse se redemande, et s'oublie quand il ne reste rien`() {
        serveur.poser("t1")
        lancer(sur = Liaison.ABSENTE)
        reveils.enPanne = true
        garder("t1")
        attendre("un refus") { reveils.refus.get() > 0 }

        reveils.enPanne = false
        attendre("le travail prévu") {
            shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS)
            reveils.prevus.isNotEmpty()
        }
        assertEquals(0, reveils.oublis.get())

        retirer()
        attendre("le travail oublié") { reveils.oublis.get() == 1 }
    }

    @Test
    fun `un oubli que WorkManager refuse se redemande`() {
        serveur.poser("t1")
        lancer(sur = Liaison.ABSENTE)
        garder("t1")
        attendre("le travail prévu") { reveils.prevus.isNotEmpty() }

        reveils.enPanne = true
        retirer()
        attendre("un refus") { reveils.refus.get() > 0 }
        reveils.enPanne = false

        attendre("le travail oublié") {
            shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS)
            reveils.oublis.get() == 1
        }
    }

    @Test
    fun `une suite revenue pendant l'oubli prevoit un nouveau travail`() {
        serveur.poser("t1")
        lancer(sur = Liaison.ABSENTE)
        garder("t1")
        attendre("le travail prévu") { reveils.prevus.isNotEmpty() }
        // Oublié pour de bon, mais la réponse n'arrive jamais.
        reveils.apresLOubli = { awaitCancellation() }
        faire { moteur.mettreEnPause(true) }
        attendre("l'oubli") { reveils.oublis.get() == 1 }
        val prevus = reveils.prevus.size

        faire { moteur.mettreEnPause(false) }

        attendre("un nouveau travail") { reveils.prevus.size > prevus }
    }

    @Test
    fun `un accord sur les donnees mobiles change le reseau qu'attend le travail`() {
        serveur.poser("t1")
        lancer(sur = Liaison.ABSENTE)
        garder("t1")
        attendre("un travail en Wi-Fi") { reveils.prevus.lastOrNull()?.first == false }

        faire { moteur.continuerSurMobiles(compte) }

        attendre("un travail sur tout réseau") { reveils.prevus.last().first }
    }

    @Test
    fun `sans permission de notifier, rien ne change`() {
        ombre.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(false)
        serveur.poser("t1", taille = 200_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        lever()
        attendreGardees("t1")
        attendreLeServiceArrete()
    }

    @Test
    fun `la notification dit ou on en est, sans nommer le serveur ni le compte`() {
        serveur.poser("t1", taille = 1_000)
        serveur.poser("t2", taille = 400_000)
        lancer()
        serveur.surLeFlux = { demande, reponse ->
            if (demande.piste == "t2") reponse.throttleBody(20_000, 50, TimeUnit.MILLISECONDS) else reponse
        }
        ouvrirLEcran()
        garder("t1", "t2")
        lever()
        attendre("2 sur 2") {
            // La notification se relit chaque seconde d'une horloge simulée.
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            texte(notification())?.startsWith("2 sur 2 · ") == true
        }

        val montree = notification()!!
        assertEquals("Mettre en pause", montree.actions.single().title)
        val tout = "${montree.extras} ${montree.channelId}"
        assertTrue(tout, "2 sur 2" in tout)
        listOf("alice", "localhost", "127.0.0.1", serveur.adresse, "Titre").forEach { secret ->
            assertFalse("$secret dans $tout", secret in tout)
        }
    }

    @Test
    fun `mettre en pause depuis la notification arrete tout, et le service`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        val leve = lever()
        attendreLeFlux()
        val geste = shadowOf(shadowOf(leve).lastForegroundNotification.actions.single().actionIntent)
        assertTrue(geste.isImmutable)

        RecepteurDePause().onReceive(context, geste.savedIntent)

        attendreLeServiceArrete()
        enPause("t1")
        assertEquals(setOf(CauseDAttente.PAUSE), moteur.activite.value.causes)
        assertNull("une pause ne se réveille pas seule", moteur.activite.value.suite)
        assertNotNull(moteur.commandes)
    }

    @Test
    fun `une rotation ne quitte pas l'ecran`() {
        serveur.poser("t1", taille = 400_000)
        fermerLeRobinet()
        lancer()
        ouvrirLEcran()
        garder("t1")
        attendreLeFlux()

        ecran!!.recreate()

        assertTrue(Tenant.ECRAN in causes.tenants.value)
        attendreGardees("t1")
        assertEquals(1, serveur.flux.size)
    }
}
