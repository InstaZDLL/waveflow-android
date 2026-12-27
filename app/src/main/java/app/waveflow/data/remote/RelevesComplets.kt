package app.waveflow.data.remote

import app.waveflow.data.local.Avancement
import app.waveflow.data.local.BibliothequeDuCatalogueEntity
import app.waveflow.data.local.LignesDuCatalogue
import app.waveflow.data.local.ListeDuCatalogue

/**
 * Les relevés complets d'une tournée : bibliothèque par bibliothèque, page par
 * page, chaque page écrite dans sa transaction (U14, U15).
 */
internal class RelevesComplets(private val lecture: LectureDuCatalogue) {

    private val dao = lecture.dao
    private val client = lecture.client

    suspend fun faire() {
        for (due in dao.bibliotheques(lecture.compte)) {
            if (!lecture.estPermis(due)) continue
            lecture.noter { it.copy(activite = ActiviteDuCatalogue.RELEVE) }
            relever(due.id)
        }
        // Un relevé fait sur un réseau non facturé répond à sa demande.
        val dues = dao.bibliotheques(lecture.compte).filter { it.releveDu }.map { it.id }.toSet()
        lecture.noter { if (it.demande?.bibliotheques.orEmpty().any(dues::contains)) it else it.copy(demande = null) }
    }

    /**
     * Relève [id] jusqu'à ce que sa tête n'ait pas bougé pendant la lecture, en
     * trois essais au plus (U15).
     */
    private suspend fun relever(id: String) {
        var tete = tete(id)
        while (tete != null) {
            val lue = lire(id, tete)
            tete = if (lue == null) null else tete(id)
            if (lue != null && tete == lue.tete) {
                lecture.ecrire { dao.publier(lue) }
                lecture.noter { it.sansAccordPour(id).copy(essais = it.essais - id) }
                tete = null
            }
        }
    }

    /** Un essai sur [tete] ; `null` s'il s'arrête avant sa dernière ligne. */
    private suspend fun lire(id: String, tete: Long): BibliothequeDuCatalogueEntity? =
        lecture.bibliotheque(id)?.let { reprendreOuCommencer(it, tete) }?.let { lireLesListes(it) }

    /** La tête du flux de [id] ; `null` si le compte n'y est plus. */
    private suspend fun tete(id: String): Long? =
        lecture.lireLesBibliotheques(lecture.accord?.transfert ?: Transfert())[id]

    /**
     * Le relevé interrompu, s'il a commencé sur [tete] ; sinon un nouveau,
     * depuis la première ligne.
     *
     * @return `null` après trois essais : la bibliothèque attend la prochaine
     *   occasion, son accord prend fin, et ce qui était lu, sans valeur, s'en va.
     */
    private suspend fun reprendreOuCommencer(
        bibliotheque: BibliothequeDuCatalogueEntity,
        tete: Long,
    ): BibliothequeDuCatalogueEntity? {
        val id = bibliotheque.id
        val essais = lecture.essais(id)
        if (bibliotheque.brouillon != null && bibliotheque.tete == tete) {
            lecture.noter { it.copy(essais = it.essais + (id to maxOf(essais, 1))) }
            return bibliotheque
        }
        if (essais >= ESSAIS) {
            lecture.ecrire { dao.abandonner(bibliotheque) }
            lecture.noter { it.sansAccordPour(id).copy(enPause = it.enPause + id, essais = it.essais - id) }
            return null
        }
        lecture.noter { it.copy(essais = it.essais + (id to essais + 1)) }
        return lecture.ecrire { dao.commencer(bibliotheque, tete) }
    }

    /** @return `null` si le réseau ou le plafond arrête le relevé entre deux pages. */
    private suspend fun lireLesListes(commencee: BibliothequeDuCatalogueEntity): BibliothequeDuCatalogueEntity? {
        var courante = commencee
        for (liste in ListeDuCatalogue.entries) {
            while (!courante.avancement(liste).finie) {
                courante = page(courante, liste) ?: return null
            }
        }
        return courante
    }

