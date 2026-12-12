package app.waveflow.ui.podcasts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.EtatDEpisode
import app.waveflow.playback.mediaId
import app.waveflow.ui.browse.CollectionKind
import app.waveflow.ui.browse.CollectionNotice
import app.waveflow.ui.browse.CollectionPage
import app.waveflow.ui.browse.failureNotice
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.server.SessionStatus
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La page d'un abonnement (`docs/podcasts.md`, P1, P2, P4, P11 et P13) : sa
 * pochette, son titre, sa description, puis ses épisodes, du plus récent au
 * plus ancien. Un épisode se joue seul : la page n'a ni Lire ni Aléatoire.
 *
 * Comme la page d'un album du serveur, elle attend la relecture de la session
 * et se relit dès qu'il y en a une ([onLoad]). Tant qu'un de ses épisodes se
 * télécharge sur le serveur, elle se fait relire ([onSuivre], P13) ; partir de
 * la page arrête ce suivi.
 *
 * @param gestion le compte peut gérer : « Se désabonner » dans la barre, et
 *   « Télécharger sur le serveur » sur les épisodes (P11).
 * @param onSuivre suit les téléchargements de l'abonnement ; la page l'annule
 *   en partant.
 */
@Composable
fun PodcastChannelScreen(
    channelId: String,
    page: PageDAbonnement,
    session: SessionStatus,
    gestion: Boolean,
    nowPlayingMediaId: String?,
    actions: PodcastActions,
    onBack: () -> Unit,
    onLoad: () -> Unit,
    onSuivre: suspend (String) -> Unit,
    onSeDesabonner: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    val charger by rememberUpdatedState(onLoad)
    val retour by rememberUpdatedState(onBack)
    val connectee = session == SessionStatus.Connected
    LaunchedEffect(channelId, connectee) { if (connectee) charger() }

    val sienne = page.id == channelId
    val detail = page.detail.takeIf { sienne }
    // Le suivi part quand un épisode se télécharge, et pas à chaque relecture :
    // il garderait sinon ses dix minutes au plus pour toujours (P13).
    val telechargement = detail?.episodes?.any { it.etat == EtatDEpisode.EnTelechargement } == true
    LaunchedEffect(channelId, telechargement) { if (telechargement) onSuivre(channelId) }
    LaunchedEffect(sienne, page.desabonne) { if (sienne && page.desabonne) retour() }

    val abonnement = detail?.abonnement
    CollectionPage(
        kind = CollectionKind.Album,
        title = abonnement?.title.orEmpty(),
        subtitle = null,
        artworkUri = abonnement?.artworkUri,
        meta = detail?.let { "Podcast · ${ligneDAbonnement(it.abonnement.copy(enErreur = false))}" },
        onPlay = null,
        onShuffle = null,
        notice = avisDeLaPage(page, sienne, session, onLoad),
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
        barActions = {
            if (gestion && abonnement != null) {
                MenuDAbonnement(titre = abonnement.title, onSeDesabonner = { onSeDesabonner(channelId) })
            }
        },
    ) { gouttiere, _ ->
        corpsDeLaPage(page, gestion, nowPlayingMediaId, actions, gouttiere, onLoad)
    }
}

@Suppress("LongParameterList") // Le corps partage l'état de toute la page.
private fun LazyListScope.corpsDeLaPage(
    page: PageDAbonnement,
    gestion: Boolean,
    nowPlayingMediaId: String?,
    actions: PodcastActions,
    gouttiere: Dp,
    onLoad: () -> Unit,
) {
    val detail = page.detail ?: return
    detail.abonnement.description?.takeIf { it.isNotBlank() }?.let { description ->
        item(key = "description") {
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = WaveFlowTheme.colors.ink2,
                maxLines = DESCRIPTION_LIGNES,
                modifier = Modifier.padding(horizontal = gouttiere, vertical = 8.dp),
            )
        }
    }
    page.avis?.let { avis ->
        item(key = "avis") {
            Box(Modifier.padding(horizontal = gouttiere)) { Avis(avis, actions.onFermerLAvis) }
        }
    }
    echecsDeLaPage(page, gouttiere, onLoad)
    if (detail.episodes.isEmpty()) {
        item(key = "vide") {
            EmptyState(
                title = "Aucun épisode ici.",
                detail = if (detail.abonnement.enErreur) {
                    "Le serveur n'a pas pu lire ce flux."
                } else {
                    "Le flux n'annonce encore aucun épisode."
                },
                horizontalPadding = gouttiere,
            )
        }
    } else {
        items(detail.episodes, key = { it.id }) { episode ->
            EpisodeRow(
                episode = episode,
                avecAbonnement = false,
                current = episode.mediaId == nowPlayingMediaId,
                gestion = gestion,
                actions = actions,
                horizontalPadding = gouttiere,
                showArtwork = false,
            )
        }
    }
}

