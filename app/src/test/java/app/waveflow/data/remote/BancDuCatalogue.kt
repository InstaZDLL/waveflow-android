package app.waveflow.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.CatalogueDao
import app.waveflow.data.local.CatalogueDatabase
import app.waveflow.data.local.LignesDuCatalogue
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.AlbumServi
import app.waveflow.testing.ArtisteServi
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FausseMusiqueGardee
import app.waveflow.testing.FauxServeurDuCatalogue
import app.waveflow.testing.TitreServi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * De quoi éprouver la relève du catalogue face à un serveur de test qui répond
 * comme `waveflow-server`, avec les vraies bases Room et le vrai client HTTP.
 *
 * Les tests lancent les tournées eux-mêmes : une tournée finie, rien ne bouge
 * plus.
 */
internal abstract class BancDuCatalogue {

    val context: Context = ApplicationProvider.getApplicationContext()
    val serveur = FauxServeurDuCatalogue()
    lateinit var catalogue: CatalogueDatabase
    lateinit var principale: WaveFlowDatabase
    lateinit var session: ServerSessionRepository
    lateinit var donnees: ReleveDesDonnees
    lateinit var releve: ReleveDuCatalogue
    val dao: CatalogueDao get() = catalogue.catalogueDao()
    val liaisons = MutableStateFlow(LIBRE)
    val musique = FausseMusiqueGardee()
    val portee = CoroutineScope(Job() + Dispatchers.Unconfined)
    var heure = 0L

    @Before
    fun preparer() = runBlocking {
        effacerLesBases()
        serveur.demarrer()
        catalogue = CatalogueDatabase.build(context)
        principale = WaveFlowDatabase.build(context)
        session = sessionDe(ServerSession.Connected(serveur.adresse, COMPTE, JETON, "r", "appareil", Long.MAX_VALUE))
        donnees = ReleveDesDonnees(
            principale.donneesPersoDao(),
            HttpSynchroApi(),
            session,
            effacerLaCopie = dao::effacerLeCompte,
            musique = musique,
        )
        releve = ReleveDuCatalogue(dao, ClientDuCatalogue(ServerHttp()), session, donnees, liaisons) { heure }
        // Sans autre fil : un changement de réseau est vu avant que l'appelant ne reprenne la main.
        val _ = portee.launch { releve.ecouter() }
    }

    @After
    fun ranger() {
        portee.cancel()
        catalogue.close()
        principale.close()
        serveur.web.shutdown()
        effacerLesBases()
    }

    /** Une relève qui recommencerait sans fin tombe, au lieu de bloquer les tests. */
    fun eprouver(essai: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000, essai) }

    /** Trois titres copiés, puis [changement] sur le serveur ; ce qui a été demandé jusque-là s'oublie. */
    suspend fun copierPuis(changement: () -> Unit) {
        serveur.remplir(3)
        releve.tournee()
        assertFalse(bibliotheque().releveDu)
        changement()
        serveur.demandes()
    }

    /** @return les chemins demandés. */
    suspend fun releverParLeFlux(): List<String> {
        releve.reessayer()
        releve.tournee()
        return serveur.demandes()
    }

    /** « Relever maintenant » sur un réseau facturé, jusqu'à sa demande. */
    suspend fun estimer(): DemandeDAccord {
        liaisons.value = FACTUREE
        releve.tournee()
        serveur.demandes()
        releve.releverMaintenant()
        releve.tournee()
        return checkNotNull(releve.memoire.value.demande) { "Aucune demande" }
    }

    suspend fun rouvrir() {
        session.disconnect()
        session.connect(serveur.adresse, COMPTE, "x")
    }

    fun compte() = cleDuCompte(serveur.adresse, COMPTE)

    suspend fun copie(): LignesDuCatalogue = dao.copie(compte()).lignes

    suspend fun bibliotheque(id: String = "b1") = dao.bibliotheques(compte()).single { it.id == id }

    /** Les lignes de toutes les tables, montrées ou non. */
    fun lignesEcrites(): Int = listOf("titres", "albums", "artistes").sumOf { table ->
        catalogue.openHelper.readableDatabase.query("SELECT COUNT(*) FROM ${table}_du_catalogue").use {
            it.moveToFirst()
            it.getInt(0)
        }
    }

    /** Les pages des trois listes demandées, sans leur préfixe. */
    fun pages(): List<String> = serveur.demandes().map { it.removePrefix("/api/v2/") }
        .filter { chemin -> listOf("songs", "albums", "artists").any(chemin::startsWith) }

    suspend fun sessionDe(ouverte: ServerSession) =
        ServerSessionRepository(FakeServerApi(), FakeSessionStore(stored = ouverte), "Pixel").also { it.restore() }

    fun effacerLesBases() {
        val _ = context.deleteDatabase(CatalogueDatabase.NAME)
        val _ = context.deleteDatabase("waveflow.db")
    }

    companion object {
        const val JETON = "jeton-tres-secret"
        const val COMPTE = "utilisateur-prive"
        val LIBRE = EtatDeLiaison(Liaison.LIBRE, 1)
        val FACTUREE = EtatDeLiaison(Liaison.FACTUREE, 2)
        val ABSENTE = EtatDeLiaison(Liaison.ABSENTE)

        /** [taille] caractères que gzip ne réduit que d'un quart. */
        fun bruit(graine: Int, taille: Int): String {
            val lettres = ('a'..'z') + ('A'..'Z') + ('0'..'9')
            val hasard = Random(graine)
            return String(CharArray(taille) { lettres[hasard.nextInt(lettres.size)] })
        }
    }
}
