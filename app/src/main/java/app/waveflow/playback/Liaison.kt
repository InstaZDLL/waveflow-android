package app.waveflow.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.waveflow.model.StreamNetwork
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Vrai si le réseau actif n'est pas facturé au volume : Wi-Fi ou Ethernet
 * ordinaires, pas un Wi-Fi déclaré payant ni les données mobiles.
 *
 * Faux quand on ne peut pas le savoir — aucun réseau, ou l'accès à son état
 * refusé : dans le doute, on ne dépense pas le forfait de l'utilisateur.
 *
 * La seule lecture du réseau de l'application : le repli sur l'original (R22 de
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
 * Émet chaque fois que le réseau revient : un réseau par défaut qui devient
 * disponible, autre que celui qui l'était déjà à l'inscription. C'est ce qui
 * relance l'envoi des écoutes après un échec (N12 de
 * `docs/ecoutes-vers-le-serveur.md`).
 *
 * Android annonce aussi, dès l'inscription, le réseau déjà là. Il ne revient
 * pas : l'envoi vient d'échouer sur lui, et le compter relancerait aussitôt
 * l'essai, sans fin, tant que le serveur reste injoignable. Le même réseau
 * perdu puis retrouvé, lui, revient.
 *
 * Sans service ou sans droit, le flux n'émet jamais : les écoutes repartent
 * aux autres réveils, ou au bout de l'attente.
 */
internal fun Context.retoursDuReseau(): Flow<Unit> = callbackFlow {
    val connectivite: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
    val rappel = object : ConnectivityManager.NetworkCallback() {
        /** Le réseau du moment ; celui de l'inscription, jusqu'à ce qu'il change ou se perde. */
        @Volatile
        private var present: Network? = try {
            connectivite?.activeNetwork
        } catch (_: SecurityException) {
            null
        }

        override fun onAvailable(network: Network) {
            if (network != present) trySend(Unit)
            present = network
        }

        override fun onLost(network: Network) {
            if (network == present) present = null
        }
    }
    val inscrite = try {
        connectivite?.also { it.registerDefaultNetworkCallback(rappel) }
    } catch (_: SecurityException) {
        null
    }

    awaitClose { inscrite?.unregisterNetworkCallback(rappel) }
}.conflate()
