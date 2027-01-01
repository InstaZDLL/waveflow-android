package app.waveflow.ui.horsligne

import android.os.Looper
import androidx.lifecycle.viewModelScope
import app.waveflow.R
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.Liaison
import app.waveflow.horsligne.BancHorsLigne
import app.waveflow.horsligne.Geste
import app.waveflow.horsligne.LimiteDePlace
import app.waveflow.horsligne.reseauPermis
import app.waveflow.playback.ReseauDuMoment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Ce que les écrans demandent au moteur, le vrai, et ce qu'ils en lisent (HL3b de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class HorsLigneViewModelTest : BancHorsLigne() {

    private val relue = MutableStateFlow(true)
    private val ouvert = MutableStateFlow<String?>(null)
    private val reseau = MutableStateFlow(ReseauDuMoment.LIBRE)
    private val ecran = CoroutineScope(Job() + Dispatchers.Main)
    private val avis = CopyOnWriteArrayList<Int>()
    private val demandes = CopyOnWriteArrayList<Unit>()
    private lateinit var viewModel: HorsLigneViewModel

    /** Un modèle encore en vie lirait un cache relâché. */
    override fun avantDArreter() {
        if (::viewModel.isInitialized) faire { viewModel.viewModelScope.coroutineContext.job.cancelAndJoin() }
    }

    /** Un écran qui regarde tout, comme la racine de l'application. */
    private fun ouvrirLEcran() {
        ouvert.value = compte
        viewModel = HorsLigneViewModel(moteur, relue, ouvert, reseau) { null }
        listOf(viewModel.vue, viewModel.conditions, viewModel.poids, viewModel.accord, viewModel.avertissement)
            .forEach { etat -> ecran.launch { etat.collect {} } }
        ecran.launch { viewModel.avis.collect { avis += it } }
        ecran.launch { viewModel.notificationsADemander.collect { demandes += it } }
        attendre("la première lecture") { viewModel.vue.value.connue }
    }

    @After
    fun fermerLEcran() = ecran.cancel()

    private val album = Geste(SorteDeGeste.ALBUM, "a1", "Jazz", "Aurore")
    private val vue get() = viewModel.vue.value

    /** Le réseau facturé, pour le moteur comme pour l'écran. */
    private fun surLesMobiles() {
        droit.regle = { piste -> moteur.commandes?.let { reseauPermis(piste, it, Liaison.FACTUREE) } == true }
        reseau.value = ReseauDuMoment.MOBILE
    }

    // Ouvrir ne coûte rien

    @Test
    fun `ouvrir les ecrans ne cree aucune base`() {
        demarrer()
        ouvrirLEcran()
        attendre("le poids") { viewModel.poids.value != null }

        assertFalse(baseDesFiches.exists())
        assertEquals(LimiteDePlace.PAR_DEFAUT, viewModel.conditions.value.commandes.limite)
    }

    @Test
    fun `la limite se regle avant d'avoir rien garde`() {
        demarrer()
        ouvrirLEcran()

        viewModel.limiter(null)

        attendre("la limite levée") { viewModel.conditions.value.commandes.limite == null }
        assertTrue(baseDesFiches.exists())
    }

    // La permission de notifier (HO19)

    @Test
    fun `la permission se demande apres le premier geste, et une seule fois`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        demarrer()
        ouvrirLEcran()
        assertTrue(demandes.isEmpty())

        viewModel.garder(compte, album, listOf("t1"))
        attendre("la demande") { demandes.size == 1 }
        viewModel.garder(compte, Geste(SorteDeGeste.PISTE, "t2", "Titre", null), listOf("t2"))
        attendre("les deux gestes") { vue.gestes.size == 2 }
        // Le geste suivant ne finit qu'après la demande du précédent.
        viewModel.mettreEnPause(true)
        attendre("la pause") { viewModel.conditions.value.commandes.pause }

        assertEquals(1, demandes.size)
    }

    @Test
    fun `un geste refuse ne demande pas la permission`() {
        demarrer()
        ouvrirLEcran()

        viewModel.garder(autreCompte, Geste(SorteDeGeste.PISTE, "t1", "Titre", null), listOf("t1"))
        attendre("l'avis") { avis.isNotEmpty() }

        assertEquals(listOf(R.string.hl_autre_compte), avis.toList())
        assertTrue(demandes.isEmpty())
        assertFalse(baseDesFiches.exists())
    }

    // Ce qui ne tient pas (HO17)

    @Test
    fun `un album qui ne tient pas previent, et ne se garde qu'apres`() {
        serveur.poser("t1", taille = 50_000)
        libres = LimiteDePlace.LIBRE_AU_MOINS + 10_000
        demarrer()
        ouvrirLEcran()

        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'avertissement") { viewModel.avertissement.value != null }

        val avertissement = viewModel.avertissement.value!!
        assertEquals(Manque(50_000, 10_000, parLaLimite = false), avertissement.manque)
        assertFalse(baseDesFiches.exists())

        viewModel.garderQuandMeme(avertissement)
        attendre("le geste") { vue.geste(SorteDeGeste.ALBUM, "a1") != null }
        assertNull(viewModel.avertissement.value)
    }

    @Test
    fun `ce qui attend deja reserve sa place avant un nouvel album`() {
        listOf("t1", "t2").forEach { serveur.poser(it, taille = 30_000) }
        libres = LimiteDePlace.LIBRE_AU_MOINS + 50_000
        demarrer()
        ouvrirLEcran()
        droit.regle = { false }
        viewModel.garder(compte, album, listOf("t1"))
        attendre("le geste") { vue.gestes.isNotEmpty() }
        // Sa fiche est lue, et le réseau s'est perdu avant le premier octet.
        sur(baseDesFiches) { execSQL("UPDATE pistes_gardees SET taille = 30000, cle = 'pas encore reçue'") }

        viewModel.garder(compte, album.copy(cible = "a2"), listOf("t2"))
        attendre("l'avertissement") { viewModel.avertissement.value != null }

        assertEquals(Manque(30_000, 20_000, parLaLimite = false), viewModel.avertissement.value!!.manque)
    }

    @Test
    fun `renoncer ne garde rien`() {
        serveur.poser("t1", taille = 50_000)
        libres = LimiteDePlace.LIBRE_AU_MOINS
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'avertissement") { viewModel.avertissement.value != null }

        viewModel.renoncer(viewModel.avertissement.value!!)
        attendre("la fermeture") { viewModel.avertissement.value == null }

        assertFalse(baseDesFiches.exists())
    }

    @Test
    fun `une taille que le serveur ne donne pas n'empeche pas de garder`() {
        serveur.poser("t1")
        serveur.avant = { MockResponse().setResponseCode(500) }
        demarrer()
        ouvrirLEcran()

        viewModel.garder(compte, album, listOf("t1"))

        attendre("le geste") { vue.geste(SorteDeGeste.ALBUM, "a1") != null }
        attendre("la fin du calcul") { viewModel.enPreparation.value.isEmpty() }
    }

    @Test
    fun `l'avertissement d'un compte ne se montre pas sous un autre`() {
        serveur.poser("t1", taille = 50_000)
        libres = LimiteDePlace.LIBRE_AU_MOINS
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'avertissement") { viewModel.avertissement.value != null }

        ouvert.value = autreCompte

        attendre("la fermeture") { viewModel.avertissement.value == null }
        attendre("l'autre compte") { vue.compte == autreCompte }
        ouvert.value = compte
        attendre("le retour") { vue.compte == compte && vue.connue }
        laisserPasser()
        assertNull(viewModel.avertissement.value)
    }

    @Test
    fun `une taille arrivee apres un changement de compte ne pose plus de question`() {
        serveur.poser("t1", taille = 50_000)
        libres = LimiteDePlace.LIBRE_AU_MOINS
        demarrer()
        ouvrirLEcran()
        val demandee = CountDownLatch(1)
        val partie = CountDownLatch(1)
        serveur.avant = {
            demandee.countDown()
            val _ = partie.await(1, TimeUnit.MINUTES)
            null
        }
        viewModel.garder(compte, album, listOf("t1"))
        attendre("la demande") { demandee.count == 0L }

        ouvert.value = autreCompte
        attendre("l'autre compte") { vue.compte == autreCompte }
        partie.countDown()
        attendre("la fin du calcul") { viewModel.enPreparation.value.isEmpty() }
        ouvert.value = compte
        attendre("le retour") { vue.compte == compte && vue.connue }
        laisserPasser()

        assertNull(viewModel.avertissement.value)
        assertTrue(vue.gestes.isEmpty())
    }

    @Test
    fun `deux albums qui ne tiennent pas ont chacun leur question`() {
        listOf("t1", "t2").forEach { serveur.poser(it, taille = 50_000) }
        libres = LimiteDePlace.LIBRE_AU_MOINS
        demarrer()
        ouvrirLEcran()

        viewModel.garder(compte, album, listOf("t1"))
        viewModel.garder(compte, album.copy(cible = "a2"), listOf("t2"))
        attendre("la première question") { viewModel.avertissement.value != null }
        attendre("la fin des calculs") { viewModel.enPreparation.value.isEmpty() }
        val premiere = viewModel.avertissement.value!!
        viewModel.renoncer(premiere)

        attendre("la seconde") { viewModel.avertissement.value.let { it != null && it != premiere } }
        assertEquals(setOf("a1", "a2"), setOf(premiere.geste.cible, viewModel.avertissement.value!!.geste.cible))
    }

    // Les données mobiles (HO15)

    @Test
    fun `l'accord dit son volume, et ne vaut que pour ce qui attend`() {
        serveur.poser("t1", taille = 30_000)
        serveur.poser("t2", taille = 30_000)
        demarrer()
        ouvrirLEcran()
        surLesMobiles()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'attente") { vue.piste("t1").etat == EtatDePiste.EN_ATTENTE }

        viewModel.demanderLAccord(compte)
        attendre("le volume") { viewModel.accord.value?.octets != null }
        val accord = viewModel.accord.value!!
        assertEquals(AccordADonner(compte, ReseauDuMoment.MOBILE, setOf("t1"), octets = 30_000), accord)

        viewModel.donnerLAccord(accord)
        attendre("t1 gardée") { vue.piste("t1").etat == EtatDePiste.GARDEE }
        viewModel.garder(compte, Geste(SorteDeGeste.PISTE, "t2", "Titre", null), listOf("t2"))
        attendre("le geste") { vue.geste(SorteDeGeste.PISTE, "t2") != null }

        assertFalse(reseauPermis(piste("t2"), moteur.commandes!!, Liaison.FACTUREE))
    }

    @Test
    fun `un titre garde depuis l'affichage de l'accord n'en profite pas`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        demarrer()
        ouvrirLEcran()
        surLesMobiles()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'attente") { vue.piste("t1").etat == EtatDePiste.EN_ATTENTE }
        viewModel.demanderLAccord(compte)
        attendre("le volume") { viewModel.accord.value?.octets != null }
        val montre = viewModel.accord.value!!

        viewModel.garder(compte, Geste(SorteDeGeste.PISTE, "t2", "Titre", null), listOf("t2"))
        attendre("le second geste") { vue.piste("t2").etat == EtatDePiste.EN_ATTENTE }
        viewModel.donnerLAccord(montre)

        attendre("t1 gardée") { vue.piste("t1").etat == EtatDePiste.GARDEE }
        faire { moteur.faireLePoint() }
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t2").etatLu)
        assertFalse(piste("t2").accordMobile)
    }

    @Test
    fun `une seule taille qui manque, et le volume reste inconnu`() {
        serveur.poser("t1", taille = 30_000)
        demarrer()
        ouvrirLEcran()
        surLesMobiles()
        // Les fiches ne se lisent pas encore : seule la question les demandera.
        serveur.avant = { MockResponse().setResponseCode(500) }
        viewModel.garder(compte, album, listOf("t1", "inconnue"))
        attendre("l'attente") { vue.piste("t1").etat == EtatDePiste.EN_ATTENTE }
        attendre("la fin du calcul") { viewModel.enPreparation.value.isEmpty() }
        faire { moteur.faireLePoint() }
        assertNull(piste("t1").taille)
        serveur.avant = { null }

        val dits = CopyOnWriteArrayList<AccordADonner>()
        ecran.launch { viewModel.accord.collect { accord -> accord?.let { dits += it } } }
        viewModel.demanderLAccord(compte)

        attendre("la réponse") { dits.lastOrNull()?.calcul == false }
        assertEquals(AccordADonner(compte, ReseauDuMoment.MOBILE, setOf("t1", "inconnue"), octets = null), dits.last())
    }

    @Test
    fun `l'accord tombe avec le Wi-Fi revenu, et ne se redemande pas seul`() {
        serveur.poser("t1")
        demarrer()
        ouvrirLEcran()
        droit.regle = { false }
        reseau.value = ReseauDuMoment.MOBILE
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'attente") { vue.piste("t1").etat == EtatDePiste.EN_ATTENTE }
        viewModel.demanderLAccord(compte)
        attendre("la question") { viewModel.accord.value != null }

        reseau.value = ReseauDuMoment.LIBRE
        attendre("sa fermeture") { viewModel.accord.value == null }
        reseau.value = ReseauDuMoment.MOBILE
        attendre("le réseau mobile revenu") { viewModel.conditions.value.reseau == ReseauDuMoment.MOBILE }
        laisserPasser()

        assertNull(viewModel.accord.value)
    }

    // Les comptes (HO32, HO35)

    @Test
    fun `sous un autre compte, rien du premier ne se montre ni ne se retire`() {
        serveur.poser("t1")
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("t1 gardée") { vue.piste("t1").etat == EtatDePiste.GARDEE }

        changerDeCompte("bob")
        // La page montrait encore le premier compte quand le second s'est ouvert.
        viewModel.retirerTout(compte)
        attendre("le refus") { avis.isNotEmpty() }
        ouvert.value = autreCompte
        attendre("l'autre compte") { vue.compte == autreCompte && vue.connue }

        assertEquals(listOf(R.string.hl_autre_compte), avis.toList())
        assertTrue(vue.gestes.isEmpty())
        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
        attendre("sa place") { viewModel.poids.value?.desAutresQue(autreCompte) == 40_000L }
    }

    @Test
    fun `l'avis d'un acces retire attend son compte`() {
        serveur.poser("t1")
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("t1 gardée") { vue.piste("t1").etat == EtatDePiste.GARDEE }
        faire { moteur.garderLesBibliotheques(compte, emptySet(), mapOf("b1" to "Jazz")) }

        // Bob en a un à lui : le sien, et non une absence, montre qu'on a bien lu.
        sur(baseDesFiches) {
            execSQL(
                "INSERT INTO retraits_a_dire (compte, bibliotheque, titres) VALUES (?, 'Rock', 2)",
                arrayOf(autreCompte),
            )
        }

        ouvert.value = autreCompte
        assertEquals("Rock", faire { viewModel.retraitADire.first { it != null } }!!.bibliotheque)
        ouvert.value = compte
        val retrait = faire { viewModel.retraitADire.first { it != null } }!!

        assertEquals("Jazz" to 1, retrait.bibliotheque to retrait.titres)
        viewModel.retraitDit(retrait)
        attendre("l'avis dit") { runBlocking { moteur.retraitsADire(compte).first() }.isEmpty() }
    }

    // La place, et le retour à l'écran

    @Test
    fun `la place d'un autre compte s'en va avec lui, sans session ouverte`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        redemarrer()
        faire { session.disconnect() }
        viewModel = HorsLigneViewModel(moteur, relue, ouvert, reseau) { null }
        ecran.launch { viewModel.poids.collect {} }
        attendre("sa place") { viewModel.poids.value?.desAutresQue(null) == 40_000L }

        viewModel.effacerLesAutresComptes(ouvert = null)

        attendre("la place rendue") { viewModel.poids.value?.desAutresQue(null) == 0L }
        assertEquals(0L, viewModel.poids.value?.place?.prise)
    }

    @Test
    fun `avant la relecture de la session, la page ne sait pas encore a qui est la musique`() {
        demarrer()
        relue.value = false
        viewModel = HorsLigneViewModel(moteur, relue, ouvert, reseau) { null }
        ecran.launch { viewModel.vue.collect {} }
        laisserPasser()
        assertFalse(vue.sessionRelue)

        ouvert.value = compte
        relue.value = true
        attendre("son compte") { vue.compte == compte }
        assertTrue(vue.sessionRelue)

        ouvert.value = null
        attendre("la fermeture") { vue.compte == null }
        assertTrue(vue.sessionRelue)
    }

    @Test
    fun `tout retirer rend la place affichee, une fois les octets partis`() {
        serveur.poser("t1")
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1"))
        attendre("la place prise") { viewModel.poids.value?.place?.prise == 40_000L }

        viewModel.retirerTout(compte)

        attendre("la place rendue") { viewModel.poids.value?.place?.prise == 0L }
    }

    @Test
    fun `tout retirer pendant un telechargement rend aussi ce qui etait recu`() {
        serveur.poser("t1")
        serveur.poser("t2", taille = 8_000_000)
        // Media3 range par morceaux de 5 Mo : le premier est là, la suite se fait attendre.
        serveur.surLeFlux = { demande, reponse ->
            if (demande.piste == "t2") reponse.throttleBody(5_300_000, 2, TimeUnit.SECONDS) else reponse
        }
        demarrer()
        ouvrirLEcran()
        viewModel.garder(compte, album, listOf("t1", "t2"))
        attendre("le morceau reçu") { (moteur.cache?.cacheSpace ?: 0L) > 5_000_000 }
        // Ce qui est reçu de t2 n'est plus à venir, et t1 est là.
        assertTrue(faire { moteur.peser() }!!.aVenir.getValue(compte) in 1L..3_000_000L)

        viewModel.retirerTout(compte)

        attendre("la page vide") { vue.gestes.isEmpty() && vue.connue }
        attendre("les octets partis") { moteur.cache!!.cacheSpace == 0L }
        attendre("la place rendue") { viewModel.poids.value?.place?.prise == 0L }
    }

    @Test
    fun `au retour de l'arriere-plan, la page et sa question sont encore la`() {
        serveur.poser("t1")
        demarrer()
        ouvrirLEcran()
        droit.regle = { false }
        reseau.value = ReseauDuMoment.MOBILE
        viewModel.garder(compte, album, listOf("t1"))
        attendre("l'attente") { vue.piste("t1").etat == EtatDePiste.EN_ATTENTE }
        viewModel.demanderLAccord(compte)
        attendre("la question") { viewModel.accord.value?.octets != null }

        ecran.cancel()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        laisserPasser()

        // Ce qu'un écran neuf lit avant toute émission.
        assertEquals(EtatDePiste.EN_ATTENTE, vue.piste("t1").etat)
        assertEquals(1, viewModel.accord.value?.titres)
    }

    // Serveur éteint, application relancée (HO39)

    @Test
    fun `relancee serveur eteint, la page lit l'album garde, ses titres et sa taille`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        demarrer()
        garder("t2", "t1")
        attendreGardees("t1", "t2")
        redemarrer { serveur.web.shutdown() }

        ouvrirLEcran()

        val album = vue.albumGarde("a1", "?") { null }!!
        assertEquals("Album", album.album.title)
        assertEquals(listOf("Titre t2", "Titre t1"), album.songs.map { it.title })
        assertEquals(80_000L, vue.bilan(vue.toutes).octets)
        attendre("le poids") { viewModel.poids.value?.de(compte) == 80_000L }
    }
}
