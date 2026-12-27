package app.waveflow.data.remote

import android.util.Log
import app.waveflow.model.ServerSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Où en est la connexion par le navigateur, sans ses secrets. */
sealed interface EtatDuNavigateur {

    data object Aucun : EtatDuNavigateur

    /**
     * La page est ouverte, et son retour attendu.
     *
     * @property disqueEnPanne le dernier geste n'a pas pu s'écrire sur le
     *   disque : il n'est pas fait, et la demande attend toujours (C8).
     */
    data class EnAttente(val serverUrl: String, val disqueEnPanne: Boolean = false) : EtatDuNavigateur

    /** Le code est dépensé, la session s'ouvre ; rien ne l'annule plus (E4). */
    data class Echange(val serverUrl: String) : EtatDuNavigateur

    /**
     * La demande a pris fin sans session : l'écran revient à ses [choix] pour
     * la même adresse.
     *
     * @property echec ce qui est à dire, `null` après un « Annuler ».
     */
    data class Terminee(
        val serverUrl: String,
        val choix: ChoixDeConnexion,
        val echec: EchecDuNavigateur? = null,
    ) : EtatDuNavigateur
}

/** Pourquoi une connexion par le navigateur n'a pas ouvert de session. */
sealed interface EchecDuNavigateur {
    data object AnnuleeDansLeNavigateur : EchecDuNavigateur

    data object NonAboutie : EchecDuNavigateur

    data object Expiree : EchecDuNavigateur

    /**
     * Rien ne confirme que le retour vient du serveur ouvert (D8).
     *
     * @property serverUrl l'adresse de la demande, jamais l'émetteur reçu.
     */
    data class EmetteurNonConfirme(val serverUrl: String) : EchecDuNavigateur

    data object AucunNavigateur : EchecDuNavigateur

    /** La demande ne s'est pas écrite : la page ne s'est pas ouverte (B5). */
    data object DemandeNonEcrite : EchecDuNavigateur

    /** L'adresse porte un identifiant, une requête ou un fragment (B4). */
    data object AdresseImpropre : EchecDuNavigateur

    data object SessionNonEcrite : EchecDuNavigateur

    /** Le serveur a refusé l'échange, ou n'a pas répondu. */
    data class Serveur(val erreur: ServerException) : EchecDuNavigateur
}

/**
 * La connexion par le navigateur (`docs/connexion-navigateur.md`) : la demande
 * en attente, le retour qui la clôt, et l'échange du code contre une session.
 *
 * Une demande change toujours d'état sous le verrou de [session], sur le
 * disque d'abord. Portée par l'application : l'échange ne dépend d'aucun écran
 * (E4).
 *
 * @param portee celle du processus. Rien n'y laisse filer d'exception : elle
 *   ferait tomber l'application (E5).
 */
