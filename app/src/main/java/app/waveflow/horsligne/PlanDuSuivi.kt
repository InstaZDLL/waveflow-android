package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.PhotoDesGestes
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.SuiviEntity
import app.waveflow.data.local.enPistes
import app.waveflow.data.local.etatLu
import kotlin.math.abs
import kotlin.time.Duration.Companion.hours

/** Ce qu'une requête de `catalog/lookup` demande : 500 au plus de chaque sorte. */
internal data class LotDuSuivi(val titres: List<String>, val albums: List<String>)

/**
 * Ce qu'une relève donne à relire de la musique gardée (HO3 de
 * `docs/hors-ligne.md`).
 *
 * @property lots chaque piste d'un album gardé y est avec son album : un
 *   retrait se lit dans une seule réponse (HO4).
 * @property albums les albums gardés qu'ils demandent.
 * @property playlists les playlists gardées dont la dernière liste n'est pas le
 *   contenu, ou que le journal a perdues de vue.
 * @property suivies les bibliothèques dont une tête déjà retenue dirait que le
 *   serveur a été restauré : d'une autre, aucun retrait de playlist ne se juge.
 * @property suivis ce qu'il faudra retenir une fois tout relu.
 * @property complet faux après la seule relève du journal : sans les têtes, rien
 *   ne dit que le serveur n'a pas été restauré, et aucun retrait ne se juge.
 */
internal class PlanDuSuivi(
    val lots: List<LotDuSuivi>,
    val albums: List<GesteEntity>,
    val playlists: List<GesteEntity>,
    val suivis: List<SuiviEntity>,
    val suivies: Set<String> = emptySet(),
    val complet: Boolean = true,
) {
    val vide: Boolean get() = lots.isEmpty() && playlists.isEmpty() && suivis.isEmpty()
}

/**
 * Les têtes plus basses que celles déjà suivies, telles qu'elles sont à présent
 * et à refaire : le serveur vient d'une sauvegarde restaurée (HO4).
 */
internal fun PhotoDesGestes.reculs(tetes: Map<String, Long>): List<SuiviEntity> = suivis.values.mapNotNull { suivi ->
    tetes[suivi.bibliotheque]?.takeIf { it < suivi.tete }?.let { suivi.copy(tete = it, faitLeMs = 0) }
}

/**
 * Ce qu'il faut relire.
 *
 * Une bibliothèque dont la tête n'a pas bougé depuis le dernier passage n'a
 * rien de neuf : ses pistes ne se redemandent pas, sauf au bout d'un jour. Une
 * preuve vient toujours d'une lecture neuve : sauter une relecture ne fait que
 * la retarder. Ce qui est en suspens se redemande à chaque relève du catalogue.
 *
 * @param tetes la tête de chaque bibliothèque, lue avant ce plan ; `null` après
 *   la seule relève du journal, qui ne parle que des playlists.
 */
internal fun PhotoDesGestes.aRelire(tetes: Map<String, Long>?, maintenant: Long): PlanDuSuivi {
    val neuves = tetes.orEmpty().filter { (bibliotheque, tete) ->
        val suivi = suivis[bibliotheque]
        suivi == null || suivi.tete != tete || abs(maintenant - suivi.faitLeMs) >= UN_JOUR_MS
    }
    val aRetenir = neuves.filterKeys { bibliotheque -> pistes.any { it.fiche?.bibliotheque == bibliotheque } }
    val playlists = playlistsARelire(complet = tetes != null, catalogueNeuf = aRetenir.isNotEmpty())
    val suspendues = playlists.flatMapTo(mutableSetOf()) { geste ->
        val contenu = contenus[geste.id].orEmpty().toSet()
        val derniere = listes.getValue(geste.id).pistes.orEmpty().enPistes().toSet()
        val vues = listes.getValue(geste.id).vues.enPistes().toSet()
        // Jamais vue, ou tant que le journal a une suite, une piste absente n'en prouvera rien.
        val jugeable = tetes != null && listes.getValue(geste.id).auBout
        val aJuger = if (jugeable) (contenu - derniere) intersect vues else emptySet()
        aJuger + (derniere - contenu)
    }
    if (tetes == null) {
        return PlanDuSuivi(enLots(suspendues, emptyMap()), emptyList(), playlists, emptyList(), complet = false)
    }

    val aRelire = pistes.filter { piste ->
        // Sans fiche, sa bibliothèque ne se connaît pas encore.
        piste.introuvable || piste.fiche == null || piste.fiche.bibliotheque in neuves ||
            (piste.etatLu == EtatDePiste.ECHEC && piste.cause == RaisonDEchec.INTROUVABLE.name)
    }.mapTo(mutableSetOf()) { it.pisteId }
    val quittes = departs.mapTo(mutableSetOf()) { it.gesteId }
    val albums = gestes.filter { it.sorte == SorteDeGeste.ALBUM.name }.filter { geste ->
        val contenu = contenus[geste.id].orEmpty()
        // Vidé de ses pistes, il peut en recevoir d'autres.
        geste.introuvable || geste.id in quittes || contenu.isEmpty() || contenu.any { it in aRelire }
    }
    val parAlbum = albums.associate { it.cibleId to contenus[it.id].orEmpty().toSet() }
    return PlanDuSuivi(
        lots = enLots(aRelire + suspendues, parAlbum),
        albums = albums,
        playlists = playlists,
        suivis = aRetenir.map { (bibliotheque, tete) -> SuiviEntity(compte, bibliotheque, tete, maintenant) },
        suivies = suivis.keys intersect tetes.keys,
    )
}

