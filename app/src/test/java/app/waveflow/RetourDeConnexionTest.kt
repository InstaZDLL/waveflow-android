package app.waveflow

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.remote.ChoixDeConnexion
import app.waveflow.data.remote.EtatDuNavigateur
import app.waveflow.model.ServerSession
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * L'activité qui reçoit le retour du navigateur, sur la vraie application et
 * son vrai manifeste (`docs/connexion-navigateur.md`, D1, D2, D6).
 */
@RunWith(RobolectricTestRunner::class)
class RetourDeConnexionTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val container = (app as WaveFlowApp).container
    private val connexion = container.connexionParNavigateur
    private val server = MockWebServer()
    private var activite: ActivityController<RetourDeConnexionActivity>? = null

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        activite?.destroy()
        runBlocking { connexion.annuler() }
        server.shutdown()
    }

    private fun vue(adresse: String) = Intent(Intent.ACTION_VIEW, adresse.toUri())

    /** Remet [adresse] comme le ferait le navigateur, et attend la fin de l'activité. */
    private fun revenir(adresse: String): RetourDeConnexionActivity {
        val lancee = Robolectric.buildActivity(RetourDeConnexionActivity::class.java, vue(adresse)).setup()
        activite = lancee
        attendre("la fin de l'activité") { lancee.get().isFinishing }
        return lancee.get()
    }

    /** La relecture et l'échange tournent sur de vrais fils : on laisse passer le fil principal. */
    private fun attendre(quoi: String, condition: () -> Boolean) {
        val limite = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("jamais vu : $quoi", System.currentTimeMillis() < limite)
            shadowOf(app.mainLooper).idle()
            Thread.sleep(5)
        }
    }

    private fun demander(): String {
        val page = runBlocking {
            connexion.commencer(server.url("/").toString(), ChoixDeConnexion(motDePasse = false, navigateur = true))
        }
        return requireNotNull(requireNotNull(page).toHttpUrl().queryParameter("state"))
    }

    @Test
    fun `le retour du navigateur va a sa propre activite, hors des recentes`() {
        val navigateur = vue("app.waveflow:/connexion?code=c&state=s").addCategory(Intent.CATEGORY_BROWSABLE)

        val trouvees = app.packageManager.queryIntentActivities(navigateur, PackageManager.MATCH_DEFAULT_ONLY)

        val info = trouvees.single { it.activityInfo.packageName == app.packageName }.activityInfo
        assertEquals(RetourDeConnexionActivity::class.java.name, info.name)
        assertTrue(info.exported)
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        assertNull("sans l'affinité de l'application", info.taskAffinity?.takeIf { it == app.packageName })
        assertTrue("une rotation ne la recrée pas", info.configChanges and ActivityInfo.CONFIG_ORIENTATION != 0)
    }

    @Test
    fun `un retour forge ne lance rien et laisse la demande`() {
        val state = demander()

        listOf(
            "app.waveflow:/connexion?code=c&state=etranger",
            "app.waveflow:/connexion?error=access_denied&state=etranger",
            "app.waveflow:connexion?code=c&state=$state",
            "app.waveflow://ailleurs/connexion?code=c&state=$state",
        ).forEach { assertNull(it, shadowOf(revenir(it)).nextStartedActivity) }

        assertTrue(connexion.etat.value is EtatDuNavigateur.EnAttente)
        assertEquals("rien n'est parti", 0, server.requestCount)
    }

    @Test
    fun `le bon retour ramene l'application sans attendre l'echange, et sans rien lui confier`() {
        val state = demander()
        // Le serveur ne répondra qu'après.
        val activite = revenir("app.waveflow:/connexion?code=code_factice&state=$state")

        val lancee = requireNotNull(shadowOf(activite).nextStartedActivity)
        assertEquals(MainActivity::class.java.name, lancee.component?.className)
        val drapeaux =
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(drapeaux, lancee.flags and drapeaux)
        assertNull("ni l'adresse", lancee.data)
        assertNull("ni le code", lancee.extras)
        assertFalse(lancee.toUri(0), lancee.toUri(0).contains("code_factice"))
        assertTrue(demandeLeServeur(lancee))
        assertEquals(ServerSession.Disconnected, container.serverSessionRepository.session.value)

        server.enqueue(MockResponse().setBody(JETONS))
        attendre("la session") { container.serverSessionRepository.session.value is ServerSession.Connected }
        assertNotNull(server.takeRequest().body)
        runBlocking { container.serverSessionRepository.disconnect() }
    }

    @Test
    fun `une demande de la vue Serveur redonnee par les recentes ne rejoue pas`() {
        val intent = versLeServeur(app)
        assertTrue(demandeLeServeur(intent))
        assertFalse(demandeLeServeur(intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertFalse(demandeLeServeur(Intent(Intent.ACTION_MAIN)))
        assertFalse(demandeLeServeur(null))
    }

    private companion object {
        const val JETONS = """{"access_token":"wfa_1","refresh_token":"wfr_1","expires_in":900,
            "device_id":"a","user":{"id":"u","username":"admin","role":"admin"}}"""
    }
}
