package app.waveflow.horsligne

import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.util.Log
import androidx.core.app.ServiceCompat
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/** Une application qui télécharge en arrière-plan : c'est par elle que le système retrouve [arrierePlan]. */
interface PorteurDArrierePlan {
    val arrierePlan: ArrierePlan
}

internal val Context.arrierePlan: ArrierePlan?
    get() = (applicationContext as? PorteurDArrierePlan)?.arrierePlan

/** Ce qui relancera l'application pour finir les téléchargements, même processus mort (HO21). */
interface Reveils {
    /**
     * Prévoit de quoi appeler [ArrierePlan.travailler] dès qu'un réseau permis
     * est là. Revient une fois la demande enregistrée.
     *
     * @param surMobiles un réseau facturé suffit.
     * @param aNeuf oublie l'attente que les essais précédents ont allongée.
     * @return faux si rien n'est prévu : c'est à redemander.
     */
    suspend fun prevoir(surMobiles: Boolean, aNeuf: Boolean): Boolean

    /**
     * Il ne reste rien : inutile de relancer l'application pour l'apprendre.
     *
     * @return faux si le travail est peut-être encore prévu : c'est à redemander.
     */
    suspend fun oublier(): Boolean
}

/**
 * Le seul objet qui suspend et reprend les téléchargements quand l'application
 * s'en va, revient, ou n'a plus le temps (HO20 et HO21 de `docs/hors-ligne.md`).
 *
 * Il ne commande pas le moteur : il dit à [droit] le réseau, et ce qui tient
 * l'application en vie, puis déduit de [MoteurHorsLigne.activite] s'il faut un
 * service, une notification, ou un travail de fond pour la suite.
 *
 * - L'application visible, [ServiceDeTelechargement] se lève dès que quelque
 *   chose arrive, et redescend dès que plus rien n'arrive, y compris quand c'est
 *   le réseau permis qui manque.
 * - Ce qui reste à faire attend un travail de fond, [travailler], qui télécharge
 *   lui-même : Android refuse de lever un service depuis l'arrière-plan.
 * - Plus rien pour tenir l'application, plus rien ne part ([CauseDAttente.TEMPS]).
 *
 * Tout son état se lit et s'écrit sur [principal].
 *
 * @param relue vrai une fois la session relue au démarrage.
 * @param liaisons voir `liaisonsPourTelecharger`.
 */
