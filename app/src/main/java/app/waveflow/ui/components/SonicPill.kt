package app.waveflow.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * Une action secondaire de Sonic Editorial, à étiquette, sur la `surface` :
 * les pastilles du dock, « Tout voir », « Réessayer », celles qui disent un
 * réglage actif. Choisie, elle prend l'accent.
 *
 * @param selected l'état d'une **bascule** (« Paroles ») ; nul pour un simple
 *   bouton, qui n'annonce alors aucun état — posé à faux, il ferait dire « non
 *   sélectionné » au lecteur d'écran.
 * @param compact la pastille serrée (28 dp) : elle ne réserve pas les 48 dp de
 *   la cible minimale dans sa mise en page, et Compose ne les lui rend qu'en
 *   partie au toucher — jamais sur ce qu'une cible voisine couvre déjà.
 * @param fullTouchTarget la pastille répond sur toute sa cible de 48 dp, et
 *   non sur son seul dessin : la cible est un bouton à part entière, que
 *   n'entame aucune voisine. Sans lui, `Surface(onClick)` réserve bien les
 *   48 dp dans la mise en page, mais seul le dessin répond, et Compose ne lui
 *   prête le reste que là où rien d'autre ne répond. La rangée d'état de Now
 *   Playing, posée entre le sillage et les commandes, en a besoin (#135).
 * @param description ce que dit le lecteur d'écran, quand l'étiquette seule ne
 *   suffit pas (« Tout voir » → « Voir tous les albums »).
 * @param maxLines les lignes que peut prendre l'étiquette, si elle vient
 *   d'ailleurs (le nom d'un fournisseur d'identité).
 */
@Composable
fun SonicPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    compact: Boolean = false,
    fullTouchTarget: Boolean = false,
    description: String? = null,
    maxLines: Int = 1,
) {
    val colors = WaveFlowTheme.colors
    val encre = if (selected == true) colors.accent else colors.ink2
    val etat = Modifier.semantics {
        role = Role.Button
        selected?.let { this.selected = it }
        description?.let { contentDescription = it }
    }
    if (fullTouchTarget) {
        // Le bouton est la cible entière ; le dessin s'y centre, et l'appui
        // s'y voit, dans sa forme.
        // Le clic se pose avant la taille minimale : placé après, comme dans
        // `Surface(onClick)`, il ne couvrirait que le dessin, centré dedans.
        val interactions = remember { MutableInteractionSource() }
        val cible = LocalMinimumInteractiveComponentSize.current.takeOrElse { 0.dp }
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .clickable(interactionSource = interactions, indication = null, onClick = onClick)
                .then(etat)
                .sizeIn(minWidth = cible, minHeight = cible),
        ) {
            PillContent(
                text = text,
                icon = icon,
                compact = compact,
                encre = encre,
                maxLines = maxLines,
                modifier = Modifier
                    .clip(WaveFlowTheme.shapes.pill)
                    .background(colors.surface)
                    .indication(interactions, ripple()),
            )
        }
        return
    }
    // `Surface(onClick)` impose 48 dp à sa mise en page ; une pastille
    // compacte ne les réserve pas.
    val minimum = if (compact) Dp.Unspecified else LocalMinimumInteractiveComponentSize.current
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minimum) {
        Surface(
            onClick = onClick,
            shape = WaveFlowTheme.shapes.pill,
            color = colors.surface,
            // Le `Surface(onClick)` de material3 ne pose pas le rôle.
            modifier = modifier.then(etat),
        ) {
            PillContent(text = text, icon = icon, compact = compact, encre = encre, maxLines = maxLines)
        }
    }
}

/** L'icône et l'étiquette d'une pastille, à sa hauteur et dans ses marges. */
@Composable
private fun PillContent(
    text: String,
    icon: ImageVector?,
    compact: Boolean,
    encre: Color,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = if (compact) 28.dp else 40.dp)
            .widthIn(min = if (compact) 28.dp else 40.dp)
            .padding(horizontal = if (compact) 10.dp else 16.dp),
    ) {
        icon?.let {
            Icon(
                it,
                contentDescription = null,
                tint = encre,
                modifier = Modifier.size(if (compact) 14.dp else 18.dp),
            )
            Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
        }
        Text(
            text = text,
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            color = encre,
            // Une étiquette trop longue (« Ensuite · » et un titre,
            // une grande police) finit par « … » : coupée net, elle
            // tombait au dernier mot entier et semblait complète.
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
