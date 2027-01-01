package app.waveflow.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.SuiviDuReseau
import app.waveflow.model.StreamNetwork
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException

/**
 * Vrai si le réseau actif n'est pas facturé au volume : Wi-Fi ou Ethernet
 * ordinaires, pas un Wi-Fi déclaré payant ni les données mobiles.
 *
 * Faux quand on ne peut pas le savoir — aucun réseau, ou l'accès à son état
 * refusé : dans le doute, on ne dépense pas le forfait de l'utilisateur.
 *
 * La seule lecture de ce que coûte le réseau : le repli sur l'original (R22 de
 * `docs/deplacement-dans-un-transcodage.md`) et la qualité automatique (Q2 de
 * `docs/qualite-automatique.md`) en décident de la même façon.
 */
internal fun Context.surLiaisonNonFacturee(): Boolean {
    val connectivite = getSystemService(ConnectivityManager::class.java) ?: return false
    val capacites = try {
        connectivite.getNetworkCapabilities(connectivite.activeNetwork)
    } catch (_: SecurityException) {
        // `ACCESS_NETWORK_STATE` est déclarée au manifeste ; un système qui la
        // refuserait quand même ne doit pas faire tomber la lecture.
        null
    }
    return capacites.nonFacturee()
}

/**
 * Vrai si rien ne peut joindre [adresse] parce que le téléphone n'a aucun
 * réseau, VPN mis à part : l'interface d'un VPN reste debout en mode avion,
 * Android la dit même vérifiée, et chaque connexion y attend son délai
 * (HO28 de `docs/hors-ligne.md`).
 *
 * Un réseau sans Internet compte : le serveur peut être sur le Wi-Fi de la
 * maison. Au moindre doute — service absent, droit refusé, réseau dont on ne
 * lit pas les capacités —, le réseau est là. De même pour un serveur sur le
 * téléphone lui-même, ou derrière son partage de connexion, qu'Android ne
 * compte pas parmi ses réseaux.
 *
 * @param adresse celle du serveur, telle que la session la garde ; `null` sans
 *   session, et la demande dira elle-même ce qui manque.
 */
internal fun Context.aucunReseauVers(
    adresse: String?,
    partage: () -> Boolean = ::unPartageEstOuvert,
): Boolean = adresse != null && !unReseauPhysique(dansLeDoute = true) && !estCeTelephone(adresse) && !partage()

/**
 * La liste entière, et non un rappel : celui-ci ne dit rien quand il n'y a aucun
 * réseau, ce qui ne se distingue pas d'une réponse qui tarde.
 *
 * @param dansLeDoute ce que vaut un réseau dont on ne lit pas les capacités : il
 *   peut être en train de partir.
 */
@Suppress("DEPRECATION") // Voir au-dessus : `registerNetworkCallback` ne remplace pas cette lecture.
private fun Context.unReseauPhysique(dansLeDoute: Boolean): Boolean {
    val connectivite = getSystemService(ConnectivityManager::class.java) ?: return dansLeDoute
    return try {
        connectivite.allNetworks.any { reseau ->
            val capacites = connectivite.getNetworkCapabilities(reseau) ?: return@any dansLeDoute
            capacites.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capacites.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }
    } catch (_: SecurityException) {
        dansLeDoute
    }
}

private fun estCeTelephone(adresse: String): Boolean {
    val hote = runCatching { ServerHttp.parseBase(adresse).host }.getOrNull() ?: return true
    return hote == "localhost" || hote == "::1" || hote.startsWith("127.")
}

/**
 * Vrai si le téléphone tient lui-même un réseau local, point d'accès ou partage
 * USB : une interface debout, ni bouclage ni tunnel, sous une adresse privée.
 */
private fun unPartageEstOuvert(): Boolean = try {
    NetworkInterface.getNetworkInterfaces().asSequence().any { carte ->
        carte.isUp && !carte.isLoopback && !carte.isPointToPoint &&
            carte.inetAddresses.asSequence().any { it is Inet4Address && it.isSiteLocalAddress }
    }
} catch (_: SocketException) {
    true
}

private fun NetworkCapabilities?.nonFacturee(): Boolean =
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

