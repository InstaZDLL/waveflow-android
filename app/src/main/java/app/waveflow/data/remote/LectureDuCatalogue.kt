package app.waveflow.data.remote

import app.waveflow.data.local.BibliothequeDuCatalogueEntity
import app.waveflow.data.local.CatalogueDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Ce que la relève du catalogue a sous la main, d'une tournée à l'autre. */
internal class MoyensDuCatalogue(
    val dao: CatalogueDao,
    val client: ClientDuCatalogue,
    val session: ServerSessionRepository,
    val donnees: ReleveDesDonnees,
    val memoire: MutableStateFlow<MemoireDuCatalogue>,
    val liaison: StateFlow<EtatDeLiaison>,
) {

    /** Vrai si le relevé complet de [bibliotheque] peut partir ou continuer sur le réseau du moment (U14). */
    fun permis(bibliotheque: BibliothequeDuCatalogueEntity): Boolean {
        val sue = memoire.value
        return bibliotheque.releveDu && bibliotheque.id !in sue.enPause && when (liaison.value.liaison) {
            Liaison.ABSENTE -> false
            Liaison.LIBRE -> true
            Liaison.FACTUREE -> sue.accord != null && bibliotheque.id in sue.accord.bibliotheques
        }
    }

    /**
     * Une lecture de la session [designee] ; `null` si elle n'est plus ouverte.
     *
     * L'époque du compte se lit avant le jeton : un effacement qui passerait
     * pendant qu'on l'obtient jette quand même la réponse (D6).
     */
    suspend fun ouvrir(designee: SessionDesignee): LectureDuCatalogue? {
        val effacement = donnees.effacement(designee.compte)
        val appel = session.authorize()?.takeIf { it.compte == designee.compte } ?: return null
        return LectureDuCatalogue(this, designee, JetonDeReleve(session, appel), effacement)
    }
}

/**
 * Ce qu'une tournée partage entre ses étapes : la session et l'époque du
 * compte où elle a commencé, son jeton, et de quoi lire et écrire sous eux.
 */
internal class LectureDuCatalogue(
    private val moyens: MoyensDuCatalogue,
    private val designee: SessionDesignee,
    private val jeton: JetonDeReleve,
    private val effacement: Int,
) {
    val compte: String get() = designee.compte
    val dao: CatalogueDao get() = moyens.dao
    val client: ClientDuCatalogue get() = moyens.client
    val musique: MusiqueGardee get() = moyens.donnees.musique
    val liaison: Liaison get() = moyens.liaison.value.liaison
    val accord: Accord? get() = memoire?.accord

    /** Le réseau où la dernière requête est partie ; `null` avant la première. */
    var derniereLiaison: EtatDeLiaison? = null
        private set
    private val memoire: MemoireDuCatalogue? get() = moyens.memoire.value.takeIf { it.session == designee }

    /** Les relevés de [bibliotheque] commencés depuis la dernière occasion (U15). */
    fun essais(bibliotheque: String): Int = memoire?.essais?.get(bibliotheque) ?: 0

    fun estPermis(bibliotheque: BibliothequeDuCatalogueEntity): Boolean = moyens.permis(bibliotheque)

    /** Change la mémoire de la session, si c'est encore elle. */
    fun noter(changement: (MemoireDuCatalogue) -> MemoireDuCatalogue) =
        moyens.memoire.update { if (it.session == designee) changement(it) else it }

    /** Une requête, tant que la session n'a pas changé. */
    suspend fun <T> demander(mesure: MesureDeRequete, requete: suspend (AuthorizedCall) -> T): T {
        val avant = moyens.liaison.value
        derniereLiaison = avant
        return try {
            jeton.appeler { envoyer(mesure) { requete(it) } }
        } catch (panne: ServerException.Unreachable) {
            // Le réseau a changé : le serveur n'y est pour rien (C7).
            throw if (moyens.liaison.value != avant) ArretDuCatalogue(Arret.RESEAU) else panne
        }
    }

    /**
     * Un envoi, le premier ou le second après un jeton refusé. La session se
     * vérifie aux deux : rouverte entre-temps, elle n'a pas donné l'accord.
     *
     * Une réponse en erreur se coupe aussi, et garde alors son statut : la
     * coupure passe avant lui, et avant le second essai.
     */
    private suspend fun <T> envoyer(mesure: MesureDeRequete, requete: suspend () -> T): T {
        if (moyens.session.designee() != designee) throw ArretDuCatalogue(Arret.SESSION)
        return try {
            requete()
        } catch (panne: ServerException) {
            throw arretDe(mesure.coupure) ?: panne
        }
    }

    /** Coupée par sa propre mesure, une requête n'a pas échoué. */
    private fun arretDe(coupure: Coupure?): Exception? = when (coupure) {
        Coupure.BUDGET -> BudgetDepasse()
        Coupure.RESEAU_FACTURE -> ArretDuCatalogue(Arret.RESEAU)
        null -> null
    }

    fun mesure(transfert: Transfert, budget: Long? = null, sansFacture: Boolean = false) =
        MesureDeRequete(transfert, { liaison }, budget, sansFacture)

    /**
     * Écrit sous le compte de la session, sauf s'il a été effacé depuis le
     * début de la tournée.
     */
    suspend fun <T : Any> ecrire(ecriture: suspend () -> T): T {
        var rendu: T? = null
        val ecrit = moyens.donnees.ecrire(compte, effacement) { rendu = ecriture() }
        return rendu?.takeIf { ecrit } ?: throw ArretDuCatalogue(Arret.SESSION)
    }

    /** Les bibliothèques du compte et leurs têtes ; la copie s'aligne sur elles. */
    suspend fun lireLesBibliotheques(transfert: Transfert, budget: Long? = null): Map<String, Long> {
        val mesure = mesure(transfert, budget)
        val recues = demander(mesure) { client.bibliotheques(it, mesure) }
        ecrire {
            val noms = dao.bibliotheques(compte).associate { it.id to it.nom }
            musique.garderLesBibliotheques(compte, recues.mapTo(mutableSetOf()) { it.id }, noms)
            dao.aligner(compte, recues.associate { it.id to it.name })
        }
        val tetes = recues.associate { it.id to it.tete }
        val dues = dao.bibliotheques(compte).filter { it.releveDu }
        noter { it.copy(tetes = tetes).limiteeA(dues) }
        return tetes
    }

    /** [id] telle que la base la garde ; `null` si le compte n'y est plus. */
    suspend fun bibliotheque(id: String): BibliothequeDuCatalogueEntity? =
        dao.bibliotheques(compte).firstOrNull { it.id == id }
}

/** Pourquoi une tournée s'arrête sans être en panne. */
internal enum class Arret { SESSION, RESEAU }

/** Arrête une tournée depuis une de ses étapes. */
internal class ArretDuCatalogue(val raison: Arret) : Exception("Relève arrêtée")

/** L'estimation a reçu tout ce qu'elle pouvait (Q14). */
internal class BudgetDepasse : Exception("Budget de l'estimation dépassé")
