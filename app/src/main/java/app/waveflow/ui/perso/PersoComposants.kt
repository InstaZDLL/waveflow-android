package app.waveflow.ui.perso

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.NOTE_MAX
import app.waveflow.ui.components.SheetHeader
import app.waveflow.ui.components.WaveFlowSheet
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Le cœur d'une entité du serveur (D24) : plein et à l'accent quand elle est
 * en favori, au trait sinon. Le toucher pose ou retire le favori ; l'écriture
 * part en file, et le cœur change tout de suite (D16).
 *
 * @param teinte la couleur du cœur vide ; celle du cœur plein est l'accent.
 */
@Composable
fun BoutonFavori(
    favori: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    teinte: Color = WaveFlowTheme.colors.ink2,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = if (favori) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = if (favori) "Retirer des favoris" else "Ajouter aux favoris",
            tint = if (favori) WaveFlowTheme.colors.accent else teinte,
        )
    }
}

/**
 * La feuille « Noter… » : cinq étoiles (D25). Toucher une étoile pose sa
 * note et ferme la feuille ; toucher celle de la note en cours l'efface
 * ([noteApresToucher]).
 *
 * @param titre ce qui se note : le titre de la piste, de l'album, le nom de
 *   l'artiste.
 */
@Composable
fun FeuilleDeNote(
    titre: String,
    note: Int,
    onNoter: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    WaveFlowSheet(onDismissRequest = onDismiss, modifier = modifier) {
        // Défilante : sur une fenêtre basse en grande police, un long titre
        // pousserait les étoiles hors de la feuille.
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SheetHeader(
                title = "Noter",
                supporting = "$titre · ${libelleDeLaNote(note)}. Toucher la note en cours l'efface.",
            )
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { stateDescription = libelleDeLaNote(note) },
            ) {
                for (etoile in 1..NOTE_MAX) {
                    val allumee = etoile <= note
                    IconButton(
                        onClick = {
                            onNoter(noteApresToucher(note, etoile))
                            onDismiss()
                        },
                    ) {
                        Icon(
                            imageVector = if (allumee) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = if (etoile == note) {
                                "Effacer la note"
                            } else {
                                "Noter ${libelleDeLaNote(etoile)}"
                            },
                            tint = if (allumee) WaveFlowTheme.colors.accent else WaveFlowTheme.colors.ink3,
                        )
                    }
                }
            }
        }
    }
}
