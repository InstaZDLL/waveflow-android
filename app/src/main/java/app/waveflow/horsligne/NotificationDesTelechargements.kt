package app.waveflow.horsligne

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import app.waveflow.MainActivity
import app.waveflow.R
import kotlin.time.Duration.Companion.seconds

/**
 * Où en sont les téléchargements : « 3 sur 12 », le volume, « Mettre en pause »
 * (HO19 de `docs/hors-ligne.md`). Ne nomme ni piste, ni serveur, ni compte : elle
 * se lit sur un écran verrouillé.
 *
 * Android 13 et suivants ne la montrent qu'avec la permission de notifier ; sans
 * elle, rien d'autre ne change.
 */
internal class NotificationDesTelechargements(private val context: Context) {
    private val gestionnaire = context.getSystemService(NotificationManager::class.java)

    /** Les octets des pistes qui arrivent. */
    var octetsEnRoute = 0L

    private var derniere: Pair<String, Boolean>? = null
    private var derniereLeMs = 0L

    /** Affiche où on en est, si le texte a changé ou si l'ancien allait s'effacer. */
    fun montrer(activite: Activite, ephemere: Boolean) {
        val contenu = texte(activite) to ephemere
        val maintenant = SystemClock.elapsedRealtime()
        if (contenu == derniere && maintenant - derniereLeMs < RENOUVELLEMENT.inWholeMilliseconds) return
        gestionnaire.notify(ID, batir(activite, ephemere))
        derniere = contenu
        derniereLeMs = maintenant
    }

    fun retirer() {
        gestionnaire.cancel(ID)
        derniere = null
        octetsEnRoute = 0L
    }

    /**
     * @param ephemere Android l'efface s'il ne la voit plus se renouveler. Un
     *   service l'emporte avec lui ; un travail de fond tué la laisserait.
     */
    fun batir(activite: Activite, ephemere: Boolean): Notification {
        // Sans effet quand il existe déjà.
        gestionnaire.createNotificationChannel(
            NotificationChannel(CANAL, "Téléchargements", NotificationManager.IMPORTANCE_LOW),
        )
        val ouvrir = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, RecepteurDePause::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val total = activite.octetsTotal
        return NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_telechargement)
            .setContentTitle("Téléchargement de musique")
            .setContentText(texte(activite))
            .setProgress(PAS, if (total == null || total <= 0) 0 else pas(activite, total), total == null)
            .setContentIntent(ouvrir)
            .addAction(0, "Mettre en pause", pause)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .apply { if (ephemere) setTimeoutAfter(SURVIE.inWholeMilliseconds) }
            .build()
    }

    /** « 3 sur 12 · 340 Mo sur 1,2 Go » ; le total manque tant qu'une fiche manque. */
    private fun texte(activite: Activite): String {
        val recus = Formatter.formatShortFileSize(context, recus(activite))
        val volume = activite.octetsTotal?.let { "$recus sur ${Formatter.formatShortFileSize(context, it)}" } ?: recus
        // Toutes reçues, il reste une pochette ou des paroles.
        if (activite.total == 0) return "Pochettes et paroles"
        return "${(activite.finies + 1).coerceAtMost(activite.total)} sur ${activite.total} · $volume"
    }

    private fun recus(activite: Activite): Long =
        (activite.octetsFinis + octetsEnRoute).coerceAtMost(activite.octetsTotal ?: Long.MAX_VALUE)

    private fun pas(activite: Activite, total: Long): Int = (recus(activite) * PAS / total).toInt()

    companion object {
        /** Media3 prend 1001 pour la lecture. */
        const val ID = 2002

        const val CANAL = "telechargements"

        private const val PAS = 1_000
        private val RENOUVELLEMENT = 20.seconds
        private val SURVIE = 60.seconds
    }
}