/**
 * Le réseau du moment, au sens de la qualité automatique, puis chacun de ses
 * changements.
 *
 * Le premier est lu tout de suite, par [surLiaisonNonFacturee] : sans réseau
 * lisible, c'est [StreamNetwork.Metered]. Les suivants viennent du réseau par
 * défaut, et de lui seul — le réseau qu'Android donne à l'application, celui
 * que les flux emprunteront. Un Wi-Fi qu'on déclare payant sans le quitter
 * change ses capacités, et compte donc comme un changement.
 *
 * **La perte du réseau n'est pas un changement** (Q3) : elle ne dit rien de
 * celui qui viendra, et une coupure passagère ne doit pas réécrire la file deux
 * fois. On garde le dernier réseau connu jusqu'au suivant.
 *
 * Le rappel arrive sur un fil du système, où `trySend` ne peut pas attendre :
 * le canal ne garde donc que le dernier réseau annoncé — un collecteur en
 * retard saute les intermédiaires, jamais le dernier —, et le flux que des
 * changements.
 */
internal fun Context.reseauxSuccessifs(): Flow<StreamNetwork> = callbackFlow {
    trySend(StreamNetwork.of(surLiaisonNonFacturee()))

    val connectivite: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
    val rappel = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            trySend(StreamNetwork.of(networkCapabilities.nonFacturee()))
        }
    }
    // Sans service ou sans droit, on s'en tient à la première lecture : la file
    // gardera le rendu de départ, comme avant la qualité automatique.
    val inscrite = try {
        connectivite?.also { it.registerDefaultNetworkCallback(rappel) }
    } catch (_: SecurityException) {
        null
    }

    awaitClose { inscrite?.unregisterNetworkCallback(rappel) }
}.conflate().distinctUntilChanged()

/**
 * Ce que coûte le réseau du moment, puis chacun de ses changements, pour la
 * relève du catalogue (U14 et C7 de `docs/bibliotheque-unifiee.md`).
 *
 * À la différence de [reseauxSuccessifs], la perte du réseau en est un : un
 * relevé s'y arrête sans se dire en panne. Un réseau qu'Android bloque pour
 * l'application (économiseur de données) vaut un réseau absent.
 *
 * Sans service ou sans droit, on s'en tient à la première lecture.
 */
internal fun Context.liaisonsSuccessives(): Flow<EtatDeLiaison> = callbackFlow {
    val connectivite: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
    val rappel = LiaisonsAnnoncees { trySend(it) }
    val inscrite = try {
        connectivite?.also { it.registerDefaultNetworkCallback(rappel) }
    } catch (_: SecurityException) {
        null
    }
    // Après l'inscription : perdu entre les deux, le réseau ne s'annoncerait pas.
    rappel.commencer { etatDeLiaison(connectivite) }
    awaitClose { inscrite?.unregisterNetworkCallback(rappel) }
}.conflate().distinctUntilChanged()

private fun Context.etatDeLiaison(connectivite: ConnectivityManager?): EtatDeLiaison {
    val reseau = try {
        connectivite?.activeNetwork
    } catch (_: SecurityException) {
        null
    } ?: return EtatDeLiaison(Liaison.ABSENTE)
    val liaison = if (surLiaisonNonFacturee()) Liaison.LIBRE else Liaison.FACTUREE
    return EtatDeLiaison(liaison, reseau.networkHandle)
}

/**
 * Le réseau de cet instant, pour un téléchargement (HO15 et HO42 de
 * `docs/hors-ligne.md`). Il coûte ce qu'en dit [surLiaisonNonFacturee], et
 * compte pour absent dans trois cas de plus que pour la relève du catalogue :
 *
 * - Android ne l'a pas vérifié : un Wi-Fi sans Internet, un portail ;
 * - c'est un VPN sans rien dessous. Son interface reste debout en mode avion et
 *   Android la dit vérifiée ; seule sa facturation la trahit, et un accord sur
 *   les données mobiles la laisserait passer ;
 * - on ne sait pas lire ce qu'il est : dans le doute, rien ne part.
 */
internal fun Context.liaisonPourTelecharger(): EtatDeLiaison {
    val absente = EtatDeLiaison(Liaison.ABSENTE)
    val connectivite = getSystemService(ConnectivityManager::class.java) ?: return absente
    return try {
        val reseau = connectivite.activeNetwork
        val capacites = connectivite.getNetworkCapabilities(reseau)
        val utilisable = capacites != null &&
            capacites.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (
                capacites.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                    unReseauPhysique(dansLeDoute = false)
                )
        when {
            reseau == null || !utilisable -> absente
            capacites.nonFacturee() -> EtatDeLiaison(Liaison.LIBRE, reseau.networkHandle)
            else -> EtatDeLiaison(Liaison.FACTUREE, reseau.networkHandle)
        }
    } catch (_: SecurityException) {
        absente
    }
}

