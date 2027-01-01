package app.waveflow.horsligne

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Tient l'application en vie pendant qu'elle télécharge (HO20 de
 * `docs/hors-ligne.md`). [ArrierePlan] décide de tout ; ce service ne porte que
 * le premier plan.
 *
 * Ce n'est pas le `DownloadService` de Media3 : lui appelle `startForeground`
 * depuis un message à lui, où le refus d'Android ferait tomber l'application ;
 * il attend le réseau au premier plan depuis Android 12 ; et il s'arrête dès que
 * `DownloadManager` n'a plus rien, soit entre deux pistes dont on lit les fiches.
 *
 * Tué, il ne revient pas seul (`START_NOT_STICKY`) : le travail de fond déjà
 * prévu prend la suite, avec les causes relues.
 */
class ServiceDeTelechargement : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        arrierePlan?.servir(this) ?: stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        arrierePlan?.tempsEpuise(this) ?: stopSelf()
    }

    override fun onDestroy() {
        arrierePlan?.serviceParti()
        super.onDestroy()
    }
}

/** « Mettre en pause » sur la notification (HO19). Vit le temps d'écrire la pause. */
class RecepteurDePause : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val arrierePlan = context.arrierePlan ?: return
        val suite = goAsync()
        arrierePlan.mettreEnPause { suite?.finish() }
    }
}
