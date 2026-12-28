package app.waveflow.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.ActiviteDuCatalogue
import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.OCTETS_PAR_MO
import app.waveflow.data.remote.PanneDuCatalogue
import app.waveflow.data.remote.enMoSuperieurs
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.theme.WaveFlowTheme
import java.text.NumberFormat
import java.util.Locale

/*
 * L'avis de la copie du catalogue, au-dessus des listes, et la confirmation
 * d'un relevé sur un réseau facturé (`docs/bibliotheque-unifiee.md`, U13 et U14).
 */

/** Ce que l'avis propose de faire. */
internal enum class ActionDeLAvis(val label: String) {
    RELEVER("Relever maintenant"),
    REESSAYER("Réessayer"),
}

/** L'avis au-dessus de la liste : pourquoi le serveur n'y est pas, ou pas en entier. */
internal data class Avis(val texte: String, val action: ActionDeLAvis? = null)

/**
 * L'avis que mérite [etat] ; `null` quand la copie est entière, et tant qu'on
 * ne sait rien.
 *
 * @param illisible la copie ne se lit pas sur ce téléphone.
 */
internal fun avisDe(etat: EtatDuCatalogue?, illisible: Boolean): Avis? {
    if (etat?.session == null) return null
    val lecture = etat.activite == ActiviteDuCatalogue.RELEVE ||
        // La liste des bibliothèques se lit : rien n'est encore à montrer ni à attendre.
        (etat.activite == ActiviteDuCatalogue.FLUX && etat.bibliotheques.isEmpty())
    return when {
        illisible || etat.panne == PanneDuCatalogue.TELEPHONE -> Avis(COPIE_REFUSEE, ActionDeLAvis.REESSAYER)
        lecture -> Avis(EN_LECTURE)
        etat.activite == ActiviteDuCatalogue.ESTIMATION -> Avis("Volume du catalogue en cours d'estimation…")
        etat.panne == PanneDuCatalogue.SERVEUR -> Avis("Serveur injoignable", ActionDeLAvis.REESSAYER)
        else -> attenteDe(etat)
    }
}

/** Ce qui attend, quand rien ne se fait et que rien n'a échoué. */
private fun attenteDe(etat: EtatDuCatalogue): Avis? {
    val dues = etat.bibliotheques.filter { it.releveDu }
    val sansCopie = dues.filterNot { it.copiee }
    // Sans réseau, on ne sait pas encore quelles bibliothèques le compte a.
    val inconnues = etat.bibliotheques.isEmpty() && etat.liaison == Liaison.ABSENTE
    return when {
        dues.isEmpty() && !inconnues -> null
        // Sous un accord, tout réseau convient : ce n'est pas le Wi-Fi qu'il attend.
        etat.sousAccord && etat.liaison == Liaison.ABSENTE ->
            Avis("La lecture du catalogue reprendra au retour du réseau.")
        etat.sousAccord -> Avis(EN_LECTURE)
        // Il a déjà son réseau : il part, ou ses trois essais ont vu le catalogue changer (U15).
        etat.liaison == Liaison.LIBRE && dues.none { it.enPause } -> Avis(EN_LECTURE)
        etat.liaison == Liaison.LIBRE -> Avis(INCOMPLET, ActionDeLAvis.REESSAYER)
        else -> Avis(
            when {
                etat.bibliotheques.none { it.copiee } -> "Le catalogue du serveur se lira $PLUS_TARD"
                sansCopie.isNotEmpty() -> "${nommer(sansCopie)} $PLUS_TARD"
                else -> INCOMPLET
            },
            ActionDeLAvis.RELEVER.takeIf { etat.peutReleverMaintenant },
        )
    }
}

private fun nommer(bibliotheques: List<BibliothequeDuCompte>): String {
    val noms = bibliotheques.map { "« ${it.nom} »" }
    return if (noms.size == 1) {
        "La bibliothèque ${noms.single()} se lira"
    } else {
        "Les bibliothèques ${noms.dropLast(1).joinToString()} et ${noms.last()} se liront"
    }
}

private const val EN_LECTURE = "Catalogue du serveur en cours de lecture…"
private const val INCOMPLET = "Catalogue du serveur incomplet"
private const val PLUS_TARD = "sur un réseau non facturé (Wi-Fi)."
private const val COPIE_REFUSEE = "La copie du catalogue ne se lit pas, ou ne s'écrit pas, sur ce téléphone."

/** Les textes d'une confirmation, et le bouton qui donne l'accord. */
internal data class Confirmation(val titre: String, val texte: String, val accord: String)

/** Ce que [demande] fait lire avant un relevé sur un réseau facturé (U14). */
internal fun confirmationDe(demande: DemandeDAccord): Confirmation {
    val plafond = enMoSuperieurs(demande.plafond)
    val volume = demande.volume?.let { "environ ${nombre(enMoSuperieurs(it))} Mo" }
    if (demande.dejaRecu > 0) {
        val reste = volume?.let { "Il reste $it à lire" } ?: "Volume restant inconnu"
        return Confirmation(
            titre = "Continuer la lecture du catalogue ?",
            texte = "${enMoAuDixieme(demande.dejaRecu)} Mo reçus sur le réseau mobile. $reste ; " +
                "le relevé s'arrêtera de nouveau vers ${nombre(plafond)} Mo pour redemander. Continuer ?",
            accord = "Continuer",
        )
    }
    val titres = demande.titres?.let { if (it <= 1) "$it titre" else "${nombre(it)} titres" }
    val contenu = listOfNotNull(titres, volume ?: "volume inconnu").joinToString()
    return Confirmation(
        titre = "Relever le catalogue du serveur sur le réseau mobile ?",
        texte = "${contenu.replaceFirstChar { it.uppercase() }}. " +
            "Le relevé s'arrêtera vers ${nombre(plafond)} Mo pour vous redemander.",
        accord = "Relever",
    )
}

private fun nombre(valeur: Long): String = NumberFormat.getIntegerInstance(Locale.FRENCH).format(valeur)

/** [octets] en Mo, au dixième supérieur : « 12,4 ». */
private fun enMoAuDixieme(octets: Long): String {
    val dixieme = OCTETS_PAR_MO / DIXIEMES
    val dixiemes = (octets + dixieme - 1) / dixieme
    return "${nombre(dixiemes / DIXIEMES)},${dixiemes % DIXIEMES}"
}

private const val DIXIEMES = 10

/** L'avis, discret, sur toute la largeur de la liste. */
@Composable
internal fun LigneDAvis(avis: Avis, onAction: (ActionDeLAvis) -> Unit, horizontalPadding: Dp) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
    ) {
        Text(
            avis.texte,
            style = MaterialTheme.typography.bodyMedium,
            color = WaveFlowTheme.colors.ink2,
            // Il change sans qu'on y touche : le lecteur d'écran le dit.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        avis.action?.let { action -> SonicPill(text = action.label, onClick = { onAction(action) }) }
    }
}

/** La confirmation d'un relevé sur un réseau facturé. L'écarter, c'est refuser. */
@Composable
internal fun ConfirmationDuReleve(demande: DemandeDAccord, onAccepter: () -> Unit, onRefuser: () -> Unit) {
    val confirmation = confirmationDe(demande)
    AlertDialog(
        onDismissRequest = onRefuser,
        title = { Text(confirmation.titre) },
        text = { Text(confirmation.texte) },
        confirmButton = { TextButton(onClick = onAccepter) { Text(confirmation.accord) } },
        dismissButton = { TextButton(onClick = onRefuser) { Text("Annuler") } },
    )
}
