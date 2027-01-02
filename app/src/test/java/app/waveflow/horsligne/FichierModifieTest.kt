package app.waveflow.horsligne

import app.waveflow.data.local.ComplementEntity
import app.waveflow.data.local.EtatDeComplement
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeComplement
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Un fichier modifié se retélécharge, et l'ancienne copie se joue jusqu'à ce que
 * la nouvelle soit entière (HO33 de `docs/hors-ligne.md`).
 */
@RunWith(RobolectricTestRunner::class)
internal class FichierModifieTest : BancHorsLigne() {

    private lateinit var ancienne: PisteGardeeEntity

    private fun garderT1() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        releverLeCatalogue(tete = 1)
        ancienne = piste("t1")
    }

    private fun lignes() = pistes().filter { it.pisteId == "t1" }

    private fun copieLue() = faire { moteur.copieGardee(compte, "t1") }!!

    private fun attendreLaNouvelle(empreinte: String) = attendre("la nouvelle copie") {
        lignes().singleOrNull()?.let { it.etatLu == EtatDePiste.GARDEE && it.empreinte == empreinte } == true
    }

    @Test
    fun `l'ancienne copie se joue jusqu'a ce que la nouvelle soit entiere`() {
        val avant = serveur.poser("t1")
        garderT1()
        droit.regle = { false }
        val apres = serveur.poser("t1", empreinte = "neuf")

        releverLeCatalogue(tete = 2)

        assertEquals(listOf(EtatDePiste.GARDEE, EtatDePiste.EN_ATTENTE), lignes().map { it.etatLu })
        assertFalse("Un fichier modifié n'hérite d'aucun accord", lignes().last().accordMobile)
        assertEquals(ancienne.cle, copieLue().cle)
        assertArrayEquals(avant, octetsGardes(ancienne.cle!!))

        val retenu = CountDownLatch(1)
        serveur.surLeFlux = { _, reponse ->
            val _ = retenu.await(30, TimeUnit.SECONDS)
            reponse
        }
        droit.regle = { true }
        faire { moteur.reveillerEtAttendre() }
        attendre("le transfert") { lignes().last().etatLu == EtatDePiste.EN_COURS && serveur.flux.size == 2 }
        assertEquals(ancienne.cle, copieLue().cle)
        assertArrayEquals(avant, octetsGardes(ancienne.cle!!))

        retenu.countDown()
        attendreLaNouvelle("neuf")
        verifierLaCopie("t1", apres)
        attendre("l'ancienne effacée") { ancienne.cle !in moteur.cache!!.keys }
    }

    @Test
    fun `remplacee pendant qu'elle joue, l'ancienne finit d'abord`() {
        garderT1()
        moteur.tenir(setOf(ancienne.cle!!))
        serveur.poser("t1", empreinte = "neuf")

        releverLeCatalogue(tete = 2)
        attendreLaNouvelle("neuf")

        assertTrue(ancienne.cle!! in moteur.cache!!.keys)
        moteur.tenir(emptySet())
        attendre("l'ancienne effacée") { ancienne.cle !in moteur.cache!!.keys }
    }

    @Test
    fun `une fiche qui change seule se met a jour, sans rien retelecharger`() {
        garderT1()
        val flux = serveur.flux.size
        serveur.titres["t1"] = "Autre titre"

        releverLeCatalogue(tete = 2)

        assertEquals("Autre titre", piste("t1").fiche?.titre)
        assertEquals(ancienne.cle, piste("t1").cle)
        assertEquals(flux, serveur.flux.size)
        // L'index de Media3 la porte aussi : c'est de lui qu'elle se relit si la base se perd (HO11).
        redemarrer { supprimer(baseDesFiches) }
        assertEquals("Autre titre", piste("t1").fiche?.titre)
    }

    @Test
    fun `une fiche que l'index n'a pas apprise s'y recrit au demarrage`() {
        garderT1()
        redemarrer { sur(baseDesFiches) { execSQL("UPDATE pistes_gardees SET fiche_titre = 'Autre titre'") } }

        redemarrer { supprimer(baseDesFiches) }

        assertEquals("Autre titre", piste("t1").fiche?.titre)
    }

    @Test
    fun `un fichier modifie pendant son transfert se remplace a la releve suivante`() {
        serveur.poser("t1")
        demarrer()
        val parti = CountDownLatch(1)
        val retenu = CountDownLatch(1)
        serveur.avant = {
            if ("/stream/" in it.path!!) {
                parti.countDown()
                val _ = retenu.await(30, TimeUnit.SECONDS)
            }
            null
        }
        garder("t1")
        // Le ticket est pris : ce transfert finira sur l'ancien fichier.
        attendre("le transfert") { parti.count == 0L && pistes().single().etatLu == EtatDePiste.EN_COURS }
        val avant = serveur.fichiers["t1"]!!
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        serveur.fichiers["t1"] = avant
        retenu.countDown()
        attendreGardees("t1")
        serveur.avant = { null }
        serveur.poser("t1", empreinte = "neuf")

        // La tête n'a pas bougé depuis, et la piste se relit pourtant.
        releverLeCatalogue(tete = 2)

        attendreLaNouvelle("neuf")
    }

    private fun leVraiDroit() = DroitSelonLesCauses { EtatDeLiaison(Liaison.LIBRE) }.also {
        it.liaison.value = EtatDeLiaison(Liaison.LIBRE)
        it.tenir(Tenant.ECRAN)
    }

    /** HO33 : le temps du remplacement, il faut la place des deux copies. */
    @Test
    fun `sans la place d'une seconde copie, l'ancienne reste, jusqu'a ce que la place vienne`() {
        serveur.poser("t1", taille = 30_000)
        demarrer(leVraiDroit())
        faire { moteur.limiter(50_000) }
        garder("t1")
        attendreGardees("t1")
        val ancienne = piste("t1").cle
        serveur.poser("t1", taille = 30_000, empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        attendre("la limite dite") { moteur.activite.value.causes == setOf(CauseDAttente.LIMITE) }

        arreter()
        demarrer(leVraiDroit())
        attendre("la limite dite encore") { moteur.activite.value.causes == setOf(CauseDAttente.LIMITE) }
        assertEquals(ancienne, faire { moteur.copieGardee(compte, "t1") }!!.cle)
        assertEquals("Un seul transfert", 1, serveur.flux.size)

        faire { moteur.limiter(100_000) }
        attendre("la nouvelle copie") { pistes().singleOrNull()?.empreinte == "neuf" }
        attendreGardees("t1")
    }

    @Test
    fun `tue entre la nouvelle copie entiere et l'oubli de l'ancienne, le demarrage finit`() {
        garderT1()
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        attendreLaNouvelle("neuf")
        val neuve = piste("t1")
        arreter()
        // Ce que laissait la base avant la dernière écriture : les deux lignes.
        sur(baseDesFiches) {
            execSQL("UPDATE pistes_gardees SET id = 900, etat = 'EN_COURS' WHERE cle = '${neuve.cle}'")
            execSQL(
                "INSERT INTO pistes_gardees (id, compte, piste_id, rendu, empreinte, taille, cle, etat, essais, " +
                    "fiche_titre, fiche_duree, fiche_bibliotheque) VALUES (1, '$compte', 't1', 'raw', " +
                    "'${ancienne.empreinte}', ${ancienne.taille}, '${ancienne.cle}', 'GARDEE', 0, 'x', 1, 'b1')",
            )
        }
        // Rien ne part : aucun téléchargement fini ne retire l'ancienne ligne à la place du démarrage.
        droit.regle = { false }
        demarrer()

        attendre("la seule nouvelle") {
            lignes().map { it.cle to it.etatLu } == listOf(neuve.cle to EtatDePiste.GARDEE)
        }
        assertEquals(neuve.cle, copieLue().cle)
    }

    @Test
    fun `un fichier revenu a celui qu'on garde n'est plus a remplacer`() {
        garderT1()
        droit.regle = { false }
        val avant = serveur.fichiers["t1"]!!
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        assertEquals(2, lignes().size)

        serveur.fichiers["t1"] = avant
        releverLeCatalogue(tete = 3)

        assertEquals(ancienne.cle, lignes().single().cle)
    }

    @Test
    fun `un fichier modifie deux fois ne laisse qu'une nouvelle copie a prendre`() {
        garderT1()
        droit.regle = { false }
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        serveur.poser("t1", empreinte = "plus neuf")
        releverLeCatalogue(tete = 3)
        assertEquals(listOf(ancienne.empreinte, "plus neuf"), lignes().map { it.empreinte })

        droit.regle = { true }
        faire { moteur.reveillerEtAttendre() }
        attendreLaNouvelle("plus neuf")
        assertTrue(serveur.flux.size == 2)
    }

    @Test
    fun `une nouvelle copie en echec repart quand le fichier change encore, et pas avant`() {
        garderT1()
        // Le fichier a changé sur le disque depuis le dernier scan : sa taille n'est plus celle annoncée.
        serveur.fichiers["t1"] = FichierServi(ByteArray(900), "neuf", annoncee = 1_000)
        releverLeCatalogue(tete = 2)
        attendre("l'échec") {
            faire { moteur.reveillerEtAttendre() }
            lignes().last().etatLu == EtatDePiste.ECHEC
        }
        val flux = serveur.flux.size

        releverLeCatalogue(tete = 3)
        assertEquals(EtatDePiste.ECHEC, lignes().last().etatLu)
        assertEquals(flux, serveur.flux.size)

        serveur.poser("t1", empreinte = "scannee")
        releverLeCatalogue(tete = 4)
        faire { moteur.reveillerEtAttendre() }
        attendreLaNouvelle("scannee")
    }

    @Test
    fun `une nouvelle pochette n'herite pas de l'accord donne au titre`() {
        serveur.poser("t1")
        droit.regle = { it.accordMobile }
        demarrer()
        garder("t1")
        accorder()
        attendreGardees("t1")
        assertTrue(piste("t1").accordMobile)
        serveur.pochetteDeLAlbum = "neuve"
        serveur.pochettes["neuve"] = ByteArray(10) { 1 }

        releverLeCatalogue(tete = 1)
        faire { moteur.reveillerEtAttendre() }

        assertEquals("neuve", piste("t1").fiche?.pochette)
        assertFalse(piste("t1").accordMobile)
        assertTrue("pochette neuve" !in serveur.complements)
    }

    @Test
    fun `l'ancienne copie abimee pendant le remplacement rejoint la nouvelle`() {
        garderT1()
        droit.regle = { false }
        val apres = serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        redemarrer { fichiersDeMusique().forEach { it.writeBytes(ByteArray(3)) } }
        assertEquals(2, lignes().size)

        droit.regle = { true }
        faire { moteur.reveillerEtAttendre() }

        attendreLaNouvelle("neuf")
        verifierLaCopie("t1", apres)
    }

    @Test
    fun `les paroles du nouveau fichier se redemandent, et celles d'avant servent d'ici la`() {
        serveur.paroles["t1"] = PAROLES
        garderT1()
        attendre("les paroles") { paroles()?.etat == EtatDeComplement.GARDE.name }
        val avant = paroles()!!.contenu
        serveur.poser("t1", empreinte = "neuf")
        serveur.avant =
            { if (it.path!!.endsWith("/lyrics")) okhttp3.mockwebserver.MockResponse().setResponseCode(500) else null }

        releverLeCatalogue(tete = 2)
        attendreLaNouvelle("neuf")
        attendre("les paroles redemandées") { paroles()?.essais == 1 }

        assertEquals(avant, paroles()!!.contenu)
        assertTrue(faire { moteur.paroles(compte, "t1") }?.paroles != null)
    }

    @Test
    fun `des paroles demandees pour l'ancien fichier ne valent pas pour le nouveau`() {
        val demandees = CountDownLatch(1)
        val retenues = CountDownLatch(1)
        serveur.avant = {
            if (it.path!!.endsWith("/lyrics") && demandees.count == 1L) {
                demandees.countDown()
                val _ = retenues.await(30, TimeUnit.SECONDS)
                okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json").setBody(PAROLES)
            } else {
                null
            }
        }
        garderT1()
        attendre("la demande des paroles") { demandees.count == 0L }
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        attendreLaNouvelle("neuf")

        retenues.countDown()

        // Le nouveau fichier n'en a pas.
        attendre("les paroles du nouveau") { paroles()?.etat == EtatDeComplement.ABSENT.name }
    }

    private fun paroles(): ComplementEntity? =
        complements().singleOrNull { it.sorte == SorteDeComplement.PAROLES.name }

    private companion object {
        const val PAROLES = """{"structuredLyrics":[{"synced":true,"line":[
            {"start":1000,"value":"un"},{"start":2000,"value":"deux"}]}]}"""
    }
}
