package app.waveflow.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.etatLu
import app.waveflow.horsligne.FichierServi
import app.waveflow.model.StreamRendering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Jouer les copies gardées (HO25, HO26 et HO35 de `docs/hors-ligne.md`). */
@RunWith(RobolectricTestRunner::class)
internal class LectureDesCopiesTest : BancDeLectureHorsLigne() {

    @Test
    fun `une copie se joue, se deplace et s'enchaine sans rien demander au serveur`() {
        listOf("a", "b").forEach { son(it, secondes = 8) }
        assembler()
        garderEtConnaitre("a", "b")
        // HO25 : ni la qualité choisie, ni un serveur joignable, n'y changent rien.
        rendu = StreamRendering("opus", 96)
        val avant = requetes

        jouer(distante("a"), distante("b"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }
        assertTrue(joueSaCopie)
        assertEquals(8_000L, lecteur.duration)
        lecteur.seekTo(5_000L)
        tourner("le saut") { lecteur.playbackState == Player.STATE_READY }
        assertEquals(5_000L, lecteur.currentPosition)
        lecteur.play()
        entendre("b")
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertEquals("aucune requête", avant, requetes)
        assertEquals(listOf("a", "b"), passages)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `une copie se joue serveur eteint`() {
        son("a")
        assembler()
        garderEtConnaitre("a")
        serveur.web.shutdown()

        jouer(distante("a"))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `une copie repetee ou en boucle ne demande rien non plus`() {
        son("a", secondes = 3)
        assembler()
        garderEtConnaitre("a")
        rendu = StreamRendering("opus", 96)
        val avant = requetes
        var reprises = 0
        jouer(distante("a"))
        lecteur.repeatMode = Player.REPEAT_MODE_ONE
        lecteur.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) reprises++
                }
            },
        )

        tourner("deux répétitions") { reprises >= 2 }

