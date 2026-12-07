package app.waveflow.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waveflow.suggestion.PisteDeLAppareil
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.ui.components.Artwork
import app.waveflow.ui.components.PlayButton
import app.waveflow.ui.player.rememberAtmosphere
import app.waveflow.ui.theme.WaveFlowTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * La suggestion du jour (S14 de `docs/suggestion-du-jour.md`), en vedette sans
 * être une affiche : sa pochette en tête, ombrée de sa lumière ; la sorte et
 * une raison courte ([line]) ; le titre et l'artiste ; le disque pour
 * l'écouter ; « Autre suggestion » pour en tirer une autre.
 */
@Composable
internal fun SuggestionOfTheDay(
    band: SuggestionBand,
    line: String?,
    onPlay: () -> Unit,
    onAnother: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    val shapes = WaveFlowTheme.shapes
    val piste = band.piste
    val nappe = rememberAtmosphere(piste.pochette)
    Column(modifier.padding(top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                SUGGESTION_LABEL,
                style = MaterialTheme.typography.labelSmall,
                color = colors.ink3,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onAnother) {
                Icon(Icons.Rounded.Refresh, contentDescription = ANOTHER_LABEL, tint = colors.ink2)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(
                piste.pochette,
                seed = piste.album ?: piste.titre,
                shape = shapes.tile,
                modifier = Modifier
                    .size(SUGGESTION_COVER)
                    .shadow(16.dp, shapes.tile, ambientColor = nappe, spotColor = nappe)
                    .clip(shapes.tile),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                line?.let {
                    // Trois lignes : à police doublée, deux coupaient la date
                    // d'ajout en son milieu, et la raison qui nomme l'artiste est
                    // plus longue encore.
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.ink2,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    piste.titre,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    piste.artisteAffiche,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink2,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            PlayButton(
                playing = false,
                buffering = false,
                onClick = onPlay,
                size = 44.dp,
                modifier = Modifier.playSemantics("Écouter ${piste.titre}", onPlay),
            )
        }
    }
}

/**
 * La ligne de la suggestion du jour : sa sorte et sa raison courte. Un morceau
 * qu'on vient d'écouter ne se dit plus « Jamais écouté » — la raison retenue au
 * tirage (S9) date d'avant.
 *
 * Le morceau déjà dans le lecteur n'a pas de ligne à dire ici : la carte de
 * lecture le montre, et la suggestion s'efface (`suggestionShownByCard`).
 *
 * @param recentIds les morceaux de l'appareil de l'historique récent ; une piste
 *   du serveur porte elle-même ce qu'en dit l'historique
 *   ([SuggestionBand.dansLHistorique]).
 */
internal fun suggestionLine(band: SuggestionBand, recentIds: Set<Long>): String? = when {
    band.kind == SorteDeSuggestion.JamaisEcoutee && band.ecouteeDepuis(recentIds) -> "Écouté récemment"
    else -> listOfNotNull(band.kindLabel, shortReason(band)).joinToString(" · ").ifEmpty { null }
}

/**
 * La raison d'une suggestion, en une ligne courte. Une jamais écoutée que sa
 * date d'ajout justifie n'a pas besoin de la date longue que le bureau écrit
 * (« Dans votre bibliothèque depuis le 28 novembre 2026, toujours pas
 * écouté ») : « ajouté le 28 nov. » suffit, à côté de sa sorte. Les autres
 * raisons — celle qui dit l'artiste déjà écouté comprise — sont déjà courtes,
 * et restent celles du bureau. La date est celle retenue au tirage
 * ([SuggestionBand.reasonAddedAtMs]), comme dans la raison longue, et non celle
 * du morceau : une suggestion épinglée la garde.
 */
internal fun shortReason(band: SuggestionBand, zone: ZoneId = ZoneId.systemDefault()): String? =
    when {
        band.reasonAddedAtMs != null ->
            // Insécables : « 28 nov. » ne se coupe pas en fin de ligne.
            "ajouté le " + SHORT_DATE.format(Instant.ofEpochMilli(band.reasonAddedAtMs).atZone(zone)).replace(' ', NBSP)
        else -> band.reason
    }

/** La piste de [this] a-t-elle été écoutée : récemment pour l'appareil, déjà pour le serveur (S24) ? */
private fun SuggestionBand.ecouteeDepuis(recentIds: Set<Long>): Boolean = when (val piste = piste) {
    is PisteDeLAppareil -> piste.song.id in recentIds
    else -> dansLHistorique
}

private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
private const val NBSP = ' '

/** Le surtitre de la suggestion. */
internal const val SUGGESTION_LABEL = "SUGGESTION DU JOUR"

/** Le libellé du bureau en français. */
internal const val ANOTHER_LABEL = "Autre suggestion"

private val SUGGESTION_COVER = 88.dp