/**
 * Les playlists gardées que leur dernière liste, ou son absence, fait relire.
 *
 * @param catalogueNeuf une bibliothèque gardée est à relire.
 */
private fun PhotoDesGestes.playlistsARelire(complet: Boolean, catalogueNeuf: Boolean): List<GesteEntity> =
    gestes.filter { it.sorte == SorteDeGeste.PLAYLIST.name }.filter { geste ->
        val liste = listes[geste.id] ?: return@filter false
        val derniere = liste.pistes?.enPistes()
        if (derniere == null) {
            // Sans liste, ce qui s'est ajouté ne se lit que dans la playlist (HO3). Le serveur n'y montre pas
            // un titre dont le disque est démonté : elle se relit encore quand le catalogue bouge. Vide, aucun
            // titre gardé ne dit plus que sa bibliothèque a bougé : elle se relit à chaque relève du catalogue.
            val aRelire = !liste.jugee || catalogueNeuf || contenus[geste.id].isNullOrEmpty()
            complet && aRelire && !geste.introuvable
        } else {
            (complet || !liste.jugee) && derniere != contenus[geste.id].orEmpty()
        }
    }

/**
 * Range [titres] et les pistes de [albums] en lots, chaque piste dans le même
 * que les albums qui la gardent. Un album trop long pour un lot se redemande
 * avec chacune de ses parties.
 */
internal fun enLots(titres: Set<String>, albums: Map<String, Set<String>>): List<LotDuSuivi> {
    val albumsDe = mutableMapOf<String, MutableSet<String>>()
    albums.forEach { (album, pistes) -> pistes.forEach { albumsDe.getOrPut(it) { mutableSetOf() } += album } }
    val lots = mutableListOf<LotDuSuivi>()
    var lotDeTitres = mutableListOf<String>()
    var lotDAlbums = mutableSetOf<String>()
    fun fermer() {
        if (lotDeTitres.isEmpty() && lotDAlbums.isEmpty()) return
        lots += LotDuSuivi(lotDeTitres, lotDAlbums.toList())
        lotDeTitres = mutableListOf()
        lotDAlbums = mutableSetOf()
    }
    fun ajouter(titre: String?, avec: Set<String>) {
        if (lotDeTitres.size >= PAR_LOT || (lotDAlbums + avec).size > PAR_LOT) fermer()
        if (titre != null) lotDeTitres += titre
        lotDAlbums += avec
    }
    // Les pistes d'un album se suivent, pour qu'il tienne dans le moins de lots possible.
    (albums.values.flatten().toSet() + titres).forEach { ajouter(it, albumsDe[it].orEmpty()) }
    albums.filterValues { it.isEmpty() }.keys.forEach { ajouter(titre = null, setOf(it)) }
    fermer()
    return lots
}

/**
 * Le contenu d'un geste après sa relecture : celui du serveur, dans son ordre,
 * et chaque piste de [avant] qui n'y est plus sans être [parties], derrière
 * celle qui la précédait, à sa place si elle y est plusieurs fois.
 */
internal fun fusionner(avant: List<String>, serveur: List<String>, parties: Set<String>): List<String> {
    val fusion = serveur.toMutableList()
    val rendues = serveur.toSet()
    val placees = mutableSetOf<String>()
    var place = -1
    for (piste in avant) {
        if (piste in parties && piste !in rendues) continue
        if (piste in rendues) {
            val suite = fusion.subList(place + 1, fusion.size).indexOf(piste)
            // Une fois de trop, elle ne ramène pas la suite derrière une place déjà passée.
            val dejaPlacee = !placees.add(piste)
            place = when {
                suite >= 0 -> place + 1 + suite
                dejaPlacee -> place
                else -> fusion.lastIndexOf(piste)
            }
        } else {
            fusion.add(++place, piste)
        }
    }
    return fusion
}

/** Le plus que `catalog/lookup` accepte d'une sorte. */
private const val PAR_LOT = 500

private val UN_JOUR_MS = 24.hours.inWholeMilliseconds
