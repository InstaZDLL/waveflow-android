package app.waveflow.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Les formes de WaveFlow, nommées par leur **intention** plutôt que par leur
 * taille : un écran demande « une vignette », pas « 6 dp ».
 *
 * Sonic Editorial n'a qu'une échelle, la même dans les deux apparences : plus
 * l'objet est grand, plus son rayon l'est, sans jamais l'arrondir en galet.
 *
 * @property thumbnail une petite pochette dans une ligne (40 à 56 dp).
 * @property tile la pochette d'une tuile de grille ou de carrousel.
 * @property card une surface de contenu : une mise en avant, une carte.
 * @property cover la grande pochette : le lecteur, l'en-tête d'un album.
 * @property plate le lecteur réduit, posé au pied de l'écran.
 */
@Immutable
class WaveFlowShapes(
    val thumbnail: Shape,
    val tile: Shape,
    val card: Shape,
    val cover: Shape,
    val plate: Shape,
) {
    /** Un artiste : toujours un disque. */
    val portrait: Shape = CircleShape

    /** Boutons, pastilles, disques d'action, la recherche : bouts entièrement ronds. */
    val pill: Shape = CircleShape
}

/**
 * Sonic Editorial (`PocketShapes` du prototype) : la vignette 6 dp, la tuile
 * 10, la surface — carte et mini-lecteur — 14, la grande pochette 16.
 */
internal val SonicShapes = WaveFlowShapes(
    thumbnail = RoundedCornerShape(6.dp),
    tile = RoundedCornerShape(10.dp),
    card = RoundedCornerShape(14.dp),
    cover = RoundedCornerShape(16.dp),
    plate = RoundedCornerShape(14.dp),
)

/*
 * Les rôles de Material 3, que ses composants lisent seuls. Ce qui le lit est
 * relevé dans les jetons de material3 1.5, pour les composants employés :
 *
 * | Rôle         | Ce qui le lit                                 | Rayon | Intention        |
 * |--------------|-----------------------------------------------|-------|------------------|
 * | `extraSmall` | `OutlinedTextField`, `Snackbar`               | 10    | le champ         |
 * | `small`      | les puces, que l'application n'emploie pas    | 10    | la tuile         |
 * | `medium`     | `Card` ; le menu, à l'appel                   | 14    | la surface       |
 * | `large`      | aucun des composants employés                 | 16    | la grande pochette |
 * | `extraLarge` | `AlertDialog`, `ModalBottomSheet`             | 24    | la feuille       |
 *
 * `DropdownMenu` lit `extraSmall`, la forme du champ : l'écran qui l'ouvre lui
 * donne `medium`, celle d'une surface, comme le menu d'une ligne du prototype.
 */

internal val SonicMaterialShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)
