package app.waveflow.ui.perso

import app.waveflow.data.local.FicheEntity
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.NOTE_MAX
import app.waveflow.data.remote.SORTE_ALBUM
import app.waveflow.data.remote.SORTE_ARTISTE
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.playback.LectureEnCours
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
    /** Le compte que l'écran montre, sous lequel les actions s'écrivent (D24). */
    val compte: String,
    /**
     * « Ajouter à une playlist du serveur », pour une piste ; `null` ailleurs
     * (`docs/playlists-du-serveur.md`, PL15).
     */
    val onAjouterAUnePlaylist: (() -> Unit)? = null,
    /** « Partager le lien » (PL19) ; `null` quand l'écran n'a rien à partager. */
    val onPartager: (() -> Unit)? = null,
)

/**
 * Ce que [vue] dit de [entite], ou `null` sans session : sans compte ouvert,
 * ni cœur ni étoiles ne se montrent (D23). Les actions portent le compte de
 * [vue] : celui que l'écran montre, et pas celui qui serait ouvert quand
 * elles s'écrivent (D24).
 */
fun persoDe(
    vue: VueDesDonnees?,
    entite: EntiteDuServeur,
    onBasculerFavori: (compte: String, EntiteDuServeur) -> Unit,
    onNoter: (compte: String, EntiteDuServeur, Int) -> Unit,
): PersoDeLEntite? = vue?.let {
    PersoDeLEntite(
        favori = it.estFavori(entite),
        note = it.note(entite),
        onBasculerFavori = { onBasculerFavori(it.compte, entite) },
        onNoter = { note -> onNoter(it.compte, entite, note) },
        compte = it.compte,
    )
}

/** La piste du serveur derrière [mediaId], ou `null` pour une piste de l'appareil (D23). */
fun pisteDuServeur(mediaId: String?): EntiteDuServeur? =
    mediaId?.let(::pisteDuServeurDe)?.let { EntiteDuServeur(SORTE_PISTE, it) }

/**
 * Le favori et la note de la piste [mediaId] qui joue, ou `null` : pour une
 * piste de l'appareil, et pour une piste dont la [lecture] n'a pas commencé
 * sous le compte de [vue] — commencée sous un autre serveur, elle continue
 * après la connexion à celui-ci, et son identifiant ne dit rien ici (D23,
 * D24). Le compte est celui que le service a retenu au début de la lecture
 * (N3), pas celui ouvert maintenant ; une [lecture] d'une autre piste (le
 * service et l'écran ne se parlent pas au même instant) n'offre rien.
 */
fun persoDeLaPiste(
    mediaId: String?,
    lecture: LectureEnCours?,
    vue: VueDesDonnees?,
    persoDe: (EntiteDuServeur) -> PersoDeLEntite?,
): PersoDeLEntite? = pisteDuServeur(mediaId)
    ?.takeIf { vue != null && lecture != null && lecture.mediaId == mediaId && lecture.compte == vue.compte }
    ?.let(persoDe)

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
    /** Sans fiche, et l'observation des fiches est tombée : la ligne propose de réessayer (D27). */
    val ficheIndisponible: Boolean = false,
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
 * pas : la ligne attend la sienne (D1). Si l'observation des fiches est
 * tombée ([fichesEnPanne]), une ligne sans fiche est indisponible.
 */
fun pageDesFavoris(
    vue: VueDesDonnees,
    fiches: Map<EntiteDuServeur, FicheEntity>,
    fichesEnPanne: Boolean = false,
): PageDesFavoris {
    fun ligne(entite: EntiteDuServeur, cle: String, enAttente: Boolean = false, positionMs: Long? = null) =
        fiches[entite]?.takeIf { it.compte == vue.compte }.let { fiche ->
            LigneDeFavori(entite, fiche, cle, enAttente, positionMs, ficheIndisponible = fiche == null && fichesEnPanne)
                .takeUnless { fiche?.absente == true }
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
