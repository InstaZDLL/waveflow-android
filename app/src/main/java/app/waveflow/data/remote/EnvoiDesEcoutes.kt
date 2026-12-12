package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.EcouteEnAttenteEntity
import app.waveflow.data.local.EcoutesEnAttenteDao
import app.waveflow.model.ServerSession
import app.waveflow.suggestion.pisteDuServeurDe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Les écoutes des pistes du serveur, mises en file sur le téléphone puis
 * envoyées au serveur. Les règles N1 à N13 sont dans
 * `docs/ecoutes-vers-le-serveur.md`.
 *
 * [noter] met l'écoute en file, sur disque, puis réveille l'envoi. L'envoi
 * vit dans [tourner], une seule boucle pour le processus : une écoute n'est
 * donc jamais envoyée par deux tournées à la fois, et la file se lit dans
 * l'ordre (N10). Une écoute ne sort de la file que sur une réponse qui tranche
 * (N8).
 *
 * @param reseau le suivi du retour du réseau, qui écourte l'attente après un
 *   échec (N12).
 * @param attenteMin l'attente après un premier échec, et celle où revient un
 *   envoi réussi (N11).
 * @param attenteMax le plafond de l'attente, qui double à chaque échec.
 */
class EnvoiDesEcoutes(
    private val file: EcoutesEnAttenteDao,
    private val api: EcoutesApi,
    private val session: ServerSessionRepository,
    private val reseau: SuiviDuReseau,
    private val attenteMin: Duration = ATTENTE_MIN,
    private val attenteMax: Duration = ATTENTE_MAX,
) {

    /**
     * Ce qui relance une tournée (N12). Un seul réveil en attente suffit :
     * une tournée lit toute la file, quel que soit le nombre de raisons de la
     * faire.
     */
    private val reveil = Channel<Unit>(Channel.CONFLATED)

    /** Le réseau est revenu depuis l'ouverture du suivi (N12). */
    private val retourDuReseau = Channel<Unit>(Channel.CONFLATED)

    /**
     * Le suivi du réseau en cours : ouvert avant le premier envoi d'une
     * tournée, fermé quand la file du compte est vide ou la session bloquée.
     * Lu et écrit par la seule boucle.
     */
    private var suivi: AutoCloseable? = null

    /** L'attente après le prochain échec (N11). Lue et écrite par la seule boucle. */
    private var attente = attenteMin

    /**
     * Le jeton que le serveur a refusé à la dernière tournée, après son
     * renouvellement ; `null` si elle n'a pas fini sur un refus (N12). Lu
     * et écrit par la seule boucle.
     */
    private var jetonRefuse: String? = null

    /** Comment finit une tournée. */
    enum class Issue {
        /** Plus rien à envoyer pour le compte ouvert. */
        Videe,

        /** Pas de session, ou la session refuse : on attend qu'elle change. */
        Bloquee,

        /** Le serveur n'a pas pris l'écoute de tête ; on réessaiera après l'attente. */
        Echec,
    }

    /**
     * Met en file l'écoute de [mediaId], faite à [ecouteeLeMs] : [preparer],
     * puis [mettreEnFile].
     */
    suspend fun noter(mediaId: String, ecouteeLeMs: Long) {
        preparer(mediaId, ecouteeLeMs)?.let { mettreEnFile(it) }
    }

    /**
     * L'écoute de [mediaId], faite à [ecouteeLeMs], prête à entrer en file :
     * une piste du serveur (N1, N2), attribuée au compte ouvert à cet instant
     * (N3). `null` pour une piste de l'appareil, ou sans session ouverte.
     *
     * Le compte est lu ici, une fois : préparée avant l'écriture de
     * l'historique, l'écoute reste celle du compte qui l'a faite, même si la
     * session change pendant cette écriture.
     *
     * La session est attendue si elle n'est pas encore relue du disque : au
     * démarrage, une écoute notée avant la relecture ne doit pas se perdre
     * pour avoir cru la session fermée.
     *
     * @param compteDeLaPiste le compte ouvert quand la piste a commencé
     *   ([compteOuvert]), sous lequel son flux a été ouvert. Un autre compte
     *   ouvert depuis ne reçoit pas l'écoute : elle n'est pas la sienne. Pas
     *   plus qu'une piste commencée sans session ([SANS_COMPTE]), jouée depuis
     *   le cache. `null` quand il n'était pas connu.
     */
    suspend fun preparer(
        mediaId: String,
        ecouteeLeMs: Long,
        compteDeLaPiste: String? = null,
    ): EcouteEnAttenteEntity? {
        val trackId = pisteDuServeurDe(mediaId)?.takeIf(::estUnUuid) ?: return null
        session.restored.first { it }
        val compte = compteDe(session.session.value)
        return when {
            compte == null -> null.also {
                Log.i(TAG, "Écoute d'une piste du serveur sans session ouverte : elle ne part pas")
            }
            compteDeLaPiste != null && compteDeLaPiste != compte -> null.also {
                Log.i(TAG, "Écoute commencée sous un autre compte : elle ne part pas")
            }
            else -> EcouteEnAttenteEntity(
                // Tiré une fois pour toutes : chaque essai le renvoie (N6).
                operationId = UUID.randomUUID().toString(),
                compte = compte,
                trackId = trackId,
                playedAtMs = ecouteeLeMs,
            )
        }
    }

    /**
     * Le compte ouvert à cet instant ; [SANS_COMPTE] sans session ouverte, et
     * `null` tant que la session n'est pas relue du disque, quand on ne le sait
     * pas encore.
     */
    fun compteOuvert(): String? =
        if (session.restored.value) compteDe(session.session.value) ?: SANS_COMPTE else null

    /** Met en file [ecoute], préparée par [preparer], puis réveille l'envoi. */
    suspend fun mettreEnFile(ecoute: EcouteEnAttenteEntity) {
        try {
            file.ajouter(ecoute, plafond = PLAFOND_FILE)
        } catch (panne: SQLiteException) {
            // La file est perdue pour cette écoute, pas l'historique local ni
            // la lecture : le service qui note ne doit pas tomber pour elle.
            Log.w(TAG, "Écoute non mise en file", panne)
            return
        }
        reveiller()
    }

    /**
     * Signale au serveur que la piste [mediaId] est en cours d'écoute : une
     * requête, au mieux, sans file ni second essai (N14 à N16). Un échec se
     * journalise, et rien d'autre.
     *
     * @param compteDeLaPiste le compte ouvert quand la piste a commencé
     *   ([compteOuvert]). Le signal ne part que si la session est encore à ce
     *   compte (N15), jamais quand elle a commencé sans session
     *   ([SANS_COMPTE]). `null` quand il n'était pas connu : la session une
     *   fois relue, le compte ouvert est alors le sien, comme pour [preparer].
     */
    suspend fun signalerEnCours(mediaId: String, compteDeLaPiste: String?) {
        val trackId = pisteDuServeurDe(mediaId)?.takeIf(::estUnUuid) ?: return
        session.restored.first { it }
        // Comparé avant tout renouvellement : un signal qui ne partira pas n'a
        // pas à renouveler le jeton d'un autre compte, ni à fermer sa session
        // si le serveur refuse ce renouvellement.
        val compte = compteDe(session.session.value)
        if (compte == null || (compteDeLaPiste != null && compte != compteDeLaPiste)) {
            Log.i(TAG, PAS_AU_COMPTE_DE_LA_PISTE)
            return
        }
        try {
            // Le signal s'annule à chaque piste passée (N18), mais pas un
            // renouvellement du jeton en cours : le serveur a pu remplacer le
            // jeton de rafraîchissement sans que la réponse arrive, et la
            // session serait perdue. Seul le signal lui-même s'annule.
            val appel = withContext(NonCancellable) { session.authorize() }
            // La session a pu changer entre la lecture du compte et le verrou.
            if (appel == null || appel.compte != compte) {
                Log.i(TAG, PAS_AU_COMPTE_DE_LA_PISTE)
                return
            }
            api.signalerEnCours(appel.serverUrl, appel.accessToken, trackId)
        } catch (annule: CancellationException) {
            throw annule
        } catch (echec: Exception) {
            // Le serveur, comme le disque de la session pendant un
            // renouvellement : rien ne remonte au lecteur (N16).
            Log.w(TAG, "Piste en cours non signalée", echec)
        }
    }

    /** Relance une tournée sans attendre (N12). */
    fun reveiller() {
        reveil.trySend(Unit)
    }

    /**
     * La boucle d'envoi, jusqu'à l'annulation de l'appelant.
     *
     * Une tournée part tout de suite (le démarrage de l'application, N12), puis
     * à chaque réveil : une écoute notée, une session qui s'ouvre. Après un
     * échec, la suivante part au premier réveil, au retour du réseau ou au bout
     * de l'attente (N11) ; sans session, au premier réveil seulement ; après
     * un refus du serveur, aussi sur le premier jeton différent du jeton
     * refusé (N12).
     *
     * Le réseau n'est suivi que tant qu'une écoute attend d'être prise : de
     * son premier envoi jusqu'à ce que la file soit vide. L'application n'a
     * pas à tenir un rappel du système pour une file vide.
     *
     * Un réveil d'avant une tournée ne survit pas à son début : la tournée lit
     * la session et toute la file du moment, il n'a plus rien à lui apprendre.
     * Gardé, il écourterait l'attente qui suit son échec. C'est le cas de celui
     * que la session du départ donne en s'abonnant, avant la première tournée.
     * Seul ce qui arrive pendant une tournée en relance une autre.
     */
    suspend fun tourner() {
        coroutineScope {
            // Abonné avant la première tournée, sans attendre son tour : tout
            // changement de session après cet abonnement réveille, et le réveil
            // de la session du départ précède la tournée, qui l'efface.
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
                        attente = (attente * 2).coerceAtMost(attenteMax)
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
     * Attend une écoute notée, un autre compte ou, après un refus du serveur,
     * une session qui n'a plus le jeton refusé : renouvelée par un autre
     * appel, ou rouverte (N12). Le jeton refusé lui-même ne relance rien :
     * l'envoi ne tourne pas en boucle sur lui.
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

    /**
     * Ouvre le suivi du réseau avant un envoi, s'il ne l'est pas déjà, puis
     * oublie les retours vus jusque-là : seul compte un réseau qui revient
     * pendant cette requête-ci, même si elle échoue ensuite (N12). Un retour
     * plus ancien, vu pendant un envoi réussi ou laissé par l'attente au profit
     * d'un réveil, désigne le réseau même sur lequel la requête part.
     *
     * Un suivi qui ne s'ouvre pas (le système refuse un rappel de plus) ne
     * retient pas l'écoute : elle part sans, et l'attente qui suit un échec
     * va à son terme.
     */
    private fun suivreLeReseau() {
        if (suivi == null) {
            suivi = try {
                reseau.ouvrir { retourDuReseau.trySend(Unit) }
            } catch (refus: RuntimeException) {
                Log.w(TAG, "Réseau non suivi : les écoutes repartiront au bout de l'attente", refus)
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

    /** Le compte de [session], ou `null` sans session ouverte (N3). */
    private fun compteDe(session: ServerSession): String? =
        (session as? ServerSession.Connected)?.let(SuggestionsDuCatalogue::compteDe)

    /**
     * Envoie les écoutes du compte ouvert, la plus ancienne d'abord, jusqu'à
     * vider sa file ou au premier échec (N10).
     *
     * Interne : seule la boucle de [tourner] l'appelle, une tournée à la fois.
     * Deux tournées ensemble enverraient deux fois la même écoute, que le
     * serveur ne compterait qu'une fois, mais pour une requête de trop.
     */
    internal suspend fun tournee(): Issue {
        jetonRefuse = null
        var issue: Issue? = null
        while (issue == null) issue = envoyerLaPremiere()
        return issue
    }

    /** Envoie l'écoute de tête ; `null` si elle a quitté la file et que la tournée continue. */
    private suspend fun envoyerLaPremiere(): Issue? {
        val connectee = session.session.value as? ServerSession.Connected ?: return Issue.Bloquee
        val ecoute = file.premiere(SuggestionsDuCatalogue.compteDe(connectee)) ?: return Issue.Videe

        suivreLeReseau()
        return when (envoyer(ecoute)) {
            Reponse.Recue -> {
                file.retirer(ecoute.id)
                attente = attenteMin
                null
            }
            Reponse.SansSuite -> {
                Log.i(TAG, "Écoute abandonnée : le serveur ne connaît plus la piste ${ecoute.trackId}")
                file.retirer(ecoute.id)
                attente = attenteMin
                null
            }
            Reponse.EnEchec -> {
                if (file.compterUnEchec(ecoute.id, plafond = ESSAIS_MAX)) {
                    Log.w(TAG, "Écoute abandonnée après $ESSAIS_MAX essais : piste ${ecoute.trackId}")
                }
                Issue.Echec
            }
            Reponse.Indisponible -> Issue.Echec
            Reponse.Refusee -> Issue.Bloquee
        }
    }

    /**
     * Une tournée dont la panne ne tue pas la boucle : une base illisible un
     * instant compte comme un échec, et la file se relira après l'attente.
     */
    private suspend fun tourneeGardee(): Issue = try {
        tournee()
    } catch (annulee: CancellationException) {
        throw annulee
    } catch (panne: Exception) {
        Log.w(TAG, "Tournée d'envoi interrompue", panne)
        Issue.Echec
    }

    /** Ce qu'une réponse fait de l'écoute (N8). */
    private enum class Reponse {
        /** Reçue : elle sort de la file. */
        Recue,

        /** `404` ou `409` : la renvoyer n'y changerait rien, elle sort de la file. */
        SansSuite,

        /** Le serveur l'a refusée pour une raison qui compte un essai. */
        EnEchec,

        /** Le serveur n'a pas pu la prendre : elle reste, sans essai compté. */
        Indisponible,

        /** Pas de session, autre compte, ou jeton refusé deux fois : elle reste. */
        Refusee,
    }

    /**
     * Envoie [ecoute] au compte qui l'a notée, avec un second essai sur un
     * jeton refusé, comme le catalogue : un jeton révoqué ailleurs paraît
     * encore valide à l'horloge locale.
     */
    private suspend fun envoyer(ecoute: EcouteEnAttenteEntity): Reponse = try {
        envoyerAvecUnSecondJeton(ecoute)
    } catch (refuse: ServerException.Unauthorized) {
        Log.i(TAG, "Session refusée : les écoutes attendent la prochaine", refuse)
        Reponse.Refusee
    } catch (coupe: ServerException.Unreachable) {
        Log.i(TAG, "Serveur injoignable : les écoutes attendent", coupe)
        Reponse.Indisponible
    } catch (indisponible: SessionIndisponible) {
        Log.i(TAG, "Session impossible à renouveler pour l'instant", indisponible)
        Reponse.Indisponible
    } catch (rejet: ServerException.Rejected) {
        when (rejet.httpCode) {
            HTTP_NOT_FOUND, HTTP_CONFLICT -> Reponse.SansSuite
            HTTP_TOO_MANY_REQUESTS -> Reponse.Indisponible
            else -> Reponse.EnEchec
        }
    } catch (panne: ServerException.Unexpected) {
        val code = panne.httpCode
        if (code in RELAIS_SANS_SERVEUR || code in REDIRECTIONS) Reponse.Indisponible else Reponse.EnEchec
    }

    /** Le premier essai, puis un second sur un jeton renouvelé s'il est refusé. */
    private suspend fun envoyerAvecUnSecondJeton(ecoute: EcouteEnAttenteEntity): Reponse {
        val premier = autorisePour(ecoute) ?: return Reponse.Refusee
        return try {
            poster(premier, ecoute)
        } catch (refuse: ServerException.Unauthorized) {
            // Périmer d'abord, sinon le second essai reprendrait le jeton
            // refusé, que l'horloge locale croit bon.
            session.expireAccessToken(premier.accessToken)
            val renouvele = autorisePour(ecoute)
            if (renouvele == null) {
                jetonRefuse = premier.accessToken
                throw refuse
            }
            try {
                poster(renouvele, ecoute)
            } catch (encore: ServerException.Unauthorized) {
                jetonRefuse = renouvele.accessToken
                throw encore
            }
        }
    }

    private suspend fun poster(appel: AuthorizedCall, ecoute: EcouteEnAttenteEntity): Reponse {
        api.envoyer(
            serverUrl = appel.serverUrl,
            accessToken = appel.accessToken,
            operationId = ecoute.operationId,
            trackId = ecoute.trackId,
            playedAtMs = ecoute.playedAtMs,
        )
        return Reponse.Recue
    }

    /**
     * Un jeton du compte qui a noté [ecoute], ou `null` si la session est
     * fermée ou tenue par un autre compte (N3). L'adresse, le compte et le
     * jeton viennent d'une seule prise du verrou de la session : le jeton est
     * bien celui du compte comparé.
     *
     * @throws SessionIndisponible si le renouvellement du jeton n'a pas abouti
     *   pour une autre raison qu'un refus : l'écoute n'y est pour rien, et ne
     *   doit pas compter un essai.
     */
    private suspend fun autorisePour(ecoute: EcouteEnAttenteEntity): AuthorizedCall? {
        val appel = try {
            session.authorize()
        } catch (panne: ServerException) {
            throw SessionIndisponible(panne)
        }
        return appel?.takeIf { it.compte == ecoute.compte }
    }

    private class SessionIndisponible(cause: ServerException) : Exception(cause.message, cause)

    internal companion object {
        private const val TAG = "EnvoiDesEcoutes"

        /** Journalisé quand un signal ne part pas, faute du compte de sa piste (N15). */
        internal const val PAS_AU_COMPTE_DE_LA_PISTE =
            "Piste en cours non signalée : la session n'est plus au compte de la piste"

        /**
         * Aucun compte ouvert, pour [compteOuvert]. Jamais une clé de compte,
         * qui contient toujours « # » ([cleDuCompte]).
         */
        const val SANS_COMPTE = ""

        /** N7. */
        const val PLAFOND_FILE = 1_000

        /** N9. */
        const val ESSAIS_MAX = 10

        /** N11. */
        val ATTENTE_MIN = 30.seconds
        val ATTENTE_MAX = 30.minutes

        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_TOO_MANY_REQUESTS = 429

        /**
         * Un relais (Caddy, nginx) qui ne joint pas le serveur derrière lui :
         * c'est le serveur injoignable, pas un défaut de l'écoute.
         */
        private val RELAIS_SANS_SERVEUR = setOf(502, 503, 504)

        /**
         * Une redirection, que l'envoi ne suit pas : un relais qui renvoie
         * vers sa page de connexion, une adresse déplacée. Le serveur n'a pas
         * vu l'écoute, qui n'y est pour rien.
         */
        private val REDIRECTIONS = 300..399

        /** Le serveur attend un UUID ; tout autre identifiant serait refusé à chaque essai (N2). */
        private fun estUnUuid(id: String): Boolean = try {
            UUID.fromString(id).toString().equals(id, ignoreCase = true)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
