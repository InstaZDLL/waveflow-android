package app.waveflow.data.remote

import app.waveflow.data.local.CurseurDeSynchroEntity
import app.waveflow.data.remote.Actualisation.Bilan
import app.waveflow.horsligne.EtatDesPlaylistsDuTelephone
import app.waveflow.testing.AlbumServi
import app.waveflow.testing.FauxServeurDuCatalogue.Companion.json
import app.waveflow.testing.TitreServi
import app.waveflow.ui.actualisation.ActualisationViewModel
import app.waveflow.ui.actualisation.EtatDActualisation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/**
 * « Tirer pour actualiser », des deux relèves à leur fin : les vraies boucles,
 * le vrai client HTTP et les vraies bases, face à un serveur de test qui tient
 * le journal et le catalogue.
 */
@RunWith(RobolectricTestRunner::class)
internal class ActualisationTest : BancDuCatalogue() {

    /** Les titres de la playlist sur le serveur, et la tête de son journal. */
    @Volatile
    private var playlist = listOf("b1-t00000", "b1-t00001")

    @Volatile
    private var tete = TETE_LUE

    /** Passe avant toute réponse ; `null` pour la réponse ordinaire. */
    @Volatile
    private var panne: (String) -> MockResponse? = { null }

    /** Retient les réponses du serveur tant qu'il n'est pas ouvert. */
    private val barrieres = mutableListOf<CountDownLatch>()

    private val actualisation get() = Actualisation(donnees, releve, musique, session)

    @Before
    fun servirLeJournal() {
        serveur.avant = { requete -> panne(requete.path!!) ?: synchro(requete) }
    }

    @After
    fun rouvrirLesBarrieres() = barrieres.forEach(CountDownLatch::countDown)

    private fun synchro(requete: RecordedRequest): MockResponse? {
        val chemin = requete.requestUrl!!.encodedPath.removePrefix("/api/v2/")
        return when {
            chemin.endsWith("/ack") -> MockResponse().setResponseCode(204)
            chemin == "sync/changes" -> {
                val lu = requete.requestUrl!!.queryParameter("after")!!.toLong()
                val changements = if (lu < tete) changement() else ""
                json("""{"changes":[$changements],"next_cursor":$tete,"has_more":false}""")
            }
            chemin == "playlists/$PLAYLIST" -> json(
                """{"id":"$PLAYLIST","name":"Route","comment":null,"public":false,"updated_at":$tete,"songs":[""" +
                    playlist.joinToString(",") { """{"id":"$it","title":"Titre $it","duration_ms":1000}""" } + "]}",
            )
            else -> null
        }
    }

    private fun changement() = """{"entity_type":"playlist","entity_id":"$PLAYLIST","action":"upsert",""" +
        """"payload":{"id":"$PLAYLIST","name":"Route","track_ids":[${playlist.joinToString(",") { "\"$it\"" }}]},""" +
        """"changed_at":1}"""

    /** Une copie déjà faite et une playlist déjà lue, puis les boucles de l'application. */
    private suspend fun demarrer() {
        principale.donneesPersoDao().poserCurseur(CurseurDeSynchroEntity(compte(), TETE_LUE - 1))
        copierPuis { }
        assertEquals(ReleveDesDonnees.Issue.AJour, donnees.releve())
        assertEquals(setOf("b1-t00000", "b1-t00001"), montrees())
        boucler()
        serveur.demandes()
        musique.releves.clear()
    }

    /** Les boucles, une fois finies les relèves que la session ouverte leur demande. */
    private suspend fun boucler() {
        val _ = portee.launch { donnees.tourner() }
        val _ = portee.launch { releve.tourner() }
        assertEquals(ReleveDesDonnees.Issue.AJour, donnees.relever())
        releve.memoire.first { !it.fluxVoulu && it.activite == ActiviteDuCatalogue.REPOS }
    }

    /** Sur le serveur, un titre arrive et un autre part, de la bibliothèque comme de la playlist. */
    private fun changerLeServeur() {
        serveur.titres += TitreServi("neuf", album = "a-b1", artistes = listOf("p-b1"))
        serveur.annoncer("track", "neuf")
        serveur.titres.removeAll { it.id == "b1-t00000" }
        serveur.annoncer("track", "b1-t00000", action = "delete")
        playlist = listOf("b1-t00001", "neuf")
        tete++
    }