        assertEquals(avant, requetes)
        assertEquals(0L, streamOffsetOfRemoteUri(lecteur.currentMediaItem!!.localConfiguration!!.uri))
    }

    @Test
    fun `un meme identifiant sous deux comptes rend a chacun son fichier`() {
        son("a", secondes = 4)
        son("b", secondes = 4)
        assembler()
        garderEtConnaitre("a")
        // « b » passe par le cache de lecture, « a » par sa copie.
        jouer(distante("b"), distante("a"))
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        changerDeCompte("bob")
        son("a", secondes = 7, empreinte = "autre-a")
        son("b", secondes = 7, empreinte = "autre-b")
        jouer(distante("b"), distante("a"), enPause = true)

        listOf("b", "a").forEach { piste ->
            tourner("« $piste » prête") { courante == piste && lecteur.playbackState == Player.STATE_READY }
            assertEquals(piste, 7_000L, lecteur.duration)
            lecteur.seekToNextMediaItem()
        }
        assertFalse(joueSaCopie)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `la copie d'un compte ne s'ouvre pas quand un autre s'est ouvert pendant l'ecoute`() {
        // Plus que ce que le lecteur lit d'avance : « b » n'est pas ouverte.
        listOf("a", "b").forEach { son(it, secondes = 150) }
        assembler()
        garderEtConnaitre("a", "b")
        jouer(distante("a"), distante("b"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }
        assertTrue(joueSaCopie)
        changerDeCompte("bob")
        val avant = requetes

        lecteur.seekTo(1, 0L)
        lecteur.play()
        tourner("le refus") { lecteur.playerError != null }

        assertTrue("${lecteur.playerError?.cause}", lecteur.playerError?.cause is PisteDUnAutreCompte)
        assertEquals("aucun ticket sous l'autre compte", avant, requetes)
    }

    @Test
    fun `une copie a laquelle il manque des octets repasse au serveur et se refait`() {
        son("a", secondes = 60)
        assembler()
        garderEtConnaitre("a")
        assertTrue(fichiersDeMusique().single().delete())
        var pause = true
        droit.regle = { !pause }

        jouer(distante("a"), aMs = 20_000L, enPause = true)
        tourner("le flux") { !joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        assertEquals(20_000L, lecteur.currentPosition)
        assertTrue("la session n'en voit rien", erreurs.isEmpty())
        attendre("la copie à refaire") { piste("a").etatLu == EtatDePiste.EN_ATTENTE }
        assertEquals("COPIE_PERDUE", piste("a").cause)

        pause = false
        droit.changements.tryEmit(Unit)
        attendreGardees("a")
        verifierLaCopie("a", serveur.fichiers.getValue("a").octets)
    }

    @Test
    fun `une copie refaite sert de nouveau quand le reseau tombe pendant la meme ecoute`() {
        son("a", secondes = 200)
        assembler()
        garderEtConnaitre("a")
        assertTrue(fichiersDeMusique().single().delete())

        jouer(distante("a"), enPause = true)
        tourner("le flux") { !joueSaCopie && lecteur.playbackState == Player.STATE_READY }
        attendre("la copie refaite") {
            fichiersDeMusique().sumOf { it.length() } == serveur.fichiers.getValue("a").octets.size.toLong()
        }
        attendreGardees("a")
        attendre("la copie connue du lecteur") { "a" in copies.aPresent().cles }
        couper()
        cacheDeLecture.viderPourLeTest()

        lecteur.seekTo(150_000L)
        tourner("la copie") { joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        assertTrue(annonces.isEmpty())
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `une copie illisible repasse au serveur dans la qualite choisie, a la meme position`() {
        son("a", secondes = 60)
        assembler()
        garderEtConnaitre("a")
        assertTrue(fichiersDeMusique().single().delete())
        rendu = StreamRendering("opus", 96)

        jouer(distante("a", secondes = 60), aMs = 20_000L, enPause = true)
        tourner("le flux") { !joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        val uri = lecteur.currentMediaItem!!.localConfiguration!!.uri
        assertEquals(StreamRendering("opus", 96), renderingOfRemoteUri(uri))
        assertEquals(listOf("format=opus&bitrate=96&offset_ms=20000"), serveur.flux.toList().mapNotNull { it.rendu })
        attendre("l'original redemandé pour refaire la copie") { serveur.flux.toList().count { it.rendu == null } == 2 }
        assertEquals(20_000L, lecteur.currentPosition)
    }

    @Test
    fun `une copie illisible reprend a sa vraie position, meme au-dela de la duree du catalogue`() {
        son("a", secondes = 60)
        assembler()
        garderEtConnaitre("a")
        assertTrue(fichiersDeMusique().single().delete())

        jouer(distante("a", secondes = 10), aMs = 20_000L, enPause = true)
        tourner("le flux") { !joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        assertEquals(20_000L, lecteur.currentPosition)
    }

    @Test
    fun `une copie de la bonne taille mais au contenu abime se refait une fois le fichier du serveur lu`() {
        son("a", secondes = 10)
        assembler()
        garderEtConnaitre("a")
        fichiersDeMusique().single().let { it.writeBytes(ByteArray(it.length().toInt()) { 7 }) }

        jouer(distante("a"))
        entendre("a")

        attendreGardees("a")
        attendre("les octets refaits") {
            runCatching { verifierLaCopie("a", serveur.fichiers.getValue("a").octets) }.isSuccess
        }
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `un fichier que le serveur a lui-meme illisible garde sa copie et son erreur`() {
        // Le reprendre ne ferait que le retélécharger à chaque écoute.
        serveur.fichiers["a"] = FichierServi(ByteArray(50_000) { 7 }, "h-a")
        assembler()
        garderEtConnaitre("a")
        val flux = serveur.flux.size

        jouer(distante("a"))
        tourner("l'erreur") { lecteur.playerError != null }

        assertEquals(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, lecteur.playerError?.errorCode)
        assertEquals(EtatDePiste.GARDEE, piste("a").etatLu)
        assertEquals("lu une fois du serveur, pas retéléchargé", flux + 1, serveur.flux.size)
    }

    @Test
    fun `une copie qui se termine se joue pour la suite, sans toucher a la piste en cours`() {
        listOf("a", "b").forEach { son(it, secondes = 30) }
        assembler()
        jouer(distante("a"), distante("b"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }

        garderEtConnaitre("a", "b")
        tourner("la marque") { copieOfRemoteUri(lecteur.getMediaItemAt(1).localConfiguration!!.uri) != null }

        assertFalse(joueSaCopie)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `une copie retiree pendant qu'elle joue repasse au serveur`() {
        // Plus que ce que le lecteur lit d'avance, pour que le saut rouvre la copie.
        son("a", secondes = 200)
        assembler()
        garderEtConnaitre("a")
        jouer(distante("a"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }
        assertTrue(joueSaCopie)

        retirer()
        attendre("les octets partis") { moteur.cache!!.keys.isEmpty() }
        lecteur.seekTo(150_000L)
        tourner("le flux") { !joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        assertEquals(150_000L, lecteur.currentPosition)
        assertTrue(erreurs.isEmpty())
        assertTrue(pistes().isEmpty())
    }

    @Test
    fun `une piste en flux dont la copie a fini la prend quand le reseau tombe`() {
        son("a", secondes = 200)
        assembler()
        jouer(distante("a"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }
        garderEtConnaitre("a")
        couper()
        cacheDeLecture.viderPourLeTest()

        lecteur.seekTo(150_000L)
        tourner("la copie") { joueSaCopie && lecteur.playbackState == Player.STATE_READY }

        assertEquals(150_000L, lecteur.currentPosition)
        assertTrue(erreurs.isEmpty())
        assertTrue(annonces.isEmpty())
    }

    @Test
    fun `sans session une copie en file se lit encore`() {
        son("a", secondes = 200)
        assembler()
        garderEtConnaitre("a")
        jouer(distante("a"), enPause = true)
        tourner("« a » prête") { lecteur.playbackState == Player.STATE_READY }
        faire { session.disconnect() }
        val avant = requetes

        // Au-delà de ce qui est lu d'avance : la copie se rouvre sans session.
        lecteur.seekTo(150_000L)
        tourner("la suite") { lecteur.playbackState == Player.STATE_READY }

        assertTrue(joueSaCopie)
        assertEquals(150_000L, lecteur.currentPosition)
        assertEquals(avant, requetes)
        assertTrue(erreurs.isEmpty())
        assertNull(session.designee())
    }

    private fun RemoteMediaCache.viderPourLeTest() = faire { clear() }
}
