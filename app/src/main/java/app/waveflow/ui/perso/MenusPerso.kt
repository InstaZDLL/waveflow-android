package app.waveflow.ui.perso

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 * retirer le favori, et « Noter… » ([onNoter] ouvre la feuille sous le compte
 * qu'il reçoit, celui que l'écran montre), puis l'ajout à une playlist du
 * serveur et le partage du lien quand l'écran les donne
 * (`docs/playlists-du-serveur.md`, PL15, PL19). Aucune sans session.
 */
fun menuDePiste(perso: PersoDeLEntite?, onNoter: (compte: String) -> Unit): List<RowAction> = perso?.let {
    listOfNotNull(
        RowAction(if (it.favori) "Retirer des favoris" else "Ajouter aux favoris", it.onBasculerFavori),
        RowAction("Noter…") { onNoter(it.compte) },
        it.onAjouterAUnePlaylist?.let { ajouter -> RowAction("Ajouter à une playlist du serveur", ajouter) },
        it.onPartager?.let { partager -> RowAction("Partager le lien", partager) },
    )
} ?: emptyList()

/**
 * La piste qu'un écran fait noter, et sa feuille : [ouvrir] la désigne, la
 * feuille se compose avec [Feuille]. Gardée par identifiant, avec le compte
 * qui l'a ouverte, et relue de [persoDe] à chaque composition : la note
 * montrée est celle du moment.
 */
class NotationDePiste internal constructor(
    private val lire: () -> Triple<String, String, String>?,
    private val ecrire: (Triple<String, String, String>?) -> Unit,
) {
    /** Ouvre la feuille pour la piste [id], de titre [titre], sous [compte]. */
    fun ouvrir(compte: String, id: String, titre: String) = ecrire(Triple(compte, id, titre))

    /**
     * La feuille, si une piste est à noter et que son compte est celui que
     * l'écran montre. [sessionFermee] la ferme : une déconnexion, ou une
     * session tombée, ne la laisse pas revenir à la reconnexion. Sans
     * données à montrer le temps d'un chargement (la session qui se relit
     * après la mort du processus, la vue qui se relit), elle se cache et
     * revient avec elles. Sous un autre compte, elle se ferme : ses étoiles
     * écriraient sous celui-ci (D24, D25).
     */
    @Composable
    fun Feuille(persoDe: PersoDe, sessionFermee: Boolean) {
        val (compte, id, titre) = lire() ?: return
        val perso = persoDe(EntiteDuServeur(SORTE_PISTE, id))
        val ailleurs = perso != null && perso.compte != compte
        when {
            sessionFermee || ailleurs -> LaunchedEffect(Unit) { ecrire(null) }
            perso != null ->
                FeuilleDeNote(titre = titre, note = perso.note, onNoter = perso.onNoter, onDismiss = { ecrire(null) })
        }
    }
}

/** Une [NotationDePiste] qui survit à une rotation. */
@Composable
fun rememberNotationDePiste(): NotationDePiste {
    // Une seule instance par composition : les lignes qui la reçoivent
    // peuvent sauter une recomposition.
    val piste = rememberSaveable { mutableStateOf<Triple<String, String, String>?>(null) }
    return remember(piste) { NotationDePiste(lire = { piste.value }, ecrire = { piste.value = it }) }
}
