package app.waveflow.ui.horsligne

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.Geste
import app.waveflow.horsligne.GesteGarde
import app.waveflow.model.RemoteSong
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.libelle
import app.waveflow.ui.theme.WaveFlowTheme

/** Ce que font les menus et les pages du serveur. Chaque geste reçoit le compte que l'écran montrait. */
internal class ActionsHorsLigne(
    val onGarder: (compte: String, geste: Geste, pistes: List<String>) -> Unit,
    val onRetirer: (compte: String, CibleGardee) -> Unit,
    val onReessayer: (compte: String, pistes: Collection<String>) -> Unit,
    val onContinuer: (compte: String) -> Unit,
    val onReprendre: () -> Unit,
)

/**
 * La musique gardée, pour toute ligne et toute page du serveur.
 *
 * Elle se tient en états, et non en valeurs : une ligne n'en lit que ce qui la
 * concerne ([ligneHorsLigne]), et un titre qui finit de se télécharger ne
 * recompose que la sienne.
 */
@Stable
internal class HorsLigneDesEcrans(
    vue: State<VueHorsLigne>,
    conditions: State<Conditions>,
    enPreparation: State<Set<Preparation>>,
    val actions: ActionsHorsLigne,
) {
    val vue by vue
    val conditions by conditions
    val enPreparation by enPreparation

    /** Ouvre ce que désigne un geste ; lu à l'appui. */
    var ouvrir: (CibleGardee) -> Unit = {}
}

/**
 * Comme le thème, lue par des lignes que six écrans composent. Absente, aucune
 * ligne ne montre ni ne propose rien.
 */
internal val LocalHorsLigne = staticCompositionLocalOf<HorsLigneDesEcrans?> { null }

/** Ce qu'une ligne du serveur ajoute à son dessin et à son menu. */
internal class LigneHorsLigne(
    val etat: EtatDePiste? = null,
    val menu: List<RowAction> = emptyList(),
    val introuvable: Boolean = false,
)

/**
 * L'état de [piste], et ce qu'on peut en faire (HO1, HO37, HO38). À ne demander
 * que pour une piste du serveur : celles de l'appareil sont déjà là.
 */
@Composable
internal fun ligneHorsLigne(piste: RemoteSong): LigneHorsLigne {
    val horsLigne = LocalHorsLigne.current ?: return LigneHorsLigne()
    val (compte, etat) = remember(horsLigne, piste.id) {
        derivedStateOf { horsLigne.vue.let { vue -> vue.compte.takeIf { vue.connue } to vue.piste(piste.id) } }
    }.value
    if (compte == null) return LigneHorsLigne()
    val cible = CibleGardee(SorteDeGeste.PISTE, piste.id, piste.title)
    val actions = horsLigne.actions
    val menu = buildList {
        if (etat.etat == EtatDePiste.ECHEC) {
            add(
                RowAction(stringResource(R.string.hl_reessayer_piste), stringResource(etat.echec.texte)) {
                    actions.onReessayer(compte, listOf(piste.id))
                },
            )
        }
        when {
            etat.etat == null -> add(
                RowAction(stringResource(R.string.hl_garder)) {
                    val geste = Geste(SorteDeGeste.PISTE, piste.id, piste.title, piste.artist)
                    actions.onGarder(compte, geste, listOf(piste.id))
                },
            )
            etat.avec.isEmpty() -> add(
                RowAction(stringResource(R.string.hl_retirer), stringResource(etat.etat.libelle)) {
                    actions.onRetirer(compte, cible)
                },
            )
            else -> etat.avec.forEach { add(RowAction(gardeAvec(it)) { horsLigne.ouvrir(it) }) }
        }
    }
    return LigneHorsLigne(etat.etat, menu, etat.introuvable)
}

