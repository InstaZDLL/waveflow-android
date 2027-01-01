package app.waveflow.horsligne

import app.waveflow.data.local.ComplementEntity
import app.waveflow.data.local.EtatDeComplement
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeComplement
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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

        droit.regle = { true }
        faire { moteur.reveillerEtAttendre() }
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
    fun `sans la place d'une seconde copie, l'ancienne reste et se joue`() {
        garderT1()
        serveur.poser("t1", empreinte = "neuf")
        droit.regle = { it.etatLu != EtatDePiste.EN_ATTENTE }

        releverLeCatalogue(tete = 2)
        redemarrer()

        assertEquals(ancienne.cle, copieLue().cle)
        assertEquals(listOf(EtatDePiste.GARDEE, EtatDePiste.EN_ATTENTE), lignes().map { it.etatLu })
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
        demarrer()

        assertEquals(EtatDePiste.GARDEE, copieLue().etatLu)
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
    fun `une nouvelle copie passe apres ce qui n'en a aucune`() {
        garderT1()
        droit.regle = { false }
        serveur.poser("t1", empreinte = "neuf")
        releverLeCatalogue(tete = 2)
        serveur.poser("t2")
        garder("t2", sorte = SorteDeGeste.PISTE, cible = "t2")
        val avant = serveur.flux.size

        droit.regle = { it.pisteId == "t2" || pistesGardees.contains("t2") }
        faire { moteur.reveillerEtAttendre() }
        attendreGardeesSeule("t2")
        pistesGardees += "t2"
        faire { moteur.reveillerEtAttendre() }
        attendreLaNouvelle("neuf")

        assertEquals(listOf("t2", "t1"), serveur.flux.drop(avant).map { it.piste })
    }

    private val pistesGardees = java.util.concurrent.CopyOnWriteArraySet<String>()

    private fun attendreGardeesSeule(id: String) =
        attendre("$id gardée") { pistes().single { it.pisteId == id }.etatLu == EtatDePiste.GARDEE }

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

    private fun paroles(): ComplementEntity? =
        complements().singleOrNull { it.sorte == SorteDeComplement.PAROLES.name }

    private companion object {
        const val PAROLES = """{"structuredLyrics":[{"synced":true,"line":[
            {"start":1000,"value":"un"},{"start":2000,"value":"deux"}]}]}"""
    }
}
