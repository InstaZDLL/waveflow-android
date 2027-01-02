package app.waveflow.ui.horsligne

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.GesteGarde
import app.waveflow.horsligne.LimiteDePlace
import app.waveflow.horsligne.Poids
import app.waveflow.model.RemoteSong
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.actualisation.actualisable
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.theme.WaveFlowTheme
import java.io.Serializable

/** La confirmation ouverte, retenue par ce qu'elle vise : elle relit ce qu'elle annonce. */
private data class Question(
    val quoi: Quoi,
    val sorte: SorteDeGeste? = null,
    val id: String? = null,
) : Serializable {
    enum class Quoi { RETIRER, TOUT_RETIRER, EFFACER_LES_AUTRES, LIMITE }

    private companion object {
        const val serialVersionUID = 1L
    }
}

/**
 * « Musique gardée » (HO39 de `docs/hors-ligne.md`) : la place, ce qui se
 * télécharge, ce qui est gardé, les réglages et les autres comptes. Tout se lit
 * sur le téléphone : la page s'ouvre et se joue sans réseau.
 *
 * Les confirmations se retiennent par ce qu'elles visent, et relisent ce
 * qu'elles annoncent : un titre gardé ou retiré entre-temps change leur texte.
 *
 * @param octetsEnRoute lu par la seule ligne qui le montre.
 */
@Composable
internal fun MusiqueGardeeScreen(
    vue: VueHorsLigne,
    conditions: Conditions,
    poids: Poids?,
    octetsEnRoute: State<Long>,
    pochette: (String) -> android.net.Uri?,
    nowPlayingMediaId: String?,
    actions: ActionsDeLaMusiqueGardee,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    var question by rememberSaveable { mutableStateOf<Question?>(null) }
    val titresSeuls = remember(vue) { vue.gestes.filter { it.cible.sorte == SorteDeGeste.PISTE } }
    val sansNom = stringResource(R.string.hl_titre_inconnu)
    val file = remember(vue) { vue.titres(titresSeuls.map { it.geste.cibleId }, sansNom, pochette) }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp)) {
            IconButton(onClick = actions.onBack) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.hl_retour),
                    tint = WaveFlowTheme.colors.ink,
                )
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding + 32.dp),
            modifier = Modifier.weight(1f),
        ) {
            item(key = "titre") { Entete() }
            item(key = "place") { PlacePrise(poids, conditions.commandes.limite) }
            val avis = avisDe(vue)
            if (avis != null) {
                item(key = "etat") { Avis(avis) }
            } else {
                item(key = "telechargements") { Telechargements(vue, conditions, octetsEnRoute, actions) }
                collections(vue, SorteDeGeste.ALBUM, pochette, actions) { question = it }
                collections(vue, SorteDeGeste.PLAYLIST, pochette, actions) { question = it }
                titres(vue, titresSeuls, file, nowPlayingMediaId, actions)
                item(key = "tout retirer") {
                    SonicPill(
                        text = stringResource(R.string.hl_retirer_tout),
                        icon = Icons.Rounded.DeleteOutline,
                        onClick = { question = Question(Question.Quoi.TOUT_RETIRER) },
                        modifier = Modifier.padding(horizontal = GOUTTIERE, vertical = 12.dp),
                    )
                }
            }
            item(key = "reglages") {
                Reglages(
                    conditions,
                    actions.onToujoursSurMobiles,
                    onChoisirLaLimite = { question = Question(Question.Quoi.LIMITE) },
                )
            }
            val autres = autresComptes(vue, poids)
            if (autres > 0L) {
                item(key = "autres") {
                    AutresComptes(autres, onEffacer = { question = Question(Question.Quoi.EFFACER_LES_AUTRES) })
                }
            }
        }
    }

    // Un autre compte s'est ouvert : ce qui se confirmait visait le premier.
    var comptePrecedent by rememberSaveable { mutableStateOf(vue.compte) }
    LaunchedEffect(vue.compte) {
        if (comptePrecedent != vue.compte) {
            if (question?.quoi != Question.Quoi.LIMITE) question = null
            comptePrecedent = vue.compte
        }
    }
    question?.let { Confirmer(it, vue, poids, conditions.commandes.limite, actions, onFermer = { question = null }) }
}

