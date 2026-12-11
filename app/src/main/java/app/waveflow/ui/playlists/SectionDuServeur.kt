package app.waveflow.ui.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.FileDuServeur
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.PlaylistIntelligente
import app.waveflow.data.remote.TITRES_MAX
import app.waveflow.ui.components.SheetOption
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.components.WaveFlowSheet
import app.waveflow.ui.theme.WaveFlowTheme
import app.waveflow.ui.trackCountLabel

/** « File laissée sur Pixel 8 » : l'appareil qui l'a laissée, s'il s'est nommé (PL22). */
fun libelleDeLaFile(file: FileDuServeur): String = "File laissée sur ${file.client ?: "un autre appareil"}"

/** Ce que dit la ligne d'une playlist du serveur : en attente, ou son nombre de titres (PL13). */
fun sousTitreDe(playlist: PlaylistAffichee): String =
    if (playlist.enAttente) "En attente" else trackCountLabel(playlist.pistes.size)

/** Ce que dit la ligne d'une playlist intelligente : son nombre de titres, s'il est connu (PL17). */
fun sousTitreDe(intelligente: PlaylistIntelligente): String =
    listOfNotNull("Intelligente", intelligente.nombreDeTitres?.let(::trackCountLabel)).joinToString(" · ")

/**
 * La section « Sur le serveur » des playlists (`docs/playlists-du-serveur.md`,
 * PL1 et PL2), sous les playlists de l'appareil : la file laissée ailleurs,
 * les playlists du compte, puis ses playlists intelligentes. Rien sans
 * session.
 */
fun LazyGridScope.sectionDuServeur(etat: EtatDuServeur, gouttiere: Dp, actions: ActionsDuServeur) {
    etat.compte ?: return
    item(key = "serveur-entete", span = { GridItemSpan(maxLineSpan) }) {
        EnteteDuServeur(gouttiere, actions.onCreer)
    }
    etat.file?.let { file ->
        item(key = "serveur-file", contentType = "playlist") {
            TrackRow(
                title = libelleDeLaFile(file),
                subtitle = trackCountLabel(file.pistes.size),
                durationMs = 0L,
                current = false,
                onClick = { actions.onReprendreLaFile(file) },
                artworkUri = file.pistes.getOrNull(file.depart)?.artworkUri,
                showDuration = false,
                horizontalPadding = gouttiere,
            )
        }
    }
    // À la place des playlists du compte, dès qu'elles n'ont pas pu se lire :
    // la file ou les intelligentes, lues à part, ne les font pas disparaître
    // sans un mot. La prochaine ouverture les relit.
    if (etat.illisible) sectionVide(ILLISIBLES, gouttiere)
    items(etat.playlists, key = { "serveur-${it.id}" }, contentType = { "playlist" }) { playlist ->
        TrackRow(
            title = playlist.nom,
            subtitle = sousTitreDe(playlist),
            durationMs = 0L,
            current = false,
            // Une création que le serveur n'a pas ramenée n'a pas d'identifiant à ouvrir.
            onClick = { if (!playlist.enAttente) actions.onOuvrirPlaylist(playlist) },
            artworkUri = playlist.pistes.firstOrNull()?.artworkUri,
            coverSeed = playlist.nom,
            showDuration = false,
            horizontalPadding = gouttiere,
        )
    }
    // Leur propre intitulé (PL2) : sans lui, elles suivraient les playlists du
    // compte sans que rien ne les en distingue.
    if (etat.intelligentes.isNotEmpty()) enteteDesIntelligentes(gouttiere)
    items(etat.intelligentes, key = { "intelligente-${it.id}" }, contentType = { "playlist" }) { intelligente ->
        TrackRow(
            title = intelligente.nom,
            subtitle = sousTitreDe(intelligente),
            durationMs = 0L,
            current = false,
            onClick = { actions.onOuvrirIntelligente(intelligente) },
            coverSeed = intelligente.nom,
            showDuration = false,
            horizontalPadding = gouttiere,
        )
    }
    // Une base illisible ne dit pas un compte vide : son avis est déjà dit.
    val rienAMontrer = etat.file == null && etat.playlists.isEmpty() && etat.intelligentes.isEmpty()
    if (rienAMontrer && !etat.illisible) {
        sectionVide("Aucune playlist sur ce compte.", gouttiere)
    }
}

