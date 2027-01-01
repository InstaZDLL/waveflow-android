package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Le contenu d'un geste suit le serveur (HO3 à HO5 et HO31 de
 * `docs/hors-ligne.md`) : ce qui s'ajoute, ce qui est prouvé retiré, ce qui a
 * disparu, et surtout ce qui ne prouve rien.
 */
@RunWith(RobolectricTestRunner::class)
internal class SuiviDuMoteurTest : BancHorsLigne() {

    /** Une playlist gardée, entière, que le journal a déjà montrée telle quelle. */
    private fun garderLaPlaylist(vararg pistes: String) {
        pistes.forEach { serveur.poser(it) }
        serveur.playlists["p1"] = pistes.toList()
        demarrer()
        garder(*pistes, sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees(*pistes)
        releverLeJournal("p1", pistes.toList())
        // La tête, retenue, dira une restauration : sans elle, aucun retrait ne se juge.
        releverLeCatalogue()
        serveur.appels.clear()
    }

    private fun garderLAlbum(vararg pistes: String) {
        pistes.forEach { serveur.poser(it) }
        demarrer()
        garder(*pistes)
        attendreGardees(*pistes)
        releverLeCatalogue(tete = 1)
        serveur.appels.clear()
    }

    private fun toutesLa(vararg pistes: String) {
        assertEquals(pistes.toSet(), pistes().map { it.pisteId }.toSet())
        assertEquals(pistes.size, moteur.cache!!.keys.size)
    }

    // Ce qui s'ajoute (HO3)

    @Test
    fun `un titre ajoute a la playlist se telecharge, a sa place`() {
        garderLaPlaylist("t1", "t2")
        val octets = serveur.poser("t3")
        serveur.playlists["p1"] = listOf("t1", "t3", "t2", "t1")

        releverLeJournal("p1", listOf("t1", "t3", "t2", "t1"))

        assertEquals(listOf("t1", "t3", "t2", "t1"), contenu("p1"))
        attendreGardees("t3")
        verifierLaCopie("t3", octets)
    }

    @Test
    fun `un titre ajoute a l'album se telecharge, et la page en donne l'ordre`() {
        garderLAlbum("t1", "t3")
        serveur.poser("t2")

        releverLeCatalogue(tete = 2)

        assertEquals(listOf("t1", "t2", "t3"), contenu("a1"))
        attendreGardees("t2")
    }

    @Test
    fun `un ajout attend un reseau permis, meme si le geste avait eu l'accord`() {
        serveur.poser("t1")
        droit.regle = { it.accordMobile }
        demarrer()
        garder("t1", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        accorder()
        attendreGardees("t1")
        serveur.poser("t2")

        releverLeJournal("p1", listOf("t1", "t2"))

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t2").etatLu)
        assertFalse(piste("t2").accordMobile)
        faire { moteur.faireLePoint() }
        assertTrue(serveur.flux.none { it.piste == "t2" })
    }

    @Test
    fun `un ajout que le serveur ne rend pas encore arrive quand il le rend`() {
        garderLaPlaylist("t1")

        releverLeJournal("p1", listOf("t1", "t2"))
        assertEquals(listOf("t1"), contenu("p1"))

        serveur.poser("t2")
        releverLeCatalogue(tete = 1)
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        attendreGardees("t2")
    }

    @Test
    fun `une releve sans rien de neuf ne demande rien`() {
        garderLAlbum("t1", "t2")

        releverLeCatalogue(tete = 1)
        suivreLeJournal()

        assertEquals(emptyList<String>(), serveur.appels.toList())
    }

    // Ce qui est retiré d'une playlist (HO4)

    @Test
    fun `un titre retire de la playlist s'efface, et elle seule`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t2"))

        assertEquals(listOf("t2"), contenu("p1"))
        assertEquals(listOf("t2"), pistes().map { it.pisteId })
        attendre("les octets de t1 effacés") { moteur.cache!!.keys == setOf(piste("t2").cle) }
    }

    @Test
    fun `un titre retire de la playlist reste si un album le demande`() {
        garderLaPlaylist("t1", "t2")
        garder("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t2"))

        assertEquals(listOf("t2"), contenu("p1"))
        assertEquals(listOf("t1", "t2"), contenu("a1"))
        toutesLa("t1", "t2")
    }

    @Test
    fun `un titre retire pendant qu'il joue finit, puis s'efface`() {
        garderLaPlaylist("t1", "t2")
        val jouee = piste("t1").cle!!
        moteur.tenir(setOf(jouee))
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t2"))

        assertEquals(listOf("t2"), pistes().map { it.pisteId })
        assertTrue(jouee in moteur.cache!!.keys)
        moteur.tenir(emptySet())
        attendre("les octets quittés effacés") { jouee !in moteur.cache!!.keys }
    }

