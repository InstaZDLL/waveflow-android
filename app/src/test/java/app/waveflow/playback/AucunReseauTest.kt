package app.waveflow.playback

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Savoir qu'aucun réseau ne porte la demande, VPN ou non (HO28 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
class AucunReseauTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val connectivite = app.getSystemService(ConnectivityManager::class.java)

    @Before
    fun modeAvion() = shadowOf(connectivite).clearAllNetworks()

    private fun aucun(adresse: String? = SERVEUR, partage: Boolean = false) =
        app.aucunReseauVers(adresse, partage = { partage })

    private fun ajouter(numero: Int, description: NetworkCapabilities?) {
        val reseau = ShadowNetwork.newInstance(numero)
        shadowOf(connectivite).addNetwork(reseau, null)
        shadowOf(connectivite).setNetworkCapabilities(reseau, description)
    }

    private fun capacites(vararg ajoutees: Int, vpn: Boolean = false) = ShadowNetworkCapabilities.newInstance().also {
        ajoutees.forEach(shadowOf(it)::addCapability)
        if (vpn) shadowOf(it).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    }

    private val vpn = capacites(
        NetworkCapabilities.NET_CAPABILITY_INTERNET,
        NetworkCapabilities.NET_CAPABILITY_VALIDATED,
        vpn = true,
    )

    @Test
    fun `en mode avion, il n'y a rien`() = assertTrue(aucun())

    @Test
    fun `un VPN reste seul n'est pas un reseau, meme verifie`() {
        ajouter(1, vpn)

        assertTrue(aucun())
    }

    @Test
    fun `un VPN porte par un reseau present laisse passer`() {
        ajouter(1, vpn)
        ajouter(2, capacites(NetworkCapabilities.NET_CAPABILITY_INTERNET))

        assertFalse(aucun())
    }

    @Test
    fun `un reseau sans Internet verifie compte, Wi-Fi ou cable`() {
        // Le Wi-Fi de la maison, box débranchée : INTERNET sans VALIDATED.
        ajouter(1, capacites(NetworkCapabilities.NET_CAPABILITY_INTERNET))

        assertFalse(aucun())
    }

    @Test
    fun `un reseau reserve a l'operateur ne compte pas`() {
        ajouter(1, capacites(NetworkCapabilities.NET_CAPABILITY_IMS))

        assertTrue(aucun())
    }

    @Test
    fun `un reseau dont on ne lit pas les capacites compte`() {
        ajouter(1, null)

        assertFalse(aucun())
    }

    @Test
    fun `sans session, la demande dira elle-meme ce qui manque`() = assertFalse(aucun(adresse = null))

    @Test
    fun `un serveur sur le telephone se joint sans reseau`() {
        listOf("http://localhost:4533", "127.0.0.1:4533", "http://[::1]:4533").forEach {
            assertFalse(it, aucun(adresse = it))
        }
    }

    @Test
    fun `un partage de connexion ouvert laisse sa chance au serveur`() = assertFalse(aucun(partage = true))

    private companion object {
        const val SERVEUR = "https://musique.test"
    }
}
