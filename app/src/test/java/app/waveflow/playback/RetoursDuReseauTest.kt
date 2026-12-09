package app.waveflow.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

/**
 * Le retour du réseau, qui relance l'envoi des écoutes après un échec (N12 de
 * `docs/ecoutes-vers-le-serveur.md`), lu sur les rappels d'Android.
 */
@RunWith(RobolectricTestRunner::class)
class RetoursDuReseauTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val connectivite = app.getSystemService(ConnectivityManager::class.java)
    private val present: Network get() = connectivite.activeNetwork!!

    /** Les retours vus pendant [geste], où Android rappelle ce qu'on lui fait dire. */
    private fun suivre(geste: (ConnectivityManager.NetworkCallback) -> Unit): Int = runBlocking {
        var retours = 0
        val suivi = launch(Dispatchers.Unconfined) { app.retoursDuReseau().collect { retours++ } }
        shadowOf(connectivite).networkCallbacks.forEach(geste)
        suivi.cancelAndJoin()
        retours
    }

    @Test
    fun `le reseau deja la a l'inscription ne revient pas`() {
        // Android l'annonce dès l'inscription. L'envoi vient d'échouer sur
        // lui : le compter relancerait l'essai sans fin.
        assertEquals(0, suivre { it.onAvailable(present) })
    }

    @Test
    fun `le meme reseau perdu puis retrouve revient`() {
        assertEquals(
            1,
            suivre {
                it.onLost(present)
                it.onAvailable(present)
            },
        )
    }

    @Test
    fun `un autre reseau revient`() {
        assertEquals(1, suivre { it.onAvailable(ShadowNetwork.newInstance(AUTRE_RESEAU)) })
    }

    @Test
    fun `le suivi termine, le rappel est desinscrit`() {
        suivre { assertEquals(1, shadowOf(connectivite).networkCallbacks.size) }

        assertEquals(0, shadowOf(connectivite).networkCallbacks.size)
    }

    private companion object {
        const val AUTRE_RESEAU = 4_242
    }
}
