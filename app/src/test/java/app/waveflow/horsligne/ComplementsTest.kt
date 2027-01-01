package app.waveflow.horsligne

import android.graphics.Bitmap
import androidx.core.net.toUri
import app.waveflow.data.local.ComplementEntity
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.ArtworkUrls
import app.waveflow.data.remote.ServerHttp
import app.waveflow.imageLoaderOf
import app.waveflow.model.Lyrics
import app.waveflow.model.SyncedLine
import app.waveflow.playback.CoilBitmapLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Les pochettes et les paroles gardées avec les pistes (HO27 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class ComplementsTest : BancHorsLigne() {

    @Test
    fun `une piste gardee garde sa pochette et ses paroles, chacune demandee une fois`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        serveur.pochettes["image"] = IMAGE
        serveur.paroles["t1"] = PAROLES
        demarrer()

        garder("t1", "t2")
        attendreGardees("t1", "t2")
        attendre("tout demandé") { complements().size == 3 }

        assertArrayEquals(IMAGE, moteur.pochette(compte, "image")!!.readBytes())
        assertEquals(
            Lyrics.Synced(listOf(SyncedLine(1_000L, "un"), SyncedLine(2_000L, "deux"))),
            paroles("t1")!!.paroles,
        )
        assertEquals("le serveur n'en a pas, et on le sait", ParolesGardees(null), paroles("t2"))
        // Triées : la première piste gardée est servie la première.
        assertEquals(listOf("paroles t1", "paroles t2", "pochette image"), serveur.complements.toList().sorted())

        redemarrer()
        moteur.reveiller()
        laisserPasser()
        assertArrayEquals(IMAGE, moteur.pochette(compte, "image")!!.readBytes())
        assertEquals("rien ne se redemande", 3, serveur.complements.size)
    }

    @Test
    fun `une piste est gardee sans attendre sa pochette`() {
        serveur.poser("t1")
        val porte = CountDownLatch(1)
        serveur.avant = { requete ->
            if ("/artwork/" in requete.path!!) porte.await(10, TimeUnit.SECONDS)
            null
        }
        demarrer()

        garder("t1")
        attendre("la pochette demandée") { serveur.complements.isNotEmpty() }

        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
        porte.countDown()
    }

    @Test
    fun `sans le droit de partir, rien ne se demande`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        // Le droit se perd à l'instant où la piste est gardée.
        droit.regle = { it.etatLu != EtatDePiste.GARDEE }
        garder("t1")
        attendreGardees("t1")
        val traites = faire { moteur.garder(compte, Geste(SorteDeGeste.PISTE, "t1"), listOf("t1")) }
        assertEquals(SuiteDuGeste.FAIT, traites)
        assertTrue(serveur.complements.isEmpty())

        droit.regle = { true }
        droit.changements.tryEmit(Unit)

        attendre("la pochette") { moteur.pochette(compte, "image") != null }
        attendre("les paroles") { serveur.complements.contains("paroles t1") }
    }

    @Test
    fun `un serveur en erreur est essaye quatre fois, une par reveil, puis la piste s'en passe`() {
        serveur.poser("t1")
        serveur.avant = { requete ->
            if ("/artwork/" in requete.path!!) MockResponse().setResponseCode(500) else null
        }
        demarrer()
        garder("t1")
        attendreGardees("t1")

        for (essai in 1..RaisonDEchec.ESSAIS_AU_PLUS) {
            attendre("l'essai $essai noté") { complement("POCHETTE")?.essais == essai }
            assertEquals(essai, serveur.complements.toList().count { it.startsWith("pochette") })
            moteur.reveiller()
        }
        attendre("les paroles, que rien n'a retenues") { complement("PAROLES") != null }
        serveur.poser("t2")
        garder("t2", cible = "a2")
        attendreGardees("t2")
        attendre("la suite") { complements().any { it.cible == "t2" } }

        assertEquals("ABANDONNE", complement("POCHETTE")!!.etat)
        assertEquals(4, serveur.complements.toList().count { it.startsWith("pochette") })
        assertEquals(EtatDePiste.GARDEE, piste("t1").etatLu)
    }

    @Test
    fun `une panne du reseau attend le reveil, ne se compte pas et n'arrete pas la musique`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        serveur.pochettes["image"] = IMAGE
        var coupe = true
        serveur.avant = { requete ->
            if (coupe && "/artwork/" in requete.path!!) {
                // Au milieu de la réponse : OkHttp ne rejoue pas la demande de lui-même.
                MockResponse().setHeader("Content-Type", "image/jpeg").setBody("x".repeat(10_000))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                null
            }
        }
        demarrer()
        garder("t1")
        attendreGardees("t1")
        attendre("la panne") { serveur.complements.isNotEmpty() }
        garder("t2", cible = "a2")
        attendreGardees("t2")
        assertNull(complement("POCHETTE"))
        assertEquals("rien avant le réveil", 1, serveur.complements.toList().count { it.startsWith("pochette") })

        coupe = false
        moteur.reveiller()

        attendre("la pochette") { moteur.pochette(compte, "image") != null }
    }

    @Test
    fun `une page qui n'est pas une image ne se garde pas`() {
        serveur.poser("t1")
        serveur.avant = { requete ->
            if ("/artwork/" in requete.path!!) {
                MockResponse().setHeader("Content-Type", "text/html").setBody("<html>Connectez-vous</html>")
            } else {
                null
            }
        }
        demarrer()
        garder("t1")

        attendre("le refus noté") { complement("POCHETTE")?.etat == "A_REPRENDRE" }

        assertNull(moteur.pochette(compte, "image"))
    }

    @Test
    fun `une image vide ou indechiffrable ne se garde pas, puis la vraie la remplace`() {
        // Robolectric prend sinon n'importe quels octets pour une image.
        ShadowBitmapFactory.setAllowInvalidImageData(false)
        for (corps in listOf(ByteArray(0), ByteArray(2_000) { it.toByte() })) {
            serveur.pochetteDeLAlbum = "image-${corps.size}"
            serveur.pochettes[serveur.pochetteDeLAlbum] = corps
        }
        serveur.poser("t1")
        demarrer()
        garder("t1")
        attendre("le refus noté") { complement("POCHETTE")?.etat == "A_REPRENDRE" }
        serveur.pochetteDeLAlbum = "image-0"
        serveur.poser("t2")
        garder("t2", cible = "a2")
        attendre("les deux refus") { complements().count { it.etat == "A_REPRENDRE" } == 2 }
        assertTrue(imagesSurLeDisque().isEmpty())

        serveur.pochettes["image-0"] = IMAGE
        moteur.reveiller()

        attendre("la vraie") { moteur.pochette(compte, "image-0") != null }
        assertArrayEquals(IMAGE, moteur.pochette(compte, "image-0")!!.readBytes())
    }

    @Test
    fun `le dernier retrait emporte la pochette et les paroles, pas avant`() {
        listOf("t1", "t2").forEach { serveur.poser(it) }
        serveur.pochettes["image"] = IMAGE
        serveur.paroles["t1"] = PAROLES
        demarrer()
        garder("t1", cible = "a1")
        garder("t2", cible = "a2")
        attendreGardees("t1", "t2")
        attendre("tout gardé") { complements().size == 3 }

        retirer(cible = "a1")
        assertNull(paroles("t1"))
        assertTrue("« t2 » la montre encore", moteur.pochette(compte, "image") != null)

        retirer(cible = "a2")
        assertNull(moteur.pochette(compte, "image"))
        assertTrue(complements().isEmpty())
        assertTrue(imagesSurLeDisque().isEmpty())
    }

    @Test
    fun `une piste retiree pendant que sa pochette arrive n'en laisse rien`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        val porte = CountDownLatch(1)
        serveur.avant = { requete ->
            if ("/artwork/" in requete.path!!) porte.await(10, TimeUnit.SECONDS)
            null
        }
        demarrer()
        garder("t1")
        attendre("la pochette demandée") { serveur.complements.isNotEmpty() }
        retirer()
        porte.countDown()

        // La demande suivante ne part qu'une fois la réponse rangée ou refusée.
        // Sous une autre pochette : « t2 » garderait sinon celle qui arrive.
        serveur.poser("t2")
        serveur.pochetteDeLAlbum = "autre"
        serveur.avant = { null }
        garder("t2", cible = "a2")
        attendre("la suite") { complements().any { it.cible == "t2" } }

        assertTrue(imagesSurLeDisque().isEmpty())
    }

    @Test
    fun `la musique s'efface meme quand le menage des pochettes echoue`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        garder("t1")
        attendre("tout gardé") { complements().size == 2 }
        sur(baseDesFiches) {
            execSQL("CREATE TRIGGER pleine BEFORE DELETE ON complements BEGIN SELECT RAISE(ABORT, 'plein'); END")
        }

        assertEquals(SuiteDuGeste.FAIT, retirer())

        attendre("la musique effacée") { fichiersDeMusique().isEmpty() }
        sur(baseDesFiches) { execSQL("DROP TRIGGER pleine") }
        redemarrer()
        attendre("le reste, au démarrage") { complements().isEmpty() && imagesSurLeDisque().isEmpty() }
    }

    @Test
    fun `la musique s'ouvre meme quand le controle des pochettes echoue`() {
        val octets = serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        garder("t1")
        attendre("tout gardé") { complements().size == 2 }

        redemarrer {
            assertTrue(imagesSurLeDisque().single().delete())
            sur(baseDesFiches) {
                execSQL("CREATE TRIGGER pleine BEFORE DELETE ON complements BEGIN SELECT RAISE(ABORT, 'plein'); END")
            }
        }

        assertNull(moteur.pochette(compte, "image"))
        verifierLaCopie("t1", octets)
    }

    @Test
    fun `deux comptes gardent chacun leur pochette, et un effacement n'en emporte qu'une`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        garder("t1")
        attendre("celle d'alice") { complements().size == 2 }
        assertNull("bob ne la voit pas", moteur.pochette(autreCompte, "image"))
        changerDeCompte("bob")
        garder("t1", compte = autreCompte)
        attendre("celle de bob") { complements().size == 4 }

        faire { moteur.effacerLeCompte(compte) }

        assertNull(moteur.pochette(compte, "image"))
        assertTrue(moteur.pochette(autreCompte, "image") != null)
    }

    @Test
    fun `au demarrage, une pochette perdue se redemande et une pochette sans ligne se reprend`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        garder("t1")
        attendre("tout gardé") { complements().size == 2 }

        redemarrer { assertTrue(imagesSurLeDisque().single().delete()) }
        attendre("la pochette revenue") { moteur.pochette(compte, "image") != null }
        assertEquals(2, serveur.complements.toList().count { it.startsWith("pochette") })

        redemarrer {
            sur(baseDesFiches) { execSQL("DELETE FROM complements WHERE sorte = 'POCHETTE'") }
            File(imagesSurLeDisque().single().parentFile, "reste.tmp").writeText("x")
        }
        assertEquals("GARDE", complement("POCHETTE")?.etat)
        assertEquals("le brouillon est parti", 1, imagesSurLeDisque().size)
        assertEquals(2, serveur.complements.toList().count { it.startsWith("pochette") })
    }

    @Test
    fun `serveur eteint, l'ecran et la notification montrent la pochette gardee`() {
        serveur.poser("t1")
        serveur.pochettes["image"] = IMAGE
        demarrer()
        garder("t1")
        attendre("la pochette et les paroles") { complement("POCHETTE") != null && complement("PAROLES") != null }
        val urls = ArtworkUrls(serveur.adresse, ServerHttp())
        val portee = CoroutineScope(Dispatchers.Default)
        val chargeur = CoilBitmapLoader(
            context,
            imageLoaderOf(context, { adresse -> urls.empreinteDe(adresse)?.let { moteur.pochette(compte, it) } }) {
                OkHttpClient()
            },
            portee,
        )
        val demandes = serveur.web.requestCount
        serveur.web.shutdown()

        val gardee = chargeur.loadBitmap(urls.forHash("image")!!)
        attendre("l'image") { gardee.isDone }
        assertEquals(COTE, gardee.get().width)

        val autre = chargeur.loadBitmap(urls.forHash("inconnue")!!)
        attendre("la panne") { autre.isDone }
        assertTrue("les autres passent par le réseau", runCatching { autre.get() }.isFailure)
        assertEquals(demandes, serveur.web.requestCount)
        portee.cancel()
    }

    @Test
    fun `une adresse d'un autre serveur, ou d'une entite, ne designe pas une empreinte`() {
        val urls = ArtworkUrls("https://musique.test/base", ServerHttp())

        assertEquals("abc", urls.empreinteDe(urls.forHash("abc")!!))
        assertNull(urls.empreinteDe("https://autre.test/base/api/v2/artwork/abc".toUri()))
        assertNull(urls.empreinteDe("https://musique.test/base/api/v2/albums/abc".toUri()))
    }

    private fun paroles(piste: String): ParolesGardees? = faire { moteur.paroles(compte, piste) }

    private fun complement(sorte: String): ComplementEntity? =
        complements().firstOrNull { it.compte == compte && it.sorte == sorte }

    private fun imagesSurLeDisque(): List<File> =
        File(context.noBackupFilesDir, "hors-ligne-pochettes").walkTopDown().filter { it.isFile }.toList()

    private companion object {
        const val COTE = 7
        val IMAGE: ByteArray = ByteArrayOutputStream().also {
            Bitmap.createBitmap(COTE, COTE, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        const val PAROLES = """{"structuredLyrics":[{"synced":true,"line":[
            {"start":1000,"value":"un"},{"start":2000,"value":"deux"}]}]}"""
    }
}
