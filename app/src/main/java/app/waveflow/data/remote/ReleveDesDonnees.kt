package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.ChangementPerso
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.FicheEntity
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * La relève des données personnelles : l'instantané, puis le journal, projetés
 * dans la base par compte. Les règles D1 à D13 sont dans
 * `docs/donnees-personnelles.md`.
 *
 * La relève vit dans [tourner], une seule boucle pour le processus : deux
 * relèves ne lisent jamais le journal ensemble, et les réveils reçus pendant
 * l'une se fondent en une seule relève suivante (D11).
 *
 * Elle écrit sous le compte du jeton qui a lu, pas sous celui qui est ouvert
 * quand la réponse arrive (D6) ; et une réponse arrivée après l'effacement de
 * ce compte ([effacerLeCompte]) est jetée.
 *
 * @param effacerLaCopie efface la copie du catalogue d'un compte, qui a sa
 *   propre base (C1 de `docs/bibliotheque-unifiee.md`) ; aucune par défaut.
 * @param effacerLesReglages retire ce que les réglages gardent d'un compte (E4
 *   de la même note) ; rien par défaut.
 * @param musique ce que le téléphone garde de la musique du serveur, et ce que
 *   les deux relèves lui apprennent (HO4, HO32 et HO34 de `docs/hors-ligne.md`).
 */
