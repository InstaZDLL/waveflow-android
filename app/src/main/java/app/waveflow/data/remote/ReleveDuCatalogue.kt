package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.CatalogueDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes

/**
 * La relève du catalogue : elle tient la copie du compte ouvert à jour, par le
 * flux d'événements sur tout réseau, et par des relevés complets sur un réseau
 * non facturé ou sous un accord. Les règles U13 à U15 et C1 à C7 sont dans
 * `docs/bibliotheque-unifiee.md`.
 *
 * Tout se fait dans [tourner], une boucle pour le processus. Les gestes de
 * l'utilisateur changent [memoire] et réveillent la boucle ; ils n'appellent
 * jamais le serveur eux-mêmes. Une seule relève à la fois.
 *
 * Elle écrit par [ReleveDesDonnees.ecrire], sous le verrou de l'effacement d'un
 * compte : ce qu'elle a lu avant un effacement est jeté (D6 de
 * `docs/donnees-personnelles.md`).
 *
 * Les journaux ne nomment que la sorte d'une panne : le message d'une panne du
 * réseau peut porter l'adresse du serveur.
 *
 * @param liaisons le réseau du moment, puis chacun de ses changements.
 * @param maintenant une horloge qui ne recule pas, en millisecondes.
 */
@Suppress("TooManyFunctions") // Un geste public par action de l'avis, et les étapes d'une tournée.
class ReleveDuCatalogue internal constructor(
    private val dao: CatalogueDao,
    client: ClientDuCatalogue,
    private val session: ServerSessionRepository,
    donnees: ReleveDesDonnees,
    private val liaisons: Flow<EtatDeLiaison>,
    private val maintenant: () -> Long,
) {

    private val reveil = Channel<Unit>(Channel.CONFLATED)

    /** Une tournée à la fois : deux ne se partagent ni un curseur ni un `offset`. */
    private val travail = Mutex()

    private val liaisonVive = MutableStateFlow(EtatDeLiaison(Liaison.ABSENTE))
    internal val liaison: StateFlow<EtatDeLiaison> = liaisonVive.asStateFlow()

    private val memoireVive = MutableStateFlow(MemoireDuCatalogue())
    internal val memoire: StateFlow<MemoireDuCatalogue> = memoireVive.asStateFlow()

    /** Avancé par [reessayer] : une lecture de la copie tombée en panne repart. */
    private val relancesVives = MutableStateFlow(0)
    internal val relances: StateFlow<Int> = relancesVives.asStateFlow()

    private val moyens = MoyensDuCatalogue(dao, client, session, donnees, memoireVive, liaison)

    /** La boucle de relève, jusqu'à l'annulation de l'appelant. */
    suspend fun tourner() {
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) { ecouter() }
            while (true) {
                reveil.receive()
                tournee()
            }
        }
    }

    /** Suit le réseau et la session, qui réveillent la boucle ; à part pour s'éprouver sans elle. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal suspend fun ecouter() {
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.session.map { session.designee() != null }
                    .distinctUntilChanged()
                    // Sans session, rien n'attend le réseau : on ne le suit pas.
                    .flatMapLatest { ouverte -> if (ouverte) liaisons else flowOf(EtatDeLiaison(Liaison.ABSENTE)) }
                    .collect {
                        liaisonVive.value = it
                        reveiller()
                    }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.session.map { session.designee() }.collect {
                    adopter(it)
                    reveiller()
                }
            }
        }
    }

    /** La Bibliothèque s'ouvre : une relève part si la dernière date de plus de quinze minutes (U14). */
    fun bibliothequeOuverte() {
        val voulue = changer {
            val derniere = it.derniereReleve
            if (derniere != null && maintenant() - derniere <= SEUIL_MS) it else it.copy(fluxVoulu = true)
        }
        if (voulue) reveiller()
    }

    /**
     * « Tirer pour actualiser » : demande une relève par le flux sans attendre
     * le seuil, et en attend la fin. Elle ne demande rien d'autre : ni relevé
     * complet, ni estimation, ni accord (U14).
     *
     * Un relevé complet en cours peut durer des minutes, et l'avis de la
     * Bibliothèque le dit déjà : on ne l'attend pas.
     *
     * @param demandee la session que l'écran montrait au geste.
     */
    suspend fun actualiser(demandee: SessionDesignee): IssueDuFlux {
        val attente = CompletableDeferred<IssueDuFlux>()
        val prise = changer {
            if (it.session == demandee) it.copy(fluxVoulu = true, attentes = it.attentes + attente) else it
        }
        if (!prise) return IssueDuFlux.AUTRE_SESSION
        reveiller()
        return merge(
            flow { emit(attente.await()) },
            memoireVive.filter { it.activite == ActiviteDuCatalogue.RELEVE }
                // Le relevé qui suit cette relève-ci ne la cache pas.
                .map { if (attente.isCompleted) attente.await() else IssueDuFlux.APRES_LE_RELEVE },
        ).first()
    }

    /**
     * « Réessayer » : relance ce qui a échoué, l'estimation comme le reste
     * (U14), et la lecture de la copie si la base l'a refusée.
     */
    fun reessayer() {
        relancesVives.update { it + 1 }
        val _ = changer {
            val panne = it.panne
            val estimation = panne?.estimation == true
            it.copy(
                panne = null,
                estimationVoulue = it.estimationVoulue || estimation,
                fluxVoulu = it.fluxVoulu || panne == null || !panne.estimation || panne.flux,
            )
        }
        reveiller()
    }

    /**
     * « Relever maintenant » : estime le volume, puis pose une demande dans
     * l'état, que l'écran montre (U14). Rien ne se relève avant [accepter].
     * Un second appui pendant l'estimation n'en lance pas une deuxième.
     */
    fun releverMaintenant() {
        val _ = changer {
            if (it.accord != null || it.demande != null) it else it.copy(panne = null, estimationVoulue = true)
        }
        reveiller()
    }

    /**
     * Donne l'accord que [demande] propose. Une demande remplacée, déjà
     * répondue, ou d'une session fermée ne donne rien.
     *
     * @return vrai si l'accord est donné.
     */
    fun accepter(demande: DemandeDAccord): Boolean {
        val donne = changer {
            if (it.demande !== demande) {
                it
            } else {
                it.copy(
                    demande = null,
                    panne = null,
                    accord = Accord(
                        bibliotheques = demande.bibliotheques,
                        plafond = demande.plafond,
                        transfert = Transfert(),
                        dejaRecu = demande.dejaRecu,
                        mesures = demande.mesures,
                    ),
                    essais = it.essais - demande.bibliotheques,
                    enPause = it.enPause - demande.bibliotheques,
                )
            }
        }
        if (donne) reveiller()
        return donne
    }

    /** Referme [demande] : les relevés attendent toujours un réseau non facturé. */
    fun refuser(demande: DemandeDAccord) {
        val _ = changer { if (it.demande === demande) it.copy(demande = null) else it }
    }

    private fun reveiller() {
        val _ = reveil.trySend(Unit)
    }

    /** Prend [designee] pour session ; une autre session repart d'une mémoire neuve. */
    private fun adopter(designee: SessionDesignee?) {
        val avant = memoireVive.getAndUpdate { if (it.session == designee) it else MemoireDuCatalogue.de(designee) }
        if (avant.session != designee) avant.attentes.finir(IssueDuFlux.AUTRE_SESSION)
    }

    private fun List<CompletableDeferred<IssueDuFlux>>.finir(issue: IssueDuFlux) =
        forEach { val _ = it.complete(issue) }

    /** Un geste de l'utilisateur, qui ne vaut que pour la session ouverte. @return vrai si la mémoire a changé. */
    private fun changer(geste: (MemoireDuCatalogue) -> MemoireDuCatalogue): Boolean {
        adopter(session.designee())
        var change = false
        memoireVive.update { avant ->
            val apres = if (avant.session == null) avant else geste(avant)
            change = apres != avant
            apres
        }
        return change
    }

    /**
     * Une tournée : ce que la mémoire demande et que le réseau permet. Elle ne
     * lève que l'annulation ; une panne se range dans la mémoire.
     */
    internal suspend fun tournee() = travail.withLock {
        val designee = session.designee()
        adopter(designee)
        if (designee != null) {
            // Les demandes se prennent en une fois : celle qui arrive pendant
            // la tournée en vaut une autre. L'estimation, elle, reste voulue
            // jusqu'à son issue : un second appui n'en lance pas une autre.
            val prise = memoireVive.getAndUpdate {
                if (it.session == designee) it.copy(fluxVoulu = false, attentes = emptyList()) else it
            }
            if (prise.session == designee) {
                Tournee(designee, prise).garder()
                memoireVive.update {
                    if (it.session == designee) it.copy(activite = ActiviteDuCatalogue.REPOS) else it
                }
            }
        }
    }

    /** Une tournée de la session [designee], pour ce que [prise] demandait. */
    private inner class Tournee(private val designee: SessionDesignee, private val prise: MemoireDuCatalogue) {

        private val depart = liaisonVive.value

        /** Une panne se retente sur un autre réseau (C7). */
        private val panneARetenter = prise.panne?.takeIf { it.liaison != depart }

        private var fluxAFaire = prise.fluxVoulu || panneARetenter?.flux == true

        /** Faux dès qu'elle a son issue : une demande reçue ensuite est une autre, que cette tournée laisse. */
        private var estimationAFaire = prise.estimationVoulue

        private var lecture: LectureDuCatalogue? = null

        /** Ceux qui attendent la relève par le flux ; vide dès qu'ils ont leur réponse, ou que la suivante les a. */
        private var attentes = prise.attentes

        suspend fun garder() {
            try {
                faire()
            } catch (annulee: CancellationException) {
                throw annulee
            } catch (arret: ArretDuCatalogue) {
                Log.i(TAG, "Relève du catalogue arrêtée : ${arret.raison}")
                if (arret.raison == Arret.RESEAU) {
                    redemander()
                } else {
                    noter { it.estimee() }
                    repondre(IssueDuFlux.AUTRE_SESSION)
                }
            } catch (panne: ServerException) {
                Log.i(TAG, "Relève du catalogue sans suite : ${panne.javaClass.simpleName}")
                tomber(PanneDuCatalogue.SERVEUR)
            } catch (panne: SQLiteException) {
                Log.w(TAG, "Copie du catalogue refusée : ${panne.javaClass.simpleName}")
                tomber(PanneDuCatalogue.TELEPHONE)
            } catch (panne: Exception) {
                Log.w(TAG, "Relève du catalogue interrompue : ${panne.javaClass.simpleName}")
                tomber(PanneDuCatalogue.TELEPHONE)
            }
        }

        private fun repondre(issue: IssueDuFlux) {
            attentes.finir(issue)
            attentes = emptyList()
        }

        /** Le réseau a manqué : ce qui restait à faire attend qu'il en vienne un (C7). */
        private fun redemander() {
            // Un autre réseau est déjà là : la tournée qu'il réveille répondra.
            val reportees = if (liaisonVive.value.liaison == Liaison.ABSENTE) emptyList() else attentes
            noter {
                when {
                    // La confirmation ne s'ouvre pas longtemps après l'appui.
                    // Une relève par le flux demandée depuis reste voulue, avec ceux qui l'attendent.
                    estimationAFaire -> it.estimee().copy(
                        fluxVoulu = it.fluxVoulu || fluxAFaire,
                        panne = enPanne(PanneDuCatalogue.SERVEUR),
                    )
                    fluxAFaire -> it.copy(fluxVoulu = true)
                    else -> it
                }.let { apres -> apres.copy(attentes = apres.attentes + reportees) }
            }
            if (reportees.isEmpty()) {
                repondre(IssueDuFlux.SANS_RESEAU)
            } else if (memoireVive.value.session != designee) {
                repondre(IssueDuFlux.AUTRE_SESSION)
            }
        }

        private fun tomber(cause: PanneDuCatalogue) {
            noter { it.estimee().copy(panne = enPanne(cause)) }
            repondre(if (cause == PanneDuCatalogue.SERVEUR) IssueDuFlux.INJOIGNABLE else IssueDuFlux.ECHEC)
        }

        /**
         * Elle retient le réseau de la dernière requête, pas celui où sa
         * réponse est arrivée : il a pu changer entre les deux (C7).
         */
        private fun enPanne(cause: PanneDuCatalogue) = Panne(
            cause = cause,
            liaison = lecture?.derniereLiaison ?: depart,
            flux = fluxAFaire,
            estimation = estimationAFaire,
        )

        /** L'estimation que cette tournée a prise a son issue ; celle demandée depuis attend toujours. */
        private fun MemoireDuCatalogue.estimee() =
            if (estimationAFaire) copy(estimationVoulue = false) else this

        private fun noter(changement: (MemoireDuCatalogue) -> MemoireDuCatalogue) =
            memoireVive.update { if (it.session == designee) changement(it) else it }

        private suspend fun faire() {
            oublierLesFinis()
            if (!aFaire()) return
            if (depart.liaison == Liaison.ABSENTE) throw ArretDuCatalogue(Arret.RESEAU)
            val lecture = moyens.ouvrir(designee) ?: throw ArretDuCatalogue(Arret.SESSION)
            this.lecture = lecture
            if (fluxAFaire) suivreLeFlux(lecture)
            if (estimationAFaire && surReseauFacture()) {
                noter { it.copy(activite = ActiviteDuCatalogue.ESTIMATION) }
                val demande = EstimationDuCatalogue(lecture).demande()
                noter { it.estimee().copy(demande = demande) }
            } else {
                // Le réseau n'est pas facturé : le relevé part sans estimation, et l'état le dit.
                noter { it.estimee() }
                estimationAFaire = false
                RelevesComplets(lecture).faire()
            }
            noter { it.copy(panne = null) }
        }

        /** Le réseau du moment : il a pu changer pendant le flux, et l'estimation demandée se perdrait. */
        private fun surReseauFacture(): Boolean {
            val liaison = liaisonVive.value.liaison
            if (liaison == Liaison.ABSENTE) throw ArretDuCatalogue(Arret.RESEAU)
            return liaison == Liaison.FACTUREE
        }

        /**
         * Un accord ne nomme que des relevés encore dus. Donné à l'instant où
         * l'un d'eux aboutit sur un réseau non facturé, il le nommerait encore :
         * il ne finirait pas, et servirait à un relevé que personne n'a
         * accepté (Q10).
         */
        private suspend fun oublierLesFinis() {
            val sue = memoireVive.value
            if (sue.accord == null && sue.demande == null) return
            val dues = dao.bibliotheques(designee.compte).filter { it.releveDu }
            noter { it.limiteeA(dues) }
        }

        private suspend fun suivreLeFlux(lecture: LectureDuCatalogue) {
            noter {
                it.copy(
                    derniereReleve = maintenant(),
                    essais = emptyMap(),
                    enPause = emptySet(),
                    activite = ActiviteDuCatalogue.FLUX,
                )
            }
            val tetes = lecture.lireLesBibliotheques(Transfert())
            FluxDuCatalogue(lecture).suivre(tetes)
            fluxAFaire = false
            lecture.musique.catalogueReleve(designee.compte, tetes)
            repondre(IssueDuFlux.FAITE)
        }

        /**
         * Vrai si cette tournée a une raison d'appeler le serveur. Un relevé
         * dû n'en est pas une sur le réseau où il vient d'échouer, ni sur un
         * réseau facturé sans accord.
         */
        private suspend fun aFaire(): Boolean {
            if (fluxAFaire || prise.estimationVoulue) return true
            if (prise.panne != null && panneARetenter == null) return false
            return dao.bibliotheques(designee.compte).any(moyens::permis)
        }
    }

    companion object {
        private const val TAG = "ReleveDuCatalogue"

        /** U14 : l'âge d'une relève au-delà duquel l'ouverture de la Bibliothèque en relance une. */
        private val SEUIL_MS = 15.minutes.inWholeMilliseconds
    }
}