/**
 * [liaisonPourTelecharger], puis chacun de ses changements. Suit le réseau par
 * défaut, et aussi les réseaux physiques : la perte de celui que porte un VPN
 * n'est pas celle du VPN. Chaque annonce fait relire l'état entier, hors du fil
 * du système.
 */
internal fun Context.liaisonsPourTelecharger(): Flow<EtatDeLiaison> =
    annoncesDuReseau().map { liaisonPourTelecharger() }.distinctUntilChanged()

/**
 * Le réseau du moment tel qu'un écran le nomme, quand il retient un
 * téléchargement : dire « données mobiles » à quelqu'un qui est sur un Wi-Fi
 * serait faux.
 */
internal enum class ReseauDuMoment(val liaison: Liaison) {
    LIBRE(Liaison.LIBRE),
    MOBILE(Liaison.FACTUREE),
    WIFI_FACTURE(Liaison.FACTUREE),

    /** Un VPN posé sur un Wi-Fi, et qu'Android dit facturé. */
    VPN_FACTURE(Liaison.FACTUREE),

    /** Facturé, sans qu'on sache par quoi il passe. */
    FACTURE(Liaison.FACTUREE),

    /** Un Wi-Fi qu'Android n'a pas vérifié : sans Internet, ou derrière un portail (HO42). */
    WIFI_SANS_INTERNET(Liaison.ABSENTE),
    ABSENT(Liaison.ABSENTE),
}

/** Le même réseau que [liaisonPourTelecharger], avec de quoi le nommer. */
internal fun Context.reseauDuMoment(): ReseauDuMoment {
    val capacites = try {
        getSystemService(ConnectivityManager::class.java)?.let { it.getNetworkCapabilities(it.activeNetwork) }
    } catch (_: SecurityException) {
        null
    }
    fun passePar(transport: Int) = capacites?.hasTransport(transport) == true
    val wifi = passePar(NetworkCapabilities.TRANSPORT_WIFI)
    return when (liaisonPourTelecharger().liaison) {
        Liaison.LIBRE -> ReseauDuMoment.LIBRE
        Liaison.FACTUREE -> when {
            passePar(NetworkCapabilities.TRANSPORT_CELLULAR) -> ReseauDuMoment.MOBILE
            wifi && passePar(NetworkCapabilities.TRANSPORT_VPN) -> ReseauDuMoment.VPN_FACTURE
            wifi -> ReseauDuMoment.WIFI_FACTURE
            else -> ReseauDuMoment.FACTURE
        }
        Liaison.ABSENTE -> if (
            wifi && capacites?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == false
        ) {
            ReseauDuMoment.WIFI_SANS_INTERNET
        } else {
            ReseauDuMoment.ABSENT
        }
    }
}

/** [reseauDuMoment], puis chacun de ses changements. */
internal fun Context.reseauxDuMoment(): Flow<ReseauDuMoment> =
    annoncesDuReseau().map { reseauDuMoment() }.distinctUntilChanged()

private fun Context.annoncesDuReseau(): Flow<Unit> = callbackFlow {
    val connectivite: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
    fun rappel() = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = dire()

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = dire()

        override fun onLost(network: Network) = dire()

        private fun dire() {
            val _ = trySend(Unit)
        }
    }
    // `NetworkRequest` écarte les VPN d'elle-même.
    val physiques = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
    val inscrits = mutableListOf<ConnectivityManager.NetworkCallback>()
    try {
        rappel().let {
            connectivite?.registerDefaultNetworkCallback(it)
            inscrits += it
        }
        rappel().let {
            connectivite?.registerNetworkCallback(physiques, it)
            inscrits += it
        }
    } catch (_: SecurityException) {
        // On s'en tient à la première lecture.
    }
    // Après l'inscription : perdu entre les deux, le réseau ne s'annoncerait pas.
    val _ = trySend(Unit)
    awaitClose { inscrits.forEach { connectivite?.unregisterNetworkCallback(it) } }
}.conflate()

