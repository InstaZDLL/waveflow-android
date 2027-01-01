package app.waveflow.horsligne

import androidx.media3.exoplayer.offline.Download
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.HorsLigneDao
import app.waveflow.data.local.MarqueEntity
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.etatLu

/**
 * Le contrôle du démarrage : les fiches disent-elles vrai des fichiers (HO11 de
 * `docs/hors-ligne.md`) ?
 *
 * Se fait avant que `DownloadManager` existe : rien d'autre n'écrit dans le
 * magasin pendant ce temps.
 */
internal class Reconciliation(
    private val dao: HorsLigneDao,
    private val magasin: MagasinHorsLigne,
) {

    suspend fun faire() {
        val telechargements = magasin.telechargements()
        if (!dao.marquee(MarqueEntity.RECONSTRUCTION_FINIE)) {
            dao.reconstruire(pistesDe(telechargements), System.currentTimeMillis())
        }
        val pistes = oublierLesRemplacees(dao.toutes().map { reprendre(it) })
        reparerLIndex(telechargements, pistes)
        effacerLesOrphelins(telechargements, pistes.mapNotNullTo(mutableSetOf()) { it.cle })
    }

    /**
     * Les pistes que décrit l'index de Media3, dans l'ordre où elles ont été
     * demandées. Un effacement en cours n'en est pas une.
     *
     * Une piste dont la version vient de changer peut y être deux fois : on
     * prend la copie entière, sinon la plus récente.
     */
    private fun pistesDe(telechargements: List<Download>): List<PisteGardeeEntity> = telechargements
        .filter { it.state != Download.STATE_REMOVING }
        .mapNotNull { relu -> DemandeDeTelechargement.lire(relu.request.data)?.takeIf { it.cle == relu.request.id } }
        .groupBy { it.compte to it.piste }
        .values
        .map { copies -> (copies.lastOrNull { magasin.estEntiere(it.cle, it.taille) } ?: copies.last()).enPiste() }

    /** Remet chaque piste dans l'état que disent ses octets. */
    private suspend fun reprendre(piste: PisteGardeeEntity): PisteGardeeEntity {
        val cle = piste.cle
        val taille = piste.taille
        val entiere = cle != null && taille != null && magasin.estEntiere(cle, taille)
        val relue = when {
            entiere -> piste.copy(etat = EtatDePiste.GARDEE.name, cause = null, essais = 0)
            piste.etatLu == EtatDePiste.GARDEE ->
                piste.copy(
                    etat = EtatDePiste.EN_ATTENTE.name,
                    cause = RaisonDEchec.COPIE_PERDUE.name,
                    accordMobile = false,
                )
            piste.etatLu == EtatDePiste.ECHEC -> piste
            // Remise à Media3 par un processus qui n'est plus là, ou d'un état
            // qu'on ne sait pas lire.
            else -> piste.copy(etat = EtatDePiste.EN_ATTENTE.name)
        }
        if (relue != piste) dao.modifier(relue)
        if (!entiere && cle != null && taille != null) magasin.preparerLaReprise(cle, taille)
        return relue
    }

    /**
     * Une nouvelle copie entière remplace l'ancienne (HO33), même si le
     * processus est mort avant de l'avoir noté. Ses octets partent ensuite avec
     * les autres orphelins.
     */
    private suspend fun oublierLesRemplacees(pistes: List<PisteGardeeEntity>): List<PisteGardeeEntity> {
        val entieres = pistes.filter { it.etatLu == EtatDePiste.GARDEE }
            .groupBy { it.compte to it.pisteId }
            .mapValues { (_, lignes) -> lignes.maxBy { it.id } }
        val (remplacees, restent) = pistes.partition { ligne ->
            entieres[ligne.compte to ligne.pisteId]?.let { ligne.id < it.id } == true
        }
        entieres.values.filter { entiere -> remplacees.any { it.pisteId == entiere.pisteId } }
            .forEach { val _ = dao.remplacer(it) }
        return restent
    }

    /**
     * Efface ce que plus aucune piste ne demande : un retrait interrompu, ou
     * les restes d'une ancienne version. N'est atteint qu'une fois la
     * reconstruction marquée finie, sans quoi une base recréée vide ferait tout
     * effacer.
     */
    private fun effacerLesOrphelins(telechargements: List<Download>, demandees: Set<String>) {
        telechargements.map { it.request.id }.filter { it !in demandees }.forEach(magasin::effacer)
        magasin.cache.keys.filter { it !in demandees }.forEach(magasin.cache::removeResource)
    }

    /**
     * Rend à Media3 une entrée juste pour chaque piste : sans elle, une copie
     * gardée ne se reconstruirait pas, et Media3 ne saurait pas l'effacer.
     *
     * Une piste retirée puis gardée de nouveau a pu laisser un effacement en
     * route, que Media3 reprendrait à sa création ; et une ligne illisible
     * n'est vue de personne. Une fiche qui a changé sans que l'index l'ait
     * appris (HO33) s'y récrit aussi.
     */
    private fun reparerLIndex(telechargements: List<Download>, pistes: List<PisteGardeeEntity>) {
        val justes = telechargements
            .filter { it.state != Download.STATE_REMOVING && it.state != Download.STATE_RESTARTING }
            .mapNotNull { DemandeDeTelechargement.lire(it.request.data)?.takeIf { lue -> lue.cle == it.request.id } }
            .associateBy { it.cle }
        for (piste in pistes) {
            val cle = piste.cle
            val juste = justes[cle]
            val ancienne = piste.etatLu == EtatDePiste.GARDEE && juste?.fiche != piste.fiche
            if (cle == null || (juste != null && !ancienne)) continue
            val demande = piste.demande(piste.remise.orEmpty())
            if (demande != null) {
                magasin.consigner(demande, entiere = piste.etatLu == EtatDePiste.GARDEE)
            } else {
                magasin.index.removeDownload(cle)
            }
        }
    }

    private fun DemandeDeTelechargement.enPiste() = PisteGardeeEntity(
        compte = compte,
        pisteId = piste,
        rendu = rendu,
        empreinte = empreinte,
        taille = taille,
        cle = cle,
        fiche = fiche,
    )
}