@Composable
private fun Confirmer(
    question: Question,
    vue: VueHorsLigne,
    poids: Poids?,
    limite: Long?,
    actions: ActionsDeLaMusiqueGardee,
    onFermer: () -> Unit,
) {
    val compte = vue.compte
    when (question.quoi) {
        Question.Quoi.RETIRER -> {
            val geste = question.sorte?.let { vue.geste(it, question.id.orEmpty()) }
            // Retirée ailleurs : la confirmation se ferme, et ne revient pas d'elle-même.
            LaunchedEffect(vue.connue, geste == null) { if (vue.connue && geste == null) onFermer() }
            if (geste != null && compte != null) {
                ConfirmerLeRetrait(vue, geste, { actions.onRetirer(compte, geste.cible) }, onFermer)
            }
        }
        Question.Quoi.TOUT_RETIRER -> if (compte != null && vue.connue) {
            Confirmation(
                titre = stringResource(R.string.hl_retirer_tout_titre),
                textes = listOf(texteDuRetrait(vue.siOnRetireTout())),
                action = stringResource(R.string.hl_retirer_tout),
                onConfirmer = { actions.onRetirerTout(compte) },
                onFermer = onFermer,
            )
        }
        Question.Quoi.EFFACER_LES_AUTRES -> {
            val autres = autresComptes(vue, poids)
            if (autres > 0L) {
                Confirmation(
                    titre = stringResource(R.string.hl_effacer_autres_titre),
                    textes = listOf(stringResource(R.string.hl_effacer_autres, taille(autres))),
                    action = stringResource(R.string.hl_effacer),
                    onConfirmer = { actions.onEffacerLesAutres(compte) },
                    onFermer = onFermer,
                )
            }
        }
        Question.Quoi.LIMITE -> ChoixDeLaLimite(limite, actions.onLimiter, onFermer)
    }
}

/** Ce que pèsent les autres comptes ; rien tant qu'on ne sait pas lequel est ouvert. */
private fun autresComptes(vue: VueHorsLigne, poids: Poids?): Long =
    if (vue.sessionRelue) poids?.desAutresQue(vue.compte) ?: 0L else 0L

/** Ce que la page dit à la place de la musique : [avisDeLEtat], ou qu'il n'y en a pas. */
private fun avisDe(vue: VueHorsLigne): Pair<Int, Int>? =
    avisDeLEtat(vue) ?: (R.string.hl_vide_titre to R.string.hl_vide_detail).takeIf { vue.gestes.isEmpty() }

/** Pourquoi la musique gardée ne se lit pas : en vérification, sans session ou inaccessible. */
internal fun avisDeLEtat(vue: VueHorsLigne): Pair<Int, Int>? = when {
    !vue.sessionRelue -> R.string.hl_verification_titre to R.string.hl_verification_detail
    vue.compte == null -> R.string.hl_sans_session_titre to R.string.hl_sans_session_detail
    vue.etat == EtatHorsLigne.Verification -> R.string.hl_verification_titre to R.string.hl_verification_detail
    vue.etat == EtatHorsLigne.Indisponible -> R.string.hl_indisponible_titre to R.string.hl_indisponible_detail
    else -> null
}

@Composable
private fun Entete() {
    Column(Modifier.padding(start = GOUTTIERE, end = GOUTTIERE, bottom = 12.dp)) {
        Text(
            stringResource(R.string.hl_titre_de_la_page),
            style = MaterialTheme.typography.displaySmall,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .semantics { heading() }
                .actualisable(),
        )
        Text(
            stringResource(R.string.hl_distincte),
            style = MaterialTheme.typography.bodyMedium,
            color = WaveFlowTheme.colors.ink2,
        )
    }
}

