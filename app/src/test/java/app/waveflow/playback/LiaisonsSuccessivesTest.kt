package app.waveflow.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Le réseau tel que le suit la relève du catalogue (U14 et C7 de `docs/bibliotheque-unifiee.md`). */
@RunWith(RobolectricTestRunner::class)
class LiaisonsSuccessivesTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val connectivite = app.getSystemService(ConnectivityManager::class.java)
    private val reseau = connectivite.activeNetwork!!

    private val libre = capacites(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    private val facturee = capacites()

    private fun capacites(vararg capacites: Int) = ShadowNetworkCapabilities.newInstance().also { description ->
        capacites.forEach { shadowOf(description).addCapability(it) }
    }

    private fun annoncer(geste: ConnectivityManager.NetworkCallback.() -> Unit) =
        shadowOf(connectivite).networkCallbacks.forEach(geste)

    private fun suivre(geste: () -> Unit): List<EtatDeLiaison> = runBlocking {
        val vus = mutableListOf<EtatDeLiaison>()
        val suivi = launch(Dispatchers.Unconfined) { app.liaisonsSuccessives().toList(vus) }
        geste()
        suivi.cancelAndJoin()
        vus
    }

    @Test
    fun `la perte du reseau se voit, et son retour aussi`() {
        shadowOf(connectivite).setNetworkCapabilities(reseau, libre)

        val vus = suivre {
            annoncer { onLost(reseau) }
            annoncer { onCapabilitiesChanged(reseau, facturee) }
        }

        assertEquals(listOf(Liaison.LIBRE, Liaison.ABSENTE, Liaison.FACTUREE), vus.map { it.liaison })
    }

    @Test
    fun `sans reseau au depart, la liaison est absente et non facturee`() {
        shadowOf(connectivite).setDefaultNetworkActive(false)
        shadowOf(connectivite).setActiveNetworkInfo(null)

        assertEquals(listOf(EtatDeLiaison(Liaison.ABSENTE)), suivre {})
    }

    @Test
    fun `d'un Wi-Fi a un autre, le reseau change sans changer de prix`() {
        shadowOf(connectivite).setNetworkCapabilities(reseau, libre)
        val autre = ShadowNetwork.newInstance(4_321)

        val vus = suivre {
            annoncer { onCapabilitiesChanged(reseau, libre) }
            annoncer { onCapabilitiesChanged(autre, libre) }
        }

        assertEquals(
            listOf(
                EtatDeLiaison(Liaison.LIBRE, reseau.networkHandle),
                EtatDeLiaison(Liaison.LIBRE, autre.networkHandle),
            ),
            vus,
        )
    }

    @Test
    fun `un reseau bloque pour l'application vaut un reseau absent, jusqu'a son deblocage`() {
        shadowOf(connectivite).setNetworkCapabilities(reseau, facturee)

        val vus = suivre {
            annoncer { onCapabilitiesChanged(reseau, facturee) }
            annoncer { onBlockedStatusChanged(reseau, true) }
            annoncer { onBlockedStatusChanged(reseau, false) }
        }

        assertEquals(listOf(Liaison.FACTUREE, Liaison.ABSENTE, Liaison.FACTUREE), vus.map { it.liaison })
        assertEquals(0, shadowOf(connectivite).networkCallbacks.size)
    }
}
