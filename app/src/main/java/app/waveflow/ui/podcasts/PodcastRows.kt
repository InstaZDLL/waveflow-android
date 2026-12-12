package app.waveflow.ui.podcasts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannel
import app.waveflow.model.PodcastEpisode
import app.waveflow.model.PodcastsDuServeur
import app.waveflow.playback.mediaId
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.RowAction
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TRACK_ROW_HEIGHT
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.bleed
import app.waveflow.ui.library.retryAction
import app.waveflow.ui.theme.WaveFlowTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * La vue des podcasts dans la grille de l'écran Serveur (`docs/podcasts.md`,
 * P1 à P4 et P11) : les actions de gestion pour qui peut gérer, les
 * « Derniers épisodes », puis les « Abonnements ».
 *
 * Tant qu'aucune lecture n'a abouti, la vue dit qu'elle se charge, ou son
 * échec avec « Réessayer » ; une relecture qui échoue garde ce qui est affiché
 * et le dit dessous (P2).
 */
internal fun LazyGridScope.podcastRows(
    vue: VueDesPodcasts,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: PodcastActions,
) {
    val apercu = vue.apercu
    val erreur = vue.erreur
    when {
        apercu == null && erreur != null -> pleine("podcasts-echec") {
            EmptyState(
                "Les podcasts n'ont pas pu être lus.",
                erreur,
                action = retryAction(actions.onOuvrirLaVue),
                horizontalPadding = 0.dp,
            )
        }
        apercu == null -> pleine("podcasts-attente") {
            EmptyState("Chargement des podcasts…", "Le serveur envoie ses abonnements.", horizontalPadding = 0.dp)
        }
        !apercu.active && apercu.abonnements.isEmpty() -> {
            pleine("podcasts-eteints") {
                EmptyState(
                    "Les podcasts ne sont pas activés sur ce serveur.",
                    "Un administrateur peut les activer depuis son administration.",
                    horizontalPadding = 0.dp,
                )
            }
            echecDeRelecture(erreur, actions)
        }
        else -> podcastsLus(vue, apercu, nowPlayingMediaId, gouttiere, actions)
    }
}

private fun LazyGridScope.podcastsLus(
    vue: VueDesPodcasts,
    apercu: PodcastsDuServeur,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: PodcastActions,
) {
    if (vue.gestion) {
        pleine("podcasts-gestion") { RangeeDeGestion(vue.demande, actions) }
    }
    vue.avis?.let { avis -> pleine("podcasts-avis") { Avis(avis, actions.onFermerLAvis) } }
    if (apercu.abonnements.isEmpty()) {
        pleine("podcasts-vide") {
            EmptyState(
                "Ce serveur n'a aucun abonnement.",
                if (vue.gestion) "Abonnez-vous à un flux avec « S'abonner »." else "Un administrateur peut en ajouter.",
                horizontalPadding = 0.dp,
            )
        }
    }
    if (vue.derniersParus.isNotEmpty()) {
        pleine("podcasts-derniers") { Section("Derniers épisodes") }
        items(
            vue.derniersParus,
            key = { "episode-${it.id}" },
            span = { GridItemSpan(maxLineSpan) },
            contentType = { "episode" },
        ) { episode ->
            EpisodeRow(
                episode = episode,
                avecAbonnement = true,
                current = episode.mediaId == nowPlayingMediaId,
                gestion = vue.gestion,
                actions = actions,
                horizontalPadding = gouttiere,
                modifier = Modifier.bleed(gouttiere),
            )
        }
    }
    if (apercu.abonnements.isNotEmpty()) {
        pleine("podcasts-abonnements") { Section("Abonnements") }
        items(
            apercu.abonnements,
            key = { "abonnement-${it.id}" },
            span = { GridItemSpan(maxLineSpan) },
            contentType = { "abonnement" },
        ) { abonnement ->
            AbonnementRow(abonnement, gouttiere, onClick = { actions.onOuvrirAbonnement(abonnement) })
        }
    }
    echecDeRelecture(vue.erreur, actions)
}

/** Une relecture qui a échoué, sous ce qui reste affiché, avec « Réessayer » (P2). */
private fun LazyGridScope.echecDeRelecture(erreur: String?, actions: PodcastActions) {
    if (erreur == null) return
    pleine("podcasts-pied") {
        EmptyState(
            "Les podcasts n'ont pas pu être relus.",
            erreur,
            action = retryAction(actions.onOuvrirLaVue),
            horizontalPadding = 0.dp,
        )
    }
}

/** Un élément qui prend toute la largeur de la grille. */
private fun LazyGridScope.pleine(key: String, content: @Composable LazyGridItemScope.() -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)
}

@Composable
private fun Section(titre: String) {
    SectionTitle(text = titre, modifier = Modifier.padding(top = 16.dp))
}

/**
 * Un épisode en ligne de titre (P4) : il se joue d'un toucher s'il est sur le
 * serveur ; sinon sa seconde ligne dit son état, et le toucher ne fait rien.
 * Qui peut gérer trouve « Télécharger sur le serveur » dans son menu (P11).
 *
 * @param avecAbonnement la seconde ligne nomme l'abonnement : dans les
 *   derniers parus, pas sur la page de l'abonnement.
 */
