package app.waveflow.ui.server

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

/**
 * Ouvre [page] dans un onglet du navigateur par défaut, par-dessus
 * l'application (`docs/connexion-navigateur.md`, B1 et B2).
 *
 * Le navigateur est nommé quand il sait le faire : sans nom, une autre
 * application qui ouvre les liens de ce serveur pourrait prendre sa place. S'il
 * ne sait pas, la même intention part sans nom : Android la donne d'ordinaire au
 * navigateur, mais une application autorisée à ouvrir ces liens peut la prendre.
 *
 * @param context celui de l'activité : l'onglet vit dans sa tâche, et le retour
 *   le ferme.
 * @return faux si rien ne s'est ouvert.
 */
internal fun ouvrirDansLeNavigateur(context: Context, page: String): Boolean {
    val navigateur = CustomTabsClient.getPackageName(context, null)
    return setOf(navigateur, null).any { ouvrirAvec(context, page, it) }
}

private fun ouvrirAvec(context: Context, page: String, navigateur: String?): Boolean {
    val onglet = CustomTabsIntent.Builder()
        .setShowTitle(true)
        // Partagée, l'adresse de la page emporterait le secret de la demande.
        .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        .build()
    onglet.intent.setPackage(navigateur)
    return try {
        onglet.launchUrl(context, page.toUri())
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        // Un navigateur qui n'exporte pas l'activité qu'il annonce.
        false
    }
}