    private suspend fun montrees() =
        EtatDesPlaylistsDuTelephone(principale.playlistsDuServeurDao(), principale.ecrituresEnAttenteDao())
            .montrees(compte(), PLAYLIST)

    private suspend fun titres() = copie().titres.map { it.id }.toSet()

    /** Retient la première réponse à [chemin] ; rend ce qui dit qu'elle est demandée. */
    private fun retenir(chemin: String): CountDownLatch {
        val demandee = CountDownLatch(1)
        val barriere = CountDownLatch(1).also { barrieres += it }
        panne = {
            if (chemin in it && demandee.count > 0) {
                demandee.countDown()
                barriere.await()
            }
            null
        }
        return demandee
    }

    /** Une réponse que le réseau coupe en route : avant elle, OkHttp referait la requête sans le dire. */
    private fun coupee() = json("[" + " ".repeat(100_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)

    private suspend fun CountDownLatch.vue() =
        withContext(Dispatchers.IO) { assertTrue("Rien n'est demandé", await(30, TimeUnit.SECONDS)) }

    private fun CoroutineScope.tirer() = async(Dispatchers.Default) { actualisation.actualiser() }

    @Test
    fun `un seul geste montre un ajout et un retrait, le journal lu avant le catalogue`() = eprouver {
        demarrer()
        changerLeServeur()

        assertEquals(Bilan.FAIT, actualisation.actualiser())

        assertEquals(setOf("b1-t00001", "neuf"), montrees())
        assertEquals(setOf("b1-t00001", "b1-t00002", "neuf"), titres())
        assertEquals(listOf("journal", "catalogue {b1=12}", "suivi attendu"), musique.releves)
        val chemins = serveur.demandes()
        val dernierDuJournal = chemins.indexOfLast { "sync/" in it || "playlists/" in it }
        assertTrue("$chemins", dernierDuJournal < chemins.indexOfFirst { "libraries" in it })
    }

    @Test
    fun `ce que l'ecran relit ensuite fait partie du geste, mais pas apres un echec`() = eprouver {
        demarrer()
        val relus = mutableListOf<String>()

        assertEquals(Bilan.FAIT, actualisation.actualiser { relus += it })
        assertEquals(listOf(compte()), relus)

        panne = { MockResponse().setResponseCode(503) }
        actualisation.actualiser { relus += it }
        assertEquals(listOf(compte()), relus)
    }

    @Test
    fun `sans reseau, le geste finit, le dit et ne change rien`() = eprouver {
        demarrer()
        changerLeServeur()
        liaisons.value = ABSENTE
        panne = { coupee() }

        assertEquals(Bilan.SANS_RESEAU, actualisation.actualiser())

        assertEquals(setOf("b1-t00000", "b1-t00001"), montrees())
        assertEquals(setOf("b1-t00000", "b1-t00001", "b1-t00002"), titres())
    }

    @Test
    fun `le reseau perdu entre les deux releves se dit aussi`() = eprouver {
        demarrer()
        panne = {
            if ("sync/changes" in it) liaisons.value = ABSENTE
            null
        }

        assertEquals(Bilan.SANS_RESEAU, actualisation.actualiser())
    }

    @Test
    fun `un serveur muet n'est attendu qu'une fois`() = eprouver {
        donnees = ReleveDesDonnees(
            principale.donneesPersoDao(),
            HttpSynchroApi(ServerHttp.presse(ServerHttp(), 300.milliseconds)),
            session,
            effacerLaCopie = dao::effacerLeCompte,
            musique = musique,
        )
        demarrer()
        panne = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }

        assertEquals(Bilan.INJOIGNABLE, actualisation.actualiser())

        assertEquals(emptyList<String>(), serveur.demandes().filter { "libraries" in it })
    }

    @Test
    fun `un serveur qui lache pendant le catalogue le dit, et le journal reste lu`() = eprouver {
        demarrer()
        changerLeServeur()
        panne = { if ("libraries" in it) MockResponse().setResponseCode(503) else null }

        assertEquals(Bilan.INJOIGNABLE, actualisation.actualiser())

        assertEquals(setOf("b1-t00001", "neuf"), montrees())
        assertEquals(setOf("b1-t00000", "b1-t00001", "b1-t00002"), titres())
    }