@Composable
internal fun EpisodeRow(
    episode: PodcastEpisode,
    avecAbonnement: Boolean,
    current: Boolean,
    gestion: Boolean,
    actions: PodcastActions,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
    showArtwork: Boolean = true,
) {
    val telechargeable = gestion && (episode.etat == EtatDEpisode.Absent || episode.etat == EtatDEpisode.EnEchec)
    TrackRow(
        title = episode.title,
        subtitle = ligneDEpisode(episode, avecAbonnement, ZoneId.systemDefault()),
        durationMs = episode.durationMs ?: 0L,
        showDuration = episode.durationMs != null,
        current = current,
        artworkUri = episode.artworkUri,
        showArtwork = showArtwork,
        coverSeed = episode.channelTitle,
        onClick = { if (episode.jouable) actions.onJouer(episode) },
        horizontalPadding = horizontalPadding,
        modifier = modifier,
        menu = if (telechargeable) {
            listOf(RowAction("Télécharger sur le serveur") { actions.onTelecharger(episode) })
        } else {
            emptyList()
        },
    )
}

/**
 * La seconde ligne d'un épisode (P4) : son abonnement s'il le faut, sa date de
 * parution, et son état s'il ne se joue pas.
 */
internal fun ligneDEpisode(episode: PodcastEpisode, avecAbonnement: Boolean, fuseau: ZoneId): String =
    listOfNotNull(
        episode.channelTitle.takeIf { avecAbonnement && it.isNotBlank() },
        episode.publishedAtMs?.let { DATE_DE_PARUTION.format(Instant.ofEpochMilli(it).atZone(fuseau)) },
        libelleDeLEtat(episode.etat),
    ).joinToString(" · ")

/** Ce que dit un épisode qui ne se joue pas ; rien pour celui qui se joue. */
internal fun libelleDeLEtat(etat: EtatDEpisode): String? = when (etat) {
    EtatDEpisode.Pret -> null
    EtatDEpisode.Absent -> "Pas encore sur le serveur"
    EtatDEpisode.EnTelechargement -> "Téléchargement sur le serveur…"
    EtatDEpisode.EnEchec -> "Le téléchargement a échoué"
}

/** « 3 déc. 2026 » : la date courte d'une parution. */
private val DATE_DE_PARUTION = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRENCH)

/** Un abonnement en ligne : sa pochette, son titre, ses épisodes ou son échec de lecture. */
@Composable
private fun AbonnementRow(abonnement: PodcastChannel, gouttiere: Dp, onClick: () -> Unit) {
    val colors = WaveFlowTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .bleed(gouttiere)
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_HEIGHT)
            .clickable(onClickLabel = "Ouvrir l'abonnement", onClick = onClick)
            .padding(horizontal = gouttiere, vertical = 6.dp),
    ) {
        Artwork(
            artworkUri = abonnement.artworkUri,
            seed = abonnement.title,
            shape = WaveFlowTheme.shapes.thumbnail,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                abonnement.title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                ligneDAbonnement(abonnement),
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** La seconde ligne d'un abonnement : son flux en échec, ou son nombre d'épisodes. */
internal fun ligneDAbonnement(abonnement: PodcastChannel): String = when {
    abonnement.enErreur -> "Le serveur n'a pas pu lire ce flux"
    abonnement.episodeCount == 1 -> "1 épisode"
    else -> "${abonnement.episodeCount} épisodes"
}

/** « S'abonner » et « Actualiser », pour qui peut gérer (P11). */
@Composable
private fun RangeeDeGestion(demande: DemandeDAbonnement, actions: PodcastActions) {
    var formulaire by rememberSaveable { mutableStateOf(false) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        SonicPill(
            text = "S'abonner",
            onClick = {
                formulaire = true
                actions.onOuvrirLeFormulaire()
            },
            compact = true,
            fullTouchTarget = true,
        )
        SonicPill(text = "Actualiser", onClick = actions.onActualiser, compact = true, fullTouchTarget = true)
    }
    if (formulaire) {
        FormulaireDAbonnement(
            demande = demande,
            onSAbonner = actions.onSAbonner,
            onFermer = {
                formulaire = false
                actions.onOublierLaDemande()
            },
        )
    }
}

/**
 * Le formulaire d'abonnement : l'adresse du flux, puis l'issue de la demande.
 * Il se ferme de lui-même quand l'abonnement a réussi ; un refus s'y dit, et
 * l'adresse reste à corriger (P11).
 */
@Composable
internal fun FormulaireDAbonnement(demande: DemandeDAbonnement, onSAbonner: (String) -> Unit, onFermer: () -> Unit) {
    var adresse by rememberSaveable { mutableStateOf("") }
    val enCours = demande == DemandeDAbonnement.EnCours
    LaunchedEffect(demande) {
        if (demande == DemandeDAbonnement.Reussie) onFermer()
    }
    AlertDialog(
        onDismissRequest = onFermer,
        title = { Text("S'abonner à un podcast") },
        text = {
            // Défilante : sur un petit écran, clavier ouvert, le champ et le
            // refus restent à portée.
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = adresse,
                    onValueChange = { adresse = it },
                    singleLine = true,
                    enabled = !enCours,
                    label = { Text("Adresse du flux") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                )
                when (demande) {
                    DemandeDAbonnement.EnCours -> Text("Le serveur lit le flux…")
                    is DemandeDAbonnement.Refusee -> Text(demande.message)
                    DemandeDAbonnement.Aucune, DemandeDAbonnement.Reussie -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(enabled = adresse.isNotBlank() && !enCours, onClick = { onSAbonner(adresse.trim()) }) {
                Text("S'abonner")
            }
        },
        dismissButton = {
            TextButton(onClick = onFermer) { Text("Annuler") }
        },
    )
}

/** L'échec d'une action de gestion, jusqu'à ce qu'on le ferme (P11). */
@Composable
internal fun Avis(message: String, onFermer: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onFermer) {
            Icon(Icons.Rounded.Close, contentDescription = "Fermer l'avis", tint = WaveFlowTheme.colors.ink2)
        }
    }
}
