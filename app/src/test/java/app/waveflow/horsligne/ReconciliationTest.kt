package app.waveflow.horsligne

import android.database.sqlite.SQLiteDatabase
import androidx.media3.exoplayer.offline.Download
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * Le démarrage, quand les fiches et les fichiers ne disent plus la même chose
 * (HO11 de `docs/hors-ligne.md`).
 */
@RunWith(RobolectricTestRunner::class)
internal class ReconciliationTest : BancHorsLigne() {

    @Test
    fun `apres un redemarrage, ce qui est garde le reste sans rien demander`() {
        val octets = garderEtAttendre("t1", "t2")
        attendre("la pochette et les paroles demandées") { complements().size == 3 }
        val avant = serveur.web.requestCount

        redemarrer()
        laisserPasser()

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
        assertEquals(avant, serveur.web.requestCount)
    }

    @Test
    fun `une piste interrompue par la mort du processus reprend a l'octet atteint`() {
        val octets = tuerEnPleinTransfert("t1")
        val dejaLa = fichiersDeMusique().sumOf { it.length() }
        assertTrue(dejaLa in 1 until octets.size)

        demarrer()
        attendreGardees("t1")

        verifierLaCopie("t1", octets)
        assertEquals(dejaLa, serveur.flux.last().debut)
    }

    @Test
    fun `ce que Media3 voulait reprendre seul attend le droit de partir`() {
        tuerEnPleinTransfert("t1")
        serveur.poser("t2")
        droit.regle = { it.pisteId == "t2" }

        demarrer()
        garder("t2", cible = "a2")
        attendreGardees("t2")
        laisserPasser()

        assertEquals(listOf("t1", "t2"), serveur.flux.map { it.piste })
        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
    }

    @Test
    fun `une copie a refaire se redemande si la base a d'abord refuse de le noter, puis plus jamais`() {
        val octets = serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        val cle = piste("t1").cle!!
        sur(baseDesFiches) {
            execSQL("CREATE TRIGGER pleine BEFORE UPDATE ON pistes_gardees BEGIN SELECT RAISE(ABORT, 'plein'); END")
        }
        faire { moteur.signalerIllisible(cle, contenu = true) }
        assertEquals("rien n'a changé", 1, serveur.flux.size)
        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }

        faire { moteur.signalerIllisible(cle, contenu = true) }

        attendre("la copie redemandée") { serveur.flux.size == 2 }
        attendreGardees("t1")
        verifierLaCopie("t1", octets)