/**
 * Les lectures qui ont échoué sous une page déjà affichée, chacune avec
 * « Réessayer », qui rouvre la page : celle-ci se relit, et relit aussi
 * l'aperçu tant qu'il manque (P2, P11).
 */
private fun LazyListScope.echecsDeLaPage(page: PageDAbonnement, gouttiere: Dp, onLoad: () -> Unit) {
    page.erreur?.let { erreur ->
        item(key = "relecture") {
            EmptyState(
                "La page n'a pas pu être relue.",
                erreur,
                action = retryAction(onLoad),
                horizontalPadding = gouttiere,
            )
        }
    }
    page.apercuIllisible?.let { erreur ->
        item(key = "apercu-illisible") {
            EmptyState(
                "Les actions de gestion n'ont pas pu être lues.",
                erreur,
                action = retryAction(onLoad),
                horizontalPadding = gouttiere,
            )
        }
    }
}

/**
 * Ce que la page dit à la place de sa liste : la session qui se relit, son
 * absence, un abonnement d'un autre serveur, sa lecture en cours ou son échec.
 * Rien dès qu'un détail est là.
 */
internal fun avisDeLaPage(
    page: PageDAbonnement,
    sienne: Boolean,
    session: SessionStatus,
    onRetry: () -> Unit,
): CollectionNotice? {
    val erreur = page.erreur
    return when {
        session == SessionStatus.Restoring -> ATTENTE
        session == SessionStatus.Closed || (sienne && page.sansSession) -> SANS_SESSION
        sienne && page.autreServeur -> AUTRE_SERVEUR
        sienne && page.detail != null -> null
        sienne && erreur != null && !page.chargement -> failureNotice(erreur, onRetry)
        else -> ATTENTE
    }
}

private val ATTENTE = CollectionNotice("Chargement de l'abonnement…", "Le serveur envoie ses épisodes.")

private val SANS_SESSION = CollectionNotice(
    "Aucune session serveur.",
    "Connectez-vous au serveur pour lire cet abonnement.",
)

private val AUTRE_SERVEUR = CollectionNotice(
    "Cet abonnement vient d'un autre serveur.",
    "Ouvrez-le depuis la vue Podcasts du serveur connecté.",
)

/** La description, en quelques lignes : la page est d'abord la liste des épisodes. */
private const val DESCRIPTION_LIGNES = 4

/**
 * Le menu de la barre d'un abonnement, pour qui peut gérer : « Se désabonner »,
 * après une confirmation qui dit que c'est pour tout le serveur (P11).
 */
@Composable
private fun MenuDAbonnement(titre: String, onSeDesabonner: () -> Unit) {
    var ouvert by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf(false) }
    val colors = WaveFlowTheme.colors
    Box {
        IconButton(onClick = { ouvert = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Options de l'abonnement", tint = colors.ink)
        }
        DropdownMenu(
            expanded = ouvert,
            onDismissRequest = { ouvert = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.floating,
        ) {
            DropdownMenuItem(
                text = { Text("Se désabonner", style = MaterialTheme.typography.bodyLarge, color = colors.ink) },
                onClick = {
                    ouvert = false
                    confirmation = true
                },
            )
        }
    }
    if (confirmation) {
        AlertDialog(
            onDismissRequest = { confirmation = false },
            title = { Text("Se désabonner") },
            text = {
                Text(
                    "Se désabonner de « $titre » ? C'est pour tous les comptes de ce serveur, " +
                        "et ses épisodes téléchargés y sont supprimés.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmation = false
                        onSeDesabonner()
                    },
                ) {
                    Text("Se désabonner")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmation = false }) { Text("Annuler") }
            },
        )
    }
}
