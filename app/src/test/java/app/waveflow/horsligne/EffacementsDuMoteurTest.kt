package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.testing.FakeServerApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que le moteur efface, et pour qui : un compte, les autres, ce que le
 * lecteur tient encore, une bibliothèque retirée (HO32, HO35 et HO36 de
 * `docs/hors-ligne.md`).
 */
@RunWith(RobolectricTestRunner::class)
internal class EffacementsDuMoteurTest : BancHorsLigne() {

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

    /** « Précédent », pendant que le retrait attend la boucle du lecteur. */
    private fun reprendrePendantLeRetrait() {
        val cle = piste("t1").cle!!
        // Ce fil est celui du lecteur : occupé ici, il laisse le retrait à sa porte.
        val retrait = CoroutineScope(Dispatchers.Default).async { moteur.retirer(compte, SorteDeGeste.ALBUM, "a1") }
        attendreSansLeFilPrincipal { pistes().isEmpty() }
        Thread.sleep(300)
        moteur.tenir(setOf(cle))
        assertEquals(SuiteDuGeste.FAIT, faire { retrait.await() })
        faire { moteur.faireLePoint() }
        assertEquals(setOf(cle), moteur.cache!!.keys)

        moteur.tenir(emptySet())
        attendre("les octets quittés") { moteur.cache!!.keys.isEmpty() }
    }

    @Test
    fun `une copie que le lecteur reprend pendant son retrait attend qu'il la quitte`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        reprendrePendantLeRetrait()
    }

    @Test
    fun `elle attend aussi quand rien ne s'est telecharge depuis le demarrage`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        redemarrer()
        reprendrePendantLeRetrait()
    }

    @Test
    fun `une piste arrivee et pas encore dite gardee ne pese qu'une fois`() {
        serveur.poser("t1", taille = 30_000)
        demarrer()
        garder("t1")
        attendreGardees("t1")
        // L'instant d'avant : tout est là, et la base dit encore « en cours ».
        sur(baseDesFiches) { execSQL("UPDATE pistes_gardees SET etat = 'EN_COURS'") }

        val poids = faire { moteur.peser() }!!

        assertEquals(30_000L, poids.place.prise)
        assertEquals(0L, poids.aVenir[compte])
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
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.continuerSurMobiles(compte, listOf("t1")) })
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
    fun `avant la relecture de la session, aucun compte ne passe pour un autre`() {
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        // Un processus neuf : alice va se rouvrir, et la session se dit encore fermée.
        redemarrer { session = ServerSessionRepository(FakeServerApi(), magasinDeSession, "Téléphone de test") }
        assertEquals(null, session.designee())

        assertEquals(SuiteDuGeste.INDISPONIBLE, faire { moteur.effacerLesAutresComptes(ouvert = null) })
        assertEquals(1, pistes().size)
        assertEquals(1, fichiersDeMusique().size)

        faire { session.restore() }
        assertEquals(SuiteDuGeste.AUTRE_COMPTE, faire { moteur.effacerLesAutresComptes(ouvert = null) })
        assertEquals(1, pistes().size)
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
        val retrait = faire { moteur.retraitsADire(compte).first { it.isNotEmpty() } }.single()
        assertEquals("Jazz" to 1, retrait.bibliotheque to retrait.titres)
        faire { moteur.retraitDit(retrait) }
        assertEquals(emptyList<RetraitADireEntity>(), runBlocking { moteur.retraitsADire(compte).first() })
    }

    @Test
    fun `ce que disent les releves ne cree rien tant que rien n'est garde`() {
        demarrer()

        faire {
            moteur.noterLesListes(compte, listOf("p1" to listOf("t1")))
            moteur.noterLInstantane(compte, setOf("p1"))
            moteur.noterLesPlaylists(compte, setOf("p1"), setOf("p2"))
            moteur.garderLesBibliotheques(compte, emptySet(), emptyMap())
            moteur.effacerLeCompte(compte)
        }
        suivreLeJournal()
        releverLeCatalogue(tete = 1)

        assertFalse(baseDesFiches.exists())
        assertFalse(dossier.exists())
        assertEquals(emptyList<String>(), serveur.appels.toList())
    }
}
