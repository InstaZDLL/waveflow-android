package app.waveflow.ui.playlists

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.SORTE_ALBUM
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.ui.perso.PersoDeLEntite

/**
 * Les actions des playlists du serveur sur une entité que montre un écran
 * (`docs/playlists-du-serveur.md`, PL15 et PL19) : une piste s'ajoute à une
 * playlist et se partage, un album se partage. Sous le compte que l'écran
 * montre, comme le reste de [PersoDeLEntite].
 */
fun PersoDeLEntite.avecLeServeur(
    entite: EntiteDuServeur,
    onAjouter: (compte: String, trackId: String) -> Unit,
    onPartager: (compte: String, EntiteDuServeur) -> Unit,
): PersoDeLEntite = when (entite.sorte) {
    SORTE_PISTE -> copy(
        onAjouterAUnePlaylist = { onAjouter(compte, entite.id) },
        onPartager = { onPartager(compte, entite) },
    )
    SORTE_ALBUM -> copy(onPartager = { onPartager(compte, entite) })
    else -> this
}

/**
 * Les avis des playlists du serveur, et les liens de partage : copiés dans
 * le presse-papiers, puis « Lien copié », sauf à partir d'Android 13, qui le
 * dit lui-même (PL21).
 */
@Composable
fun EffetsDuServeur(viewModel: PlaylistsDuServeurViewModel, snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.avis.collect { avis ->
            val choix = snackbarHostState.showSnackbar(
                message = avis.message,
                actionLabel = avis.reessayer?.let { "Réessayer" },
                duration = if (avis.reessayer != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (choix == SnackbarResult.ActionPerformed) avis.reessayer?.invoke()
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.liens.collect { lien ->
            val pressePapiers = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            pressePapiers?.setPrimaryClip(ClipData.newPlainText("Lien de partage", lien))
            if (pressePapiers == null) {
                snackbarHostState.showSnackbar(lien)
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                snackbarHostState.showSnackbar("Lien copié")
            }
        }
    }
}
