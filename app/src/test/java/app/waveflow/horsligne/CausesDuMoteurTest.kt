package app.waveflow.horsligne

import android.net.ConnectivityManager
import androidx.media3.exoplayer.offline.Download
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Le moteur entier sous le droit de l'application : pause, réseau, place et
 * accords (HO15 à HO17 et HO23 de `docs/hors-ligne.md`).
 */
@RunWith(RobolectricTestRunner::class)
internal class CausesDuMoteurTest : BancHorsLigne() {

    @Volatile
    private var reseau = Liaison.LIBRE

    /** Combien de lectures du réseau le trouvent encore coupé. */
    private val lecturesCoupees = AtomicInteger()

    /** Remplace le réseau lu, d'une lecture à l'autre. */
    @Volatile
    private var lecture: (() -> Liaison)? = null

    private fun lireLeReseau() = lecture?.let { EtatDeLiaison(it()) }
        ?: EtatDeLiaison(if (lecturesCoupees.getAndUpdate { maxOf(it - 1, 0) } > 0) Liaison.ABSENTE else reseau)

    private fun nouveauDroit() = DroitSelonLesCauses(::lireLeReseau).also {
        it.liaison.value = EtatDeLiaison(reseau)
        it.tenir(Tenant.ECRAN)
    }

    private var causes = nouveauDroit()

    /** Un processus neuf : ce qui n'est pas sur le disque est perdu. */
    private fun relancer(sur: Liaison = reseau) {
        if (enVie) arreter()
        reseau = sur
        causes = nouveauDroit()
        demarrer(causes)
        enVie = true
    }

    private var enVie = false

    private fun annoncer(liaison: Liaison) {
        reseau = liaison
        causes.liaison.value = EtatDeLiaison(liaison)
        moteur.reveiller()
    }

    private fun reprise() = faire { moteur.reveillerEtAttendre() }

    private fun causesDites() = moteur.activite.value.causes

    @Test
    fun `une pause arrete a l'octet atteint, et survit a la mort du processus`() {
        val octets = serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { demande, reponse ->
            if (demande.debut == 0L) reponse.throttleBody(20_000, 50, TimeUnit.MILLISECONDS) else reponse
        }
        relancer()
        garder("t1")
        attendre("le premier flux") { serveur.flux.isNotEmpty() }

        assertTrue(faire { moteur.mettreEnPause(true) })
        attendre("l'arrêt") { piste("t1").etatLu == EtatDePiste.EN_ATTENTE }
        val ouverts = serveur.flux.size

        relancer()
        reprise()
        assertEquals(setOf(CauseDAttente.PAUSE), causesDites())
        assertNull(moteur.activite.value.suite)
        assertEquals(ouverts, serveur.flux.size)

        assertTrue(faire { moteur.mettreEnPause(false) })
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `lever la pause ne fait pas partir sur les donnees mobiles ce qui attend le Wi-Fi`() {
        serveur.poser("t1")
        relancer(sur = Liaison.FACTUREE)
        faire { moteur.mettreEnPause(true) }
        garder("t1")
        reprise()
        assertEquals(setOf(CauseDAttente.PAUSE, CauseDAttente.RESEAU), causesDites())

        faire { moteur.mettreEnPause(false) }
        reprise()

        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertTrue(serveur.appels.isEmpty())
    }

    @Test
    fun `un processus relance sur un reseau facture ne telecharge rien`() {
        serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { _, reponse -> reponse.throttleBody(20_000, 50, TimeUnit.MILLISECONDS) }
        relancer()
        garder("t1")
        attendre("le premier flux") { serveur.flux.isNotEmpty() }

        // Tuée en plein transfert : Media3 le croit encore en cours.
        relancer(sur = Liaison.FACTUREE)
        val demandes = serveur.appels.size
        reprise()

        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
        assertEquals(demandes, serveur.appels.size)
        assertEquals(Suite(surMobiles = false), moteur.activite.value.suite)
    }

    @Test
    fun `l'accord vaut pour ce qui attend, pas pour la suite`() {
        serveur.poser("t1")
        serveur.poser("t2")
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        reprise()

        assertEquals(SuiteDuGeste.FAIT, faire { moteur.continuerSurMobiles(compte) })
        attendreGardees("t1")
        garder("t2", cible = "a2")
        reprise()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t2").etatLu)
        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())

        faire { moteur.toujoursSurMobiles(true) }
        attendreGardees("t2")
    }

