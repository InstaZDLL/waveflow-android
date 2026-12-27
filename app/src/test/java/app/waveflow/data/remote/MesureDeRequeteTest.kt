package app.waveflow.data.remote

import app.waveflow.testing.FauxServeurDuCatalogue
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Le compte des octets du forfait, face à des réponses gzip de taille connue (Q10, Q12, Q14). */
class MesureDeRequeteTest {

    private val serveur = MockWebServer()
    private val transfert = Transfert()

    @Before
    fun demarrer() = serveur.start()

    @After
    fun arreter() = serveur.shutdown()

    @Test
    fun `sur un reseau facture, le compte est celui des octets compresses`() {
        val reponse = compressible()
        val mesure = MesureDeRequete(transfert, { Liaison.FACTUREE })

        val corps = lire(reponse, mesure).getOrThrow()

        assertEquals(100_000, corps.length)
        assertEquals(reponse.getBody()!!.size, transfert.factures)
        assertEquals(transfert.factures, mesure.recus)
        assertTrue("compressé : ${transfert.factures}", transfert.factures < 1_000)
    }

    @Test
    fun `sur un reseau libre, la reponse se pese sans rien couter`() {
        val reponse = compressible()
        val mesure = MesureDeRequete(transfert, { Liaison.LIBRE })

        val _ = lire(reponse, mesure).getOrThrow()

        assertEquals(0L, transfert.factures)
        assertEquals(reponse.getBody()!!.size, mesure.recus)
    }

    @Test
    fun `le budget coupe la reponse a l'octet qui le passe`() {
        val mesure = MesureDeRequete(transfert, { Liaison.FACTUREE }, budget = 50_000)

        assertTrue(lire(bruyante(200_000), mesure).isFailure)

        assertEquals(Coupure.BUDGET, mesure.coupure)
        assertEquals(50_001L, transfert.factures)
    }

    @Test
    fun `une reponse qui s'arrete juste au budget est entiere`() {
        val reponse = bruyante(20_000)
        val taille = reponse.getBody()!!.size
        val mesure = MesureDeRequete(transfert, { Liaison.FACTUREE }, budget = taille)

        assertTrue(lire(reponse, mesure).isSuccess)

        assertNull(mesure.coupure)
        assertEquals(taille, transfert.factures)
    }

    @Test
    fun `sans facture, rien ne part sur un reseau facture`() {
        val mesure = MesureDeRequete(transfert, { Liaison.FACTUREE }, sansFacture = true)

        assertTrue(lire(compressible(), mesure).isFailure)

        assertEquals(Coupure.RESEAU_FACTURE, mesure.coupure)
        assertEquals(0L, transfert.factures)
    }

    @Test
    fun `une requete coupee est annulee, et sa suite ne se lit pas dans son dos`() {
        val annules = AtomicInteger()
        val client = OkHttpClient.Builder().eventListener(
            object : EventListener() {
                override fun canceled(call: Call) {
                    annules.incrementAndGet()
                }
            },
        ).build()
        val mesure = MesureDeRequete(transfert, { Liaison.FACTUREE }, budget = 50_000)

        assertTrue(lire(bruyante(200_000), mesure, ServerHttp(client)).isFailure)

        assertEquals(1, annules.get())
    }

    private fun lire(
        reponse: MockResponse,
        mesure: MesureDeRequete,
        http: ServerHttp = ServerHttp(),
    ): Result<String> = runBlocking {
        serveur.enqueue(reponse)
        runCatching { http.observePar(mesure).get(serveur.url("/").toString(), "x") }
    }

    private fun compressible() = FauxServeurDuCatalogue.json("a".repeat(100_000))

    private fun bruyante(taille: Int): MockResponse {
        val hasard = Random(1)
        return FauxServeurDuCatalogue.json(String(CharArray(taille) { ' ' + hasard.nextInt(90) }))
    }
}