    @Test
    fun `un journal refuse n'empeche pas le catalogue, mais le geste n'a pas abouti`() = eprouver {
        demarrer()
        changerLeServeur()
        panne = { if ("sync/changes" in it) MockResponse().setResponseCode(503) else null }

        assertEquals(Bilan.ECHEC, actualisation.actualiser())

        assertEquals(setOf("b1-t00001", "b1-t00002", "neuf"), titres())
    }

    @Test
    fun `un suivi en panne n'est pas une reussite`() = eprouver {
        demarrer()
        musique.suiviAbouti = false

        assertEquals(Bilan.ECHEC, actualisation.actualiser())
    }

    @Test
    fun `une session fermee pendant le journal n'attend pas sa reponse`() = eprouver {
        demarrer()
        val demandee = retenir("sync/changes")
        val geste = tirer()
        demandee.vue()

        session.disconnect()

        assertEquals("La réponse est toujours retenue", Bilan.AUTRE_SESSION, geste.await())
    }

    @Test
    fun `un autre compte ouvert pendant le catalogue n'attend pas sa reponse`() = eprouver {
        demarrer()
        val demandee = retenir("libraries")
        val geste = tirer()
        demandee.vue()

        session.disconnect()
        session.connect(serveur.adresse, "autre", "x")

        assertEquals("La réponse est toujours retenue", Bilan.AUTRE_SESSION, geste.await())
    }

    @Test
    fun `une session fermee n'attend pas ce que l'ecran relit encore`() = eprouver {
        demarrer()
        val relit = CompletableDeferred<Unit>()
        val geste = async(Dispatchers.Default) {
            actualisation.actualiser {
                relit.complete(Unit)
                awaitCancellation()
            }
        }
        relit.await()

        session.disconnect()

        assertEquals(Bilan.AUTRE_SESSION, geste.await())
    }

    @Test
    fun `une session fermee a l'instant ou le geste finit ne dit rien d'elle`() = eprouver {
        demarrer()

        assertEquals(Bilan.AUTRE_SESSION, actualisation.actualiser { session.disconnect() })
    }

    @Test
    fun `sans session, rien ne part`() = eprouver {
        demarrer()
        session.disconnect()
        serveur.demandes()

        assertFalse(actualisation.possible.first())
        assertEquals(Bilan.AUTRE_SESSION, actualisation.actualiser())

        assertEquals(emptyList<String>(), serveur.demandes())
    }

    @Test
    fun `une demande pour une session d'avant ne releve pas celle d'apres`() = eprouver {
        demarrer()
        val avant = session.designee()!!
        rouvrir()

        assertEquals(IssueDuFlux.AUTRE_SESSION, releve.actualiser(avant))
    }

    @Test
    fun `une demande pas encore prise finit avec la session qui la portait`() = eprouver {
        // Sans boucle : rien d'autre que le changement de session ne peut répondre.
        val geste = async(Dispatchers.Unconfined) { releve.actualiser(session.designee()!!) }
        assertFalse(geste.isCompleted)

        rouvrir()

        assertEquals(IssueDuFlux.AUTRE_SESSION, geste.await())
    }

    @Test
    fun `une demande faite pendant une estimation survit au reseau qui change`() = eprouver {
        serveur.remplir(3)
        liaisons.value = FACTUREE
        releve.tournee()
        releve.releverMaintenant()
        lateinit var geste: Deferred<IssueDuFlux>
        val demande = AtomicBoolean()
        panne = {
            if (releve.memoire.value.activite == ActiviteDuCatalogue.ESTIMATION && demande.compareAndSet(false, true)) {
                geste = portee.async(Dispatchers.Unconfined) { releve.actualiser(session.designee()!!) }
                liaisons.value = EtatDeLiaison(Liaison.FACTUREE, 3)
                coupee()
            } else {
                null
            }
        }
        releve.tournee()

        releve.tournee()

        assertTrue("Le geste attendrait sans fin", geste.isCompleted)
        assertEquals(IssueDuFlux.FAITE, geste.await())
    }

