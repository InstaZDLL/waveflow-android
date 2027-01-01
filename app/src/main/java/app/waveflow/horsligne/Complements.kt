package app.waveflow.horsligne

import app.waveflow.data.local.ComplementEntity
import app.waveflow.data.local.EtatDeComplement
import app.waveflow.data.local.HorsLigneDao
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeComplement
import app.waveflow.model.Lyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Une pochette ou des paroles à demander au serveur, sous le compte de la piste qui les veut.
 *
 * @property copie la clé de la copie dont on demande les paroles : elles
 *   peuvent venir du fichier, et ne valent plus s'il est remplacé entre-temps (HO33).
 */
internal data class DemandeDeComplement(
    val compte: String,
    val sorte: SorteDeComplement,
    val cible: String,
    val copie: String? = null,
)

/** Ce que le serveur a rendu : rien, s'il a répondu qu'il n'en a pas. */
internal sealed interface ComplementRecu {
    data object Aucun : ComplementRecu

    class Pochette(val octets: ByteArray) : ComplementRecu

    class Paroles(val paroles: Lyrics) : ComplementRecu
}

/**
 * Les pochettes et les paroles des pistes gardées (HO27 de
 * `docs/hors-ligne.md`) : ce qui reste à demander, et ce qui est là.
 *
 * Une piste est gardée sans elles, et le reste : rien ici ne touche à son état.
 * S'appelle sous le verrou de [MoteurHorsLigne], qui fait les demandes.
 */
internal class Complements(private val dao: HorsLigneDao, private val pochettes: PochettesGardees) {

    /** Ceux qui ont échoué, et n'essaient plus avant le prochain réveil. */
    private val attendentUnReveil = mutableSetOf<DemandeDeComplement>()

    /** Une panne qui vaut pour tous : plus rien ne se demande avant le prochain réveil. */
    private var arretes = false

    fun reveiller() {
        attendentUnReveil.clear()
        arretes = false
    }

    /** Vrai s'il reste une pochette ou des paroles à demander pour [compte], maintenant ou plus tard. */
    suspend fun enAttente(compte: String): Boolean =
        dao.sansPochette(compte, nombre = 1, rang = 0).isNotEmpty() ||
            dao.sansParoles(compte, nombre = 1, rang = 0).isNotEmpty()

    /**
     * Le prochain à demander pour [compte], les pochettes d'abord, parmi les
     * pistes que [accorde] laisse partir ; `null` s'il n'y en a pas.
     */
    suspend fun prochain(compte: String, accorde: (PisteGardeeEntity) -> Boolean): DemandeDeComplement? {
        if (arretes) return null
        return premier(accorde, { rang -> dao.sansPochette(compte, PAGE, rang) }) { piste ->
            piste.fiche?.pochette?.let { DemandeDeComplement(compte, SorteDeComplement.POCHETTE, it) }
        } ?: premier(accorde, { rang -> dao.sansParoles(compte, PAGE, rang) }) { piste ->
            DemandeDeComplement(compte, SorteDeComplement.PAROLES, piste.pisteId, piste.cle)
        }
    }

    private suspend fun premier(
        accorde: (PisteGardeeEntity) -> Boolean,
        page: suspend (rang: Int) -> List<PisteGardeeEntity>,
        demande: (PisteGardeeEntity) -> DemandeDeComplement?,
    ): DemandeDeComplement? {
        var rang = 0
        do {
            val pistes = page(rang)
            pistes.filter(accorde).firstNotNullOfOrNull { piste ->
                demande(piste)?.takeIf { it !in attendentUnReveil }
            }?.let { return it }
            rang += PAGE
        } while (pistes.size == PAGE)
        return null
    }

    /** Garde ce que le serveur a rendu, si une piste le veut encore. */
    suspend fun ranger(demande: DemandeDeComplement, recu: ComplementRecu) {
        if (!voulu(demande)) return
        when (recu) {
            ComplementRecu.Aucun -> noter(demande, EtatDeComplement.ABSENT)
            is ComplementRecu.Paroles -> noter(demande, EtatDeComplement.GARDE, contenu = recu.paroles.enTexte())
            is ComplementRecu.Pochette -> try {
                withContext(Dispatchers.IO) { pochettes.ranger(demande.compte, demande.cible, recu.octets) }
                noter(demande, EtatDeComplement.GARDE)
            } catch (_: IOException) {
                arretes = true
            }
        }
    }

