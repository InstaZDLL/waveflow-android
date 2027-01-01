package app.waveflow.horsligne

import app.waveflow.data.local.DepartDAlbumEntity
import app.waveflow.data.local.ListeDuJournalEntity
import app.waveflow.data.local.enPistes
import kotlin.time.Duration.Companion.minutes

/** Ce que le suivi conclut d'une piste qui n'a plus l'air d'être dans son geste. */
internal enum class Verdict {
    /** Rien ne le prouve : elle reste. */
    RESTE,

    /** Elle a l'air partie ; une relève suivante le dira (HO4). */
    A_CONFIRMER,

    /** C'est prouvé : ce geste ne la demande plus. */
    PARTIE,
}

/**
 * Ce qu'on sait d'une piste, sous le verrou du moteur, à l'instant d'écrire.
 *
 * @property rendue sa fiche dans un `catalog/lookup` qui a répondu en entier,
 *   parti après tout ce que dit [indice] ; `null` s'il ne la rend pas.
 */
internal data class Constat(
    val piste: String,
    val rendue: FicheDuSuivi?,
    val indice: Indice,
)

/** Ce qui fait croire la piste partie. */
internal sealed interface Indice {

    /**
     * La dernière liste du journal ne la porte pas.
     *
     * @property lue cette liste, telle qu'elle était avant le `lookup`.
     * @property enBase la même, relue à l'instant.
     * @property relue les pistes de la playlist, redemandée au serveur après le
     *   `lookup` ; `null` s'il ne l'a pas rendue, ou si on ne l'a pas demandée.
     * @property ecritureEnAttente une écriture du téléphone sur la playlist n'est
     *   pas encore revenue par la relève : elle peut y remettre la piste.
     * @property suivies voir [PlanDuSuivi.suivies].
     */
    data class HorsDeLaListe(
        val lue: ListeDuJournalEntity?,
        val enBase: ListeDuJournalEntity?,
        val relue: Set<String>?,
        val ecritureEnAttente: Boolean,
        val suivies: Set<String>,
    ) : Indice

    /**
     * Sa fiche ne la met plus dans la page de l'album.
     *
     * @property album l'album gardé.
     * @property albumRendu la réponse qui porte la piste porte aussi cet album.
     * @property page les pistes de l'album, redemandées au serveur ; `null` s'il
     *   ne l'a pas rendu, ou si on ne l'a pas demandé.
     * @property depart ce qu'une relève précédente en avait déjà dit.
     * @property prefereesEntieres les pistes que le geste garde entières, et que
     *   le serveur met dans cet album.
     */
    data class HorsDeLAlbum(
        val album: String,
        val albumRendu: Boolean,
        val page: Set<String>?,
        val depart: DepartDAlbumEntity?,
        val prefereesEntieres: Set<String>,
        val maintenant: Long,
    ) : Indice
}

/**
 * La seule règle qui laisse effacer une piste à la suite du serveur (HO4 de
 * `docs/hors-ligne.md`). Dans le doute, la piste reste : chaque chemin vers
 * [Verdict.PARTIE] nomme sa preuve.
 *
 * Elle suppose la session relue, sous le compte qui a lu, et le geste toujours
 * là : [Suivi] ne l'appelle pas sans eux.
 *
 * Elle ne juge que d'un geste : la piste ne s'efface que si plus aucun autre ne
 * la demande (HO2).
 */
internal fun preuveDuRetrait(constat: Constat): Verdict {
    if (constat.rendue == null) return Verdict.RESTE
    return when (val indice = constat.indice) {
        is Indice.HorsDeLaListe -> partieDeLaPlaylist(constat.piste, constat.rendue, indice)
        is Indice.HorsDeLAlbum -> partieDeLAlbum(constat.piste, constat.rendue, indice)
    }
}

/**
 * L'ordre est la preuve : montrée par le serveur, absente de la dernière liste
 * d'un journal lu jusqu'au bout, et encore rendue après elle, la piste n'a pas
 * été purgée. Un identifiant ne revient que d'une sauvegarde restaurée : la
 * playlist relue porte alors la piste, ou la tête de sa bibliothèque a reculé.
 */
private fun partieDeLaPlaylist(piste: String, rendue: FicheDuSuivi, indice: Indice.HorsDeLaListe): Verdict {
    val liste = indice.enBase ?: return Verdict.RESTE
    val derniere = liste.pistes?.enPistes()
    val prouve = liste == indice.lue && liste.auBout && !indice.ecritureEnAttente &&
        derniere != null && piste !in derniere &&
        piste in liste.vues.enPistes() && rendue.bibliotheque in indice.suivies &&
        indice.relue != null && piste !in indice.relue
    return if (prouve) Verdict.PARTIE else Verdict.RESTE
}

private fun partieDeLAlbum(piste: String, rendue: FicheDuSuivi, indice: Indice.HorsDeLAlbum): Verdict {
    // Un album réétiqueté disparaît avec son identifiant : ses pistes ne l'ont pas quitté (HO5).
    if (!indice.albumRendu || indice.page == null || piste in indice.page) return Verdict.RESTE
    val autre = rendue.albumId
    return when {
        autre == null -> Verdict.RESTE
        autre != indice.album -> {
            val depuis = indice.depart?.takeIf { it.album == autre }?.let { indice.maintenant - it.vueLeMs }
            // Un scan valide ses pistes par lots : entre deux, l'ancien album existe encore.
            if (depuis != null && depuis >= CONFIRMATION_MS) Verdict.PARTIE else Verdict.A_CONFIRMER
        }
        rendue.versionDe == null -> Verdict.RESTE
        // Partie avant que l'autre version soit là, elle laisserait un trou dans l'album.
        rendue.versionDe in indice.prefereesEntieres -> Verdict.PARTIE
        else -> Verdict.A_CONFIRMER
    }
}

/** Ce qui sépare au moins les deux relèves qui disent la même chose d'un album. */
internal val CONFIRMATION_MS = 15.minutes.inWholeMilliseconds
