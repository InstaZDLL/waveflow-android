package app.waveflow.horsligne

import androidx.media3.exoplayer.offline.Download
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Le moteur hors ligne face à un serveur qui coupe, change d'avis ou refuse (`docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class MoteurHorsLigneTest : BancHorsLigne() {

    // Ce qu'on garde

    @Test
    fun `un album se garde entier, dans son ordre, avec ses fiches`() {
        val octets = listOf("t1", "t2", "t3").associateWith { serveur.poser(it) }
        demarrer()

        assertEquals(SuiteDuGeste.FAIT, garder("t3", "t1", "t2"))
        attendreGardees("t1", "t2", "t3")

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
        val fiche = piste("t1").fiche!!
        assertEquals("Titre t1", fiche.titre)
        assertEquals(2, fiche.disque)
        assertEquals(3, fiche.numero)
        assertEquals("b1", fiche.bibliotheque)
        assertEquals(-6.5, fiche.gainDePiste!!, 0.0)
        val geste = (etat() as EtatHorsLigne.Pret).gestes.single()
        assertEquals(listOf("t3", "t1", "t2"), geste.pistes)
        assertEquals(1, serveur.appels.count { it.startsWith("lookup") } - serveur.flux.size)
    }

    @Test
    fun `deux telechargements a la fois, dans l'ordre des gestes`() {
        val pistes = (1..5).map { "t$it" }.onEach { serveur.poser(it) }
        val ensemble = AtomicInteger()
        val plusHaut = AtomicInteger()
        val porte = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            val n = ensemble.incrementAndGet()
            plusHaut.updateAndGet { maxOf(it, n) }
            porte.await(10, TimeUnit.SECONDS)
            ensemble.decrementAndGet()
            reponse
        }
        demarrer()

        garder("t4", "t2", cible = "a1")
        garder("t5", "t1", "t3", cible = "a2")
        attendre("deux flux ouverts") { ensemble.get() == 2 }
        laisserPasser()
        porte.countDown()
        attendreGardees(*pistes.toTypedArray())

        assertEquals(2, plusHaut.get())
        val ordre = serveur.flux.map { it.piste }
        assertEquals(setOf("t4", "t2"), ordre.take(2).toSet())
        assertEquals("t3", ordre.last())
    }

    @Test
    fun `une piste de deux gestes n'a qu'un fichier, et part avec le dernier`() {
        val octets = serveur.poser("t1")
        demarrer()
        garder("t1", "t1", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        garder("t1", cible = "a1")
        attendreGardees("t1")
        assertEquals(1, serveur.flux.size)

        retirer(SorteDeGeste.PLAYLIST, "p1")
        laisserPasser()
        verifierLaCopie("t1", octets)

        retirer(cible = "a1")
        assertEquals(emptyList<Any>(), pistes())
        attendre("les octets effacés") { fichiersDeMusique().isEmpty() }
    }

    @Test
    fun `garder deux fois le meme album ne change rien`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        val avant = etat()

        assertEquals(SuiteDuGeste.FAIT, garder("t1"))
        laisserPasser()

        assertEquals(avant, etat())
        assertEquals(1, serveur.flux.size)
    }

    // Ce qui ne doit pas partir seul

    @Test
    fun `sans rien de garde, le demarrage ne cree rien et ne demande rien`() {
        demarrer()
        laisserPasser()

        assertEquals(EtatHorsLigne.Pret(emptyList(), emptyList()), etat())
        assertNull(moteur.cache)
        assertFalse(baseDesFiches.exists())
        assertFalse(baseDeMedia3.exists())
        assertFalse(dossier.exists())
        assertEquals(0, serveur.web.requestCount)
    }

    @Test
    fun `sans droit de partir, le geste est retenu et rien n'est demande`() {
        serveur.poser("t1")
        demarrer(RienNePart)

        assertEquals(SuiteDuGeste.FAIT, garder("t1"))
        moteur.reveiller()
        laisserPasser()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertEquals(0, serveur.web.requestCount)
    }

    @Test
    fun `un droit retire arrete la piste, et le retrouve a l'octet atteint`() {
        val octets = serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { demande, reponse ->
            if (demande.debut == 0L) reponse.throttleBody(100_000, 1, TimeUnit.SECONDS) else reponse
        }
        demarrer()
        garder("t1")
        attendre("le premier flux") { serveur.flux.size == 1 }
        Thread.sleep(300)

        droit.regle = { false }
        droit.changements.tryEmit(Unit)
        attendre("la piste arrêtée") { piste("t1").etatLu == EtatDePiste.EN_ATTENTE }
        attendre("Media3 arrêté") { "${Download.STATE_STOPPED}" == etatDansMedia3() }
        attendre("ses premiers octets rangés") { fichiersDeMusique().isNotEmpty() }
        laisserPasser()
        assertEquals(1, serveur.flux.size)

        droit.regle = { true }
        droit.changements.tryEmit(Unit)
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
        assertTrue(serveur.flux.last().debut > 0)
    }

    // Le réseau et le serveur

    @Test
    fun `une coupure se reprend a l'octet atteint, avec un ticket neuf`() {
        val octets = serveur.poser("t1", taille = 300_000)
        couperLePremierFlux()
        demarrer()

        garder("t1")
        attendreGardees("t1")

        verifierLaCopie("t1", octets)
        assertTrue(serveur.flux.size >= 2)
        assertTrue(serveur.flux.drop(1).all { it.debut > 0 })
        assertEquals(serveur.flux.size, serveur.flux.map { it.ticket }.toSet().size)
    }

    @Test
    fun `un fichier change en route repart de zero, sous sa nouvelle version`() {
        serveur.poser("t1", taille = 300_000, empreinte = "ancienne")
        demarrer()
        var nouveaux = ByteArray(0)
        serveur.surLeFlux = { demande, reponse ->
            if (serveur.flux.size == 1) {
                nouveaux = serveur.poser(demande.piste, taille = 300_000, empreinte = "nouvelle")
                reponse.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                reponse
            }
        }

        garder("t1")
        attendreGardees("t1")

        assertEquals("nouvelle", piste("t1").empreinte)
        verifierLaCopie("t1", nouveaux)
        assertEquals(0L, serveur.flux[1].debut)
        attendre("l'ancien début effacé") { moteur.cache!!.keys == setOf(piste("t1").cle) }
    }

    @Test
    fun `un serveur qui change d'avis a chaque reponse ne fait pas tourner sans fin`() {
        demarrer()
        val lectures = AtomicInteger()
        serveur.avant = {
            if (it.path!!.endsWith("lookup")) serveur.poser("t1", empreinte = "v${lectures.incrementAndGet()}")
            null
        }

        garder("t1")
        attendre("deux versions refusées") { lectures.get() >= 3 }
        laisserPasser()

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertEquals(RaisonDEchec.VERSION_CHANGEE.name, piste("t1").cause)
        assertEquals(3, lectures.get())
        assertEquals(0, serveur.flux.size)
    }

    @Test
    fun `un compte change en route arrete tout, et la piste attend le sien`() {
        val octets = serveur.poser("t1", taille = 300_000)
        demarrer()
        val changement = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            if (serveur.flux.size == 1) {
                changement.await(10, TimeUnit.SECONDS)
                reponse.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                reponse
            }
        }
        garder("t1")
        attendre("le premier flux") { serveur.flux.size == 1 }

        changerDeCompte("bob")
        val avant = serveur.appels.size
        changement.countDown()
        attendre("la piste en attente") { piste("t1").etatLu == EtatDePiste.EN_ATTENTE }
        laisserPasser()
        assertEquals(1, serveur.flux.size)
        assertEquals(emptyList<String>(), serveur.appels.drop(avant))
        assertEquals(emptyList<Any>(), pistes(autreCompte))

        changerDeCompte("alice")
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une taille fausse n'est jamais dite gardee, et finit en echec`() {
        val octets = serveur.poser("t1")
        serveur.fichiers["t1"] = FichierServi(octets, "h-t1", annoncee = octets.size + 1L)
        demarrer()

        garder("t1")
        attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = 1)
        attendre("les octets effacés") { fichiersDeMusique().isEmpty() }
        laisserPasser()
        assertEquals("rien ne repart avant un réveil", 1, serveur.flux.size)

        for (essai in 2..4) {
            moteur.reveiller()
            attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = essai)
        }
        assertEquals(EtatDePiste.ECHEC, piste("t1").etatLu)
        moteur.reveiller()
        laisserPasser()
        assertEquals(4, serveur.flux.size)

        serveur.fichiers["t1"] = FichierServi(octets, "h-t1")
        faire { moteur.reessayer(compte, "t1") }
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `apres une taille fausse, une fiche qui ne se relit pas ne se redemande qu'au reveil`() {
        val octets = serveur.poser("t1")
        serveur.fichiers["t1"] = FichierServi(octets, "h-t1", annoncee = octets.size + 1L)
        demarrer()
        garder("t1")
        attendreEnPanne("t1", RaisonDEchec.COPIE_INCOMPLETE, essais = 1)
        serveur.avant = { MockResponse().setResponseCode(429) }
        serveur.appels.clear()

        moteur.reveiller()
        attendreEnPanne("t1", RaisonDEchec.SERVEUR_OCCUPE)
        laisserPasser()

        assertEquals(1, serveur.appels.size)
    }

    @Test
    fun `un 429 met toute la file en attente, sans compter d'essai`() {
        listOf("t1", "t2", "t3", "t4").forEach { serveur.poser(it) }
        serveur.avant = { if (it.path!!.endsWith("stream-ticket")) MockResponse().setResponseCode(429) else null }
        demarrer()

        garder("t1", "t2", "t3", "t4")
        attendreEnPanne("t1", RaisonDEchec.SERVEUR_OCCUPE)
        attendreEnPanne("t2", RaisonDEchec.SERVEUR_OCCUPE)
        laisserPasser()
        assertEquals(setOf("t1", "t2"), serveur.appels.filter { "ticket" in it }.map { it.split(' ')[1] }.toSet())
        assertEquals(2, serveur.appels.count { "ticket" in it })
        repeat(5) {
            moteur.reveiller()
            laisserPasser()
        }
        assertEquals(0, piste("t1").essais)

        serveur.avant = { null }
        moteur.reveiller()
        attendreGardees("t1", "t2", "t3", "t4")
    }

    @Test
    fun `la reussite d'une piste deja partie ne rouvre pas la file qu'un 429 a arretee`() {
        listOf("t1", "t2", "t3").forEach { serveur.poser(it) }
        val refusNote = CountDownLatch(1)
        serveur.avant = { if (it.path!!.endsWith("t1/stream-ticket")) MockResponse().setResponseCode(429) else null }
        serveur.surLeFlux = { _, reponse ->
            refusNote.await(30, TimeUnit.SECONDS)
            reponse
        }
        demarrer()

        garder("t1", "t2", "t3")
        attendreEnPanne("t1", RaisonDEchec.SERVEUR_OCCUPE)
        assertEquals(EtatDePiste.EN_COURS, piste("t2").etatLu)
        refusNote.countDown()
        attendreGardees("t2")
        // Le moteur note la réussite et reprend la file sous un même verrou, que
        // ce geste sans objet attend : la file a donc fini de se décider.
        assertEquals(SuiteDuGeste.FAIT, retirer(cible = "inconnu"))
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t3").etatLu)
        assertEquals(0, serveur.appels.count { "ticket t3" in it })

        serveur.avant = { null }
        moteur.reveiller()
        attendreGardees("t1", "t3")
    }

    @Test
    fun `un serveur injoignable laisse le geste en attente, qui part au reveil`() {
        val octets = serveur.poser("t1")
        serveur.avant = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        demarrer()

        assertEquals(SuiteDuGeste.FAIT, garder("t1"))
        attendreEnPanne("t1", RaisonDEchec.SERVEUR_INJOIGNABLE)
        assertEquals(0, piste("t1").essais)

        serveur.avant = { null }
        moteur.reveiller()
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une piste introuvable n'arrete pas les autres`() {
        serveur.poser("t2")
        demarrer()

        garder("t1", "t2")
        attendreGardees("t2")

        assertEquals(RaisonDEchec.INTROUVABLE.name, piste("t1").cause)
        assertEquals(1, piste("t1").essais)
    }

    @Test
    fun `des flux qui ne s'ouvrent jamais n'arretent pas les autres pistes`() {
        listOf("t1", "t2", "t3").forEach { serveur.poser(it) }
        serveur.surLeFlux = { demande, reponse ->
            if (demande.piste == "t3") reponse else reponse.setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        demarrer()

        garder("t1", "t2", "t3")
        attendreGardees("t3")

        assertEquals(RaisonDEchec.RESEAU_PERDU.name, piste("t1").cause)
        assertEquals(0, piste("t1").essais)
    }

    @Test
    fun `un fichier vide sur le serveur ne coute que sa piste`() {
        serveur.poser("t1", taille = 0)
        serveur.poser("t2")
        demarrer()

        garder("t1", "t2")
        attendreGardees("t2")

        assertEquals(RaisonDEchec.INTROUVABLE.name, piste("t1").cause)
    }

    @Test
    fun `un telechargement qui echoue apres le reveil, mais parti avant, repart sans en attendre un autre`() {
        val octets = serveur.poser("t1")
        val panne = CountDownLatch(1)
        val refus = AtomicInteger()
        serveur.avant = {
            // Le premier essai, et la relance que Media3 fait de lui-même.
            if (it.path!!.endsWith("stream-ticket") && refus.incrementAndGet() <= 2) {
                panne.await(10, TimeUnit.SECONDS)
                MockResponse().setResponseCode(503)
            } else {
                null
            }
        }
        demarrer()
        garder("t1")
        attendre("le ticket demandé") { refus.get() == 1 }

        moteur.reveiller()
        laisserPasser()
        panne.countDown()

        attendreGardees("t1")
        verifierLaCopie("t1", octets)
        assertEquals(3, refus.get())
    }

    @Test
    fun `l'echec d'une remise n'arrete pas celle qui l'a remplacee`() {
        val octets = serveur.poser("t1")
        val filArrete = CountDownLatch(1)
        val suite = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            if (serveur.flux.size <= 2) {
                filArrete.await(10, TimeUnit.SECONDS)
                MockResponse().setResponseCode(500)
            } else {
                suite.await(10, TimeUnit.SECONDS)
                reponse
            }
        }
        demarrer()
        garder("t1")
        attendre("le premier flux") { serveur.flux.isNotEmpty() }

        // Le fil principal ne tourne pas : l'échec y attend pendant que le
        // droit se perd et revient, et n'arrive donc qu'après la remise neuve.
        filArrete.countDown()
        attendreSansLeFilPrincipal { "${Download.STATE_FAILED}" == etatDansMedia3() }
        Thread.sleep(200)
        droit.regle = { false }
        droit.changements.tryEmit(Unit)
        attendreSansLeFilPrincipal { piste("t1").etatLu == EtatDePiste.EN_ATTENTE }
        droit.regle = { true }
        droit.changements.tryEmit(Unit)
        Thread.sleep(200)

        attendre("la remise neuve") { serveur.flux.size == 3 }
        laisserPasser()
        assertEquals(EtatDePiste.EN_COURS, piste("t1").etatLu)
        assertNull(piste("t1").cause)

        suite.countDown()
        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une piste interdite ne coute ni un jeton neuf ni les autres pistes`() {
        serveur.poser("t1")
        serveur.poser("t2")
        serveur.avant = {
            if (it.path!!.endsWith("t1/stream-ticket")) MockResponse().setResponseCode(403) else null
        }
        demarrer()

        garder("t1", "t2")
        attendreGardees("t2")
        attendreEnPanne("t1", raisonDe(panneDuCode(403)), essais = 1)

        assertTrue(serveur.appels.any { it == "ticket t1 wfa_1" })
        assertTrue(serveur.appels.none { "wfa_2" in it })
    }

    @Test
    fun `un jeton refuse se renouvelle une fois, sous le meme compte`() {
        serveur.poser("t1")
        val refuse = serveurQuiRefuse("wfa_1")
        serveur.avant = refuse
        demarrer()

        garder("t1")
        attendreGardees("t1")

        assertEquals("lookup wfa_1", serveur.appels[0])
        assertEquals("lookup wfa_2", serveur.appels[1])
    }

    @Test
    fun `cinq cents pistes introuvables n'arretent pas la suivante, et ne se redemandent pas sans fin`() {
        val octets = serveur.poser("t600")
        demarrer()

        garder(*(1..600).map { "t$it" }.toTypedArray())
        attendreGardees("t600")
        laisserPasser()

        verifierLaCopie("t600", octets)
        // Deux lots de fiches, et celle qu'on relit avant le ticket.
        assertEquals(3, serveur.appels.count { it.startsWith("lookup") })
    }

    @Test
    fun `une panne d'avant le reveil n'arrete pas la file d'apres`() {
        val octets = serveur.poser("t1")
        val panne = CountDownLatch(1)
        serveur.avant = {
            serveur.avant = { null }
            panne.await(10, TimeUnit.SECONDS)
            MockResponse().setResponseCode(503)
        }
        demarrer()
        garder("t1")
        attendre("la première lecture partie") { serveur.appels.size == 1 }

        moteur.reveiller()
        laisserPasser()
        panne.countDown()

        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une fin que la base n'a pas pu noter se rejoue au reveil`() {
        val octets = serveur.poser("t1")
        serveur.surLeFlux = { _, reponse ->
            sur(baseDesFiches) {
                execSQL(
                    "CREATE TRIGGER pleine BEFORE UPDATE ON pistes_gardees WHEN NEW.etat = 'GARDEE' " +
                        "BEGIN SELECT RAISE(ABORT, 'plein'); END",
                )
            }
            reponse
        }
        demarrer()
        garder("t1")
        attendre("la fin refusée") { ShadowLog.getLogs().any { "à rejouer" in it.msg.orEmpty() } }
        assertEquals(EtatDePiste.EN_COURS, piste("t1").etatLu)

        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }
        moteur.reveiller()

        attendreGardees("t1")
        verifierLaCopie("t1", octets)
        assertEquals(1, serveur.flux.size)
    }

    @Test
    fun `un echec rejoue au reveil n'arrete pas la file que ce reveil rouvre`() {
        val octets = serveur.poser("t1")
        serveur.surLeFlux = { _, reponse ->
            serveur.surLeFlux = { _, suivante -> suivante }
            serveur.avant = { MockResponse().setResponseCode(503) }
            sur(baseDesFiches) {
                execSQL(
                    "CREATE TRIGGER pleine BEFORE UPDATE ON pistes_gardees WHEN NEW.cause IS NOT NULL " +
                        "BEGIN SELECT RAISE(ABORT, 'plein'); END",
                )
            }
            reponse.setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        demarrer()
        garder("t1")
        attendre("la fin refusée") { ShadowLog.getLogs().any { "à rejouer" in it.msg.orEmpty() } }

        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }
        serveur.avant = { null }
        moteur.reveiller()

        attendreGardees("t1")
        verifierLaCopie("t1", octets)
    }

    // Les gestes pendant qu'on télécharge

    @Test
    fun `une piste retiree pendant son telechargement s'arrete et s'efface`() {
        serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { _, reponse -> reponse.throttleBody(100_000, 1, TimeUnit.SECONDS) }
        demarrer()
        garder("t1")
        attendre("le flux ouvert") { serveur.flux.isNotEmpty() }

        retirer()

        assertEquals(emptyList<Any>(), pistes())
        attendre("les octets effacés") { moteur.cache!!.keys.isEmpty() }
        laisserPasser()
        assertEquals(1, serveur.flux.size)
        assertEquals(emptyList<File>(), fichiersDeMusique())
    }

    @Test
    fun `un retrait dont l'ecran se ferme va jusqu'au bout`() {
        serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { _, reponse -> reponse.throttleBody(100_000, 1, TimeUnit.SECONDS) }
        demarrer()
        garder("t1")
        attendre("le flux ouvert") { serveur.flux.isNotEmpty() }

        // Le fil principal ne tourne pas ici : la base est écrite, et l'arrêt
        // du téléchargement attend ce fil quand l'écran se ferme.
        val ecran = CoroutineScope(Dispatchers.Default)
        ecran.launch { moteur.retirer(compte, SorteDeGeste.ALBUM, "a1") }
        attendreSansLeFilPrincipal { pistes().isEmpty() }
        Thread.sleep(200)
        ecran.cancel()

        attendre("les octets effacés") { moteur.cache!!.keys.isEmpty() }
        assertEquals(emptyList<File>(), fichiersDeMusique())
    }

    @Test
    fun `une piste retiree puis gardee aussitot finit gardee, entiere`() {
        val octets = serveur.poser("t1", taille = 400_000)
        serveur.surLeFlux = { _, reponse ->
            if (serveur.flux.size == 1) reponse.throttleBody(100_000, 1, TimeUnit.SECONDS) else reponse
        }
        demarrer()
        garder("t1")
        attendre("le flux ouvert") { serveur.flux.isNotEmpty() }

        retirer()
        garder("t1")
        attendreGardees("t1")

        verifierLaCopie("t1", octets)
        laisserPasser()
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `un geste sous un autre compte que celui de la session n'est pas retenu`() {
        demarrer()

        assertEquals(SuiteDuGeste.AUTRE_COMPTE, garder("t1", compte = autreCompte))
        faire { session.disconnect() }
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, garder("t1"))

        assertFalse(baseDesFiches.exists())
    }

    @Test
    fun `effacer un compte emporte ses copies, et laisse celles de l'autre`() {
        val octets = serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        changerDeCompte("bob")
        garder("t1", compte = autreCompte)
        attendre("la copie de bob") { pistes(autreCompte).singleOrNull()?.etatLu == EtatDePiste.GARDEE }
        val deBob = pistes(autreCompte).single().cle!!
        assertNotEquals(piste("t1").cle, deBob)

        faire { moteur.effacerLeCompte(compte) }

        assertEquals(EtatHorsLigne.Pret(emptyList(), emptyList()), etat())
        attendre("les octets d'alice effacés") { moteur.cache!!.keys == setOf(deBob) }
        assertArrayEquals(octets, octetsGardes(deBob))
    }

    // Effacer en deux temps (HO36)

    @Test
    fun `ce que le lecteur tient ne s'efface qu'une fois quitte`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        val cle = piste("t1").cle!!
        moteur.tenir(setOf(cle))

        retirer()
        faire { moteur.faireLePoint() }
        assertTrue(pistes().isEmpty())
        assertEquals(setOf(cle), moteur.cache!!.keys)

        moteur.tenir(emptySet())
        attendre("les octets quittés") { moteur.cache!!.keys.isEmpty() }
        assertTrue(fichiersDeMusique().isEmpty())
    }

    @Test
    fun `un effacement retenu par la lecture se finit au demarrage`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        moteur.tenir(setOf(piste("t1").cle!!))
        faire { moteur.effacerLeCompte(compte) }
        faire { moteur.faireLePoint() }
        assertEquals(1, fichiersDeMusique().size)

        redemarrer()

        assertTrue(moteur.cache!!.keys.isEmpty())
        assertTrue(fichiersDeMusique().isEmpty())
    }

    @Test
    fun `une copie gardee de nouveau pendant qu'elle joue n'est pas effacee quand elle est quittee`() {
        val octets = serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        moteur.tenir(setOf(piste("t1").cle!!))
        retirer()
        serveur.flux.clear()

        garder("t1")
        attendreGardees("t1")
        moteur.tenir(emptySet())
        faire { moteur.faireLePoint() }

        verifierLaCopie("t1", octets)
        assertTrue("rien n'a été repris au serveur", serveur.flux.isEmpty())
    }

    @Test
    fun `tout retirer emporte tous les gestes du compte, et de lui seul`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        demarrer()
        garder("t1")
        garder("t2", sorte = SorteDeGeste.PISTE, cible = "t2")
        attendreGardees("t1", "t2")
        changerDeCompte("bob")
        garder("t1", compte = autreCompte)
        attendre("la copie de bob") { pistes(autreCompte).singleOrNull()?.etatLu == EtatDePiste.GARDEE }

        // La page d'alice, restée ouverte sous bob.
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.retirerTout(compte) })
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, retirer())
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.reessayer(compte, "t1") })
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.continuerSurMobiles(compte) })
        assertEquals(2, pistes().size)

        changerDeCompte("alice")
        assertEquals(SuiteDuGeste.FAIT, faire { moteur.retirerTout(compte) })

        assertEquals(EtatHorsLigne.Pret(emptyList(), emptyList()), etat())
        attendre("les octets d'alice effacés") { moteur.cache!!.keys == setOf(pistes(autreCompte).single().cle) }
    }

    // Les autres comptes (HO35)

    @Test
    fun `les autres comptes se pesent et s'effacent, jamais celui qui est ouvert`() {
        serveur.poser("t1", taille = 30_000)
        serveur.poser("t2", taille = 50_000)
        demarrer()
        garder("t1")
        attendreGardees("t1")
        changerDeCompte("bob")
        garder("t1", "t2", compte = autreCompte)
        attendre("les copies de bob") { pistes(autreCompte).count { it.etatLu == EtatDePiste.GARDEE } == 2 }

        val poids = faire { moteur.peser() }!!
        assertEquals(30_000L, poids.desAutresQue(autreCompte))
        assertEquals(80_000L, poids.de(autreCompte))
        assertEquals(110_000L, poids.place.prise)

        // La confirmation montrait alice ; bob s'est ouvert depuis.
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.effacerLesAutresComptes(ouvert = compte) })
        assertEquals(2, pistes(autreCompte).size)
        assertEquals(1, pistes().size)

        assertEquals(SuiteDuGeste.FAIT, faire { moteur.effacerLesAutresComptes(ouvert = autreCompte) })
        assertEquals(emptyList<Any>(), pistes())
        assertEquals(2, pistes(autreCompte).size)
        assertEquals(0L, faire { moteur.peser() }!!.desAutresQue(autreCompte))
    }

    @Test
    fun `peser ne cree rien, et dit la place libre avant la premiere garde`() {
        demarrer()

        assertEquals(Poids(Place(prise = 0L, libre = libres), emptyMap()), faire { moteur.peser() })

        assertFalse(baseDesFiches.exists())
        assertFalse(dossier.exists())
    }

    // L'accès retiré (HO32)

    @Test
    fun `une bibliotheque retiree emporte ses octets, et l'application a son compte a dire`() {
        val gardes = serveur.poser("t1")
        serveur.poser("t2")
        serveur.bibliotheques["t2"] = "b2"
        demarrer()
        garder("t1", "t2")
        attendreGardees("t1", "t2")

        faire { moteur.garderLesBibliotheques(compte, setOf("b1"), mapOf("b1" to "Maison", "b2" to "Jazz")) }

        assertEquals(listOf("t1"), pistes().map { it.pisteId })
        attendre("les octets de t2 effacés") { moteur.cache!!.keys == setOf(piste("t1").cle) }
        verifierLaCopie("t1", gardes)
        // Ce qui reste à dire survit à la mort du processus, et ne se dit qu'une fois.
        redemarrer()
        val retrait = runBlocking { moteur.retraitsADire(compte).first { it.isNotEmpty() } }.single()
        assertEquals("Jazz" to 1, retrait.bibliotheque to retrait.titres)
        faire { moteur.retraitDit(retrait) }
        assertEquals(emptyList<RetraitADireEntity>(), runBlocking { moteur.retraitsADire(compte).first() })
    }

    @Test
    fun `ce que disent les releves ne cree rien tant que rien n'est garde`() {
        demarrer()

        faire {
            moteur.noterLesListes(compte, mapOf("p1" to listOf("t1")))
            moteur.rompreLeJournal(compte)
            moteur.noterLesDisparitions(compte, setOf("t1"))
            moteur.rompreLeFlux(compte, "b1")
            moteur.garderLesBibliotheques(compte, emptySet(), emptyMap())
            moteur.effacerLeCompte(compte)
        }

        assertFalse(baseDesFiches.exists())
        assertFalse(dossier.exists())
    }

    // Ce qui ne doit pas s'écrire

    @Test
    fun `ni ticket ni adresse du serveur dans le journal ou les donnees du cache`() {
        serveur.poser("t1", taille = 300_000)
        serveur.poser("t2")
        demarrer()
        couperLePremierFlux()
        garder("t1")
        attendreGardees("t1")
        serveur.avant = { if ("/stream/" in it.path!!) MockResponse().setResponseCode(503) else null }
        garder("t2", cible = "a2")
        attendreEnPanne("t2", RaisonDEchec.SERVEUR_INJOIGNABLE)
        serveur.avant = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        moteur.reveiller()
        laisserPasser()
        attendreEnPanne("t2", RaisonDEchec.SERVEUR_INJOIGNABLE)

        val journal = ShadowLog.getLogs().joinToString("\n") {
            "${it.tag} ${it.msg} ${it.throwable?.stackTraceToString().orEmpty()}"
        }
        assertTrue("Media3 a bien journalisé un échec", "Task failed" in journal)
        val nomme = Regex("ticket-\\d|127\\.0\\.0\\.1|localhost|:${serveur.web.port}\\b")
        assertNull(nomme.find(journal)?.value)

        moteur.cache!!.keys.forEach { cle ->
            assertFalse(cle, nomme.containsMatchIn(cle))
            val origine = androidx.media3.datasource.cache.ContentMetadata
                .getRedirectedUri(moteur.cache!!.getContentMetadata(cle))
            assertNull(origine)
        }
    }

    private fun couperLePremierFlux() {
        serveur.surLeFlux = { _, reponse ->
            if (serveur.flux.size == 1) {
                reponse.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                reponse
            }
        }
    }

    private fun serveurQuiRefuse(jeton: String): (okhttp3.mockwebserver.RecordedRequest) -> MockResponse? = {
        if (it.getHeader("Authorization") == "Bearer $jeton") MockResponse().setResponseCode(401) else null
    }
}