    @Test
    fun `une releve deja en route ne vaut pas pour le geste, la suivante si`() = eprouver {
        demarrer()
        val demandee = retenir("sync/changes")
        donnees.reveiller()
        demandee.vue()
        val geste = async(Dispatchers.Unconfined) { donnees.relever() }
        var finiTropTot: Boolean? = null
        panne = {
            if ("sync/changes" in it) finiTropTot = geste.isCompleted
            null
        }
        barrieres.forEach(CountDownLatch::countDown)

        assertEquals(ReleveDesDonnees.Issue.AJour, geste.await())

        assertEquals("La première relève a répondu au geste", false, finiTropTot)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `dix gestes ne font qu'une releve de chaque`() = eprouver {
        demarrer()
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val demandee = retenir("sync/changes")
            val ecran = ActualisationViewModel(actualisation.possible, actualisation::actualiser)
            repeat(5) { ecran.actualiser() }
            demandee.vue()
            repeat(5) { ecran.actualiser() }
            barrieres.forEach(CountDownLatch::countDown)
            ecran.etat.first { it == EtatDActualisation.FAITE }

            val chemins = serveur.demandes()
            assertEquals("$chemins", 1, chemins.count { "sync/changes" in it })
            assertEquals("$chemins", 1, chemins.count { it == "/api/v2/libraries" })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `sur un reseau facture, le releve complet attend toujours son accord`() = eprouver {
        serveur.remplir(3)
        serveur.albums += AlbumServi("a2", "b1")
        liaisons.value = FACTUREE
        principale.donneesPersoDao().poserCurseur(CurseurDeSynchroEntity(compte(), TETE_LUE))
        boucler()
        assertTrue("Un relevé complet est dû", bibliotheque().releveDu)
        serveur.demandes()

        assertEquals(Bilan.FAIT, actualisation.actualiser())
        // La tournée du geste finie, et pas seulement le flux qu'il attendait.
        releve.tournee()

        assertEquals(emptyList<String>(), pages())
        assertTrue(bibliotheque().releveDu)
        assertNull(releve.memoire.value.demande)
        assertNull(releve.memoire.value.accord)
    }

    @Test
    fun `un releve complet en cours ne retient pas le geste, et son flux le suit`() = eprouver {
        serveur.remplir(3)
        principale.donneesPersoDao().poserCurseur(CurseurDeSynchroEntity(compte(), TETE_LUE))
        val demandee = retenir("/songs")
        val _ = portee.launch { donnees.tourner() }
        val _ = portee.launch { releve.tourner() }
        demandee.vue()

        assertEquals(Bilan.LA_SUITE_ATTEND, actualisation.actualiser())

        assertTrue("La demande reste", releve.memoire.value.fluxVoulu)
        serveur.demandes()
        barrieres.forEach(CountDownLatch::countDown)
        releve.memoire.first { !it.fluxVoulu && it.activite == ActiviteDuCatalogue.REPOS }
        assertTrue(serveur.demandes().any { it == "/api/v2/libraries" })
    }

    @Test
    fun `un reseau qui change pendant le catalogue ne fait pas echouer le geste`() = eprouver {
        demarrer()
        changerLeServeur()
        panne = {
            if ("libraries" in it && liaisons.value == LIBRE) {
                liaisons.value = FACTUREE
                coupee()
            } else {
                null
            }
        }

        assertEquals(Bilan.FAIT, actualisation.actualiser())

        assertEquals(setOf("b1-t00001", "b1-t00002", "neuf"), titres())
    }

    @Test
    fun `un journal coupe par un changement de reseau se relit sur le nouveau`() = eprouver {
        demarrer()
        changerLeServeur()
        panne = {
            if ("sync/changes" in it && liaisons.value == LIBRE) {
                liaisons.value = FACTUREE
                coupee()
            } else {
                null
            }
        }

        assertEquals(Bilan.FAIT, actualisation.actualiser())

        assertEquals(setOf("b1-t00001", "neuf"), montrees())
    }

    private companion object {
        const val PLAYLIST = "4fa06051-7b8e-4f90-8b22-4d5e6f708192"
        const val TETE_LUE = 4L
    }
}