        // Un téléphone qui ne sait pas la relire la retéléchargerait à chaque écoute.
        faire { moteur.signalerIllisible(cle, contenu = true) }
        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
    }

    @Test
    fun `une copie completee entre les deux signalements d'une meme panne n'est pas effacee`() {
        val octets = serveur.poser("t1")
        demarrer()
        garder("t1")
        attendreGardees("t1")
        val cle = piste("t1").cle!!
        assertTrue(fichiersDeMusique().single().delete())
        faire { moteur.signalerIllisible(cle, contenu = false) }
        attendre("la copie redemandée") { serveur.flux.size == 2 }
        attendreGardees("t1")

        // Le serveur se lit enfin : l'accusation vise la copie d'avant.
        faire { moteur.signalerIllisible(cle, contenu = true) }

        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `une base perdue se reconstruit depuis Media3, piste par piste`() {
        val octets = garderEtAttendre("t1", "t2")
        val fiches = pistes().associate { it.pisteId to it.fiche }
        attendre("la pochette et les paroles demandées") { complements().size == 3 }
        val avant = serveur.web.requestCount

        redemarrer { supprimer(baseDesFiches) }
        // Leur absence du serveur était dans la base : elles seules se redemandent.
        attendre("la pochette et les paroles redemandées") { complements().size == 3 }

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
        assertEquals(fiches, pistes().associate { it.pisteId to it.fiche })
        val gestes = (etat() as EtatHorsLigne.Pret).gestes
        assertEquals(setOf(SorteDeGeste.PISTE.name), gestes.map { it.geste.sorte }.toSet())
        assertEquals(setOf("t1", "t2"), gestes.map { it.geste.cibleId }.toSet())
        assertEquals(avant + 3, serveur.web.requestCount)
    }

    @Test
    fun `une base corrompue se reconstruit de meme`() {
        val octets = garderEtAttendre("t1")

        redemarrer {
            supprimer(baseDesFiches)
            baseDesFiches.writeBytes(ByteArray(4096) { 7 })
        }

        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `une reconstruction interrompue n'efface rien, et repart du debut`() {
        val octets = garderEtAttendre("t1", "t2")
        val fichiers = fichiersDeMusique().toSet()

        // La base revient vide, et l'écriture de la seconde piste échoue.
        redemarrer {
            sur(baseDesFiches) {
                execSQL("DELETE FROM gestes")
                execSQL("DELETE FROM pistes_gardees")
                execSQL("DELETE FROM marques")
                execSQL(
                    "CREATE TRIGGER panne BEFORE INSERT ON pistes_gardees WHEN NEW.piste_id = 't2' " +
                        "BEGIN SELECT RAISE(ABORT, 'coupé'); END",
                )
            }
        }
        assertEquals(EtatHorsLigne.Indisponible, etat())
        assertEquals(fichiers, fichiersDeMusique().toSet())

        redemarrer { sur(baseDesFiches) { execSQL("DROP TRIGGER panne") } }

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
    }

    @Test
    fun `un fichier sans fiche s'efface`() {
        val octets = garderEtAttendre("t1", "t2")
        val orpheline = piste("t2").cle!!

        redemarrer {
            sur(baseDesFiches) {
                execSQL("DELETE FROM pistes_gardees WHERE piste_id = 't2'")
                execSQL("DELETE FROM contenus_des_gestes WHERE piste_id = 't2'")
            }
        }

        assertEquals(setOf(piste("t1").cle), moteur.cache!!.keys)
        assertFalse(orpheline in moteur.cache!!.keys)
        verifierLaCopie("t1", octets.getValue("t1"))
        assertEquals(1, compterDansMedia3())
    }

    @Test
    fun `une fiche sans fichier redevient a telecharger, et le dit`() {
        val octets = garderEtAttendre("t1")
        droit.regle = { false }

        redemarrer { fichiersDeMusique().forEach { it.delete() } }

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        assertEquals(RaisonDEchec.COPIE_PERDUE.name, piste("t1").cause)
        assertNull(faire { moteur.copieGardee(compte, "t1") })

        droit.regle = { true }
        droit.changements.tryEmit(Unit)
        attendreGardees("t1")
        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `un fichier tronque n'est plus dit garde, et se refait`() {
        val octets = garderEtAttendre("t1")
        droit.regle = { false }

        redemarrer { fichiersDeMusique().single().let { f -> RandomAccessFile(f, "rw").use { it.setLength(100) } } }

        assertEquals(EtatDePiste.EN_ATTENTE, piste("t1").etatLu)
        droit.regle = { true }
        droit.changements.tryEmit(Unit)
        attendreGardees("t1")
        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `l'index de Media3 perdu, tout redevient a telecharger`() {
        garderEtAttendre("t1", "t2")
        droit.regle = { false }

        redemarrer { supprimer(baseDeMedia3) }

        assertEquals(
            setOf(EtatDePiste.EN_ATTENTE.name to RaisonDEchec.COPIE_PERDUE.name),
            pistes().map { it.etat to it.cause }.toSet(),
        )
    }

    @Test
    fun `un index illisible n'efface rien, et se rouvre plus tard`() {
        val octets = garderEtAttendre("t1")
        val fichiers = fichiersDeMusique().toSet()
        val table = "ExoPlayerCacheIndex"
        var nom = ""

        redemarrer {
            sur(baseDeMedia3) {
                nom = rawQuery("SELECT name FROM sqlite_master WHERE name LIKE '$table%'", null).use {
                    it.moveToFirst()
                    it.getString(0)
                }
                execSQL("ALTER TABLE $nom RENAME TO cachee")
            }
        }
        assertEquals(EtatHorsLigne.Indisponible, etat())
        assertNull(moteur.cache)
        assertEquals(SuiteDuGeste.INDISPONIBLE, garder("t2", cible = "a2"))
        assertEquals(fichiers, fichiersDeMusique().toSet())

        sur(baseDeMedia3) { execSQL("ALTER TABLE cachee RENAME TO $nom") }
        moteur.reveiller()
        attendreGardeesUneFoisPret("t1")
        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `une ligne illisible de Media3 ne coute que la sienne`() {
        val octets = garderEtAttendre("t1", "t2")

        redemarrer {
            // Ni une clé de flux ni une demande : la lire lève autre chose
            // qu'une IOException.
            sur(baseDeMedia3) {
                execSQL("UPDATE ExoPlayerDownloads SET stream_keys = 'x', state = 0 WHERE id LIKE '%:t2:%'")
            }
        }
        serveur.poser("t3")
        garder("t3", cible = "a3")
        attendreGardees("t1", "t2", "t3")

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
    }

    @Test
    fun `une ligne de la base dont l'etat est inconnu se verifie de nouveau`() {
        val octets = garderEtAttendre("t1", "t2")

        redemarrer {
            sur(baseDesFiches) { execSQL("UPDATE pistes_gardees SET etat = 'AUTRE' WHERE piste_id = 't2'") }
        }

        octets.forEach { (id, attendus) -> verifierLaCopie(id, attendus) }
    }

    @Test
    fun `un effacement laisse en route par le processus precedent ne reprend pas sur une piste gardee`() {
        val octets = garderEtAttendre("t1")

        redemarrer { sur(baseDeMedia3) { execSQL("UPDATE ExoPlayerDownloads SET state = 5") } }
        serveur.poser("t2")
        garder("t2", cible = "a2")
        attendreGardees("t2")
        laisserPasser()
        verifierLaCopie("t1", octets.getValue("t1"))

        // Son entrée est juste de nouveau : la base peut se perdre.
        redemarrer { supprimer(baseDesFiches) }
        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `une demande illisible dans l'index se recrit tant que la fiche la connait`() {
        val octets = garderEtAttendre("t1")

        redemarrer { sur(baseDeMedia3) { execSQL("UPDATE ExoPlayerDownloads SET data = X'00'") } }
        // Finie, et non arrêtée : Media3 n'a plus rien à suivre.
        val etat = sur(baseDeMedia3) { lire("SELECT state FROM ExoPlayerDownloads") }
        assertEquals("${Download.STATE_COMPLETED}", etat)
        redemarrer { supprimer(baseDesFiches) }

        verifierLaCopie("t1", octets.getValue("t1"))
    }

    @Test
    fun `une piste entamee dont l'effacement s'est interrompu se retire avec ses octets`() {
        tuerEnPleinTransfert("t1")
        sur(baseDeMedia3) { execSQL("UPDATE ExoPlayerDownloads SET state = ${Download.STATE_RESTARTING}") }
        serveur.poser("t2")
        droit.regle = { it.pisteId == "t2" }
        demarrer()
        // Pour que ce soit Media3 qui efface, et non le magasin.
        garder("t2", cible = "a2")
        attendreGardees("t2")
        assertEquals(2, moteur.cache!!.keys.size)

        retirer()

        attendre("ses octets effacés") { moteur.cache!!.keys == setOf(piste("t2").cle) }
    }

    private fun garderEtAttendre(vararg pistes: String): Map<String, ByteArray> {
        val octets = pistes.associateWith { serveur.poser(it) }
        demarrer()
        garder(*pistes)
        attendreGardees(*pistes)
        return octets
    }

    /** Arrête le moteur pendant que [piste] arrive, comme la mort du processus. */
    private fun tuerEnPleinTransfert(piste: String): ByteArray {
        val octets = serveur.poser(piste, taille = 1_000_000)
        serveur.surLeFlux = { _, reponse ->
            serveur.surLeFlux = { _, suivante -> suivante }
            reponse.throttleBody(50_000, 200, TimeUnit.MILLISECONDS)
        }
        demarrer()
        garder(piste)
        attendre("les premiers octets") { fichiersDeMusique().sumOf { it.length() } > 0 }
        arreter()
        // Le fil du téléchargement ne voit l'arrêt qu'entre deux lectures.
        Thread.sleep(1_000)

        // Ce que le redémarrage doit trouver : une piste dite en cours, que
        // Media3 reprendrait de lui-même.
        assertEquals(EtatDePiste.EN_COURS.name, sur(baseDesFiches) { lire("SELECT etat FROM pistes_gardees") })
        assertEquals("${Download.STATE_QUEUED}", sur(baseDeMedia3) { lire("SELECT state FROM ExoPlayerDownloads") })
        return octets
    }

    private fun attendreGardeesUneFoisPret(id: String) = attendre("$id gardée") {
        (etat() as? EtatHorsLigne.Pret)?.pistes?.any { it.pisteId == id && it.etatLu == EtatDePiste.GARDEE } == true
    }

    private fun compterDansMedia3(): Int =
        sur(baseDeMedia3) { lire("SELECT COUNT(*) FROM ExoPlayerDownloads") }.toInt()

    private fun SQLiteDatabase.lire(requete: String): String = rawQuery(requete, null).use {
        it.moveToFirst()
        it.getString(0)
    }
}
