package app.waveflow.data.remote

import app.waveflow.data.local.ListeDuCatalogue

/**
 * L'estimation du volume qui précède « Relever maintenant » (U14, Q14). Elle
 * n'écrit rien de la copie, et ne reçoit pas plus que son budget sur un réseau
 * facturé.
 */
internal class EstimationDuCatalogue(private val lecture: LectureDuCatalogue) {

    private val client = lecture.client
    private val transfert = Transfert()

    private fun mesure() = lecture.mesure(transfert, VolumeDuReleve.BUDGET_DE_L_ESTIMATION)

    /** La demande à montrer ; `null` si aucun relevé complet n'attend. */
    suspend fun demande(): DemandeDAccord? {
        val connues = tantQueLeBudgetTient {
            lecture.lireLesBibliotheques(transfert, VolumeDuReleve.BUDGET_DE_L_ESTIMATION)
        }
        val dues = lecture.dao.bibliotheques(lecture.compte).filter { it.releveDu }.map { it.id }
        if (dues.isEmpty()) return null
        val nombres = if (connues == null) null else tantQueLeBudgetTient { compter(dues) }
        val poids = PoidsDesListes()
        // Sans le nombre de titres, le poids d'une ligne ne dirait rien (Q14).
        if (nombres != null) {
            val _ = tantQueLeBudgetTient { ListeDuCatalogue.entries.forEach { echantillonner(it, poids) } }
        }
        val titres = nombres?.values?.sum()
        val volume = VolumeDuReleve.reste(ListeDuCatalogue.entries.associateWith { titres }, poids)
        return DemandeDAccord(
            titres = titres,
            volume = volume,
            plafond = VolumeDuReleve.plafond(volume),
            dejaRecu = 0,
            bibliotheques = dues.toSet(),
            mesures = MesuresDuCatalogue(nombres.orEmpty(), poids),
        )
    }

    private suspend fun compter(bibliotheques: List<String>): Map<String, Long> = bibliotheques.associateWith { id ->
        val mesure = mesure()
        lecture.demander(mesure) { client.nombreDeTitres(it, id, mesure) }
    }

    private suspend fun echantillonner(liste: ListeDuCatalogue, poids: PoidsDesListes) {
        val mesure = mesure()
        val tranche = Tranche(offset = 0, limit = VolumeDuReleve.ECHANTILLON)
        val page = lecture.demander(mesure) { client.page(it, liste, bibliotheque = null, tranche, mesure) }
        poids.echantillonner(liste, page.poids)
    }

    /** @return `null` si le budget a coupé [lecture] ; ce qu'elle avait déjà rangé sert. */
    private suspend fun <T : Any> tantQueLeBudgetTient(lecture: suspend () -> T): T? = try {
        lecture()
    } catch (_: BudgetDepasse) {
        null
    }
}