class ConnexionParNavigateur(
    private val api: ServerApi,
    private val store: SessionStore,
    private val session: ServerSessionRepository,
    private val appareil: String,
    private val portee: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _etat = MutableStateFlow<EtatDuNavigateur>(EtatDuNavigateur.Aucun)
    val etat: StateFlow<EtatDuNavigateur> = _etat.asStateFlow()

    /** La demande en attente. Ne change que sous le verrou de [session]. */
    @Volatile
    private var demande: DemandeDeConnexion? = null

    /** Vrai une fois la demande relue du disque ([relire]). */
    private val relue = MutableStateFlow(false)

    init {
        // La même écriture a retiré la demande du disque (C6).
        session.aLOuverture = {
            demande = null
            _etat.value = EtatDuNavigateur.Aucun
        }
    }

    /** Par quoi entrer sur ce serveur ([choixDeConnexion]). */
    suspend fun choixPour(serverUrl: String): ChoixDeConnexion = api.choixDeConnexion(serverUrl)

    /**
     * Relit la demande gardée sur le disque. À appeler au démarrage. Expirée,
     * elle se publie quand même : c'est le retour, ou le premier plan, qui la
     * clôt et le dit (C5).
     */
    suspend fun relire() {
        try {
            session.sousLeVerrou {
                // Une demande faite avant cette relecture est plus récente qu'elle.
                if (_etat.value == EtatDuNavigateur.Aucun) store.demandeDeConnexion()?.let(::attendre)
            }
        } catch (annulation: CancellationException) {
            throw annulation
        } catch (panne: Exception) {
            Log.w(TAG, "Demande de connexion non relue", panne)
        } finally {
            relue.value = true
        }
    }

    /**
     * Range une nouvelle demande pour [serverUrl], à la place de celle qui
     * attendait (C4), et rend la page à ouvrir.
     *
     * @return `null` s'il n'y a rien à ouvrir : [etat] dit pourquoi, sauf
     *   pendant un échange ou sous une session ouverte, où rien ne change.
     */
    suspend fun commencer(serverUrl: String, choix: ChoixDeConnexion): String? = session.sousLeVerrou {
        when {
            _etat.value is EtatDuNavigateur.Echange || session.session.value is ServerSession.Connected -> null
            !ouvrableAuNavigateur(serverUrl) -> null.also {
                direSansDemande(serverUrl, choix, EchecDuNavigateur.AdresseImpropre)
            }
            else -> demander(serverUrl, choix)
        }
    }

    /**
     * La page de la demande en attente, pour la rouvrir ; celle d'une nouvelle
     * demande si elle est trop vieille (C7). `null` s'il n'y a rien à rouvrir.
     */
    suspend fun rouvrir(): String? = session.sousLeVerrou {
        demande?.let {
            if (it.aRenouveler(now())) {
                demander(it.serverUrl, it.choix)
            } else {
                attendre(it)
                pageDeConsentement(it, appareil)
            }
        }
    }

    /** « Annuler » : la demande est retirée, et l'écran revient à ses choix. */
    suspend fun annuler() = clore(echec = null)

    /** Aucun navigateur ne s'est ouvert : personne ne reviendra (B5). */
    suspend fun navigateurIntrouvable() = clore(EchecDuNavigateur.AucunNavigateur)

    /** Si [page] est celle de la demande en attente, et que celle-ci vaut encore (B6). */
    fun attend(page: String): Boolean =
        demande?.let { !it.expiree(now()) && pageDeConsentement(it, appareil) == page } == true

    /** Oublie comment la dernière demande a fini : un nouveau geste commence (E5). */
    fun oublierLaFin() {
        val vue = _etat.value
        // Comparé puis remplacé d'un seul coup : une demande partie depuis reste.
        if (vue is EtatDuNavigateur.Terminee) _etat.compareAndSet(vue, EtatDuNavigateur.Aucun)
    }

    /** L'application revient au premier plan : une demande expirée s'efface, et se dit (C5). */
    fun auPremierPlan() {
        portee.launch {
            relue.first { it }
            session.sousLeVerrou {
                val attendue = demande
                if (attendue != null && attendue.expiree(now())) terminer(attendue, EchecDuNavigateur.Expiree)
            }
        }
    }

    /**
     * Reçoit l'adresse rapportée par le navigateur, qu'on ne croit pas (D3 à D7).
     *
     * @return vrai si elle répond à la demande en attente : l'application peut
     *   revenir devant. L'échange, s'il y en a un, continue sans l'appelant.
     */
    suspend fun recevoir(adresse: String?): Boolean {
        val retour = lireLeRetour(adresse) ?: return false
        // Au démarrage à froid, rien n'est encore relu (D6).
        session.restored.first { it }
        relue.first { it }
        // Hors du verrou, pour ne pas faire attendre un retour étranger
        // derrière un échange en cours ; la comparaison qui compte est dessous.
        if (demandeDe(retour) == null) return false
        return session.sousLeVerrou { conclure(retour) }
    }

    private fun demandeDe(retour: RetourDuNavigateur): DemandeDeConnexion? =
        demande?.takeIf { memeSecret(attendu = it.state, recu = retour.state) }

    /**
     * Compare et retire la demande en une seule opération : de deux retours
     * simultanés, un seul la trouve (D4). L'émetteur se juge une fois le `state`
     * reconnu, et avant l'issue (D8). À n'appeler que sous le verrou.
     */
    private suspend fun conclure(retour: RetourDuNavigateur): Boolean {
        val issue = retour.issue
        // Ni code ni erreur lisibles, d'un émetteur admis : rien ne change (D3).
        val attendue = demandeDe(retour)
            ?.takeUnless { issue == null && it.confirmeePar(retour.emetteurs) }
            ?: return false
        val confirmee = attendue.confirmeePar(retour.emetteurs)
        if (session.session.value is ServerSession.Connected) {
            if (retirer(attendue)) _etat.value = EtatDuNavigateur.Aucun
            return false
        }
        when {
            attendue.expiree(now()) -> terminer(attendue, EchecDuNavigateur.Expiree)
            !confirmee -> terminer(attendue, EchecDuNavigateur.EmetteurNonConfirme(attendue.serverUrl))
            issue is RetourDuNavigateur.Issue.Refus ->
                terminer(attendue, EchecDuNavigateur.AnnuleeDansLeNavigateur)
            issue is RetourDuNavigateur.Issue.Code -> if (retirer(attendue)) {
                val enCours = EtatDuNavigateur.Echange(attendue.serverUrl)
                _etat.value = enCours
                portee.launch { echanger(attendue, issue.code, enCours) }
            }
            else -> terminer(attendue, EchecDuNavigateur.NonAboutie)
        }
        return true
    }

    /**
     * Un seul envoi, vers le serveur de la demande (E1) ; tout échec devient un
     * état (E5). La fin s'écrit hors du verrou : elle ne remplace qu'[enCours],
     * car une session a pu s'ouvrir par mot de passe entre-temps.
     */
    private suspend fun echanger(demande: DemandeDeConnexion, code: String, enCours: EtatDuNavigateur.Echange) {
        val echec = try {
            val ouverte = session.ouvrir(demande.serverUrl) {
                api.echanger(demande.serverUrl, code, demande.verificateur)
            }
            // Une session ouverte entre-temps n'est pas remplacée (D7).
            if (!ouverte) _etat.compareAndSet(enCours, EtatDuNavigateur.Aucun)
            return
        } catch (annulation: CancellationException) {
            throw annulation
        } catch (erreur: ServerException) {
            Log.i(TAG, "Échange refusé ou impossible", erreur)
            EchecDuNavigateur.Serveur(erreur)
        } catch (panne: Exception) {
            Log.w(TAG, "Session non enregistrée après l'échange", panne)
            EchecDuNavigateur.SessionNonEcrite
        }
        _etat.compareAndSet(enCours, EtatDuNavigateur.Terminee(demande.serverUrl, demande.choix, echec))
    }

    private suspend fun clore(echec: EchecDuNavigateur?) = session.sousLeVerrou {
        demande?.let { terminer(it, echec) }
    }

    /** À n'appeler que sous le verrou, comme tout ce qui suit. */
    private suspend fun terminer(attendue: DemandeDeConnexion, echec: EchecDuNavigateur?) {
        if (retirer(attendue)) _etat.value = EtatDuNavigateur.Terminee(attendue.serverUrl, attendue.choix, echec)
    }

    /**
     * Retire [attendue] du disque, puis de la mémoire. Un retrait raté laisse
     * la demande en attente, et l'écran le dit (C8).
     */
    private suspend fun retirer(attendue: DemandeDeConnexion): Boolean = try {
        store.retirerLaDemande()
        demande = null
        true
    } catch (panne: Exception) {
        Log.w(TAG, "Demande de connexion non retirée", panne)
        _etat.value = EtatDuNavigateur.EnAttente(attendue.serverUrl, disqueEnPanne = true)
        false
    }

    /** Écrit la demande avant d'en rendre la page (B5) ; celle qui attendait reste si l'écriture échoue. */
    private suspend fun demander(serverUrl: String, choix: ChoixDeConnexion): String? {
        val nouvelle = DemandeDeConnexion.nouvelle(serverUrl, choix, now())
        return try {
            store.ecrireLaDemande(nouvelle)
            attendre(nouvelle)
            pageDeConsentement(nouvelle, appareil)
        } catch (panne: Exception) {
            Log.w(TAG, "Demande de connexion non enregistrée", panne)
            direSansDemande(serverUrl, choix, EchecDuNavigateur.DemandeNonEcrite)
            null
        }
    }

    /** Dit [echec], survenu avant qu'une page s'ouvre ; la demande qui attendait, s'il y en a une, attend encore. */
    private fun direSansDemande(serverUrl: String, choix: ChoixDeConnexion, echec: EchecDuNavigateur) {
        _etat.value = demande?.let { EtatDuNavigateur.EnAttente(it.serverUrl, disqueEnPanne = true) }
            ?: EtatDuNavigateur.Terminee(serverUrl, choix, echec)
    }

    private fun attendre(nouvelle: DemandeDeConnexion) {
        demande = nouvelle
        _etat.value = EtatDuNavigateur.EnAttente(nouvelle.serverUrl)
    }

    private companion object {
        const val TAG = "ConnexionNavigateur"
    }
}
