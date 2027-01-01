package app.waveflow.ui.horsligne

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.horsligne.GesteGarde
import app.waveflow.playback.ReseauDuMoment

/** Une confirmation : ce qu'elle dit est relu à chaque image, jamais retenu à l'ouverture. */
@Composable
internal fun Confirmation(
    titre: String,
    textes: List<String>,
    action: String,
    onConfirmer: () -> Unit,
    onFermer: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onFermer,
        title = { Text(titre) },
        text = {
            // À police doublée sur un petit écran, le texte dépasse : il défile.
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) { textes.forEach { Text(it) } }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onFermer()
                    onConfirmer()
                },
            ) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onFermer) { Text(stringResource(R.string.hl_annuler)) } },
    )
}

/** « Retirer » un album ou une playlist : le nombre et la place, de cet instant (HO36). */
@Composable
internal fun ConfirmerLeRetrait(vue: VueHorsLigne, geste: GesteGarde, onConfirmer: () -> Unit, onFermer: () -> Unit) =
    Confirmation(
        titre = stringResource(R.string.hl_retirer_titre, geste.cible.titre.orEmpty()),
        textes = listOf(texteDuRetrait(vue.siOnRetire(geste))),
        action = stringResource(R.string.hl_retirer_action),
        onConfirmer = onConfirmer,
        onFermer = onFermer,
    )

/** HO15 : le volume, le réseau, et ce que l'accord couvre. */
@Composable
internal fun ConfirmerLAccord(accord: AccordADonner, onConfirmer: () -> Unit, onFermer: () -> Unit) {
    val titres = accord.titres
    Confirmation(
        titre = stringResource(
            if (accord.reseau == ReseauDuMoment.MOBILE) {
                R.string.hl_accord_titre_mobiles
            } else {
                R.string.hl_accord_titre_facture
            },
        ),
        textes = listOf(
            when {
                accord.octets != null ->
                    pluralStringResource(R.plurals.hl_accord_volume, titres, titres, taille(accord.octets))
                accord.calcul -> pluralStringResource(R.plurals.hl_accord_calcul, titres, titres)
                else -> pluralStringResource(R.plurals.hl_accord_inconnu, titres, titres)
            },
            stringResource(accord.reseau.detail),
            stringResource(R.string.hl_accord_portee),
        ),
        action = stringResource(R.string.hl_accord_action),
        onConfirmer = onConfirmer,
        onFermer = onFermer,
    )
}

/** HO17 : ce qu'on garde ne tient pas. */
@Composable
internal fun AvertirDuManque(avertissement: Avertissement, onConfirmer: () -> Unit, onFermer: () -> Unit) {
    val manque = avertissement.manque
    Confirmation(
        titre = stringResource(R.string.hl_manque_titre, avertissement.geste.titre.orEmpty()),
        textes = listOf(
            stringResource(
                if (manque.parLaLimite) R.string.hl_manque_limite else R.string.hl_manque_telephone,
                taille(manque.voulu),
                taille(manque.disponible),
            ),
        ),
        action = stringResource(R.string.hl_garder_quand_meme),
        onConfirmer = onConfirmer,
        onFermer = onFermer,
    )
}