@Composable
private fun Avis(textes: Pair<Int, Int>) =
    EmptyState(stringResource(textes.first), stringResource(textes.second), horizontalPadding = GOUTTIERE)

/** La place prise par tous les comptes, sous la limite choisie (HO16). */
@Composable
private fun PlacePrise(poids: Poids?, limite: Long?) {
    val colors = WaveFlowTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(horizontal = GOUTTIERE, vertical = 8.dp),
    ) {
        if (poids == null) {
            Text(
                stringResource(R.string.hl_place_inconnue),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink2,
            )
            return@Column
        }
        val prise = poids.place.prise
        Text(
            if (limite == null) {
                stringResource(R.string.hl_place_sans_limite, taille(prise))
            } else {
                stringResource(R.string.hl_place_sur, taille(prise), limiteEnTexte(limite))
            },
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
        )
        if (limite != null) {
            LinearProgressIndicator(
                progress = { (prise.toFloat() / limite).coerceIn(0f, 1f) },
                color = colors.ink2,
                trackColor = colors.surface,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            stringResource(R.string.hl_place_libre, taille(poids.place.libre)),
            style = MaterialTheme.typography.bodySmall,
            color = colors.ink2,
        )
        if (limite != null && prise > limite) {
            Text(
                stringResource(R.string.hl_place_depassee),
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink2,
            )
        }
    }
}

/** Ce qui se télécharge ou attend, et ce qu'on peut y faire ; rien quand tout est là. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Telechargements(
    vue: VueHorsLigne,
    conditions: Conditions,
    octetsEnRoute: State<Long>,
    actions: ActionsDeLaMusiqueGardee,
) {
    val compte = vue.compte ?: return
    val bilan = vue.bilan(vue.toutes)
    val pause = conditions.commandes.pause
    if (bilan.gardees == bilan.total && !pause) return
    val attente = attenteDe(vue, vue.toutes, conditions)
    Column(Modifier.padding(horizontal = GOUTTIERE)) {
        SectionTitle(stringResource(R.string.hl_section_telechargements))
        EtatDuTelechargement(bilan, attente)
        if (bilan.enCours > 0) EnRoute(vue, conditions, octetsEnRoute)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pause) {
                SonicPill(
                    stringResource(R.string.hl_reprendre),
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { actions.onPause(false) },
                )
            } else if (bilan.enCours + bilan.enAttente > 0) {
                SonicPill(
                    stringResource(R.string.hl_pause),
                    icon = Icons.Rounded.Pause,
                    onClick = { actions.onPause(true) },
                )
            }
            if (attente?.attendUnAccord == true) {
                SonicPill(stringResource(attente.accord), onClick = { actions.onContinuer(compte) })
            }
            val echecs = vue.enEchec(vue.toutes)
            if (echecs.isNotEmpty()) {
                SonicPill(
                    stringResource(R.string.hl_reessayer),
                    onClick = { actions.onReessayer(compte, echecs.map { it.pisteId }) },
                )
            }
        }
    }
}

/**
 * Où en sont des téléchargements : la phase, que le lecteur d'écran annonce
 * quand elle change, puis le compte, qu'il n'annonce pas à chaque titre (HO38).
 */
@Composable
internal fun EtatDuTelechargement(bilan: Bilan, attente: Attente?) {
    val colors = WaveFlowTheme.colors
    val phase = when {
        bilan.total == 0 -> R.string.hl_aucun_titre
        bilan.enAttente == 0 && bilan.enCours == 0 && bilan.echecs > 0 -> R.string.hl_etat_echec
        attente != null -> attente.titre
        bilan.enCours > 0 -> R.string.hl_etat_en_cours
        bilan.enAttente > 0 -> R.string.hl_attente_tour
        else -> R.string.hl_garde
    }
    Text(
        stringResource(phase),
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (bilan.gardees < bilan.total) {
        Text(
            pluralStringResource(R.plurals.hl_titres_sur, bilan.gardees, bilan.gardees, bilan.total),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
        )
    }
    val detail = attente?.detail?.let { stringResource(it) }
    val echecs = bilan.echecs.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.hl_echecs, it, it) }
    for (ligne in listOfNotNull(detail, echecs)) {
        Text(ligne, style = MaterialTheme.typography.bodyMedium, color = colors.ink2)
    }
}

