package app.waveflow.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

/**
 * Le retour du réseau, qui relance l'envoi des écoutes après un échec (N12 de
 * `docs/ecoutes-vers-le-serveur.md`), lu sur les rappels d'Android.
 *
 * Robolectric n'appelle pas le rappel de lui-même : chaque test lui fait dire
 * ce qu'Android dirait. Depuis Android 10, l'annonce d'un réseau est, dans un
 * seul appel du système, `onAvailable`, ses capacités, puis
 * `onBlockedStatusChanged` ([annoncer]).
 */
@RunWith(RobolectricTestRunner::class)
class RetoursDuReseauTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val connectivite = app.getSystemService(ConnectivityManager::class.java)
    private val present: Network = connectivite.activeNetwork!!
    private val autre: Network = ShadowNetwork.newInstance(AUTRE_RESEAU)

    /** Les retours vus pendant [geste], où Android rappelle ce qu'on lui fait dire. */
    private fun suivre(geste: (ConnectivityManager.NetworkCallback) -> Unit): Int {
        var retours = 0
        app.suiviDuReseau().ouvrir { retours++ }.use {
            shadowOf(connectivite).networkCallbacks.forEach(geste)
        }
        return retours
    }

    private fun ConnectivityManager.NetworkCallback.annoncer(network: Network, bloque: Boolean = false) {
        onAvailable(network)
        onBlockedStatusChanged(network, bloque)
    }

    @Test
    fun `le reseau deja la a l'inscription ne revient pas`() {
        // Android l'annonce dès l'inscription. L'envoi vient d'échouer sur
        // lui : le compter relancerait l'essai sans fin.
        assertEquals(0, suivre { it.annoncer(present) })
    }

    @Test
    fun `le meme reseau perdu puis retrouve revient`() {
        assertEquals(
            1,
            suivre {
                it.annoncer(present)
                it.onLost(present)
                it.annoncer(present)
            },
        )
    }

    @Test
    fun `un autre reseau revient`() {
        assertEquals(1, suivre { it.annoncer(autre) })
    }

    @Test
    fun `le reseau de depart qui reprend la main apres un autre revient`() {
        // Android ne dit pas toujours `onLost` du réseau par défaut quitté :
        // le retour se juge sur le réseau du moment, pas sur celui du début.
        assertEquals(
            2,
            suivre {
                it.annoncer(autre)
                it.annoncer(present)
            },
        )
    }

    @Test
    fun `un reseau bloque a l'inscription ne revient pas`() {
        // Bloqué pour l'application, le réseau par défaut est tu par
        // `activeNetwork`, mais Android l'annonce au rappel. Le prendre pour
        // nouveau relancerait l'essai à chaque inscription, sans attendre.
        shadowOf(connectivite).setActiveNetworkInfo(null)
        assertNull(connectivite.activeNetwork)

        assertEquals(0, suivre { it.annoncer(present, bloque = true) })
    }

    @Test
    fun `un reseau bloque revient une fois debloque`() {
        shadowOf(connectivite).setActiveNetworkInfo(null)

        assertEquals(
            1,
            suivre {
                it.annoncer(present, bloque = true)
                it.onBlockedStatusChanged(present, false)
            },
        )
    }

    @Test
    fun `un autre reseau, bloque, ne revient pas`() {
        assertEquals(0, suivre { it.annoncer(autre, bloque = true) })
    }

    @Test
    fun `avant Android 10, l'annonce d'un autre reseau suffit`() {
        // `onBlockedStatusChanged` n'y existe pas : `onAvailable` décide seul.
        var retours = 0
        val rappel = RetoursDuReseau(present = present, retour = { retours++ }, blocageAnnonce = false)

        rappel.onAvailable(present)
        rappel.onAvailable(autre)

        assertEquals(1, retours)
    }

    @Test
    fun `le suivi ferme, le rappel est desinscrit`() {
        suivre { assertEquals(1, shadowOf(connectivite).networkCallbacks.size) }

        assertEquals(0, shadowOf(connectivite).networkCallbacks.size)
    }

    private companion object {
        const val AUTRE_RESEAU = 4_242
    }
}
