package app.waveflow.ui.playlists

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.model.RemoteSong
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.actualisation.ACTUALISER
import app.waveflow.ui.actualisation.LocalActualiser
import app.waveflow.ui.browse.CollectionKind
import app.waveflow.ui.browse.CollectionNotice
import app.waveflow.ui.browse.CollectionPage
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.horsligne.BandeauHorsLigne
import app.waveflow.ui.horsligne.CibleGardee
import app.waveflow.ui.horsligne.ligneHorsLigne
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.perso.PersoDe
import app.waveflow.ui.perso.SANS_PERSO
import app.waveflow.ui.perso.menuDePiste
import app.waveflow.ui.perso.rememberNotationDePiste
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/** « Playlist · 12 titres · 48 min », ou rien sans titre. */
fun ligneDePlaylist(pistes: List<RemoteSong>): String? = pistes.takeIf { it.isNotEmpty() }?.let {
    listOf(CollectionKind.Playlist.label, trackCountLabel(it.size), formatTotal(it.sumOf { s -> s.durationMs }))
        .joinToString(" · ")
}

/** Le titre d'une piste sans fiche : elle garde sa place (PL10), sans nom à montrer. */
private fun titreDe(piste: RemoteSong) = piste.title.ifBlank { "Titre indisponible" }

/** Ce que la page d'une playlist du serveur fait des gestes de l'utilisateur (PL14). */
@Suppress("LongParameterList") // Un rappel par geste de la page, comme ActionsDuServeur.
class ActionsDePlaylist(
    val onPlayAt: (queue: List<RemoteSong>, index: Int) -> Unit,
    val onShuffle: (List<RemoteSong>) -> Unit,
    val onRenommer: (String) -> Unit,
    val onSupprimer: () -> Unit,
    val onPartager: () -> Unit,
    val onRetirer: (position: Int, trackId: String) -> Unit,
    val onDeplacer: (depuis: Int, vers: Int, trackId: String) -> Unit,
)

/**
 * La page d'une playlist du serveur (`docs/playlists-du-serveur.md`, PL14) :
 * ses titres dans l'ordre du serveur, écritures en attente comprises. Les
 * entrées se déplacent par « Monter » et « Descendre », sans glisser : une
 * playlist peut porter deux fois le même titre.
 *
 * @param playlist `null` si elle n'est plus là : supprimée, ou d'un autre compte.
 * @param sessionFermee la session est close : la feuille « Noter… » se ferme,
 *   et ne revient pas à la reconnexion (D24, D25).
 */