    @Test
    fun `deux listes dans une meme page du journal montrent le titre, puis son retrait`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        demarrer()
        garder("t1", "t2", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees("t1", "t2")
        releverLeCatalogue()
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t1", "t2"), listOf("t2"))

        assertEquals(listOf("t2"), contenu("p1"))
        assertEquals(listOf("t2"), pistes().map { it.pisteId })
    }

    /** Gardée, sans que le journal en ait encore rien dit ; le serveur avait montré [montrees]. */
    private fun garderSansJournal(vararg montrees: String) {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        playlists.montrees["p1"] = montrees.toSet()
        demarrer()
        garder("t1", "t2", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees("t1", "t2")
        // t1 n'est pas dans la playlist relue : seule la règle éprouvée la protège.
        serveur.playlists["p1"] = listOf("t2")
        releverLeCatalogue()
    }

    @Test
    fun `sans tete retenue, un retrait attend la releve suivante du catalogue`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        playlists.montrees["p1"] = setOf("t1", "t2")
        demarrer()
        garder("t1", "t2", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")

        // Le serveur a pu être restauré juste avant : rien ne le dirait.
        synchroniser("p1", listOf("t2"))
        assertEquals(listOf("t1", "t2"), contenu("p1"))

        releverLeCatalogue()
        assertEquals(listOf("t2"), contenu("p1"))
    }

    /** L'écran montrait une liste déjà dépassée, et le journal ne la redira pas. */
    @Test
    fun `un titre ajoute pendant que le geste se confirmait arrive a la releve suivante`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        serveur.playlists["p1"] = listOf("t1", "t2")
        demarrer()
        garder("t1", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees("t1")

        releverLeCatalogue()

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        attendreGardees("t2")
    }

    @Test
    fun `un titre que la relecture n'a pas montre, son disque demonte, arrive quand il revient`() {
        garderLaPlaylist("t1")
        serveur.poser("t2")
        val demonte = serveur.fichiers.remove("t2")!!
        serveur.playlists["p1"] = listOf("t1", "t2")
        faire { moteur.noterLInstantane(compte, setOf("p1")) }
        releverLeCatalogue()
        assertEquals(listOf("t1"), contenu("p1"))

        serveur.fichiers["t2"] = demonte
        releverLeCatalogue(tete = 2)

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        attendreGardees("t2")
    }

    /** La relève avait lu le journal avant que t3 y entre : sa liste est plus ancienne que la playlist relue. */
    @Test
    fun `une releve partie avant une relecture ne prouve rien de ce qu'elle a montre`() {
        garderLaPlaylist("t1", "t2")
        faire { moteur.noterLInstantane(compte, setOf("p1")) }
        moteur.journalCommence()
        releverLeCatalogue()
        serveur.playlists["p1"] = listOf("t2")

        faire {
            moteur.noterLesListes(compte, listOf("p1" to listOf("t2")))
            moteur.noterLeBout(compte)
        }
        releverLeCatalogue()
        assertEquals(listOf("t1", "t2"), contenu("p1"))

        moteur.journalCommence()
        faire { moteur.noterLeBout(compte) }
        releverLeCatalogue()
        assertEquals(listOf("t2"), contenu("p1"))
    }

    /** Plus rien n'est gardé de b2 : sa tête, retenue avant la sauvegarde, ne se relira plus. */
    @Test
    fun `un serveur restaure ne rompt le journal qu'une fois`() {
        garderLaPlaylist("t1", "t2")
        serveur.poser("t3")
        serveur.bibliotheques["t3"] = "b2"
        garder("t3", sorte = SorteDeGeste.PISTE, cible = "t3")
        attendreGardees("t3")
        releverLeCatalogue(autres = mapOf("b2" to 100L))
        retirer(SorteDeGeste.PISTE, "t3")

        releverLeCatalogue(autres = mapOf("b2" to 60L))
        recevoirLeJournal("p1", listOf("t1", "t2"), listOf("t2"))
        serveur.playlists["p1"] = listOf("t2")
        releverLeCatalogue(autres = mapOf("b2" to 60L))

        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `le premier retrait apres le geste se suit`() {
        garderSansJournal("t1", "t2")

        synchroniser("p1", listOf("t2"))

        assertEquals(listOf("t2"), contenu("p1"))
        assertEquals(listOf("t2"), pistes().map { it.pisteId })
    }

    /** Ajouté sur ce téléphone et pas encore envoyé : l'écran le montrait, le serveur ne l'a jamais eu. */
    @Test
    fun `un titre que seul le telephone avait mis dans la playlist reste`() {
        garderSansJournal("t2")

        // L'écriture est encore là, puis abandonnée : elle ne prouve rien non plus.
        playlists.enAttente = true
        synchroniser("p1", listOf("t2"))
        playlists.enAttente = false
        synchroniser("p1", listOf("t2"))
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")

        // Une fois envoyé et montré par le journal, son retrait se prouve.
        synchroniser("p1", listOf("t2", "t1"), listOf("t2"))
        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `aucun retrait ne se juge tant qu'une ecriture attend sur la playlist`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        playlists.enAttente = true

        synchroniser("p1", listOf("t2"))
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")

        playlists.enAttente = false
        releverLeCatalogue()
        assertEquals(listOf("t2"), contenu("p1"))
    }

    /** Le geste est en avance : le journal a encore à dire la liste où t1 est entrée. */
    @Test
    fun `une releve coupee apres une liste plus ancienne que le geste ne prouve rien`() {
        garderSansJournal("t1", "t2")
        moteur.journalCommence()
        faire { moteur.noterLesListes(compte, listOf("p1" to listOf("t2"))) }

        releverLeCatalogue()
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")

        serveur.playlists["p1"] = listOf("t2", "t1")
        synchroniser("p1", listOf("t2", "t1"))
        assertEquals(listOf("t2", "t1"), contenu("p1"))
        toutesLa("t1", "t2")
    }

    @Test
    fun `une releve partie avant le geste ne prouve rien, la suivante si`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        playlists.montrees["p1"] = setOf("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        demarrer()
        moteur.journalCommence()
        garder("t1", "t2", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees("t1", "t2")
        serveur.playlists["p1"] = listOf("t1", "t2")
        releverLeCatalogue()
        serveur.playlists["p1"] = listOf("t2")
        faire {
            moteur.noterLesListes(compte, listOf("p1" to listOf("t2")))
            moteur.noterLeBout(compte)
        }
        releverLeCatalogue()
        assertEquals(listOf("t1", "t2"), contenu("p1"))

        moteur.journalCommence()
        faire { moteur.noterLeBout(compte) }
        releverLeCatalogue()
        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `une liste plus recente arrivee pendant la lecture fait recommencer`() {
        garderLaPlaylist("t1", "t2")
        // Lue juste avant que le titre y revienne : elle ne protège pas, seule la liste le fait.
        serveur.playlists["p1"] = listOf("t2")
        var faite = false
        serveur.avant = {
            if (!faite && it.path!!.endsWith("/catalog/lookup")) {
                faite = true
                // Remise dans la playlist entre la liste qui ne la portait plus et l'écriture.
                runBlocking { moteur.noterLesListes(compte, listOf("p1" to listOf("t1", "t2"))) }
            }
            null
        }

        synchroniser("p1", listOf("t2"))
        attendre("le second passage") { moteur.passages.value >= 4 }

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")
    }

    @Test
    fun `une purge sort le titre de la playlist du serveur, et le laisse ici`() {
        garderLaPlaylist("t1", "t2")
        serveur.fichiers.remove("t1")
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t2"))

        toutesLa("t1", "t2")
        assertTrue(piste("t1").introuvable)
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }

    @Test
    fun `manquant puis revenu pendant le delai de grace, le titre n'a pas bouge`() {
        garderLaPlaylist("t1", "t2")
        val fichier = serveur.fichiers.remove("t1")!!
        releverLeCatalogue(tete = 2)
        assertTrue(piste("t1").introuvable)

        serveur.fichiers["t1"] = fichier
        releverLeCatalogue(tete = 3)

        assertFalse(piste("t1").introuvable)
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")
    }

    @Test
    fun `supprime puis revenu sous un autre identifiant, l'ancien reste et le neuf ne s'ajoute que si on l'y met`() {
        garderLaPlaylist("t1", "t2")
        val fichier = serveur.fichiers.remove("t1")!!
        serveur.fichiers["t9"] = fichier
        serveur.playlists["p1"] = listOf("t2")

        synchroniser("p1", listOf("t2"))
        releverLeCatalogue(tete = 2)

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        assertTrue(piste("t1").introuvable)
        toutesLa("t1", "t2")
    }

    /** Purgée, la piste quitte la playlist ; la sauvegarde d'avant l'y remet, sous le même identifiant. */
    @Test
    fun `une sauvegarde du serveur restauree n'efface rien`() {
        garderLaPlaylist("t1", "t2")
        serveur.avant = { if (it.path!!.endsWith("/catalog/lookup")) MockResponse().setResponseCode(503) else null }
        synchroniser("p1", listOf("t2"))
        serveur.avant = { null }

        // La restauration : t1 est revenue, et la playlist la porte.
        releverLeCatalogue(tete = 2)
        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")

        // Ce qu'on avait vu est oublié : l'absence suivante ne prouve rien à elle seule.
        serveur.playlists["p1"] = listOf("t2")
        synchroniser("p1", listOf("t2"))
        toutesLa("t1", "t2")
        // Deux listes neuves, l'une avec elle et l'autre sans, le prouvent.
        synchroniser("p1", listOf("t1", "t2"), listOf("t2"))
        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `une tete qui recule oublie ce que le journal avait montre`() {
        garderLaPlaylist("t1", "t2")
        releverLeCatalogue(tete = 9)
        serveur.playlists["p1"] = listOf("t2")
        recevoirLeJournal("p1", listOf("t2"))

        releverLeCatalogue(tete = 4)

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2")
    }

    /** Garder fait tout relire ; les têtes, elles, doivent rester pour montrer la restauration. */
    @Test
    fun `une sauvegarde restauree juste apres un nouveau geste n'efface rien`() {
        garderLaPlaylist("t1", "t2")
        releverLeCatalogue(tete = 9)
        recevoirLeJournal("p1", listOf("t2"))
        serveur.poser("t3")
        garder("t3", sorte = SorteDeGeste.PISTE, cible = "t3")
        attendreGardees("t3")

        // La sauvegarde date d'avant que t1 entre dans la playlist : la relire ne protège pas.
        serveur.playlists["p1"] = listOf("t2")
        releverLeCatalogue(tete = 4)

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        toutesLa("t1", "t2", "t3")
    }

    @Test
    fun `le journal seul n'efface rien, il attend les tetes du catalogue`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")

        releverLeJournal("p1", listOf("t2"))
        toutesLa("t1", "t2")

        releverLeCatalogue()
        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `apres un instantane, l'absence d'un titre ne prouve plus son retrait`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        faire { moteur.noterLInstantane(compte, setOf("p1")) }

        synchroniser("p1", listOf("t2"))

        toutesLa("t1", "t2")
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }

    @Test
    fun `apres un instantane, ce qui s'est ajoute pendant le trou arrive, et se lit une fois tant que rien ne bouge`() {
        garderLaPlaylist("t1", "t2")
        serveur.poser("t3")
        serveur.playlists["p1"] = listOf("t3", "t2")
        faire { moteur.noterLInstantane(compte, setOf("p1")) }
        val avant = serveur.appels.count { it == "playlists/p1" }

        releverLeCatalogue()

        attendreGardees("t1", "t2", "t3")
        // Rien ne dit que t1 a été retirée : elle a pu être purgée pendant le trou.
        assertEquals(listOf("t1", "t3", "t2"), contenu("p1"))
        releverLeCatalogue()
        assertEquals(avant + 1, serveur.appels.count { it == "playlists/p1" })

        // Ce que cette relecture a montré compte comme vu.
        serveur.playlists["p1"] = listOf("t2")
        synchroniser("p1", listOf("t2"))
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }

    // Les réponses qui ne prouvent rien

    @Test
    fun `une relecture en erreur, partielle, tronquee ou qui n'est pas du serveur n'efface rien`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        recevoirLeJournal("p1", listOf("t2"))
        val json = { corps: String -> MockResponse().setHeader("Content-Type", "application/json").setBody(corps) }
        val reponses = listOf(
            MockResponse().setResponseCode(500),
            MockResponse().setResponseCode(429),
            MockResponse().setResponseCode(404),
            json(""),
            json("{}"),
            json("""{"tracks":[]}"""),
            json("""{"tracks":[{"id":"t1"""),
            MockResponse().setHeader("Content-Type", "text/html").setBody("<html>Portail</html>"),
        )

        for (reponse in reponses) {
            serveur.avant = { if (it.path!!.endsWith("/catalog/lookup")) reponse.clone() else null }
            releverLeCatalogue(tete = 2)
            toutesLa("t1", "t2")
            assertEquals(listOf("t1", "t2"), contenu("p1"))
            assertTrue("Une panne ne dit rien de ce que le serveur a", pistes().none { it.introuvable })
        }

        // Aucune n'a fait croire la playlist suivie : la bonne réponse suffit ensuite.
        serveur.avant = { null }
        releverLeCatalogue(tete = 2)
        assertEquals(listOf("t2"), contenu("p1"))
    }

    @Test
    fun `une reponse entiere et vide laisse tout, et le dit`() {
        garderLaPlaylist("t1", "t2")
        serveur.avant = {
            if (!it.path!!.endsWith("/catalog/lookup")) {
                null
            } else {
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"tracks":[],"albums":[],"artists":[]}""")
            }
        }

        releverLeCatalogue(tete = 2)

        toutesLa("t1", "t2")
        assertTrue(pistes().all { it.introuvable })
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }

    @Test
    fun `une playlist qui ne se relit pas n'efface rien`() {
        garderLaPlaylist("t1", "t2")
        for (code in listOf(500, 404)) {
            serveur.avant = { if ("/playlists/" in it.path!!) MockResponse().setResponseCode(code) else null }
            synchroniser("p1", listOf("t1", "t2"), listOf("t2"))
            toutesLa("t1", "t2")
        }
    }

    @Test
    fun `un compte change entre la reponse et l'ecriture n'efface rien`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        serveur.avant = {
            if ("/playlists/" in it.path!!) changerDeCompteSurCeFil("bob")
            null
        }

        synchroniser("p1", listOf("t2"))

        toutesLa("t1", "t2")
        assertEquals(listOf("t1", "t2"), contenu("p1"))
    }

    @Test
    fun `un geste refait pendant la lecture n'est pas juge sur l'ancien`() {
        garderLaPlaylist("t1", "t2")
        serveur.playlists["p1"] = listOf("t2")
        serveur.avant = {
            if ("/playlists/" in it.path!!) {
                runBlocking {
                    val geste = Geste(SorteDeGeste.PLAYLIST, "p1", titre = "Album")
                    moteur.retirer(compte, SorteDeGeste.PLAYLIST, "p1")
                    moteur.garder(compte, geste, listOf("t1", "t2"))
                }
            }
            null
        }

        synchroniser("p1", listOf("t2"))

        assertEquals(listOf("t1", "t2"), contenu("p1"))
        attendreGardees("t1", "t2")
    }

    // Un album (HO4, HO5)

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

    // Un processus tué au milieu

    @Test
    fun `un retrait tue avant l'effacement des octets se finit au demarrage`() {
        garderLaPlaylist("t1", "t2")
        // Le lecteur la tient encore : la base l'a oubliée, ses octets sont là, et le processus meurt.
        val jouee = piste("t1").cle!!
        moteur.tenir(setOf(jouee))
        serveur.playlists["p1"] = listOf("t2")
        synchroniser("p1", listOf("t2"))
        assertTrue(jouee in moteur.cache!!.keys)

        redemarrer()

        assertEquals(setOf(piste("t2").cle), moteur.cache!!.keys)
        assertEquals(listOf("t2"), contenu("p1"))
    }

    // Une piste qui revient (HO31)

    @Test
    fun `une piste en echec faute d'exister repart quand le serveur la rend`() {
        demarrer()
        garder("t1", sorte = SorteDeGeste.PISTE, cible = "t1")
        // Aucun réveil après le dernier échec : lui seul la laisserait repartir.
        repeat(RaisonDEchec.ESSAIS_AU_PLUS) { deja ->
            if (deja > 0) faire { moteur.reveillerEtAttendre() }
            attendre("l'essai ${deja + 1}") { pistes().single().essais == deja + 1 }
        }
        assertEquals(EtatDePiste.ECHEC, pistes().single().etatLu)
        serveur.poser("t1")

        releverLeCatalogue(tete = 1)

        attendreGardees("t1")
        assertEquals(false to null, piste("t1").let { it.introuvable to it.cause })
    }

    @Test
    fun `des milliers de pistes se suivent en quelques requetes`() {
        val ids = List(2_500) { "t$it" }
        ids.forEach { serveur.fichiers[it] = FichierServi(ByteArray(1), "h-$it") }
        droit.regle = { false }
        demarrer()
        garder("t0", sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        serveur.playlists["p1"] = ids

        releverLeJournal("p1", ids)

        assertEquals(ids, contenu("p1"))
        // t0, que le geste portait déjà, n'est pas à redemander.
        assertEquals(List(4) { 500 } + 499, serveur.relectures.map { it.size })
        releverLeCatalogue()
        serveur.playlists["p1"] = emptyList()
        synchroniser("p1", emptyList())
        assertEquals(emptyList<PisteGardeeEntity>(), pistes())
    }
}
