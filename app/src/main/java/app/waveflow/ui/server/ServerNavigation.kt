package app.waveflow.ui.server

import androidx.navigation.NavHostController
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.navigation.Routes
import app.waveflow.ui.navigation.leaveToLibraryTab
import app.waveflow.ui.navigation.selectLibraryTabRoot

/**
 * La ligne « Serveur » des réglages : où elle mène, selon la session.
 *
 * - Connectée, au compte.
 * - Fermée, à la racine de la vue Serveur, l'écran de connexion
 *   ([selectLibraryTabRoot]) : une page du serveur restée dans sa pile ne
 *   dirait que « Session fermée ».
 * - En relecture, juste après la mort du processus, à la vue là où on l'avait
 *   laissée ([leaveToLibraryTab]) : ses pages attendent la session au lieu
 *   d'être perdues, et des réglages ouverts au-dessus d'un album du serveur
 *   s'en vont seuls.
 */
fun NavHostController.openServerFromSettings(session: SessionStatus) {
    when (session) {
        SessionStatus.Connected -> navigate(Routes.SERVER_ACCOUNT)
        SessionStatus.Restoring -> leaveToLibraryTab(LibraryTab.Server)
        SessionStatus.Closed -> selectLibraryTabRoot(LibraryTab.Server)
    }
}