@Suppress("LongParameterList") // Ses collaborateurs, que les tests remplacent un à un.
class ArrierePlan(
    context: Context,
    private val moteur: MoteurHorsLigne,
    private val droit: DroitSelonLesCauses,
    private val reveils: Reveils,
    private val relue: Flow<Boolean>,
    private val liaisons: Flow<EtatDeLiaison>,
    private val portee: CoroutineScope,
    private val principal: CoroutineDispatcher = Dispatchers.Main,
) {
    private val context = context.applicationContext
    private val notification = NotificationDesTelechargements(this.context)
    private val service = MutableStateFlow(EtatDuService.ARRETE)

    private enum class EtatDuService {
        ARRETE,

        /** Demandé à Android, pas encore au premier plan. */
        DEMANDE,

        DEBOUT,

        /** Android n'en veut plus : on ne redemande pas avant la prochaine ouverture de l'application. */
        REFUSE,
    }

    /** Ce que le dernier travail prévu sait déjà ; `null` s'il n'y a rien à prévoir. */
    private var prevue: Suite? = null

    /** Une demande à [reveils] est partie sans qu'on en ait lu la réponse : [prevue] ne dit plus rien de sûr. */
    private var incertaine = false

    /** Ce qui téléchargeait s'est arrêté : le prochain travail ne doit pas hériter d'une longue attente. */
    private var aNeuf = false

    /** L'écran ou le service tenait l'application à la dernière annonce. */
    private var tenait = false

    /**
     * Suit l'application, le réseau et le moteur, pour la vie du processus.
     * N'inscrit rien et n'affiche rien tant que rien n'a jamais été gardé.
     */
    suspend fun veiller() {
        // Avant le fil principal : tant que rien n'est gardé, il n'en sait rien.
        moteur.attendreUneGarde()
        withContext(principal) {
            launch { suivreLeReseau() }
            launch { combine(moteur.activite, droit.tenants, service) { _, _, _ -> }.collect { ajusterLeService() } }
            launch {
                combine(moteur.activite.map { it.suite }, droit.tenants, ::Pair).distinctUntilChanged()
                    .collectLatest { (suite, tenants) -> prevoirLaSuite(suite, tenants) }
            }
            launch { montrer() }
        }
    }

    private suspend fun suivreLeReseau() = liaisons.collect { liaison ->
        droit.liaison.value = liaison
        // Le droit relu ne retente pas ce qui vient d'échouer ; un réseau
        // revenu, si (HO22).
        if (liaison.liaison != Liaison.ABSENTE) moteur.reveiller()
    }

    // L'écran

    /** Sait quand l'application est visible. À appeler avant que sa première activité ne démarre. */
    fun suivreLesEcrans(application: Application) = application.registerActivityLifecycleCallbacks(Ecrans())

    private inner class Ecrans : Application.ActivityLifecycleCallbacks {
        private var visibles = 0

        override fun onActivityStarted(activity: Activity) {
            visibles++
            if (Tenant.ECRAN in droit.tenants.value) return
            droit.tenir(Tenant.ECRAN)
            // Android rend du temps à une application que l'on rouvre.
            if (service.value == EtatDuService.REFUSE) service.value = EtatDuService.ARRETE
            moteur.reveiller()
        }

        override fun onActivityStopped(activity: Activity) {
            visibles--
            // Une rotation recrée l'activité : l'application n'a pas quitté l'écran.
            if (visibles == 0 && !activity.isChangingConfigurations) droit.lacher(Tenant.ECRAN)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    // Le service

    private fun ajusterLeService() {
        val enCours = moteur.activite.value.enCours
        when (service.value) {
            EtatDuService.ARRETE -> if (enCours && Tenant.ECRAN in droit.tenants.value) lever()
            EtatDuService.DEBOUT -> if (!enCours) context.stopService(intention())
            EtatDuService.DEMANDE, EtatDuService.REFUSE -> Unit
        }
    }

    /**
     * Par `startService`, permis tant que l'application est visible.
     * `startForegroundService` promettrait un premier plan qu'Android peut
     * ensuite refuser, et ferait tomber l'application pour l'avoir manqué.
     */
    private fun lever() {
        service.value = EtatDuService.DEMANDE
        try {
            if (context.startService(intention()) == null) service.value = EtatDuService.REFUSE
        } catch (refus: IllegalStateException) {
            refuser(refus)
        } catch (refus: SecurityException) {
            refuser(refus)
        }
    }

    private fun refuser(refus: RuntimeException) {
        Log.w(TAG, "Service de téléchargement refusé", refus)
        service.value = EtatDuService.REFUSE
    }

    private fun intention() = Intent(context, ServiceDeTelechargement::class.java)

    /** [arrive] vient de démarrer : il passe au premier plan, ou s'arrête si Android refuse. */
    @Suppress("TooGenericExceptionCaught") // Quota, arrière-plan, type : une exception par version d'Android.
    internal fun servir(arrive: Service) {
        try {
            ServiceCompat.startForeground(
                arrive,
                NotificationDesTelechargements.ID,
                notification.batir(moteur.activite.value, ephemere = false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            service.value = EtatDuService.DEBOUT
            droit.tenir(Tenant.SERVICE)
        } catch (refus: RuntimeException) {
            refuser(refus)
            arrive.stopSelf()
        }
    }

    /**
     * Android ne laisse plus de temps au service, et fait tomber l'application
     * s'il reste (HO21). Ce qui arrivait s'arrête à l'octet atteint, et la suite
     * revient à un travail de fond.
     */
    internal fun tempsEpuise(epuise: Service) {
        service.value = EtatDuService.REFUSE
        droit.lacher(Tenant.SERVICE)
        ServiceCompat.stopForeground(epuise, ServiceCompat.STOP_FOREGROUND_REMOVE)
        epuise.stopSelf()
    }

    internal fun serviceParti() {
        droit.lacher(Tenant.SERVICE)
        if (service.value != EtatDuService.REFUSE) service.value = EtatDuService.ARRETE
    }

    // Le travail de fond

    /**
     * Prévoit un travail dès qu'il reste quelque chose, et non à l'arrêt
     * seulement : un processus tué n'a pas le temps d'en prévoir un.
     */
    private suspend fun prevoirLaSuite(suite: Suite?, tenants: Set<Tenant>) {
        val tient = (tenants - Tenant.TRAVAIL).isNotEmpty()
        if (tenait && !tient) aNeuf = true
        tenait = tient
        // Le travail en cours dira lui-même s'il faut recommencer.
        if (Tenant.TRAVAIL in tenants) return
        if (suite == null) {
            if (prevue != null || incertaine) demander { reveils.oublier() }
            prevue = null
            aNeuf = false
        } else if (suite != prevue || aNeuf || incertaine) {
            demander { reveils.prevoir(suite.surMobiles, aNeuf) }
            prevue = suite
            aNeuf = false
        }
    }

    /**
     * Redemande jusqu'à ce que ce soit fait. Une suite plus récente annule
     * l'attente, mais pas ce que WorkManager a déjà écrit : [incertaine] le
     * retient, et la suivante redemande au lieu de se croire prévue.
     */
    private suspend fun demander(demande: suspend () -> Boolean) {
        incertaine = true
        while (!withContext(Dispatchers.IO) { demande() }) delay(NOUVEL_ESSAI)
        incertaine = false
    }

    /**
     * Télécharge ce qui reste, le temps qu'Android en laisse. Annulé, il rend la
     * main et ce qui arrivait s'arrête.
     *
     * Le service debout fait déjà ce travail : Android compterait ici un temps
     * qui sert à l'autre.
     *
     * Un seul réveil par travail, et avant que lui ne fasse rien partir : un
     * second, tombé pendant un essai, compterait deux fois son échec (HO22).
     *
     * @return vrai s'il faudra recommencer plus tard.
     */
    suspend fun travailler(): Boolean {
        val _ = relue.first { it }
        if (Tenant.SERVICE in droit.tenants.value) return true
        // Le réseau qui a fait partir ce travail n'est peut-être pas encore annoncé.
        withContext(Dispatchers.IO) { droit.remesurer() }
        moteur.reveillerEtAttendre()
        if (moteur.activite.value.suite == null) return moteur.inaccessible
        droit.tenir(Tenant.TRAVAIL)
        try {
            moteur.faireLePoint()
            val _ = combine(moteur.activite, droit.tenants) { activite, tenants ->
                !activite.enCours || Tenant.SERVICE in tenants
            }.first { it }
        } finally {
            droit.lacher(Tenant.TRAVAIL)
        }
        return moteur.activite.value.suite != null || moteur.inaccessible
    }

    // La notification

    private suspend fun montrer() = combine(moteur.activite, droit.tenants) { activite, tenants ->
        when {
            !activite.enCours -> null
            Tenant.SERVICE in tenants -> Tenant.SERVICE
            Tenant.TRAVAIL in tenants -> Tenant.TRAVAIL
            else -> null
        }
    }.distinctUntilChanged().collectLatest { tenant ->
        if (tenant == null) {
            notification.retirer()
            return@collectLatest
        }
        while (true) {
            notification.octetsEnRoute = moteur.octetsEnRoute()
            notification.montrer(moteur.activite.value, ephemere = tenant == Tenant.TRAVAIL)
            delay(CADENCE)
        }
    }

    /** « Mettre en pause », depuis la notification ; [fait] s'appelle une fois la pause écrite. */
    internal fun mettreEnPause(fait: () -> Unit) {
        val _ = portee.launch {
            try {
                val _ = moteur.mettreEnPause(true)
            } finally {
                fait()
            }
        }
    }

    private companion object {
        const val TAG = "ArrierePlan"

        val CADENCE = 1.seconds

        /** Avant de redemander ce que WorkManager n'a pas pu enregistrer. */
        val NOUVEL_ESSAI = 30.seconds
    }
}