/** Les titres en route, et les octets : lus ici seulement, ils ne recomposent pas la page chaque seconde. */
@Composable
private fun EnRoute(vue: VueHorsLigne, conditions: Conditions, octetsEnRoute: State<Long>) {
    val activite = conditions.activite
    val recus = activite.octetsFinis + octetsEnRoute.value
    val volume = activite.octetsTotal?.let { stringResource(R.string.hl_place_sur, taille(recus), taille(it)) }
        ?: taille(recus)
    Text(
        (vue.enCours.mapNotNull { it.fiche?.titre } + volume).joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
        color = WaveFlowTheme.colors.ink2,
    )
}

private fun LazyListScope.collections(
    vue: VueHorsLigne,
    sorte: SorteDeGeste,
    pochette: (String) -> android.net.Uri?,
    actions: ActionsDeLaMusiqueGardee,
    onRetirer: (Question) -> Unit,
) {
    val gestes = vue.gestes.filter { it.cible.sorte == sorte }
    if (gestes.isEmpty()) return
    item(key = "section-$sorte") {
        val titre = if (sorte == SorteDeGeste.ALBUM) R.string.hl_section_albums else R.string.hl_section_playlists
        SectionTitle(stringResource(titre), Modifier.padding(horizontal = GOUTTIERE))
    }
    items(gestes, key = { "geste-${it.geste.id}" }) { geste ->
        val bilan = vue.bilan(geste.pistes)
        TrackRow(
            title = geste.geste.titre ?: stringResource(R.string.hl_titre_inconnu),
            subtitle = listOfNotNull(
                if (bilan.total == 0) {
                    stringResource(R.string.hl_aucun_titre)
                } else {
                    pluralStringResource(R.plurals.hl_titres_sur, bilan.gardees, bilan.gardees, bilan.total)
                },
                taille(bilan.octets).takeIf { bilan.octets > 0L },
            ).joinToString(" · "),
            durationMs = 0L,
            showDuration = false,
            current = false,
            artworkUri = vue.pochetteDe(geste, pochette),
            horsLigne = bilan.etat,
            introuvable = geste.geste.introuvable,
            onClick = { actions.onOuvrir(geste.cible) },
            menu = listOf(
                RowAction(stringResource(R.string.hl_retirer)) {
                    onRetirer(Question(Question.Quoi.RETIRER, sorte, geste.geste.cibleId))
                },
            ),
            horizontalPadding = GOUTTIERE,
        )
    }
}

private fun LazyListScope.titres(
    vue: VueHorsLigne,
    gestes: List<GesteGarde>,
    file: List<RemoteSong>,
    nowPlayingMediaId: String?,
    actions: ActionsDeLaMusiqueGardee,
) {
    val compte = vue.compte ?: return
    if (gestes.isEmpty()) return
    item(key = "section-titres") {
        SectionTitle(stringResource(R.string.hl_section_titres), Modifier.padding(horizontal = GOUTTIERE))
    }
    itemsIndexed(gestes, key = { _, geste -> "geste-${geste.geste.id}" }) { index, geste ->
        val piste = file[index]
        val ligne = vue.piste(piste.id)
        val octets = vue.bilan(listOf(piste.id)).octets
        TrackRow(
            title = piste.title,
            subtitle = listOfNotNull(
                piste.artist.orUnknownArtist().takeIf { piste.artist != null || piste.durationMs > 0L },
                taille(octets).takeIf { octets > 0L },
            ).joinToString(" · ").ifEmpty { null },
            durationMs = piste.durationMs,
            showDuration = piste.durationMs > 0L,
            current = piste.mediaId == nowPlayingMediaId,
            artworkUri = piste.artworkUri,
            coverSeed = piste.album ?: piste.title,
            horsLigne = ligne.etat,
            introuvable = ligne.introuvable,
            onClick = { actions.onLire(file, index) },
            menu = ligne.avec.map { cible -> RowAction(gardeAvec(cible)) { actions.onOuvrir(cible) } }.ifEmpty {
                listOf(RowAction(stringResource(R.string.hl_retirer)) { actions.onRetirer(compte, geste.cible) })
            },
            horizontalPadding = GOUTTIERE,
        )
    }
}