private const val ILLISIBLES = "Les playlists du serveur n'ont pas pu être lues."

/** L'intitulé des playlists intelligentes, pleine largeur (PL2). */
private fun LazyGridScope.enteteDesIntelligentes(gouttiere: Dp) {
    item(key = "intelligentes-entete", span = { GridItemSpan(maxLineSpan) }) {
        Text(
            "Playlists intelligentes",
            style = MaterialTheme.typography.titleSmall,
            color = WaveFlowTheme.colors.ink2,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = gouttiere, end = gouttiere, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
        )
    }
}

/** Ce que dit la section à la place de ce qu'elle ne montre pas ; [message] fait la clé. */
private fun LazyGridScope.sectionVide(message: String, gouttiere: Dp) {
    item(key = "serveur-avis-$message", span = { GridItemSpan(maxLineSpan) }) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = WaveFlowTheme.colors.ink3,
            modifier = Modifier.padding(horizontal = gouttiere, vertical = 12.dp),
        )
    }
}

@Composable
private fun EnteteDuServeur(gouttiere: Dp, onCreer: (String) -> Unit) {
    var creer by rememberSaveable { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = gouttiere, end = gouttiere, top = 16.dp),
    ) {
        Text(
            "Sur le serveur",
            style = MaterialTheme.typography.titleMedium,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        SonicPill(text = "Nouvelle playlist", icon = Icons.Rounded.Add, onClick = { creer = true })
    }
    if (creer) {
        PlaylistNameDialog(
            title = "Nouvelle playlist sur le serveur",
            confirmLabel = "Créer",
            onConfirm = onCreer,
            onDismiss = { creer = false },
        )
    }
}

/**
 * Pourquoi [playlist] ne reçoit pas [trackId], ou `null` si elle le peut : le
 * titre y est déjà, ou elle est pleine. Le serveur refuse au-delà de
 * [TITRES_MAX] titres ; ses titres masqués, que la liste affichée ne compte
 * pas, restent à son contrôle.
 */
internal fun refusDAjout(playlist: PlaylistAffichee, trackId: String): String? = when {
    playlist.pistes.any { it.id == trackId } -> "Déjà dans la playlist"
    playlist.pistes.size >= TITRES_MAX -> "Pleine : 10 000 titres au plus"
    else -> null
}

/**
 * La feuille « Ajouter à une playlist du serveur » (PL15) : les playlists du
 * compte, sauf les créations en attente, et « Nouvelle playlist », qui la
 * crée avec le titre. Une playlist qui a déjà le titre le dit, et ne se
 * touche pas.
 */
@Composable
fun FeuilleDAjoutAuServeur(
    trackId: String,
    playlists: List<PlaylistAffichee>,
    onAjouter: (PlaylistAffichee) -> Unit,
    onCreerAvec: (nom: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var creer by remember { mutableStateOf(false) }
    WaveFlowSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "Ajouter à une playlist du serveur",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(12.dp))
            SheetOption(
                text = "Nouvelle playlist",
                interaction = Modifier.clickable { creer = true },
                leading = Icons.Filled.Add,
            )
            val cibles = playlists.filterNot { it.enAttente }
            if (cibles.isNotEmpty()) HorizontalDivider()
            cibles.forEach { playlist ->
                val refus = refusDAjout(playlist, trackId)
                SheetOption(
                    text = playlist.nom,
                    interaction = if (refus != null) {
                        Modifier
                    } else {
                        Modifier.clickable {
                            onAjouter(playlist)
                            onDismiss()
                        }
                    },
                    supporting = refus ?: trackCountLabel(playlist.pistes.size),
                    leading = Icons.AutoMirrored.Filled.PlaylistAdd,
                )
            }
        }
    }
    if (creer) {
        PlaylistNameDialog(
            title = "Nouvelle playlist sur le serveur",
            confirmLabel = "Créer",
            onConfirm = { nom ->
                onCreerAvec(nom)
                onDismiss()
            },
            onDismiss = { creer = false },
        )
    }
}