    @Test
    fun `l'accord survit a la mort du processus, et le travail de fond le sait`() {
        serveur.poser("t1")
        relancer(sur = Liaison.ABSENTE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }

        relancer()
        reprise()
        assertEquals(Suite(surMobiles = true), moteur.activite.value.suite)
    }

    @Test
    fun `une piste qui n'attend plus perd son accord`() {
        val octets = serveur.poser("t1")
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) MockResponse().setResponseCode(404) else null
        }
        faire { moteur.continuerSurMobiles(compte) }
        repeat(RaisonDEchec.ESSAIS_AU_PLUS) { essai ->
            attendreEnPanne("t1", RaisonDEchec.INTROUVABLE, essais = essai + 1)
            moteur.reveiller()
        }
        assertEquals(EtatDePiste.ECHEC, piste("t1").etatLu)

        // Réessayer n'est pas accepter les données mobiles.
        serveur.avant = { null }
        faire { moteur.reessayer(compte, "t1") }
        reprise()
        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())

        // Gardée grâce à un accord, puis perdue : ce n'est plus la même demande.
        faire { moteur.continuerSurMobiles(compte) }
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
        faire { moteur.signalerIllisible(piste("t1").cle!!, contenu = true) }
        reprise()
        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
    }

    @Test
    fun `une copie de mauvaise taille ne se refait pas sur les donnees mobiles`() {
        val octets = serveur.poser("t1")
        serveur.fichiers["t1"] = FichierServi(octets, "h-t1", annoncee = octets.size + 1L)
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }
        attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = 1)
        val demandes = serveur.flux.size

        moteur.reveiller()
        reprise()

        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
        assertEquals(demandes, serveur.flux.size)
    }

    @Test
    fun `un fichier change sur le serveur ne se refait pas sur les donnees mobiles`() {
        serveur.poser("t1")
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        val lectures = AtomicInteger()
        serveur.avant = {
            // La première lit la fiche ; la seconde précède le ticket.
            if (it.path!!.endsWith("lookup") && lectures.incrementAndGet() == 2) {
                serveur.poser("t1", empreinte = "h-neuve")
            }
            null
        }
        faire { moteur.continuerSurMobiles(compte) }
        attendre("la version changée") { piste("t1").cause == RaisonDEchec.VERSION_CHANGEE.name }
        reprise()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
        assertTrue(serveur.flux.isEmpty())
    }

    @Test
    fun `une copie perdue au demarrage ne se refait pas sur les donnees mobiles`() {
        serveur.poser("t1")
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }
        attendreGardees("t1")

        arreter()
        enVie = false
        fichiersDeMusique().forEach { assertTrue(it.delete()) }
        relancer()
        reprise()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertEquals(setOf(CauseDAttente.RESEAU), causesDites())
    }

    @Test
    fun `notre droit juge seul du reseau, sans celui de Media3`() {
        serveur.poser("t1")
        // Pour Media3, ce réseau n'en est pas un : il garderait la piste en
        // file, et nous la croirions en route.
        val connectivite = context.getSystemService(ConnectivityManager::class.java)
        shadowOf(connectivite)
            .setNetworkCapabilities(connectivite.activeNetwork, ShadowNetworkCapabilities.newInstance())
        relancer()
        garder("t1")
        attendreGardees("t1")
    }

    @Test
    fun `des octets effaces font repartir une file que le disque avait arretee`() {
        serveur.poser("t0")
        serveur.poser("t1")
        relancer()
        garder("t0", cible = "a0")
        attendreGardees("t0")
        // Plus rien ne peut s'écrire là où sont les copies.
        assertTrue(dossier.deleteRecursively())
        assertTrue(dossier.createNewFile())
        garder("t1")
        attendreEnPanne("t1", RaisonDEchec.STOCKAGE)
        assertTrue(dossier.delete())
        assertTrue(dossier.mkdirs())

        retirer(cible = "a0")

        attendreGardees("t1")
    }

    @Test
    fun `une connexion rouverte par Media3 sur un reseau facture n'y demande rien`() {
        val octets = serveur.poser("t1")
        serveur.surLeFlux = { _, reponse ->
            // Le Wi-Fi tombe en plein transfert, et rien ne l'a encore annoncé.
            reseau = Liaison.FACTUREE
            reponse.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        }
        relancer()
        garder("t1")

        attendreEnPanne("t1", RaisonDEchec.RESEAU_NON_PERMIS, essais = 0)
        val appels = serveur.appels.toList()
        reprise()

        assertEquals(appels, serveur.appels.toList())
        assertEquals(1, serveur.flux.size)
        serveur.surLeFlux = { _, reponse -> reponse }
        annoncer(Liaison.LIBRE)
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `le reseau se relit apres le ticket, qui a pu se faire attendre`() {
        serveur.poser("t1")
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) reseau = Liaison.FACTUREE
            null
        }
        relancer()
        garder("t1")

        attendreEnPanne("t1", RaisonDEchec.RESEAU_NON_PERMIS, essais = 0)

        assertTrue(serveur.flux.isEmpty())
    }

    @Test
    fun `ni fiche ni pochette ne se demande sur un reseau facture pas encore annonce`() {
        serveur.poser("t1")
        serveur.poser("t2")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        relancer()
        reseau = Liaison.FACTUREE
        garder("t1")
        reprise()
        assertTrue(serveur.appels.isEmpty())

        // La pochette, à son tour : le réseau change à la fin de la piste.
        serveur.surLeFlux = { _, reponse -> reponse.also { reseau = Liaison.FACTUREE } }
        annoncer(Liaison.LIBRE)
        attendreGardees("t1")
        reprise()
        assertTrue(serveur.complements.isEmpty())
        annoncer(Liaison.LIBRE)
        attendre("la pochette") { moteur.pochette(compte, "image") != null }
    }

    @Test
    fun `le reseau se relit une fois trouvee la pochette a demander`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        serveur.surLeFlux = { _, reponse -> reponse.also { reseau = Liaison.FACTUREE } }
        relancer()
        garder("t1")
        attendreGardees("t1")
        reprise()

        // Le Wi-Fi au début de la recherche, les données mobiles à la fin.
        val lus = AtomicInteger()
        lecture = { if (lus.getAndIncrement() % 2 == 0) Liaison.LIBRE else Liaison.FACTUREE }
        reprise()

        assertTrue("lu ${lus.get()} fois", lus.get() >= 2)
        assertTrue(serveur.complements.isEmpty())
    }

    @Test
    fun `l'accord d'une piste vaut pour sa pochette encore attendue`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        serveur.surLeFlux = { _, reponse -> reponse.also { reseau = Liaison.ABSENTE } }
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }
        attendreGardees("t1")
        reprise()

        assertEquals(Suite(surMobiles = true), moteur.activite.value.suite)
    }

    @Test
    fun `un accord vaut pour la pochette d'une piste deja gardee, et pas pour une copie complete`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        serveur.surLeFlux = { _, reponse -> reponse.also { reseau = Liaison.FACTUREE } }
        relancer()
        garder("t1")
        attendreGardees("t1")
        annoncer(Liaison.FACTUREE)
        reprise()
        assertEquals(Suite(surMobiles = false), moteur.activite.value.suite)
        assertTrue(serveur.complements.isEmpty())

        faire { moteur.continuerSurMobiles(compte) }
        attendre("rien ne reste") { moteur.activite.value.suite == null }
        assertTrue(serveur.complements.toString(), "pochette image" in serveur.complements)

        // Tout est là : un second accord ne dit plus rien de cette piste.
        sur(baseDesFiches) { execSQL("UPDATE pistes_gardees SET accord_mobile = 0") }
        faire { moteur.continuerSurMobiles(compte) }
        assertFalse(piste("t1").accordMobile)
    }

    @Test
    fun `une pochette perdue au demarrage ne se redemande pas sur les donnees mobiles`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }
        attendreGardees("t1")
        attendre("rien ne reste") { moteur.activite.value.suite == null }
        val demandes = serveur.complements.toList()
        assertTrue(demandes.toString(), "pochette image" in demandes)

        arreter()
        enVie = false
        val images = File(context.noBackupFilesDir, "hors-ligne-pochettes").walkTopDown().filter { it.isFile }.toList()
        assertEquals(1, images.size)
        assertTrue(images.single().delete())
        relancer()
        reprise()

        assertEquals(Suite(surMobiles = false), moteur.activite.value.suite)
        assertEquals(demandes, serveur.complements.toList())
    }

    @Test
    fun `des paroles encore dues ne font pas redemander une pochette perdue sur les donnees mobiles`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = ByteArray(1_000) { 1 }
        serveur.avant = { if (it.path!!.endsWith("/lyrics")) MockResponse().setResponseCode(500) else null }
        relancer(sur = Liaison.FACTUREE)
        garder("t1")
        faire { moteur.continuerSurMobiles(compte) }
        attendre("les paroles en panne") { complements().any { it.sorte == "PAROLES" && it.etat == "A_REPRENDRE" } }
        reprise()
        attendre("la fin des demandes") { !moteur.activite.value.enCours }
        assertTrue(complements().any { it.sorte == "POCHETTE" && it.etat == "GARDE" })
        assertTrue(piste("t1").accordMobile)

        arreter()
        enVie = false
        val images = File(context.noBackupFilesDir, "hors-ligne-pochettes").walkTopDown().filter { it.isFile }.toList()
        assertTrue(images.single().delete())
        val demandes = serveur.complements.toList()
        relancer()
        reprise()

        assertEquals(demandes, serveur.complements.toList())
        assertEquals(Suite(surMobiles = false), moteur.activite.value.suite)
    }

    @Test
    fun `un jeton refuse ne relit pas la fiche sur un reseau devenu facture`() {
        serveur.poser("t1")
        serveur.avant = {
            if (it.path!!.endsWith("/stream-ticket")) {
                reseau = Liaison.FACTUREE
                MockResponse().setResponseCode(401)
            } else {
                null
            }
        }
        relancer()
        garder("t1")

        attendreEnPanne("t1", RaisonDEchec.RESEAU_NON_PERMIS, essais = 0)

        // La fiche pour la file, puis celle d'avant le ticket refusé.
        assertEquals(serveur.appels.toString(), 2, serveur.appels.count { "lookup" in it })
        assertEquals(1, serveur.appels.count { "ticket" in it })
    }

    @Test
    fun `le reseau se relit entre la fiche et le ticket`() {
        serveur.poser("t1")
        val lectures = AtomicInteger()
        serveur.avant = {
            // La première lit la fiche pour la file ; la seconde précède le ticket.
            if (it.path!!.endsWith("lookup") && lectures.incrementAndGet() == 2) reseau = Liaison.FACTUREE
            null
        }
        relancer()
        garder("t1")

        attendreEnPanne("t1", RaisonDEchec.RESEAU_NON_PERMIS, essais = 0)

        assertEquals(2, lectures.get())
        assertTrue(serveur.appels.toString(), serveur.appels.none { "ticket" in it })
    }

    @Test
    fun `une base qui refuse d'ecrire n'empeche pas d'arreter les deux transferts`() {
        serveur.poser("t1", taille = 400_000)
        serveur.poser("t2", taille = 400_000)
        serveur.surLeFlux = { _, reponse -> reponse.throttleBody(20_000, 6, TimeUnit.SECONDS) }
        relancer()
        garder("t1", "t2")
        attendre("les deux flux") { serveur.flux.size == 2 }
        sur(baseDesFiches) {
            execSQL(
                "CREATE TRIGGER pleine BEFORE UPDATE ON pistes_gardees WHEN NEW.etat = 'EN_ATTENTE' " +
                    "BEGIN SELECT RAISE(ABORT, 'plein'); END",
            )
        }

        assertTrue(faire { moteur.mettreEnPause(true) })

        attendre("les deux arrêts") {
            sur(baseDeMedia3) {
                rawQuery("SELECT COUNT(*) FROM ExoPlayerDownloads WHERE state = ${Download.STATE_STOPPED}", null).use {
                    it.moveToFirst() && it.getInt(0) == 2
                }
            }
        }
    }

    @Test
    fun `une base qui refuse d'ecrire n'empeche pas d'arreter le transfert`() {
        val octets = serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { demande, reponse ->
            // Deux minutes : seul un arrêt puis une reprise finissent à temps.
            if (demande.debut == 0L) reponse.throttleBody(20_000, 6, TimeUnit.SECONDS) else reponse
        }
        relancer()
        garder("t1")
        attendre("le premier flux") { serveur.flux.isNotEmpty() }
        sur(baseDesFiches) {
            execSQL(
                "CREATE TRIGGER pleine BEFORE UPDATE ON pistes_gardees WHEN NEW.etat = 'EN_ATTENTE' " +
                    "BEGIN SELECT RAISE(ABORT, 'plein'); END",
            )
        }

        causes.lacher(Tenant.ECRAN)
        attendre("la panne") { !moteur.activite.value.enCours }
        attendre("l'arrêt") { "${Download.STATE_STOPPED}" == etatDansMedia3() }
        assertEquals(EtatDePiste.EN_COURS, piste("t1").etatLu)

        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }
        causes.tenir(Tenant.ECRAN)
        attendreGardees("t1")
        assertEquals(2, serveur.flux.size)
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une coupure trop breve pour s'annoncer n'arrete pas la file`() {
        serveur.poser("t1")
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket") && serveur.appels.count { "ticket" in it } == 1) {
                // Le flux la voit ; déjà revenu quand le moteur regarde.
                lecturesCoupees.set(1)
            }
            null
        }
        relancer()
        garder("t1")
        attendreGardees("t1")
        assertEquals(2, serveur.appels.count { "ticket" in it })
    }

    @Test
    fun `un serveur qui repond mais n'envoie aucun fichier arrete la file`() {
        listOf("t1", "t2", "t3", "t4").forEach { serveur.poser(it) }
        relances = 5
        serveur.surLeFlux = { _, reponse ->
            ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
            reponse.setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        relancer()
        garder("t1", "t2", "t3", "t4")

        attendre("la file arrêtée") {
            moteur.activite.value.run { !enCours && suite != null } && pistes().any { it.cause != null }
        }

        assertTrue(pistes().any { it.cause == RaisonDEchec.SERVEUR_MUET.name })
        assertTrue("la file continue : ${serveur.flux}", serveur.flux.none { it.piste == "t4" })
    }

    @Test
    fun `deux pistes parties ensemble ne depassent pas la limite`() {
        listOf("t1", "t2", "t3").forEach { serveur.poser(it, taille = 400_000) }
        val relache = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            val _ = relache.await(20, TimeUnit.SECONDS)
            reponse
        }
        relancer()
        // Une seule tient ; chacune, prise à part, tiendrait.
        faire { moteur.limiter(500_000) }
        garder("t1", "t2", "t3")
        attendre("la limite dite") { causesDites() == setOf(CauseDAttente.LIMITE) }

        // Redemandé pendant le transfert, c'est toujours non.
        reprise()
        assertEquals(EtatDePiste.EN_COURS, piste("t1").etatLu)
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t2").etatLu)
        relache.countDown()
        attendreGardees("t1")
        reprise()
        assertEquals(setOf(CauseDAttente.LIMITE), causesDites())
        // Les paroles de la première arrivées, seul un geste y change quelque chose.
        attendre("plus rien à prévoir") { moteur.activite.value.suite == null }
        assertEquals(listOf("t1"), serveur.flux.map { it.piste }.distinct())

        // Baisser n'efface rien, monter reprend (HO17).
        faire { moteur.limiter(100_000) }
        reprise()
        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
        faire { moteur.limiter(null) }
        attendreGardees("t1", "t2", "t3")
    }

    @Test
    fun `de la place liberee sous la limite fait repartir la file`() {
        serveur.poser("t1", taille = 400_000)
        serveur.poser("t2", taille = 400_000)
        relancer()
        faire { moteur.limiter(500_000) }
        garder("t1", cible = "a1")
        attendreGardees("t1")
        garder("t2", cible = "a2")
        attendre("la limite dite") { causesDites() == setOf(CauseDAttente.LIMITE) }

        retirer(cible = "a1")

        attendreGardees("t2")
    }

    @Test
    fun `un serveur qui envoie plus qu'annonce ne remplit pas le telephone`() {
        val octets = serveur.poser("t1", taille = 12_000_000)
        serveur.fichiers["t1"] = FichierServi(octets, "h-t1", annoncee = 1_000)
        var longueurDite = false
        serveur.surLeFlux = { _, reponse ->
            // Une réponse découpée ne dit pas sa longueur.
            if (!longueurDite) reponse.setChunkedBody(Buffer().write(octets), 65_536)
            // Entière, elle prendrait un quart d'heure : seul un refus l'arrête.
            reponse.throttleBody(65_536, 5, TimeUnit.SECONDS)
        }
        relancer()

        garder("t1")
        attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = 1)
        attendre("les octets effacés") { moteur.cache!!.cacheSpace == 0L }

        longueurDite = true
        moteur.reveiller()
        attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = 2)
        attendre("les octets effacés") { moteur.cache!!.cacheSpace == 0L }
    }

    @Test
    fun `une piste plus courte ne passe pas devant celle qui ne tient plus`() {
        serveur.poser("t1", taille = 400_000)
        serveur.poser("t2", taille = 1_000)
        relancer()
        faire { moteur.limiter(300_000) }
        garder("t1", "t2")
        attendre("la limite dite") { causesDites() == setOf(CauseDAttente.LIMITE) }
        reprise()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t2").etatLu)
        assertTrue(serveur.flux.isEmpty())
    }

    @Test
    fun `les pochettes comptent dans la limite`() {
        serveur.poser("t1", taille = 1_000)
        serveur.poser("t2", taille = 1_000)
        serveur.pochettes["image"] = ByteArray(50_000) { 1 }
        relancer()
        faire { moteur.limiter(20_000) }
        garder("t1", cible = "a1")
        attendre("la pochette") { moteur.pochette(compte, "image") != null }
        garder("t2", cible = "a2")
        attendre("la limite dite") { causesDites() == setOf(CauseDAttente.LIMITE) }

        // Relue au démarrage, sans la recevoir de nouveau.
        relancer()
        reprise()
        assertEquals(setOf(CauseDAttente.LIMITE), causesDites())
    }

    @Test
    fun `un telephone presque plein attend, et le dit`() {
        serveur.poser("t1")
        libres = LimiteDePlace.LIBRE_AU_MOINS + 10
        relancer()
        garder("t1")
        attendre("le stockage dit") { causesDites() == setOf(CauseDAttente.STOCKAGE) }
        assertTrue(serveur.flux.isEmpty())
        assertNotNull("la place peut revenir sans geste", moteur.activite.value.suite)

        libres = LimiteDePlace.LIBRE_AU_MOINS * 2
        moteur.reveiller()
        attendreGardees("t1")
    }

    @Test
    fun `un serveur qui ne repond plus arrete les relances au lieu de les epuiser`() {
        serveur.poser("t1")
        relances = 5
        val essais = AtomicInteger()
        serveur.avant = { demande ->
            if (demande.path!!.endsWith("/stream-ticket")) {
                essais.incrementAndGet()
                // Chaque essai attend son délai, que l'horloge simulée compte.
                ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
                MockResponse().setResponseCode(503)
            } else {
                null
            }
        }
        relancer()
        garder("t1")

        attendreEnPanne("t1", RaisonDEchec.SERVEUR_INJOIGNABLE)

        assertEquals(2, essais.get())
        attendre("la file arrêtée") { !moteur.activite.value.enCours }
        assertNotNull(moteur.activite.value.suite)
    }

    @Test
    fun `l'avancement compte les pistes de la file, puis repart de zero`() {
        listOf("t1", "t2", "t3").forEach { serveur.poser(it, taille = 1_000) }
        val relache = CountDownLatch(1)
        serveur.surLeFlux = { demande, reponse ->
            if (demande.piste != "t1") {
                val _ = relache.await(20, TimeUnit.SECONDS)
            }
            reponse
        }
        relancer()
        garder("t1", "t2", "t3")
        attendre("une finie sur trois") { moteur.activite.value.run { finies == 1 && total == 3 } }
        assertTrue(moteur.activite.value.enCours)
        assertEquals(1_000L, moteur.activite.value.octetsFinis)
        assertEquals(3_000L, moteur.activite.value.octetsTotal)

        relache.countDown()
        attendre("plus rien en cours") { moteur.activite.value.run { !enCours && total == 0 } }
        assertNull(moteur.activite.value.suite)
        assertFalse(moteur.inaccessible)
    }
}
