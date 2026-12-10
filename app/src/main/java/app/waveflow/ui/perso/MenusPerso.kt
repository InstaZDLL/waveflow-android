package app.waveflow.ui.perso

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.ui.components.RowAction

/**
 * Le favori et la note de chaque entité du serveur qu'un écran montre ;
 * `null` sans session (D23).
 */
typealias PersoDe = (EntiteDuServeur) -> PersoDeLEntite?

/** Sans session ni données personnelles : ni cœur, ni étoiles. */
val SANS_PERSO: PersoDe = { null }

/**
 * Les entrées du menu ⋮ d'une ligne de piste du serveur (D24, D25) : poser ou
 * retirer le favori, et « Noter… » ([onNoter] ouvre la feuille). Aucune sans
 * session.
 */
fun menuDePiste(perso: PersoDeLEntite?, onNoter: () -> Unit): List<RowAction> = perso?.let {
    listOf(
        RowAction(if (it.favori) "Retirer des favoris" else "Ajouter aux favoris", it.onBasculerFavori),
        RowAction("Noter…", onNoter),
    )
} ?: emptyList()

/**
 * La piste qu'un écran fait noter, et sa feuille : [ouvrir] la désigne, la
 * feuille se compose avec [Feuille]. Gardée par identifiant, et relue de
 * [persoDe] à chaque composition : la note montrée est celle du moment.
 */
class NotationDePiste internal constructor(
    private val lire: () -> Pair<String, String>?,
    private val ecrire: (Pair<String, String>?) -> Unit,
) {
    /** Ouvre la feuille pour la piste [id], de titre [titre]. */
    fun ouvrir(id: String, titre: String) = ecrire(id to titre)

    /** La feuille, si une piste est à noter et que la session est là. */
    @Composable
    fun Feuille(persoDe: PersoDe) {
        val (id, titre) = lire() ?: return
        // Sans session, la feuille ne se montre pas ; elle reviendrait avec elle.
        val perso = persoDe(EntiteDuServeur(SORTE_PISTE, id)) ?: return
        FeuilleDeNote(titre = titre, note = perso.note, onNoter = perso.onNoter, onDismiss = { ecrire(null) })
    }
}

/** Une [NotationDePiste] qui survit à une rotation. */
@Composable
fun rememberNotationDePiste(): NotationDePiste {
    // Une seule instance par composition : les lignes qui la reçoivent
    // peuvent sauter une recomposition.
    val piste = rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    return remember(piste) { NotationDePiste(lire = { piste.value }, ecrire = { piste.value = it }) }
}
