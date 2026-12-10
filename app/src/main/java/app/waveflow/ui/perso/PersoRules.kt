package app.waveflow.ui.perso

import app.waveflow.data.local.FicheEntity
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.NOTE_MAX
import app.waveflow.data.remote.SORTE_ALBUM
import app.waveflow.data.remote.SORTE_ARTISTE
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.suggestion.pisteDuServeurDe

/*
 * Les règles des données personnelles qui ne dessinent rien
 * (`docs/donnees-personnelles.md`, D23 à D26) : elles s'éprouvent sur la JVM.
 */

/**
 * Le favori et la note d'une entité du serveur, et ce qui les change : ce
 * qu'un écran reçoit pour montrer le cœur (D24) et « Noter… » (D25).
 */
data class PersoDeLEntite(
    val favori: Boolean,
    val note: Int,
    val onBasculerFavori: () -> Unit,
    val onNoter: (Int) -> Unit,
)

/**
 * Ce que [vue] dit de [entite], ou `null` sans session : sans compte ouvert,
 * ni cœur ni étoiles ne se montrent (D23).
 */
fun persoDe(
    vue: VueDesDonnees?,
    entite: EntiteDuServeur,
    onBasculerFavori: (EntiteDuServeur) -> Unit,
    onNoter: (EntiteDuServeur, Int) -> Unit,
): PersoDeLEntite? = vue?.let {
    PersoDeLEntite(
        favori = it.estFavori(entite),
        note = it.note(entite),
        onBasculerFavori = { onBasculerFavori(entite) },
        onNoter = { note -> onNoter(entite, note) },
    )
}

/** La piste du serveur derrière [mediaId], ou `null` pour une piste de l'appareil (D23). */
fun pisteDuServeur(mediaId: String?): EntiteDuServeur? =
    mediaId?.let(::pisteDuServeurDe)?.let { EntiteDuServeur(SORTE_PISTE, it) }

/** La piste [mediaId] que joue le lecteur, et le [compte] retenu pour elle. */
data class PisteEtCompte(val mediaId: String?, val compte: String?)

/**
 * Le compte de la piste en cours, après [avant], quand le lecteur joue
 * [maintenant].mediaId sous le compte ouvert [maintenant].compte : celui ouvert
 * quand elle a commencé (N3). Une nouvelle piste prend le compte ouvert ; la
 * même garde le sien, même si la session change ensuite. Une piste commencée
 * sans compte (la session se relit encore au démarrage) prend le premier qui
 * s'ouvre.
 */
fun pisteEtCompteApres(avant: PisteEtCompte?, maintenant: PisteEtCompte): PisteEtCompte = when {
    avant == null || avant.mediaId != maintenant.mediaId || avant.compte == null -> maintenant
    else -> avant
}

/**
 * Le favori et la note de la piste [mediaId] qui joue, ou `null` : pour une
 * piste de l'appareil, et pour une piste d'un autre compte que celui de [vue]
 * — commencée sous un autre serveur, elle continue après la connexion à
 * celui-ci, et son identifiant ne dit rien ici (D23, D24).
 */
fun persoDeLaPiste(
    mediaId: String?,
    compteDeLaPiste: String?,
    vue: VueDesDonnees?,
    persoDe: (EntiteDuServeur) -> PersoDeLEntite?,
): PersoDeLEntite? =
    pisteDuServeur(mediaId)?.takeIf { vue != null && compteDeLaPiste == vue.compte }?.let(persoDe)

/**
 * La note que pose le toucher de l'étoile [touchee], la note en cours étant
 * [courante] : toucher l'étoile de la note en cours l'efface (D25).
 */
fun noteApresToucher(courante: Int, touchee: Int): Int {
    require(touchee in 1..NOTE_MAX) { "Une étoile de 1 à $NOTE_MAX" }
    return if (touchee == courante) 0 else touchee
}

/** Ce que le lecteur d'écran dit d'une note. */
fun libelleDeLaNote(note: Int): String = when (note) {
    0 -> "Sans note"
    1 -> "1 étoile"
    else -> "$note étoiles"
}

/**
 * Une ligne de la page des favoris : une entité, et sa fiche quand elle est
 * connue (D27). Sans fiche, la ligne attend et la demande.
 *
 * @property positionMs la position du signet, pour une ligne de « Reprendre ».
 * @property cle unique dans sa section : une piste revient plusieurs fois dans
 *   l'historique.
 */
data class LigneDeFavori(
    val entite: EntiteDuServeur,
    val fiche: FicheEntity?,
    val cle: String,
    val enAttente: Boolean = false,
    val positionMs: Long? = null,
)

/** Les sections de la page des favoris (D26, D28, D29), dans leur ordre. */
data class PageDesFavoris(
    val reprendre: List<LigneDeFavori> = emptyList(),
    val titres: List<LigneDeFavori> = emptyList(),
    val albums: List<LigneDeFavori> = emptyList(),
    val artistes: List<LigneDeFavori> = emptyList(),
    val historique: List<LigneDeFavori> = emptyList(),
) {
    val vide: Boolean
        get() = reprendre.isEmpty() && titres.isEmpty() && albums.isEmpty() && artistes.isEmpty() &&
            historique.isEmpty()
}

/**
 * La page des favoris de [vue], fiches de [fiches] posées sur chaque ligne.
 * Une entité dont le serveur a répondu `404` ne s'affiche pas (D27) ; elle
 * reste en favori. Une fiche d'un autre compte que celui de [vue] ne se prend
 * pas : la ligne attend la sienne (D1).
 */
fun pageDesFavoris(vue: VueDesDonnees, fiches: Map<EntiteDuServeur, FicheEntity>): PageDesFavoris {
    fun ligne(entite: EntiteDuServeur, cle: String, enAttente: Boolean = false, positionMs: Long? = null) =
        fiches[entite]?.takeIf { it.compte == vue.compte }.let { fiche ->
            LigneDeFavori(entite, fiche, cle, enAttente, positionMs).takeUnless { fiche?.absente == true }
        }
    fun favorisDe(sorte: String) = vue.favoris
        .filter { it.entite.sorte == sorte }
        .mapNotNull { ligne(it.entite, it.entite.id, it.enAttente) }
    return PageDesFavoris(
        reprendre = vue.signets.mapNotNull {
            ligne(EntiteDuServeur(SORTE_PISTE, it.trackId), it.trackId, positionMs = it.positionMs)
        },
        titres = favorisDe(SORTE_PISTE),
        albums = favorisDe(SORTE_ALBUM),
        artistes = favorisDe(SORTE_ARTISTE),
        historique = vue.historique.mapNotNull {
            ligne(EntiteDuServeur(SORTE_PISTE, it.trackId), "${it.trackId}@${it.joueLeMs}")
        },
    )
}
