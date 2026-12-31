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
        val pistes = dao.toutes()
        pistes.forEach { reprendre(it) }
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
    private suspend fun reprendre(piste: PisteGardeeEntity) {
        val cle = piste.cle
        val taille = piste.taille
        val entiere = cle != null && taille != null && magasin.estEntiere(cle, taille)
        val relue = when {
            entiere -> piste.copy(etat = EtatDePiste.GARDEE.name, cause = null, essais = 0)
            piste.etatLu == EtatDePiste.GARDEE ->
                piste.copy(etat = EtatDePiste.EN_ATTENTE.name, cause = RaisonDEchec.COPIE_PERDUE.name)
            piste.etatLu == EtatDePiste.ECHEC -> piste
            // Remise à Media3 par un processus qui n'est plus là, ou d'un état
            // qu'on ne sait pas lire.
            else -> piste.copy(etat = EtatDePiste.EN_ATTENTE.name)
        }
        if (relue != piste) dao.modifier(relue)
        if (!entiere && cle != null && taille != null) magasin.preparerLaReprise(cle, taille)
    }

    /**
     * Efface ce que plus aucune piste ne demande : un retrait interrompu, ou
     * les restes d'une ancienne version. N'est atteint qu'une fois la
     * reconstruction marquée finie, sans quoi une base recréée vide ferait tout
     * effacer.
     */
    private fun effacerLesOrphelins(telechargements: List<Download>, demandees: Set<String>) {
        for (relu in telechargements) {
            if (relu.request.id !in demandees) {
                magasin.effacer(relu.request.id)
            } else if (relu.state == Download.STATE_REMOVING || relu.state == Download.STATE_RESTARTING) {
                // Retirée, puis demandée de nouveau avant que l'effacement
                // n'aboutisse. Media3 le reprendrait à sa création, sous une
                // piste peut-être déjà dite gardée.
                magasin.index.removeDownload(relu.request.id)
            }
        }
        magasin.cache.keys.filter { it !in demandees }.forEach(magasin.cache::removeResource)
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