@Composable
fun PlaylistDuServeurScreen(
    playlist: PlaylistAffichee?,
    nowPlayingMediaId: String?,
    onBack: () -> Unit,
    actions: ActionsDePlaylist,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    persoDe: PersoDe = SANS_PERSO,
    sessionFermee: Boolean = false,
) {
    val pistes = playlist?.pistes.orEmpty()
    val notation = rememberNotationDePiste()
    var aRetirer by remember { mutableStateOf<Pair<Int, RemoteSong>?>(null) }
    // Partie, la playlist emporte la confirmation : revenue, elle ne la rouvre
    // pas d'elle-même, avec une position peut-être dépassée.
    LaunchedEffect(playlist == null) { if (playlist == null) aRetirer = null }
    CollectionPage(
        kind = CollectionKind.Playlist,
        title = playlist?.nom.orEmpty(),
        subtitle = null,
        artworkUri = pistes.firstOrNull()?.artworkUri,
        meta = ligneDePlaylist(pistes),
        onPlay = pistes.takeIf { it.isNotEmpty() }?.let { { actions.onPlayAt(it, 0) } },
        onShuffle = pistes.takeIf { it.isNotEmpty() }?.let { { actions.onShuffle(it) } },
        notice = if (playlist == null) PLUS_LA else null,
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
        barActions = {
            if (playlist != null) {
                // Sans titre, rien à partager (PL21).
                if (pistes.isNotEmpty()) {
                    IconButton(onClick = actions.onPartager) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = "Partager le lien",
                            tint = WaveFlowTheme.colors.ink,
                        )
                    }
                }
                MenuDePlaylist(playlist.nom, actions.onRenommer, actions.onSupprimer)
            }
        },
    ) { gouttiere, _ ->
        if (playlist == null) return@CollectionPage
        // Vidée sur le serveur, une playlist gardée se retire encore.
        item(key = "hors-ligne") {
            BandeauHorsLigne(
                CibleGardee(SorteDeGeste.PLAYLIST, playlist.id, playlist.nom),
                artiste = null,
                pistes.map { it.id },
                gouttiere,
            )
        }
        if (pistes.isEmpty()) {
            item(key = "vide") {
                EmptyState(
                    title = "Playlist vide.",
                    detail = "Ajoutez-y des titres du serveur depuis leur menu.",
                    horizontalPadding = gouttiere,
                )
            }
            return@CollectionPage
        }
        // La position fait la clé : un même titre peut revenir.
        itemsIndexed(pistes, key = { index, piste -> "$index-${piste.id}" }) { index, piste ->
            val horsLigne = ligneHorsLigne(piste)
            val monter = { actions.onDeplacer(index, index - 1, piste.id) }.takeIf { index > 0 }
            val descendre = { actions.onDeplacer(index, index + 1, piste.id) }.takeIf { index < pistes.lastIndex }
            val retirer = { aRetirer = index to piste }
            TrackRow(
                title = titreDe(piste),
                subtitle = piste.artist.orUnknownArtist(),
                durationMs = piste.durationMs,
                current = piste.mediaId == nowPlayingMediaId,
                onClick = { actions.onPlayAt(pistes, index) },
                artworkUri = piste.artworkUri,
                menu = listOfNotNull(
                    monter?.let { RowAction("Monter", it) },
                    descendre?.let { RowAction("Descendre", it) },
                    RowAction("Retirer de la playlist", retirer),
                ) + menuDePiste(persoDe(EntiteDuServeur(SORTE_PISTE, piste.id))) { compte ->
                    notation.ouvrir(compte, piste.id, piste.title)
                } + horsLigne.menu,
                horsLigne = horsLigne.etat,
                introuvable = horsLigne.introuvable,
                horizontalPadding = gouttiere,
                modifier = Modifier.semantics {
                    customActions = listOfNotNull(
                        monter?.let {
                            CustomAccessibilityAction("Monter") {
                                it()
                                true
                            }
                        },
                        descendre?.let {
                            CustomAccessibilityAction("Descendre") {
                                it()
                                true
                            }
                        },
                        CustomAccessibilityAction("Retirer de la playlist") {
                            retirer()
                            true
                        },
                    )
                },
            )
        }
    }
    notation.Feuille(persoDe, sessionFermee = sessionFermee)
    // Partie avec la relève, la playlist n'a plus rien à retirer : la
    // confirmation se ferme avec elle, dès cette image.
    aRetirer?.takeIf { playlist != null }?.let { (position, piste) ->
        AlertDialog(
            onDismissRequest = { aRetirer = null },
            title = { Text("Retirer de la playlist") },
            text = { Text("Retirer « ${titreDe(piste)} » de « ${playlist?.nom.orEmpty()} » ?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        aRetirer = null
                        actions.onRetirer(position, piste.id)
                    },
                ) { Text("Retirer") }
            },
            dismissButton = { TextButton(onClick = { aRetirer = null }) { Text("Annuler") } },
        )
    }
}