class ReleveDesDonnees(
    private val dao: DonneesPersoDao,
    private val api: SynchroApi,
    private val session: ServerSessionRepository,
    private val effacerLaCopie: suspend (compte: String) -> Unit = {},
    private val effacerLesReglages: suspend (compte: String) -> Unit = {},
    internal val musique: MusiqueGardee = SansMusiqueGardee,
) {

    /** Ce qui relance une relève (D10). Un seul réveil en attente suffit. */
    private val reveil = Channel<Unit>(Channel.CONFLATED)

    /** Ceux qui attendent la fin d'une relève pas encore commencée ([relever]). */
    private val attentes = MutableStateFlow<List<CompletableDeferred<Issue>>>(emptyList())

    /**
     * Sérialise ce qui écrit la projection : une page de la relève, et
     * l'effacement d'un compte. Sous ce verrou, [effacements] dit si un
     * compte a été effacé depuis le début d'une relève (D6).
     */
    private val verrou = Mutex()

    /** Le nombre d'effacements de chaque compte. Lu et écrit sous [verrou]. */
    private val effacements = mutableMapOf<String, Int>()

    /** Comment finit une relève. */
    enum class Issue {
        /** Le curseur du compte est au bout du journal. */
        AJour,

        /** Pas de session : rien à relever. */
        SansSession,

        /** La relève n'a pas abouti ; elle reprendra au réveil suivant (D11). */
        Echec,

        /** De même, parce que le serveur n'a pas répondu. */
        Injoignable,
    }

    /** Relance une relève (D10). */
    fun reveiller() {
        reveil.trySend(Unit)
    }

    /**
     * Relance une relève (D10), et en attend la fin. Celle qui tourne déjà a pu
     * lire le journal trop tôt : c'est la suivante qui compte (D11).
     */
    suspend fun relever(): Issue {
        val attente = CompletableDeferred<Issue>()
        attentes.update { it + attente }
        reveiller()
        return try {
            attente.await()
        } finally {
            attentes.update { it - attente }
        }
    }

    /**
     * La boucle de relève, jusqu'à l'annulation de l'appelant.
     *
     * Une relève part à chaque réveil, et à chaque session qui s'ouvre : celle
     * qui est relue du disque au démarrage comme celle qu'on ouvre (D10). Pas
     * de minuteur : un échec attend le réveil suivant (D11).
     */
    suspend fun tourner() {
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.session
                    .map(::compteDe)
                    .distinctUntilChanged()
                    .filterNotNull()
                    .collect { reveiller() }
            }
            while (true) {
                reveil.receive()
                // Prises avant la relève : qui arrive pendant elle attend la suivante.
                val prises = attentes.getAndUpdate { emptyList() }
                val issue = releveGardee()
                prises.forEach { val _ = it.complete(issue) }
            }
        }
    }

    /**
     * Efface tout ce que [compte] garde sur le téléphone (D8 bis). Une relève
     * de ce compte en cours ne réécrit pas ce qu'elle a lu avant : elle le
     * jette (D6).
     *
     * Trois bases et un fichier de réglages, donc quatre écritures : la copie du
     * catalogue, les réglages, la musique gardée, puis le reste, même si l'une
     * d'elles refuse. Une panne repart alors vers l'appelant, et l'effacement entier reste à
     * reprendre (D8 ter) : effacer deux fois ne coûte rien.
     */
    suspend fun effacerLeCompte(compte: String) {
        verrou.withLock {
            effacements[compte] = (effacements[compte] ?: 0) + 1
            val copie = panneDe("Copie du catalogue") { effacerLaCopie(compte) }
            val reglages = panneDe("Réglages du compte") { effacerLesReglages(compte) }
            val gardee = panneDe("Musique gardée") { musique.effacerLeCompte(compte) }
            dao.effacerLeCompte(compte)
            (copie ?: reglages ?: gardee)?.let { throw it }
        }
    }

    /** Lance [effacer]. @return sa panne, en [SQLiteException], celle que la reprise attend. */
    private suspend fun panneDe(quoi: String, effacer: suspend () -> Unit): SQLiteException? = try {
        effacer()
        null
    } catch (annule: CancellationException) {
        throw annule
    } catch (panne: SQLiteException) {
        panne
    } catch (panne: Exception) {
        SQLiteException("$quoi : non effacé", panne)
    }

    /** Le nombre d'effacements de [compte], à lire avant une requête dont la réponse se range sous lui (D8 bis). */
    suspend fun effacement(compte: String): Int = verrou.withLock { effacements[compte] ?: 0 }

    /**
     * Range des fiches de [compte] lues au catalogue (D27), sous [verrou],
     * seulement s'il est le compte ouvert et n'a pas été effacé depuis
     * [effacement], lu avant la requête : la réponse d'une requête partie
     * avant l'effacement de ses données ne recrée rien, pas même après la
     * reconnexion au même compte (D8 bis).
     *
     * @return vrai si les fiches sont rangées.
     */
    suspend fun rangerLesFiches(compte: String, effacement: Int, fiches: List<FicheEntity>): Boolean =
        verrou.withLock {
            if (compteDe(session.session.value) != compte || (effacements[compte] ?: 0) != effacement) {
                Log.i(TAG, "Fiches d'une requête d'avant la déconnexion ou l'effacement : jetées")
                false
            } else {
                dao.rangerLesReponses(fiches.filter { it.compte == compte })
                true
            }
        }

    /**
     * Une relève : l'instantané si le compte n'a pas de curseur (D2), sinon le
     * journal page à page (D3), puis l'accusé (D13).
     *
     * Interne : seule la boucle de [tourner] l'appelle, une relève à la fois.
     * Une erreur du serveur, ou une session qui ne se renouvelle pas, la fait
     * échouer : la projection d'avant reste (D11).
     */
    internal suspend fun releve(): Issue = try {
        lireLeJournal()
    } catch (echec: ServerException) {
        sansSuite(echec)
    }

    private fun sansSuite(echec: ServerException): Issue {
        Log.i(TAG, "Relève sans suite", echec)
        return if (echec is ServerException.Unreachable) Issue.Injoignable else Issue.Echec
    }

    private suspend fun lireLeJournal(): Issue {
        // L'époque se lit avant le jeton : un effacement qui passerait pendant
        // qu'on l'obtient jette quand même la réponse (D6).
        val compte = compteDe(session.session.value) ?: return Issue.SansSession
        val effacement = verrou.withLock { effacements[compte] ?: 0 }
        // Avant toute lecture : ce que le serveur a reçu jusque-là, cette
        // relève le ramène (D16).
        val remisesJusqua = dao.derniereRemise(compte)
        val premier = autorise()?.takeIf { it.compte == compte } ?: return Issue.SansSession
        val cours = Cours(JetonDeReleve(session, premier), compte, effacement, remisesJusqua)
        musique.journalCommence()
        val depart = dao.curseur(compte)
        // Une panne d'ailleurs que du serveur (une réponse illisible, la base)
        // repart vers l'appelant, mais après l'accusé.
        var panne: Exception? = null
        val issue = try {
            var etape: Etape = Etape.Suite(depart)
            while (etape is Etape.Suite) {
                val curseur = etape.curseur
                etape = if (curseur == null) cours.instantane() else cours.page(apres = curseur)
            }
            (etape as Etape.Fin).issue
        } catch (echec: ServerException) {
            sansSuite(echec)
        } catch (annule: CancellationException) {
            throw annule
        } catch (autre: Exception) {
            panne = autre
            Issue.Echec
        }
        // Ce qui a été écrit l'est, quelle que soit la panne d'une lecture
        // suivante : l'accusé part pour le dernier curseur écrit, une fois
        // (D13).
        cours.dernierEcrit?.takeIf { it != depart }?.let { accuser(cours.jeton.courant, it) }
        panne?.let { throw it }
        if (issue == Issue.AJour) {
            val _ = ecrire(compte, effacement) { musique.noterLeBout(compte) }
            musique.journalReleve(compte)
        }
        return issue
    }

    /** Où en est une relève, d'une étape à la suivante. */
    private sealed interface Etape {

        /** Elle continue depuis [curseur] ; `null` : par un instantané. */
        data class Suite(val curseur: Long?) : Etape

        /** Elle s'arrête sur [issue]. */
        data class Fin(val issue: Issue) : Etape
    }

    /**
     * Une relève de [compte], commencée quand il en était à son
     * [effacement]-ième effacement (D6), et quand le serveur avait reçu ses
     * écritures jusqu'à [remisesJusqua] (D16).
     */
    private inner class Cours(
        val jeton: JetonDeReleve,
        val compte: String,
        val effacement: Int,
        val remisesJusqua: Long?,
    ) {

        private var instantaneLu = false

        /** Le dernier curseur écrit dans la base par cette relève ; `null` avant (D13). */
        var dernierEcrit: Long? = null
            private set

        /** L'instantané remplace toute la projection, en une transaction (D2, D5). */
        suspend fun instantane(): Etape {
            // Une seule fois par relève : un serveur qui expirerait aussitôt
            // le curseur de son propre instantané ferait tourner la boucle.
            if (instantaneLu) return Etape.Fin(Issue.Echec)
            instantaneLu = true
            val instantane = jeton.appeler { api.instantane(it.serverUrl, it.accessToken) }
            val ecrit = ecrire(compte, effacement) {
                // Un instantané ne dit pas ce que le journal aurait dit.
                musique.noterLInstantane(compte, instantane.playlists.mapTo(mutableSetOf()) { it.id })
                dao.remplacer(compte, instantane.pourLeCompte(compte), remisesJusqua)
            }
            if (!ecrit) return Etape.Fin(Issue.Echec)
            dernierEcrit = instantane.curseur
            return Etape.Suite(instantane.curseur)
        }

        /** Une page du journal, appliquée avec son curseur en une transaction (D3, D4). */
        suspend fun page(apres: Long): Etape {
            // Avant la requête : ce que le serveur avait déjà reçu, les playlists que
            // cette page relit le portent (PL5).
            val remisesAvant = dao.derniereRemise(compte)
            val page = try {
                jeton.appeler { api.changements(it.serverUrl, it.accessToken, apres, PAGE) }
            } catch (rejet: ServerException.Rejected) {
                if (rejet.httpCode != HTTP_CONFLICT || rejet.code != CURSOR_EXPIRED) throw rejet
                // D5 : le journal ne remonte plus jusque-là. L'instantané
                // remplacera toute la projection, en une transaction.
                Log.i(TAG, "Curseur expiré : la projection se reprend d'un instantané")
                return Etape.Suite(null)
            }
            val lus = page.changements.map(::lireChangement)
            return when {
                LectureDuJournal.Illisible in lus -> {
                    Log.w(TAG, "Changement illisible dans le journal : la projection se reprend d'un instantané")
                    Etape.Suite(null)
                }
                // Un curseur qui n'avance pas, avec des pages annoncées encore,
                // relirait la même page sans fin.
                page.encore && page.curseurSuivant <= apres -> Etape.Fin(Issue.Echec)
                // Avant la transaction de la page : une playlist qui ne se relit
                // pas fait échouer la relève, et rien de la page n'est écrit (PL5).
                else -> appliquer(page, changementsDe(lus), listesDe(lus), remisesAvant)
            }
        }

        /**
         * Chaque liste de [lus], dans l'ordre : ce qu'une playlist a contenu un
         * moment compte aussi, comme une liste illisible entre deux autres.
         */
        private fun listesDe(lus: List<LectureDuJournal>): List<Pair<String, List<String>?>> =
            lus.filterIsInstance<LectureDuJournal.PlaylistARelire>().map { it.id to it.trackIds }

        /**
         * Écrit [changements] et le curseur de [page] en une transaction (D3).
         * [listes] se range avant, dans sa propre base : le journal ne les
         * redonnera pas (HO4 de `docs/hors-ligne.md`).
         */
        private suspend fun appliquer(
            page: PageDeChangements,
            changements: List<ChangementPerso>,
            listes: List<Pair<String, List<String>?>>,
            remisesAvant: Long?,
        ): Etape =
            when {
                // Les écritures remises quittent l'affichage avec la dernière
                // page seulement : avant, la projection ne les porte peut-être
                // pas encore.
                !ecrire(compte, effacement) {
                    if (listes.isNotEmpty()) musique.noterLesListes(compte, listes)
                    direLesPlaylists(changements)
                    dao.appliquer(
                        compte,
                        page.curseurSuivant,
                        changements,
                        remisesJusqua = remisesJusqua.takeUnless { page.encore },
                        remisesRelues = remisesAvant,
                    )
                } -> Etape.Fin(Issue.Echec)
                else -> {
                    dernierEcrit = page.curseurSuivant
                    if (page.encore) Etape.Suite(page.curseurSuivant) else Etape.Fin(Issue.AJour)
                }
            }

        /**
         * Les changements d'une page, dans son ordre : chaque playlist changée
         * relue sur le serveur (`docs/playlists-du-serveur.md`, PL5), une fois
         * par page même si elle y revient, et appliquée une fois, à sa première
         * place : relue, elle porte déjà ses changements suivants, et une
         * suppression que dit la page est passée. Un `404` la retire : elle
         * n'est plus au compte. Toute autre erreur repart vers la relève.
         */
        private suspend fun changementsDe(lus: List<LectureDuJournal>): List<ChangementPerso> {
            val relues = mutableSetOf<String>()
            val changements = lus.mapNotNull { lu ->
                when (lu) {
                    is LectureDuJournal.Lu -> lu.changement
                    is LectureDuJournal.PlaylistARelire -> if (relues.add(lu.id)) relire(lu.id) else null
                    LectureDuJournal.Ignore, LectureDuJournal.Illisible -> null
                }
            }
            val presentes = changements.presentes()
            return changements.filterNot { it is ChangementPerso.PlaylistSupprimee && it.id in presentes }
        }

        /** Les playlists que le serveur vient de rendre. */
        private fun List<ChangementPerso>.presentes(): Set<String> =
            filterIsInstance<ChangementPerso.PlaylistRemplacee>().mapTo(mutableSetOf()) { it.recue.playlist.id }

        private suspend fun direLesPlaylists(changements: List<ChangementPerso>) {
            val presentes = changements.presentes()
            val parties = changements.filterIsInstance<ChangementPerso.PlaylistSupprimee>().map { it.id }.toSet()
            if (presentes.isEmpty() && parties.isEmpty()) return
            musique.noterLesPlaylists(compte, presentes, parties)
        }

        private suspend fun relire(id: String): ChangementPerso =
            jeton.appeler { api.playlist(it.serverUrl, it.accessToken, id) }
                ?.let { ChangementPerso.PlaylistRemplacee(it.pourLeCompte(compte)) }
                ?: ChangementPerso.PlaylistSupprimee(id)
    }

    /**
     * Écrit sous [verrou], si [compte] n'a pas été effacé depuis le début de la
     * relève (D6) : celle-ci, ou celle du catalogue ([ReleveDuCatalogue]).
     * L'écriture elle-même est une transaction : la page et son curseur
     * ensemble (D3).
     *
     * @return faux si la réponse est jetée.
     */
    internal suspend fun ecrire(
        compte: String,
        effacement: Int,
        ecriture: suspend () -> Unit,
    ): Boolean = verrou.withLock {
        if ((effacements[compte] ?: 0) != effacement) {
            Log.i(TAG, "Compte effacé pendant la relève : ce qu'elle a lu est jeté")
            false
        } else {
            ecriture()
            true
        }
    }

    /**
     * L'accusé, au mieux (D13) : il part après la transaction qui a posé
     * [curseur], et son échec ne défait rien. Un jeton refusé entre-temps le
     * fait échouer comme le reste.
     */
    private suspend fun accuser(appel: AuthorizedCall, curseur: Long) {
        if (appel.deviceId.isBlank()) return
        try {
            api.accuser(appel.serverUrl, appel.accessToken, appel.deviceId, curseur)
        } catch (annule: CancellationException) {
            throw annule
        } catch (echec: ServerException) {
            Log.i(TAG, "Accusé non remis", echec)
        }
    }

    private suspend fun autorise(): AuthorizedCall? = session.authorize()

    /** Une relève dont l'échec ne tue pas la boucle (D11). */
    private suspend fun releveGardee(): Issue = try {
        releve()
    } catch (annulee: CancellationException) {
        throw annulee
    } catch (panne: Exception) {
        Log.w(TAG, "Relève interrompue", panne)
        Issue.Echec
    }

    private fun compteDe(session: ServerSession): String? =
        (session as? ServerSession.Connected)?.let(SuggestionsDuCatalogue::compteDe)

    internal companion object {
        private const val TAG = "ReleveDesDonnees"

        /** D3 : la plus grande page que le serveur accepte. */
        const val PAGE = 500

        private const val HTTP_CONFLICT = 409

        /** Le `code` du `409` qui dit le curseur trop ancien (D5) ; `conflict` dit autre chose. */
        const val CURSOR_EXPIRED = "cursor_expired"
    }
}

/**
 * Le jeton d'une relève, et le second essai sur un jeton refusé (D12). Le
 * second jeton doit être du même compte : sinon la relève s'arrête, et
 * celle du nouveau compte part sur le réveil de sa session.
 */
internal class JetonDeReleve(
    private val session: ServerSessionRepository,
    courant: AuthorizedCall,
) {

    var courant: AuthorizedCall = courant
        private set

    suspend fun <T> appeler(appel: suspend (AuthorizedCall) -> T): T = try {
        appel(courant)
    } catch (refuse: ServerException.Unauthorized) {
        session.expireAccessToken(courant.accessToken)
        val renouvele = session.authorize()?.takeIf { it.compte == courant.compte } ?: throw refuse
        courant = renouvele
        appel(renouvele)
    }
}
