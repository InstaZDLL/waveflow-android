package app.waveflow.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
 *   la cible minimale dans sa mise en page, et Compose ne les lui rend pas
 *   tous au toucher. Mesurée dans la rangée d'état de Now Playing (vitesse,
 *   veille, boucle), elle répond sur environ 30 dp de haut et 46 dp de large,
 *   et la rangée prend au sillage, au-dessus, une bande de 8 dp où c'est la
 *   pastille qui répond. Une issue à venir traite cette cible.
 * @param description ce que dit le lecteur d'écran, quand l'étiquette seule ne
 *   suffit pas (« Tout voir » → « Voir tous les albums »).
 */
@Composable
fun PocketPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    compact: Boolean = false,
    description: String? = null,
) {
    val colors = WaveFlowTheme.colors
    val encre = if (selected == true) colors.accent else colors.ink2
    // `Surface(onClick)` impose 48 dp à sa mise en page ; une pastille
    // compacte ne les réserve pas.
    val minimum = if (compact) Dp.Unspecified else LocalMinimumInteractiveComponentSize.current
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minimum) {
        Surface(
            onClick = onClick,
            shape = WaveFlowTheme.shapes.pill,
            color = colors.surface,
            modifier = modifier
                .semantics {
                    // Le `Surface(onClick)` de material3 ne pose pas le rôle.
                    role = Role.Button
                    selected?.let { this.selected = it }
                    description?.let { contentDescription = it }
                },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