/** Le menu de la barre d'une playlist du serveur : actualiser, renommer, supprimer (PL14). */
@Composable
private fun MenuDePlaylist(nom: String, onRenommer: (String) -> Unit, onSupprimer: () -> Unit) {
    var ouvert by remember { mutableStateOf(false) }
    var renommer by remember { mutableStateOf(false) }
    var supprimer by remember { mutableStateOf(false) }
    val colors = WaveFlowTheme.colors
    Box {
        IconButton(onClick = { ouvert = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Options de la playlist", tint = colors.ink)
        }
        DropdownMenu(
            expanded = ouvert,
            onDismissRequest = { ouvert = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.floating,
        ) {
            LocalActualiser.current?.let { actualiser ->
                DropdownMenuItem(
                    text = { Text(ACTUALISER, style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                    onClick = {
                        ouvert = false
                        actualiser()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Renommer", style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                onClick = {
                    ouvert = false
                    renommer = true
                },
            )
            DropdownMenuItem(
                text = { Text("Supprimer", style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                onClick = {
                    ouvert = false
                    supprimer = true
                },
            )
        }
    }
    if (renommer) {
        PlaylistNameDialog(
            title = "Renommer la playlist",
            confirmLabel = "Renommer",
            initialName = nom,
            onConfirm = onRenommer,
            onDismiss = { renommer = false },
        )
    }
    if (supprimer) {
        AlertDialog(
            onDismissRequest = { supprimer = false },
            title = { Text("Supprimer la playlist") },
            text = { Text("Supprimer « $nom » du serveur ? Elle disparaît de tous vos appareils.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        supprimer = false
                        onSupprimer()
                    },
                ) { Text("Supprimer") }
            },
            dismissButton = { TextButton(onClick = { supprimer = false }) { Text("Annuler") } },
        )
    }
}

/**
 * La page d'une playlist intelligente (PL17) : évaluée à son ouverture, lue
 * et jouée, jamais modifiée ici (PL18).
 *
 * @param sessionFermee la session est close : la feuille « Noter… » se ferme,
 *   et ne revient pas à la reconnexion (D24, D25).
 */
@Composable
fun PlaylistIntelligenteScreen(
    etat: EtatIntelligente,
    nowPlayingMediaId: String?,
    onBack: () -> Unit,
    onPlayAt: (queue: List<RemoteSong>, index: Int) -> Unit,
    onShuffle: (List<RemoteSong>) -> Unit,
    onReessayer: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    persoDe: PersoDe = SANS_PERSO,
    sessionFermee: Boolean = false,
) {
    val prete = (etat as? EtatIntelligente.Prete)?.playlist
    val pistes = prete?.pistes.orEmpty()
    val notation = rememberNotationDePiste()
    CollectionPage(
        kind = CollectionKind.Playlist,
        title = prete?.nom.orEmpty(),
        subtitle = "Intelligente",
        artworkUri = pistes.firstOrNull()?.artworkUri,
        meta = ligneDePlaylist(pistes),
        onPlay = pistes.takeIf { it.isNotEmpty() }?.let { { onPlayAt(it, 0) } },
        onShuffle = pistes.takeIf { it.isNotEmpty() }?.let { { onShuffle(it) } },
        notice = when (etat) {
            EtatIntelligente.Chargement -> EVALUATION
            is EtatIntelligente.Echec -> CollectionNotice(
                "Cette playlist n'a pas pu être évaluée.",
                etat.message,
                // Sans compte, Réessayer ne relancerait rien.
                if (etat.reessayable) {
                    { TextButton(onClick = onReessayer) { Text("Réessayer") } }
                } else {
                    null
                },
            )
            is EtatIntelligente.Prete -> null
        },
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
    ) { gouttiere, _ ->
        if (prete == null) return@CollectionPage
        if (pistes.isEmpty()) {
            item(key = "vide") {
                EmptyState(
                    title = "Rien à écouter ici.",
                    detail = "Aucun titre ne répond à ses règles pour l'instant.",
                    horizontalPadding = gouttiere,
                )
            }
            return@CollectionPage
        }
        itemsIndexed(pistes, key = { index, piste -> "$index-${piste.id}" }) { index, piste ->
            val horsLigne = ligneHorsLigne(piste)
            TrackRow(
                title = titreDe(piste),
                subtitle = piste.artist.orUnknownArtist(),
                durationMs = piste.durationMs,
                current = piste.mediaId == nowPlayingMediaId,
                onClick = { onPlayAt(pistes, index) },
                artworkUri = piste.artworkUri,
                menu = menuDePiste(persoDe(EntiteDuServeur(SORTE_PISTE, piste.id))) { compte ->
                    notation.ouvrir(compte, piste.id, piste.title)
                } + horsLigne.menu,
                horsLigne = horsLigne.etat,
                introuvable = horsLigne.introuvable,
                horizontalPadding = gouttiere,
            )
        }
    }
    notation.Feuille(persoDe, sessionFermee = sessionFermee)
}

private val PLUS_LA = CollectionNotice(
    "Cette playlist n'est plus là.",
    "Elle a été supprimée, ou appartient à un autre compte.",
)

private val EVALUATION = CollectionNotice(
    "Évaluation de la playlist…",
    "Le serveur choisit ses titres selon ses règles.",
)