    /** Lit et écrit une page de [liste], à la taille que le réseau du moment permet. */
    private suspend fun page(
        bibliotheque: BibliothequeDuCatalogueEntity,
        liste: ListeDuCatalogue,
    ): BibliothequeDuCatalogueEntity? {
        val liaison = lecture.liaison
        val accord = lecture.accord
        if (liaison == Liaison.ABSENTE) throw ArretDuCatalogue(Arret.RESEAU)
        val limite = when {
            liaison == Liaison.LIBRE -> VolumeDuReleve.PAGE
            // Passé d'un réseau non facturé à un autre, sans accord : il attend.
            accord == null || bibliotheque.id !in accord.bibliotheques -> return null
            accord.reste <= 0 -> {
                redemander(accord)
                return null
            }
            else -> VolumeDuReleve.tailleDePage(accord.reste, accord.mesures.poids.reference(liste))
        }
        // Une page de 500 n'a pas été taillée pour le forfait : elle se coupe
        // si le réseau devient facturé, même sous un accord, et se redemande.
        val mesure = lecture.mesure(accord?.transfert ?: Transfert(), sansFacture = liaison == Liaison.LIBRE)
        val tranche = Tranche(offset = bibliotheque.avancement(liste).lus, limit = limite)
        val page = lecture.demander(mesure) { client.page(it, liste, bibliotheque.id, tranche, mesure) }
        accord?.mesures?.poids?.observer(liste, page.poids)
        val avancee = bibliotheque.avancee(
            liste,
            Avancement(lus = tranche.offset + page.nombre, finie = page.nombre < limite),
        )
        lecture.ecrire { dao.ecrireLaPage(avancee, page.fiches.duReleve(avancee)) }
        return avancee
    }

    /** Le plafond est atteint : l'accord prend fin, et un nouveau se demande sur ce qui reste (Q10). */
    private suspend fun redemander(accord: Accord) {
        val restantes = dao.bibliotheques(lecture.compte).filter { it.id in accord.bibliotheques }
        val lignes = ListeDuCatalogue.entries.associateWith { liste ->
            restantes.map { it.lignesRestantes(liste, accord.mesures.titres[it.id]) }.sommeConnue()
        }
        val volume = VolumeDuReleve.reste(lignes, accord.mesures.poids)
        val demande = DemandeDAccord(
            titres = restantes.map { accord.mesures.titres[it.id] }.sommeConnue(),
            volume = volume,
            plafond = VolumeDuReleve.plafond(volume),
            dejaRecu = accord.dejaRecu + accord.transfert.factures,
            bibliotheques = accord.bibliotheques,
            mesures = accord.mesures,
        )
        lecture.noter { it.copy(accord = null, demande = demande) }
    }

    /** Rien pour une liste finie ; `null` si on ne sait pas combien de titres elle suit. */
    private fun BibliothequeDuCatalogueEntity.lignesRestantes(liste: ListeDuCatalogue, titres: Long?): Long? {
        val avancement = avancement(liste)
        return if (avancement.finie) 0 else titres?.let { (it - avancement.lus).coerceAtLeast(0) }
    }

    private companion object {
        /** U15. */
        const val ESSAIS = 3
    }
}

/** Les fiches de la bibliothèque de [bibliotheque], sous son relevé en cours. */
private fun FichesRecues.duReleve(bibliotheque: BibliothequeDuCatalogueEntity): LignesDuCatalogue =
    pourLaCopie(bibliotheque, checkNotNull(bibliotheque.brouillon))

/**
 * Les fiches telles que la copie les range sous [releve] : celles de cette
 * bibliothèque seulement, et des titres, le fichier préféré (C2).
 */
internal fun FichesRecues.pourLaCopie(bibliotheque: BibliothequeDuCatalogueEntity, releve: Long) = LignesDuCatalogue(
    titres = titres.filter { it.bibliotheque == bibliotheque.id && it.versionDe == null }
        .map { it.pourLaCopie(bibliotheque.compte, releve) },
    albums = albums.filter { it.bibliotheque == bibliotheque.id }.map { it.pourLaCopie(bibliotheque.compte, releve) },
    artistes = artistes.filter { it.bibliotheque == bibliotheque.id }
        .map { it.pourLaCopie(bibliotheque.compte, releve) },
)

/** La somme, ou `null` si un des nombres manque. */
internal fun List<Long?>.sommeConnue(): Long? = if (any { it == null }) null else filterNotNull().sum()
