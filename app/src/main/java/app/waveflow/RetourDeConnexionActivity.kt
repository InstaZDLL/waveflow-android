package app.waveflow

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Reçoit le retour du navigateur, `app.waveflow:/connexion?…`
 * (`docs/connexion-navigateur.md`, D1).
 *
 * N'importe quelle application peut la lancer. Elle remet donc l'adresse à
 * [app.waveflow.data.remote.ConnexionParNavigateur], qui seul juge, et ne
 * ramène l'application devant que s'il y reconnaît la demande en attente : un
 * retour forgé fermerait sinon l'onglet où l'on s'authentifie. L'adresse ne se
 * journalise pas, et ne va pas plus loin (E2).
 *
 * Elle n'a pas d'interface, ni d'animation à attendre : son thème est
 * transparent, et elle se termine dès le verdict.
 */
class RetourDeConnexionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val adresse = intent?.dataString
        val connexion = (application as WaveFlowApp).container.connexionParNavigateur
        lifecycleScope.launch {
            if (connexion.recevoir(adresse)) startActivity(versLeServeur(this@RetourDeConnexionActivity))
            finishAndRemoveTask()
        }
    }
}

/**
 * Mène à la vue Serveur (D6). Une autre application qui l'enverrait
 * n'obtiendrait rien de plus que l'ouverture de cette vue.
 */
internal const val ACTION_VERS_LE_SERVEUR = "app.waveflow.action.VERS_LE_SERVEUR"

/**
 * Ramène [MainActivity] devant en fermant ce qui la recouvre dans sa tâche :
 * l'onglet du navigateur. L'intention ne porte ni l'adresse, ni le code (D1).
 */
internal fun versLeServeur(context: Context): Intent = Intent(context, MainActivity::class.java)
    .setAction(ACTION_VERS_LE_SERVEUR)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** Vrai si [intent] demande la vue Serveur, et ne vient pas des applications récentes, qui le redonnent. */
internal fun demandeLeServeur(intent: Intent?): Boolean = intent?.action == ACTION_VERS_LE_SERVEUR &&
    intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