/** HO15 et HO16. Régler la limite avant d'avoir rien gardé est permis. */
@Composable
private fun Reglages(
    conditions: Conditions,
    onToujoursSurMobiles: (Boolean) -> Unit,
    onChoisirLaLimite: () -> Unit,
) {
    Column {
        SectionTitle(stringResource(R.string.hl_section_reglages), Modifier.padding(horizontal = GOUTTIERE))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = conditions.commandes.mobilesToujours,
                    role = Role.Switch,
                    onValueChange = onToujoursSurMobiles,
                )
                .padding(horizontal = GOUTTIERE, vertical = 14.dp),
        ) {
            LigneDeReglage(
                stringResource(R.string.hl_reglage_mobiles),
                stringResource(R.string.hl_reglage_mobiles_detail),
                Modifier.weight(1f).padding(end = 16.dp),
            )
            Switch(checked = conditions.commandes.mobilesToujours, onCheckedChange = null)
        }
        LigneDeReglage(
            stringResource(R.string.hl_reglage_limite),
            "${limiteEnTexte(conditions.commandes.limite)} · ${stringResource(R.string.hl_reglage_limite_detail)}",
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onChoisirLaLimite)
                .padding(horizontal = GOUTTIERE, vertical = 14.dp),
        )
    }
}

@Composable
private fun LigneDeReglage(titre: String, resume: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(titre, style = MaterialTheme.typography.bodyLarge, color = WaveFlowTheme.colors.ink)
        Text(resume, style = MaterialTheme.typography.bodyMedium, color = WaveFlowTheme.colors.ink2)
    }
}

@Composable
private fun limiteEnTexte(limite: Long?): String = if (limite == null) {
    stringResource(R.string.hl_sans_limite)
} else {
    stringResource(R.string.hl_go, (limite / LimiteDePlace.GO).toInt())
}

@Composable
private fun ChoixDeLaLimite(courante: Long?, onLimiter: (Long?) -> Unit, onFermer: () -> Unit) {
    AlertDialog(
        onDismissRequest = onFermer,
        title = { Text(stringResource(R.string.hl_reglage_limite)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                for (choix in LimiteDePlace.CHOIX) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = choix == courante, role = Role.RadioButton) {
                                onFermer()
                                onLimiter(choix)
                            },
                    ) {
                        RadioButton(selected = choix == courante, onClick = null)
                        Text(
                            limiteEnTexte(choix),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onFermer) { Text(stringResource(R.string.hl_annuler)) } },
    )
}

/** HO35 : leur place se voit, leur musique non. */
@Composable
private fun AutresComptes(octets: Long, onEffacer: () -> Unit) {
    Column(Modifier.padding(horizontal = GOUTTIERE)) {
        SectionTitle(stringResource(R.string.hl_section_autres))
        Text(
            stringResource(R.string.hl_autres_comptes, taille(octets)),
            style = MaterialTheme.typography.bodyLarge,
            color = WaveFlowTheme.colors.ink,
        )
        Text(
            stringResource(R.string.hl_autres_comptes_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = WaveFlowTheme.colors.ink2,
        )
        SonicPill(
            stringResource(R.string.hl_effacer),
            icon = Icons.Rounded.DeleteOutline,
            onClick = onEffacer,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** La marge de la page, celle du compte. */
private val GOUTTIERE = 20.dp
