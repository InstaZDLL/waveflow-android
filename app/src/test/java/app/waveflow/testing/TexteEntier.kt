package app.waveflow.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult

/**
 * Le texte de ce nœud tient entier dans la place qu'il a reçue : une seule
 * ligne, ni coupée en hauteur ni terminée par « … », dont le bord droit ne
 * dépasse pas sa boîte.
 *
 * Avec `maxLines = 1` et le retour à la ligne permis, un libellé trop long
 * passe à la ligne et la seconde ligne est coupée : `lineCount` vaut alors 1 et
 * la première ligne tient dans sa boîte. Seul `didOverflowHeight` le voit.
 * Avec `TextOverflow.Ellipsis`, c'est `isLineEllipsized(0)`.
 *
 * `hasVisualOverflow` ne convient pas : `didOverflowWidth` y compare la boîte
 * à la largeur offerte au paragraphe, et vaut vrai pour tout mot plus court
 * que la place offerte. Le nœud doit être celui du `Text` lui-même (arbre non
 * fusionné), et la classe de test tourner en `GraphicsMode.NATIVE` : sans
 * lui, Robolectric mesure le texte à quelques pixels de large.
 */
fun SemanticsNodeInteraction.texteEntier(): Boolean {
    val mises = mutableListOf<TextLayoutResult>()
    val _ = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(mises)
    val mise = mises.single()
    return mise.lineCount == 1 &&
        !mise.didOverflowHeight &&
        !mise.isLineEllipsized(0) &&
        mise.getLineRight(0) <= mise.size.width
}
