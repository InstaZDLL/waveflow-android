package app.waveflow.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.data.local.EtatDePiste
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Où en est une copie gardée sur le téléphone (HO38 de `docs/hors-ligne.md`) :
 * une forme par état, et son nom pour le lecteur d'écran. Jamais l'accent, ni
 * la couleur seule.
 */
@Composable
internal fun MarqueHorsLigne(etat: EtatDePiste, modifier: Modifier = Modifier) {
    Icon(
        etat.icone,
        contentDescription = stringResource(etat.libelle),
        tint = WaveFlowTheme.colors.ink2,
        modifier = modifier.size(16.dp),
    )
}

internal val EtatDePiste.icone: ImageVector
    get() = when (this) {
        EtatDePiste.EN_ATTENTE -> Icons.Rounded.Schedule
        EtatDePiste.EN_COURS -> Icons.Rounded.Downloading
        EtatDePiste.GARDEE -> Icons.Rounded.DownloadDone
        EtatDePiste.ECHEC -> Icons.Rounded.ErrorOutline
    }

@get:StringRes
internal val EtatDePiste.libelle: Int
    get() = when (this) {
        EtatDePiste.EN_ATTENTE -> R.string.hl_etat_attente
        EtatDePiste.EN_COURS -> R.string.hl_etat_en_cours
        EtatDePiste.GARDEE -> R.string.hl_etat_garde
        EtatDePiste.ECHEC -> R.string.hl_etat_echec
    }