/**
 * Traduit les annonces du réseau par défaut. Android les fait sur un seul fil,
 * l'une après l'autre ; le verrou les sépare de [commencer]. Course non éprouvée.
 */
private class LiaisonsAnnoncees(
    private val annoncer: (EtatDeLiaison) -> Unit,
) : ConnectivityManager.NetworkCallback() {

    private var etat = EtatDeLiaison(Liaison.ABSENTE)
    private var bloque = false
    private var annoncee = false

    /** Dit le réseau du moment, sauf si une annonce, plus récente, est déjà passée. */
    @Synchronized
    fun commencer(lire: () -> EtatDeLiaison) {
        if (!annoncee) annoncer(lire())
    }

    @Synchronized
    override fun onAvailable(network: Network) {
        // Ses capacités suivent toujours : c'est là qu'on saura ce qu'il coûte.
        bloque = false
    }

    @Synchronized
    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        val liaison = if (networkCapabilities.nonFacturee()) Liaison.LIBRE else Liaison.FACTUREE
        etat = EtatDeLiaison(liaison, network.networkHandle)
        dire()
    }

    @Synchronized
    override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
        bloque = blocked
        dire()
    }

    @Synchronized
    override fun onLost(network: Network) {
        etat = EtatDeLiaison(Liaison.ABSENTE)
        dire()
    }

    private fun dire() {
        annoncee = true
        annoncer(if (bloque) EtatDeLiaison(Liaison.ABSENTE) else etat)
    }
}

/**
 * Le suivi du retour du réseau pour l'envoi des écoutes (N12 de
 * `docs/ecoutes-vers-le-serveur.md`), sur le rappel du réseau par défaut.
 * Le rappel est inscrit dès l'ouverture et désinscrit à la fermeture.
 *
 * Sans service ou sans droit, le suivi ne voit rien : les écoutes repartent
 * aux autres réveils, ou au bout de l'attente.
 */
internal fun Context.suiviDuReseau(): SuiviDuReseau = SuiviDuReseau { retour ->
    val connectivite: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
    try {
        val rappel = RetoursDuReseau(present = connectivite?.activeNetwork, retour = retour)
        connectivite?.registerDefaultNetworkCallback(rappel)
        AutoCloseable { connectivite?.unregisterNetworkCallback(rappel) }
    } catch (_: SecurityException) {
        AutoCloseable {}
    }
}

/**
 * Appelle [retour] chaque fois que le réseau revient : un réseau par défaut
 * que l'application peut utiliser, autre que [present], ou le même après sa
 * perte ou son blocage.
 *
 * - Android annonce, dès l'inscription, le réseau déjà là. Il ne revient pas :
 *   l'envoi vient d'échouer sur lui, et le compter relancerait aussitôt
 *   l'essai, sans fin, tant que le serveur reste injoignable.
 * - Un réseau bloqué pour l'application (économiseur de données, données en
 *   arrière-plan coupées) ne revient qu'une fois débloqué. Android l'annonce
 *   pourtant, alors que `activeNetwork` le tait : sans cela, il passerait
 *   pour nouveau à chaque inscription.
 *
 * Depuis Android 10, l'annonce d'un réseau finit par
 * [onBlockedStatusChanged], dans le même appel que [onAvailable] : c'est là
 * qu'un réseau nouveau est jugé. Avant, ce rappel n'existe pas, et
 * [onAvailable] décide seul.
 *
 * Android appelle le rappel sur un seul fil, l'un après l'autre.
 *
 * @param present le réseau par défaut à l'inscription, s'il y en a un.
 */
internal class RetoursDuReseau(
    private var present: Network?,
    private val retour: () -> Unit,
    private val blocageAnnonce: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
) : ConnectivityManager.NetworkCallback() {

    /** [present] vient d'arriver ; il reste à savoir s'il est bloqué. */
    private var nouveau = false

    /** [present] est bloqué pour l'application. */
    private var bloque = false

    override fun onAvailable(network: Network) {
        if (network == present) return
        present = network
        bloque = false
        if (blocageAnnonce) nouveau = true else retour()
    }

    override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
        if (network != present) return
        val revient = (nouveau || bloque) && !blocked
        nouveau = false
        bloque = blocked
        if (revient) retour()
    }

    override fun onLost(network: Network) {
        if (network == present) present = null
    }
}
