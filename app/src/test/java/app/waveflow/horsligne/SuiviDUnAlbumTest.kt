package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.etatLu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Ce qui quitte un album gardé, et ce qui n'en a que l'air (HO4 et HO5 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class SuiviDUnAlbumTest : BancHorsLigne() {

    @Test
    fun `un disque demonte ne fait rien partir, et la mention part avec son retour`() {
        garderLAlbum("t1", "t2")
        val fichiers = serveur.fichiers.toMap()
        serveur.fichiers.clear()

        releverLeCatalogue(tete = 2)

        toutesLa("t1", "t2")
        assertTrue(geste("a1").geste.introuvable)
        assertTrue(pistes().all { it.introuvable && it.etatLu == EtatDePiste.GARDEE })

        serveur.fichiers.putAll(fichiers)
        releverLeCatalogue(tete = 3)
        assertFalse(geste("a1").geste.introuvable)
        assertTrue(pistes().none { it.introuvable })
        toutesLa("t1", "t2")
    }

    @Test
    fun `un titre passe dans un autre album ne s'efface qu'a la releve qui le confirme`() {
        garderLAlbum("t1", "t2")
        serveur.albums["t1"] = "a2"

        releverLeCatalogue(tete = 2)
        toutesLa("t1", "t2")
        // Trop tôt : le scan du serveur est peut-être encore au milieu de l'album.
        heure += CONFIRMATION_MS - 1
        releverLeCatalogue(tete = 2)
        toutesLa("t1", "t2")

        // L'attente survit à la mort du processus.
        redemarrer()
        heure += 1
        releverLeCatalogue(tete = 2)
        assertEquals(listOf("t2"), contenu("a1"))
        attendre("les octets de t1 effacés") { moteur.cache!!.keys == setOf(piste("t2").cle) }
    }

    /** Deux lectures rapprochées, dont la seconde traîne : le même scan du serveur a pu répondre aux deux. */
    @Test
    fun `une releve lente ne fait pas passer le quart d'heure`() {
        garderLAlbum("t1", "t2")
        serveur.albums["t1"] = "a2"
        releverLeCatalogue(tete = 2)
        serveur.avant = {
            if (it.path!!.endsWith("/catalog/lookup")) heure += CONFIRMATION_MS
            null
        }

        releverLeCatalogue(tete = 2)

        assertEquals(listOf("t1", "t2"), contenu("a1"))
        toutesLa("t1", "t2")
    }

    @Test
    fun `un titre revenu dans son album avant la confirmation n'en est jamais parti`() {
        garderLAlbum("t1", "t2")
        serveur.albums["t1"] = "a2"
        releverLeCatalogue(tete = 2)
        serveur.albums.remove("t1")
        releverLeCatalogue(tete = 3)

        serveur.albums["t1"] = "a2"
        heure += CONFIRMATION_MS
        releverLeCatalogue(tete = 4)

        toutesLa("t1", "t2")
        assertEquals(listOf("t1", "t2"), contenu("a1"))
    }

    @Test
    fun `un album reetiquete, meme a moitie relu par le serveur, reste entier`() {
        garderLAlbum("t1", "t2")
        serveur.albums["t1"] = "a2"
        releverLeCatalogue(tete = 2)
        serveur.albums["t2"] = "a2"
        heure += CONFIRMATION_MS

        releverLeCatalogue(tete = 3)

        assertTrue(geste("a1").geste.introuvable)
        assertEquals(listOf("t1", "t2"), contenu("a1"))
        toutesLa("t1", "t2")
        assertTrue("Les titres, eux, se trouvent toujours", pistes().none { it.introuvable })
    }

    @Test
    fun `une version remplacee ne part qu'une fois la preferee gardee`() {
        garderLAlbum("t1", "t2")
        serveur.poser("t3")
        serveur.versions["t1"] = "t3"
        droit.regle = { it.pisteId != "t3" }

        releverLeCatalogue(tete = 2)
        assertEquals(setOf("t1", "t2", "t3"), contenu("a1").toSet())
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t3").etatLu)

        droit.regle = { true }
        faire { moteur.reveillerEtAttendre() }
        attendreGardees("t3")
        releverLeCatalogue(tete = 2)

        assertEquals(listOf("t2", "t3"), contenu("a1"))
        attendre("les octets de t1 effacés") { moteur.cache!!.keys.size == 2 }
    }
}