/**
 * Le geste d'une page d'album ou de playlist, et où il en est (HO37, HO38).
 *
 * @param pistes ce que la page montre : ce que le geste garderait.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BandeauHorsLigne(cible: CibleGardee, artiste: String?, pistes: List<String>, gouttiere: Dp) {
    val horsLigne = LocalHorsLigne.current ?: return
    val vue = horsLigne.vue
    val compte = vue.compte ?: return
    val geste = vue.geste(cible.sorte, cible.id)
    if (geste == null && pistes.isEmpty()) return
    val actions = horsLigne.actions
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(start = gouttiere, end = gouttiere, bottom = 12.dp),
    ) {
        when {
            vue.etat == EtatHorsLigne.Indisponible -> Precision(stringResource(R.string.hl_indisponible_titre))
            !vue.connue -> Unit
            geste != null -> Garde(horsLigne, compte, geste)
            else -> {
                val bilan = vue.bilan(pistes)
                if (bilan.gardees > 0) {
                    Precision(
                        pluralStringResource(
                            R.plurals.hl_titres_gardes_sur,
                            bilan.gardees,
                            bilan.gardees,
                            bilan.total,
                        ),
                    )
                }
                val prepare = Preparation(compte, cible.sorte, cible.id) in horsLigne.enPreparation
                SonicPill(
                    stringResource(if (prepare) R.string.hl_preparation else R.string.hl_garder),
                    icon = Icons.Rounded.Download,
                    onClick = {
                        actions.onGarder(compte, Geste(cible.sorte, cible.id, cible.titre, artiste), pistes)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Garde(horsLigne: HorsLigneDesEcrans, compte: String, geste: GesteGarde) {
    var retirer by rememberSaveable(compte, geste.geste.cibleId) { mutableStateOf(false) }
    val vue = horsLigne.vue
    val actions = horsLigne.actions
    val attente = attenteDe(vue, geste.pistes, horsLigne.conditions)
    EtatDuTelechargement(vue.bilan(geste.pistes), attente)
    // HO31 : il ne reste qu'ici, et rien ne l'efface.
    if (geste.geste.introuvable) Precision(stringResource(R.string.hl_introuvable))
    vue.introuvables(geste).takeIf { it > 0 }?.let {
        Precision(pluralStringResource(R.plurals.hl_titres_introuvables, it, it))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SonicPill(
            stringResource(R.string.hl_retirer),
            icon = Icons.Rounded.DeleteOutline,
            onClick = { retirer = true },
        )
        if (attente == Attente.PAUSE) {
            SonicPill(
                stringResource(R.string.hl_reprendre),
                icon = Icons.Rounded.PlayArrow,
                onClick = actions.onReprendre,
            )
        }
        if (attente?.attendUnAccord == true) {
            SonicPill(stringResource(attente.accord), onClick = { actions.onContinuer(compte) })
        }
        val echecs = vue.enEchec(geste.pistes)
        if (echecs.isNotEmpty()) {
            SonicPill(
                stringResource(R.string.hl_reessayer),
                onClick = { actions.onReessayer(compte, echecs.map { it.pisteId }) },
            )
        }
    }
    // Plusieurs titres, souvent une même cause : elle se dit une fois (HO22).
    vue.enEchec(geste.pistes).map { vue.piste(it.pisteId).echec.texte }.distinct().forEach {
        Precision(stringResource(it))
    }
    if (retirer) {
        ConfirmerLeRetrait(vue, geste, { actions.onRetirer(compte, geste.cible) }, { retirer = false })
    }
}

/** La page montre la copie du téléphone, faute de réponse : elle le dit, et se recharge. */
@Composable
internal fun BandeauSansServeur(onRecharger: () -> Unit, gouttiere: Dp) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(start = gouttiere, end = gouttiere, bottom = 12.dp),
    ) {
        Precision(stringResource(R.string.hl_sans_serveur))
        SonicPill(stringResource(R.string.hl_recharger), onClick = onRecharger)
    }
}

@Composable
private fun Precision(texte: String) =
    Text(texte, style = MaterialTheme.typography.bodySmall, color = WaveFlowTheme.colors.ink2)
