package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.EcrituresEnAttenteDao
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Une écriture vers le serveur, avant d'entrer en file : ce qu'elle change
 * ([cible]) et la requête qui le change. Les fabriques sont dans le
 * compagnon : elles seules savent les chemins et les corps du serveur.
 *
 * @property defaitSeulement elle ne fait que défaire, sur le serveur, ce que
 *   les écritures d'avant sur sa cible y ont posé : une file de lecture vidée
 *   (`docs/playlists-du-serveur.md`, PL25). Si elle remplace une écriture
 *   jamais essayée et qu'aucune autre de sa cible n'est encore à remettre,
 *   rien n'est parti qu'elle aurait à défaire : elle n'entre pas en file
 *   (D17).
 */
data class Ecriture(val cible: String, val requete: RequeteDEcriture, val defaitSeulement: Boolean = false) {

    companion object {

        /** Pose ([pose] vrai) ou retire un favori (D14). `null` pour une entité que le serveur ne prend pas (D23). */
        fun favori(sorte: String, entiteId: String, pose: Boolean): Ecriture? {
            if (sorte !in SORTES_D_ENTITES || !estUnUuid(entiteId)) return null
            return Ecriture(
                cible = cibleDuFavori(sorte, entiteId),
                requete = RequeteDEcriture(
                    methode = if (pose) MethodeDEcriture.PUT else MethodeDEcriture.DELETE,
                    chemin = "api/v2/favorites/$sorte/$entiteId",
                ),
            )
        }

        /** Pose une note de 1 à [NOTE_MAX], ou l'efface (0) ; D25. */
        fun note(sorte: String, entiteId: String, note: Int): Ecriture? {
            if (sorte !in SORTES_D_ENTITES || !estUnUuid(entiteId) || note !in 0..NOTE_MAX) return null
            return Ecriture(
                cible = cibleDeLaNote(sorte, entiteId),
                requete = RequeteDEcriture(
                    methode = MethodeDEcriture.PUT,
                    chemin = "api/v2/ratings/$sorte/$entiteId",
                    corps = """{"rating":$note}""",
                ),
            )
        }

        /** Pose le signet de [trackId] à [positionMs] (D29), sans commentaire. */
        fun signet(trackId: String, positionMs: Long): Ecriture? {
            if (!estUnUuid(trackId) || positionMs < 0) return null
            return Ecriture(
                cible = cibleDuSignet(trackId),
                requete = RequeteDEcriture(
                    methode = MethodeDEcriture.PUT,
                    chemin = "api/v2/bookmarks/$trackId",
                    corps = """{"position_ms":$positionMs}""",
                ),
            )
        }

        /** Efface le signet de [trackId] (D29) ; le serveur répond `204` même sans signet. */
        fun sansSignet(trackId: String): Ecriture? {
            if (!estUnUuid(trackId)) return null
            return Ecriture(
                cible = cibleDuSignet(trackId),
                requete = RequeteDEcriture(methode = MethodeDEcriture.DELETE, chemin = "api/v2/bookmarks/$trackId"),
            )
        }

        fun cibleDuFavori(sorte: String, entiteId: String) = "favorite:$sorte:$entiteId"

        fun cibleDeLaNote(sorte: String, entiteId: String) = "rating:$sorte:$entiteId"

        fun cibleDuSignet(trackId: String) = "bookmark:$trackId"

        /** Le serveur attend un UUID ; tout autre identifiant répondrait `404` ou `422` à chaque essai. */
        fun estUnUuid(id: String): Boolean = try {
            UUID.fromString(id).toString().equals(id, ignoreCase = true)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

/**
 * Les écritures des données personnelles, mises en file sur le téléphone
 * puis remises au serveur. Les règles D14 à D22 sont dans
 * `docs/donnees-personnelles.md` ; le rythme est celui des écoutes
 * (`EnvoiDesEcoutes`, N10 à N12), dans une boucle à part.
 *
 * @param apresRemise appelé après une tournée qui a remis au moins une
 *   écriture : la relève suivante en ramène l'effet (D10).
 */
class FileDesEcritures(
    private val file: EcrituresEnAttenteDao,
    private val api: SynchroApi,
    private val session: ServerSessionRepository,
    private val reseau: SuiviDuReseau,
    private val ouverte: suspend () -> Boolean,
    private val apresRemise: () -> Unit = {},
) {

    private val reveil = Channel<Unit>(Channel.CONFLATED)
    private val retourDuReseau = Channel<Unit>(Channel.CONFLATED)

    /** Le suivi du réseau en cours. Lu et écrit par la seule boucle. */
    private var suivi: AutoCloseable? = null

    /** L'attente après le prochain échec. Lue et écrite par la seule boucle. */
    private var attente = ATTENTE_MIN

    /**
     * Le jeton que le serveur a refusé à la dernière tournée, après son
     * renouvellement ; `null` si elle n'a pas fini sur un refus. Lu et écrit
     * par la seule boucle.
     */
    private var jetonRefuse: String? = null

    /**
     * Les comptes dont le serveur a rendu une file sans révision : un serveur
     * d'avant elle. Leurs files partent sans révision, sans relire la file
     * avant chaque envoi, jusqu'à la fin du processus
     * (`docs/playlists-du-serveur.md`, PL34). Lu et écrit par la seule boucle.
     */
    private val sansRevision = mutableSetOf<String>()

    /** Comment finit une tournée. */
    enum class Issue {
        /** Plus rien à remettre pour le compte ouvert. */
        Videe,

        /** Pas de session, ou la session refuse : on attend qu'elle change. */
        Bloquee,

        /** Le serveur n'a pas pris l'écriture de tête ; on réessaiera après l'attente. */
        Echec,
    }

    /**
     * Met [ecriture] en file sous [compte], le compte qui l'a faite (D18),
     * avec son identifiant d'opération, tiré une fois pour toutes (D15), puis
     * réveille la file.
     *
     * Refusée tant que la file est fermée, sans marque d'installation : la
     * purge de l'ouverture suivante l'emporterait (D21 bis).
     *
     * Une écriture qui ne fait que défaire ([Ecriture.defaitSeulement])
     * peut être prise en charge sans entrer en file : rien n'est parti
     * qu'elle aurait à défaire (D17).
     *
     * @return faux si la file est fermée ou que la base l'a refusée : rien
     *   n'est en file.
     */
    suspend fun mettreEnFile(compte: String, ecriture: Ecriture): Boolean {
        val ligne = EcritureEnAttenteEntity(
            compte = compte,
            operationId = UUID.randomUUID().toString(),
            methode = ecriture.requete.methode.name,
            chemin = ecriture.requete.chemin,
            corps = ecriture.requete.corps,
            cible = ecriture.cible,
        )
        // Vrai si elle est entrée en file, faux si elle est prise en charge
        // sans y entrer, null si elle est refusée.
        val entree: Boolean? = try {
            // Dans le try : demander si la file est ouverte ouvre la base, qui peut refuser.
            when {
                !ouverte() -> null.also {
                    Log.w(TAG, "Écriture refusée, la file est fermée sans marque d'installation : ${ecriture.cible}")
                }
                !ecriture.defaitSeulement -> true.also { file.ajouter(ligne, plafond = PLAFOND_FILE) }
                // Prise en charge même sans entrer : celle qu'elle remplaçait
                // est sortie de la file, et le serveur n'a rien reçu à défaire.
                else -> file.ajouterPourDefaire(ligne, plafond = PLAFOND_FILE).also { entree ->
                    if (!entree) Log.i(TAG, "Rien n'est parti que cette écriture aurait à défaire : ${ecriture.cible}")
                }
            }
        } catch (panne: SQLiteException) {
            Log.w(TAG, "Écriture non mise en file", panne)
            null
        }
        if (entree == true) reveiller()
        return entree != null
    }

    /** Relance une tournée sans attendre (D19). */
    fun reveiller() {
        reveil.trySend(Unit)
    }

    /**
     * La boucle de la file, jusqu'à l'annulation de l'appelant : celle des
     * écoutes (`EnvoiDesEcoutes.tourner`), à l'identique.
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

            try {
                while (true) {
                    reveil.tryReceive()
                    if (tourneeGardee() == Issue.Echec) {
                        withTimeoutOrNull(attente) {
                            select {
                                reveil.onReceive {}
                                retourDuReseau.onReceive {}
                            }
                        }
                        attente = (attente * 2).coerceAtMost(ATTENTE_MAX)
                    } else {
                        arreterDeSuivreLeReseau()
                        attendreUnReveil(jetonRefuse)
                    }
                }
            } finally {
                arreterDeSuivreLeReseau()
            }
        }
    }

    /**
     * Attend une écriture notée, un autre compte ou, après un refus du
     * serveur, une session qui n'a plus le jeton refusé : renouvelée par un
     * autre appel, ou rouverte (D20). Le jeton refusé lui-même ne relance
     * rien : la file ne tourne pas en boucle sur lui.
     */
    private suspend fun attendreUnReveil(refuse: String?) {
        if (refuse == null) {
            reveil.receive()
            return
        }
        coroutineScope {
            val autreJeton = async { session.session.first { jetonDe(it).let { j -> j != null && j != refuse } } }
            select {
                reveil.onReceive {}
                autreJeton.onAwait {}
            }
            autreJeton.cancel()
        }
    }

    private fun suivreLeReseau() {
        if (suivi == null) {
            suivi = try {
                reseau.ouvrir { retourDuReseau.trySend(Unit) }
            } catch (refus: RuntimeException) {
                Log.w(TAG, "Réseau non suivi : les écritures repartiront au bout de l'attente", refus)
                AutoCloseable {}
            }
        }
        retourDuReseau.tryReceive()
    }

    private fun arreterDeSuivreLeReseau() {
        suivi?.close()
        suivi = null
    }

    private fun jetonDe(session: ServerSession): String? = (session as? ServerSession.Connected)?.accessToken

    private fun compteDe(session: ServerSession): String? =
        (session as? ServerSession.Connected)?.let(SuggestionsDuCatalogue::compteDe)

    /**
     * Remet les écritures du compte ouvert, la plus ancienne d'abord, jusqu'à
     * vider sa file ou au premier échec (D19) ; puis réveille la relève si
     * l'une d'elles a été remise (D10), ou refusée par sa garde (PL11).
     *
     * Interne : seule la boucle de [tourner] l'appelle, une tournée à la fois.
     */
    internal suspend fun tournee(): Issue {
        jetonRefuse = null
        var remises = 0
        var issue: Issue? = null
        try {
            while (issue == null) {
                issue = (remettreLaPremiere { remises++ } as? Suite.Fin)?.issue
            }
        } finally {
            // Même si la tournée casse ensuite, la marque de la remise
            // comprise : ce que le serveur a reçu doit revenir par la relève
            // (D10).
            if (remises > 0) apresRemise()
        }
        return issue
    }

    private sealed interface Suite {
        data object Continue : Suite
        data class Fin(val issue: Issue) : Suite
    }

    /**
     * @param recue appelé dès que le serveur a reçu l'écriture, avant de la
     *   marquer remise : si la marque échoue, la relève est réveillée quand
     *   même, et l'écriture repart avec son identifiant (D15). Appelé aussi
     *   quand le serveur refuse une écriture gardée : la projection est en
     *   retard sur lui, la relève la rattrape (PL11).
     */
    private suspend fun remettreLaPremiere(recue: () -> Unit): Suite {
        val connectee = session.session.value as? ServerSession.Connected ?: return Suite.Fin(Issue.Bloquee)
        val ecriture = file.premiere(SuggestionsDuCatalogue.compteDe(connectee)) ?: return Suite.Fin(Issue.Videe)

        suivreLeReseau()
        // Le jeton d'abord : une écriture qui ne peut pas partir (session
        // refusée, renouvellement impossible hors ligne) n'est pas essayée, et
        // reste remplaçable (D17).
        val jeton = jetonPour(ecriture)
        // Puis, pour une file de lecture, la révision qu'elle remplace, relue
        // au besoin : une révision qui ne se relit pas la laisse remplaçable
        // elle aussi (PL31). Puis la marque, avant l'envoi : le serveur a pu
        // l'appliquer même sans réponse, elle ne se remplace plus (D17).
        // Remplacée entre sa lecture et ici, elle ne part pas : celle qui l'a
        // remplacée vient ensuite. L'écriture de la marque, qui fixe aussi le
        // corps, est le seul point où les deux se tranchent.
        return when (jeton) {
            Jeton.Refuse -> Suite.Fin(Issue.Bloquee)
            Jeton.Indisponible -> Suite.Fin(Issue.Echec)
            is Jeton.Pret -> when (val preparee = preparer(ecriture, jeton.appel)) {
                is Preparation.Impossible -> {
                    if (preparee.enPanne) compterUnEchec(ecriture)
                    Suite.Fin(Issue.Echec)
                }
                is Preparation.Sortie -> {
                    Log.i(TAG, "${preparee.raison} : ${ecriture.cible}")
                    file.retirer(ecriture.id)
                    Suite.Continue
                }
                Preparation.Bloquee -> Suite.Fin(Issue.Bloquee)
                is Preparation.Prete -> if (file.marquerEssayeeAvec(ecriture.id, preparee.corps) == 0) {
                    Suite.Continue
                } else {
                    val partie = ecriture.copy(corps = preparee.corps, essayee = true)
                    suiteDe(partie, envoyer(preparee.appel ?: jeton.appel, partie), recue)
                }
            }
        }
    }

    /** Le corps avec lequel une écriture part, décidé avant sa marque. */
    private sealed interface Preparation {
        /** [appel] : le jeton renouvelé pour relire la révision ; `null`, celui de l'écriture. */
        data class Prete(val corps: String?, val appel: AuthorizedCall? = null) : Preparation

        /** La lecture de la révision n'a pas de jeton accepté : la file attend une autre session (D20). */
        data object Bloquee : Preparation

        /**
         * Elle sort de la file sans partir : un vidage sans révision tenue
         * (PL30), ou une file dont le serveur refuse la lecture par un `404` ou
         * un `422`, comme il refuserait son envoi (D20, PL31).
         */
        data class Sortie(val raison: String) : Preparation

        /**
         * La révision ne se relit pas : l'écriture n'est pas essayée, et reste
         * remplaçable (PL31). [enPanne] : le serveur a répondu, mal ; un essai
         * compte (D21).
         */
        data class Impossible(val enPanne: Boolean) : Preparation
    }

    /**
     * Une file de lecture jamais essayée reçoit ici la révision qu'elle
     * remplace (`docs/playlists-du-serveur.md`, PL29 à PL31, PL34) : la
     * révision tenue, sinon, pour une file non vide, celle que le serveur
     * rend à l'instant. Toute autre écriture, et une file déjà essayée,
     * partent avec leur corps.
     */
    private suspend fun preparer(ecriture: EcritureEnAttenteEntity, appel: AuthorizedCall): Preparation {
        val corps = ecriture.corps
        if (ecriture.cible != CIBLE_DE_LA_FILE || ecriture.essayee || corps == null) {
            return Preparation.Prete(corps)
        }
        val tenue = file.revisionDeLaFile(ecriture.compte)
        return when {
            tenue != null -> Preparation.Prete(corpsAvecLaRevision(corps, tenue))
            ecriture.compte in sansRevision -> Preparation.Prete(corps)
            estUnVidageDeLaFile(corps) -> Preparation.Sortie(RIEN_A_EFFACER)
            else -> when (val lue = lireLaRevision(appel, ecriture)) {
                is Lecture.Impossible -> Preparation.Impossible(lue.enPanne)
                is Lecture.Refusee ->
                    Preparation.Sortie("Lecture de la révision refusée (${lue.raison}), file abandonnée")
                Lecture.SessionRefusee, Lecture.JetonRefuse -> Preparation.Bloquee
                is Lecture.SansRevision -> {
                    sansRevision += ecriture.compte
                    Preparation.Prete(corps, lue.appel)
                }
                is Lecture.Revision -> Preparation.Prete(corpsAvecLaRevision(corps, lue.revision), lue.appel)
            }
        }
    }

    private sealed interface Lecture {
        /** Lue avec [appel], le jeton de l'envoi qui suit : renouvelé, peut-être. */
        data class Revision(val revision: Long, val appel: AuthorizedCall) : Lecture
        data class SansRevision(val appel: AuthorizedCall) : Lecture
        data class Impossible(val enPanne: Boolean) : Lecture

        /** `404` ou `422` : le serveur refuserait l'envoi de même (D20). */
        data class Refusee(val raison: Int?) : Lecture

        /** Le jeton refusé, et le second aussi, ou plus de session pour ce compte (D20). */
        data object SessionRefusee : Lecture

        /** Un `401` : le jeton se renouvelle, et la lecture se refait une fois. Ne sort pas de [lireLaRevision]. */
        data object JetonRefuse : Lecture
    }

    /**
     * La révision de la file du serveur, lue avec le jeton de l'envoi (PL29).
     * Un jeton refusé se renouvelle, et la révision se relit une fois, comme
     * un envoi (D20). Une coupure (injoignable, relais sans serveur, `429`,
     * redirection) ne compte rien, comme pour un envoi (D20) ; une panne du
     * serveur (`500`, un autre refus, une réponse illisible) compte un essai,
     * sans quoi la file de lecture bloquerait sans fin les écritures d'après
     * (PL31). Un `404` ou un `422` l'abandonne, comme à l'envoi (D20).
     */
    private suspend fun lireLaRevision(appel: AuthorizedCall, ecriture: EcritureEnAttenteEntity): Lecture {
        val lue = lire(appel)
        return if (lue == Lecture.JetonRefuse) relireAvecUnSecondJeton(appel, ecriture) else lue
    }

    /**
     * Le second jeton d'une lecture refusée, comme celui d'un envoi
     * ([envoyerAvecUnSecondJeton]) : refusé encore, ou sans session pour ce
     * compte, la file attend une session qui n'a plus le jeton refusé (D20).
     */
    private suspend fun relireAvecUnSecondJeton(premier: AuthorizedCall, ecriture: EcritureEnAttenteEntity): Lecture {
        session.expireAccessToken(premier.accessToken)
        val renouvele = try {
            autorisePour(ecriture)
        } catch (indisponible: SessionIndisponible) {
            Log.i(TAG, "Session impossible à renouveler pour l'instant", indisponible)
            return Lecture.Impossible(enPanne = false)
        }
        val relue = renouvele?.let { lire(it) }
        if (relue == null || relue == Lecture.JetonRefuse) {
            Log.i(TAG, "Révision de la file non lue, jeton refusé encore : la file attend une autre session")
            // Le dernier jeton refusé : c'est lui que la session doit quitter.
            jetonRefuse = renouvele?.accessToken ?: premier.accessToken
            return Lecture.SessionRefusee
        }
        return relue
    }

    /** Une lecture de la révision avec [appel] ; un jeton refusé rend [Lecture.JetonRefuse]. */
    private suspend fun lire(appel: AuthorizedCall): Lecture = try {
        api.revisionDeLaFile(appel.serverUrl, appel.accessToken)?.let { Lecture.Revision(it, appel) }
            ?: Lecture.SansRevision(appel)
    } catch (refuse: ServerException.Unauthorized) {
        Log.i(TAG, "Révision de la file non lue, jeton refusé", refuse)
        Lecture.JetonRefuse
    } catch (rejet: ServerException.Rejected) {
        if (rejet.httpCode == HTTP_NOT_FOUND || rejet.httpCode == HTTP_UNPROCESSABLE) {
            Lecture.Refusee(rejet.httpCode)
        } else {
            Log.i(TAG, "Révision de la file non lue : la file attend", rejet)
            Lecture.Impossible(enPanne = estUnePanne(rejet))
        }
    } catch (panne: ServerException) {
        Log.i(TAG, "Révision de la file non lue : la file attend", panne)
        Lecture.Impossible(enPanne = estUnePanne(panne))
    }

    private fun estUnePanne(panne: ServerException): Boolean = when (panne) {
        is ServerException.Rejected -> panne.httpCode != HTTP_TOO_MANY_REQUESTS
        is ServerException.Unexpected -> panne.httpCode !in RELAIS_SANS_SERVEUR && panne.httpCode !in REDIRECTIONS
        else -> false
    }

    /** Un essai compté, sans marque : l'écriture reste remplaçable, et sort à [ESSAIS_MAX] (D21). */
    private suspend fun compterUnEchec(ecriture: EcritureEnAttenteEntity) {
        if (file.compterUnEchec(ecriture.id, plafond = ESSAIS_MAX)) {
            Log.w(TAG, "Écriture abandonnée après $ESSAIS_MAX essais : ${ecriture.cible}")
        }
    }

    private suspend fun suiteDe(ecriture: EcritureEnAttenteEntity, reponse: Reponse, recue: () -> Unit): Suite =
        when (reponse) {
            Reponse.Recue -> {
                recue()
                // Elle reste sur l'affichage jusqu'à la relève qui la ramène :
                // la projection d'ici là est d'avant elle (D16).
                if (ecriture.cible == CIBLE_DE_LA_FILE) {
                    // La révision qu'elle a laissée, avec sa marque (PL32).
                    file.marquerRemiseDeLaFile(ecriture.id, ecriture.compte, revisionNommee(ecriture.corps)?.plus(1))
                } else {
                    file.marquerRemise(ecriture.id)
                }
                attente = ATTENTE_MIN
                Suite.Continue
            }
            Reponse.FileDeplacee -> {
                Log.i(
                    TAG,
                    "File de lecture refusée, celle d'un autre appareil reste sur le serveur : ${ecriture.cible}",
                )
                // Une réponse d'avant l'effacement du compte ne retire rien (PL33).
                file.abandonnerLaFile(ecriture.id, ecriture.compte, ecriture.cible)
                attente = ATTENTE_MIN
                Suite.Continue
            }
            is Reponse.Abandonnee -> {
                Log.i(TAG, "Écriture abandonnée (${reponse.raison}) : ${ecriture.cible}")
                // Refusée par sa garde, elle a été décidée sur une liste périmée :
                // la relève rapporte celle du serveur, sur laquelle refaire le geste.
                if (reponse.raison == HTTP_CONFLICT) recue()
                file.retirer(ecriture.id)
                attente = ATTENTE_MIN
                Suite.Continue
            }
            Reponse.Conflit -> {
                val nouvelle = UUID.randomUUID().toString()
                if (file.renouvelerLOperation(ecriture.id, nouvelle, plafond = ESSAIS_MAX)) {
                    Log.w(TAG, "Écriture abandonnée après $ESSAIS_MAX essais : ${ecriture.cible}")
                }
                Suite.Fin(Issue.Echec)
            }
            Reponse.EnEchec -> {
                if (file.compterUnEchec(ecriture.id, plafond = ESSAIS_MAX)) {
                    Log.w(TAG, "Écriture abandonnée après $ESSAIS_MAX essais : ${ecriture.cible}")
                }
                Suite.Fin(Issue.Echec)
            }
            Reponse.Indisponible -> Suite.Fin(Issue.Echec)
            Reponse.Refusee -> Suite.Fin(Issue.Bloquee)
            Reponse.Retiree -> {
                Log.i(TAG, "Écriture retirée de la file pendant son envoi, non renvoyée : ${ecriture.cible}")
                Suite.Continue
            }
        }

    private suspend fun tourneeGardee(): Issue = try {
        tournee()
    } catch (annulee: CancellationException) {
        throw annulee
    } catch (panne: Exception) {
        Log.w(TAG, "Tournée des écritures interrompue", panne)
        Issue.Echec
    }

    /** Ce qu'une réponse fait de l'écriture : le tableau de D20. */
    private sealed interface Reponse {
        data object Recue : Reponse
        data class Abandonnee(val raison: Int?) : Reponse

        /**
         * `412` `queue_revision_moved` : la file de lecture a bougé depuis la
         * révision nommée. Elle sort, avec les files de son compte encore à
         * remettre, sans essai compté (PL33).
         */
        data object FileDeplacee : Reponse

        /** `409` `conflict` : un nouvel identifiant, et un essai compté. */
        data object Conflit : Reponse
        data object EnEchec : Reponse
        data object Indisponible : Reponse
        data object Refusee : Reponse

        /** Retirée de la file entre deux envois (l'effacement de son compte, D8 bis) : elle ne repart pas. */
        data object Retiree : Reponse
    }

    /** Le jeton d'une écriture, obtenu avant de la marquer essayée (D17, D18). */
    private sealed interface Jeton {
        data class Pret(val appel: AuthorizedCall) : Jeton

        /** Pas de session, ou celle d'un autre compte. */
        data object Refuse : Jeton

        /** La session ne se renouvelle pas pour l'instant (hors ligne, par exemple). */
        data object Indisponible : Jeton
    }

    private suspend fun jetonPour(ecriture: EcritureEnAttenteEntity): Jeton = try {
        autorisePour(ecriture)?.let(Jeton::Pret) ?: Jeton.Refuse
    } catch (indisponible: SessionIndisponible) {
        Log.i(TAG, "Session impossible à renouveler pour l'instant", indisponible)
        Jeton.Indisponible
    }

    private suspend fun envoyer(premier: AuthorizedCall, ecriture: EcritureEnAttenteEntity): Reponse = try {
        envoyerAvecUnSecondJeton(premier, ecriture)
    } catch (refuse: ServerException.Unauthorized) {
        Log.i(TAG, "Session refusée : les écritures attendent la prochaine", refuse)
        Reponse.Refusee
    } catch (coupe: ServerException.Unreachable) {
        Log.i(TAG, "Serveur injoignable : les écritures attendent", coupe)
        Reponse.Indisponible
    } catch (redirigee: ServerException.Redirected) {
        Log.i(TAG, "Écriture redirigée, non suivie : elle attend", redirigee)
        Reponse.Indisponible
    } catch (indisponible: SessionIndisponible) {
        Log.i(TAG, "Session impossible à renouveler pour l'instant", indisponible)
        Reponse.Indisponible
    } catch (rejet: ServerException.Rejected) {
        reponseAuRejet(rejet, ecriture)
    } catch (panne: ServerException.Unexpected) {
        val code = panne.httpCode
        if (code in RELAIS_SANS_SERVEUR || code in REDIRECTIONS) Reponse.Indisponible else Reponse.EnEchec
    }

    /**
     * Un refus du serveur, selon le tableau de D20. Le `409` `conflict` d'une
     * écriture gardée (un déplacement ou un retrait dans une playlist) dit que
     * la garde ne tient plus : la piste n'est plus à cette place, et un nouvel
     * identifiant n'y changerait rien. Elle est abandonnée
     * (`docs/playlists-du-serveur.md`, PL11). Le `412` d'une file de lecture
     * dit qu'un autre appareil a écrit la sienne depuis la révision nommée
     * (PL33).
     */
    private fun reponseAuRejet(rejet: ServerException.Rejected, ecriture: EcritureEnAttenteEntity): Reponse = when {
        rejet.httpCode == HTTP_CONFLICT && rejet.code == CONFLICT && estGardee(ecriture.chemin) ->
            Reponse.Abandonnee(rejet.httpCode)
        rejet.httpCode == HTTP_PRECONDITION_FAILED && rejet.code == QUEUE_REVISION_MOVED &&
            ecriture.cible == CIBLE_DE_LA_FILE -> Reponse.FileDeplacee
        rejet.httpCode == HTTP_NOT_FOUND || rejet.httpCode == HTTP_UNPROCESSABLE ->
            Reponse.Abandonnee(rejet.httpCode)
        rejet.httpCode == HTTP_CONFLICT && rejet.code == CONFLICT -> Reponse.Conflit
        rejet.httpCode == HTTP_TOO_MANY_REQUESTS -> Reponse.Indisponible
        else -> Reponse.EnEchec
    }

    private suspend fun envoyerAvecUnSecondJeton(premier: AuthorizedCall, ecriture: EcritureEnAttenteEntity): Reponse =
        try {
            remettre(premier, ecriture)
        } catch (refuse: ServerException.Unauthorized) {
            session.expireAccessToken(premier.accessToken)
            val renouvele = autorisePour(ecriture)
            if (renouvele == null) {
                jetonRefuse = premier.accessToken
                throw refuse
            }
            // Le second envoi se garde comme le premier : la ligne doit être
            // encore là. L'effacement du compte a pu la retirer pendant le
            // premier, et ce qu'il abandonne ne part plus (D8 bis).
            if (file.marquerEssayee(ecriture.id) == 0) {
                Reponse.Retiree
            } else {
                try {
                    remettre(renouvele, ecriture)
                } catch (encore: ServerException.Unauthorized) {
                    jetonRefuse = renouvele.accessToken
                    throw encore
                }
            }
        }

    private suspend fun remettre(appel: AuthorizedCall, ecriture: EcritureEnAttenteEntity): Reponse {
        api.ecrire(
            serverUrl = appel.serverUrl,
            accessToken = appel.accessToken,
            operationId = ecriture.operationId,
            requete = RequeteDEcriture(
                methode = MethodeDEcriture.valueOf(ecriture.methode),
                chemin = ecriture.chemin,
                corps = ecriture.corps,
            ),
        )
        return Reponse.Recue
    }

    /** Un jeton du compte qui a fait [ecriture], ou `null` (D18). */
    private suspend fun autorisePour(ecriture: EcritureEnAttenteEntity): AuthorizedCall? {
        val appel = try {
            session.authorize()
        } catch (panne: ServerException) {
            throw SessionIndisponible(panne)
        }
        return appel?.takeIf { it.compte == ecriture.compte }
    }

    private class SessionIndisponible(cause: ServerException) : Exception(cause.message, cause)

    internal companion object {
        private const val TAG = "FileDesEcritures"

        /** D21. */
        const val PLAFOND_FILE = 1_000

        /** D21. */
        const val ESSAIS_MAX = 10

        /** D19 : comme les écoutes (N11). */
        val ATTENTE_MIN = 30.seconds
        val ATTENTE_MAX = 30.minutes

        /** Le `code` du `409` d'un identifiant d'opération déjà servi (D20). */
        const val CONFLICT = "conflict"

        /** Le `code` du `412` d'une file de lecture qui a bougé (PL33). */
        const val QUEUE_REVISION_MOVED = "queue_revision_moved"

        private const val RIEN_A_EFFACER =
            "Vidage sans révision tenue : la file du serveur n'est pas celle de ce téléphone"

        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_PRECONDITION_FAILED = 412
        private const val HTTP_UNPROCESSABLE = 422
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val RELAIS_SANS_SERVEUR = setOf(502, 503, 504)
        private val REDIRECTIONS = 300..399
    }
}