    /**
     * Note un échec. Une panne du réseau, du compte ou du disque ne compte pas
     * et arrête tout jusqu'au prochain réveil ; les autres se comptent, et la
     * piste finit par se passer du complément, comme en HO22.
     */
    suspend fun echouer(demande: DemandeDeComplement, raison: RaisonDEchec) {
        if (!raison.comptee) {
            arretes = true
            return
        }
        attendentUnReveil += demande
        if (!voulu(demande)) return
        val avant = dao.complement(demande.compte, demande.sorte.name, demande.cible)
        val essais = (avant?.essais ?: 0) + 1
        val etat = if (essais >= RaisonDEchec.ESSAIS_AU_PLUS) {
            EtatDeComplement.ABANDONNE
        } else {
            EtatDeComplement.A_REPRENDRE
        }
        // Celles d'avant un fichier modifié servent encore (HO33).
        noter(demande, etat, essais, avant?.contenu)
    }

    /** Efface ce que plus aucune piste ne demande. */
    suspend fun nettoyer() {
        dao.oublierLesComplementsOrphelins()
        val gardees = dao.complements(SorteDeComplement.POCHETTE.name).map { it.compte to it.cible }
        withContext(Dispatchers.IO) { pochettes.nettoyer(gardees) }
    }

    /**
     * Le contrôle du démarrage (HO11) : la base dit vrai des fichiers. Une
     * pochette perdue se redemande ; celle dont la ligne manque, après une base
     * recréée ou un processus tué, est reprise telle quelle.
     */
    suspend fun reconcilier() {
        val connues = dao.complements(SorteDeComplement.POCHETTE.name)
        val perdues = withContext(Dispatchers.IO) {
            connues.filter { it.etat == EtatDeComplement.GARDE.name && pochettes.fichier(it.compte, it.cible) == null }
        }
        // Déjà reçue une fois : l'accord ne vaut pas pour la redemander (HO15).
        // Des paroles encore dues attendront le Wi-Fi avec elle.
        perdues.forEach { dao.retirerLesAccords(it.compte, it.cible) }
        dao.retirerComplements(perdues)
        val nommees = connues.mapTo(mutableSetOf()) { it.compte to it.cible }
        val retrouvees = dao.toutes()
            .mapNotNull { piste -> piste.fiche?.pochette?.let { piste.compte to it } }
            .distinct()
            .filter { it !in nommees }
            .filter { (compte, empreinte) ->
                withContext(Dispatchers.IO) { pochettes.fichier(compte, empreinte) != null }
            }
        for ((compte, empreinte) in retrouvees) {
            noter(DemandeDeComplement(compte, SorteDeComplement.POCHETTE, empreinte), EtatDeComplement.GARDE)
        }
        nettoyer()
    }

    /** Ce qu'on sait des paroles de [piste] ; `null` si rien n'a encore été demandé, ou n'a abouti. */
    suspend fun paroles(compte: String, piste: String): ParolesGardees? {
        val ligne = dao.complement(compte, SorteDeComplement.PAROLES.name, piste) ?: return null
        return when (ligne.etat) {
            EtatDeComplement.ABSENT.name -> ParolesGardees(paroles = null)
            // À redemander, celles d'avant servent encore.
            else -> ligne.contenu?.let(::parolesDe)?.let(::ParolesGardees)
        }
    }

    private suspend fun voulu(demande: DemandeDeComplement): Boolean =
        dao.complementDemande(demande.compte, demande.sorte.name, demande.cible) &&
            (demande.copie == null || dao.pistesDe(demande.compte, demande.cible).any { it.cle == demande.copie })

    private suspend fun noter(
        demande: DemandeDeComplement,
        etat: EtatDeComplement,
        essais: Int = 0,
        contenu: String? = null,
    ) = dao.rangerComplement(
        ComplementEntity(demande.compte, demande.sorte.name, demande.cible, etat.name, essais, contenu),
    )

    private companion object {
        const val PAGE = 100
    }
}
