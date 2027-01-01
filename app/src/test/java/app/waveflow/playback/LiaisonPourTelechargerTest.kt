package app.waveflow.playback

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.remote.Liaison
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.time.Duration.Companion.seconds

/** Le réseau tel que le voit un téléchargement (HO15 et HO42 de `docs/hors-ligne.md`). */
@Suppress("DEPRECATION") // `allNetworks`, comme `Liaison.kt`.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiaisonPourTelechargerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val connectivite = app.getSystemService(ConnectivityManager::class.java)
    private val reseau = connectivite.activeNetwork!!
    private val autre = connectivite.allNetworks.first { it != reseau }

    init {
        // Robolectric décrit d'autres réseaux que l'actif : ils n'existent pas ici.
        connectivite.allNetworks.forEach { poser(it, null) }
    }

    private fun poser(reseau: Network, description: NetworkCapabilities?) =
        shadowOf(connectivite).setNetworkCapabilities(reseau, description)

    private fun capacites(vararg capacites: Int, vpn: Boolean = false) =
        ShadowNetworkCapabilities.newInstance().also { description ->
            val ombre = shadowOf(description)
            ombre.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            capacites.forEach { ombre.addCapability(it) }
            if (vpn) {
                ombre.addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                ombre.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            } else {
                ombre.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            }
        }

    private fun liaison() = app.liaisonPourTelecharger().liaison

    @Test
    fun `un reseau verifie coute ce qu'Android en dit`() {
        poser(reseau, capacites(VALIDE, GRATUIT))
        assertEquals(Liaison.LIBRE, liaison())

        poser(reseau, capacites(VALIDE))
        assertEquals(Liaison.FACTUREE, liaison())
    }

    @Test
    fun `un Wi-Fi sans Internet ne sert pas a telecharger`() {
        poser(reseau, capacites(GRATUIT))
        assertEquals(Liaison.ABSENTE, liaison())
    }

    private fun nomDuReseau(vararg capacites: Int, transport: Int, vpn: Boolean = false): ReseauDuMoment {
        val description = capacites(*capacites, vpn = vpn)
        shadowOf(description).addTransportType(transport)
        poser(reseau, description)
        return app.reseauDuMoment()
    }

    @Test
    fun `un ecran ne dit donnees mobiles qu'a qui est dessus`() {
        // Le réseau sous le VPN, sans lequel Android n'en dirait rien.
        poser(autre, capacites(VALIDE, GRATUIT))
        val wifi = NetworkCapabilities.TRANSPORT_WIFI

        assertEquals(ReseauDuMoment.LIBRE, nomDuReseau(VALIDE, GRATUIT, transport = wifi))
        assertEquals(ReseauDuMoment.MOBILE, nomDuReseau(VALIDE, transport = NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(ReseauDuMoment.WIFI_FACTURE, nomDuReseau(VALIDE, transport = wifi))
        assertEquals(ReseauDuMoment.VPN_FACTURE, nomDuReseau(VALIDE, transport = wifi, vpn = true))
        assertEquals(ReseauDuMoment.WIFI_SANS_INTERNET, nomDuReseau(GRATUIT, transport = wifi))
        assertEquals(ReseauDuMoment.FACTURE, nomDuReseau(VALIDE, transport = NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    @Test
    fun `sans reseau actif, la liaison est absente`() {
        shadowOf(connectivite).setDefaultNetworkActive(false)
        shadowOf(connectivite).setActiveNetworkInfo(null)
        assertEquals(Liaison.ABSENTE, liaison())
        assertEquals(ReseauDuMoment.ABSENT, app.reseauDuMoment())
    }

    @Test
    fun `un VPN sans reseau dessous est absent, et vaut sa facturation sinon`() {
        poser(reseau, capacites(VALIDE, GRATUIT, vpn = true))
        assertEquals(Liaison.ABSENTE, liaison())

        poser(autre, capacites(VALIDE, GRATUIT))
        assertEquals(Liaison.LIBRE, liaison())

        // Un VPN qui ne se dit pas gratuit est facturé, même sur ce Wi-Fi.
        poser(reseau, capacites(VALIDE, vpn = true))
        assertEquals(Liaison.FACTUREE, liaison())
    }

    @Test
    fun `chaque changement se voit, y compris sous un VPN qui reste debout`() = runBlocking {
        poser(reseau, capacites(VALIDE, GRATUIT, vpn = true))
        poser(autre, capacites(VALIDE, GRATUIT))
        val vues = Channel<Liaison>(Channel.UNLIMITED)
        val suivi = launch(Dispatchers.Unconfined) { app.liaisonsPourTelecharger().collect { vues.send(it.liaison) } }
        withTimeout(10.seconds) {
            assertEquals(Liaison.LIBRE, vues.receive())

            poser(autre, null)
            shadowOf(connectivite).networkCallbacks.forEach { it.onLost(autre) }

            assertEquals(Liaison.ABSENTE, vues.receive())
        }
        // Le réseau par défaut, et les réseaux physiques.
        assertEquals(2, shadowOf(connectivite).networkCallbacks.size)
        suivi.cancelAndJoin()
        assertEquals(0, shadowOf(connectivite).networkCallbacks.size)
    }

    private companion object {
        const val VALIDE = NetworkCapabilities.NET_CAPABILITY_VALIDATED
        const val GRATUIT = NetworkCapabilities.NET_CAPABILITY_NOT_METERED
    }
}
