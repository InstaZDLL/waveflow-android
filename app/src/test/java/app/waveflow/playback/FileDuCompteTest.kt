package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que deviennent la file et les copies quand le compte ou les gestes changent
 * (HO35 et HO36 de `docs/hors-ligne.md`).
 */
@RunWith(RobolectricTestRunner::class)
internal class FileDuCompteTest : BancDeLectureHorsLigne() {

    private val file: List<String>
        get() = (0 until lecteur.mediaItemCount).map { lecteur.getMediaItemAt(it).mediaId.removePrefix(REMOTE_PREFIX) }

    private fun jouerEnPause(vararg items: MediaItem, depuis: Int = 0) {
        jouer(*items, depuis = depuis, enPause = true)
        tourner("la piste prête") { lecteur.playbackState == Player.STATE_READY }
    }

    // La déconnexion

    @Test
    fun `a la deconnexion la piste en cours finit, et les autres du serveur sortent de la file`() {
        listOf("gardee", "encours", "diffusee").forEach { son(it, secondes = 20) }
        assembler()
        garderEtConnaitre("gardee", "encours")
        jouerEnPause(distante("gardee"), distante("encours"), distante("diffusee"), locale(1), depuis = 1)

        faire { session.disconnect() }
        tourner("la file rangée") { lecteur.mediaItemCount == 2 }

        assertEquals(listOf("encours", "local:1"), file)
        assertTrue(joueSaCopie)
        assertEquals(Player.STATE_READY, lecteur.playbackState)
        lecteur.play()
        tourner("la fin de la file") { lecteur.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("encours", "local:1"), passages)
        // La piste du compte fermé est finie : « Précédent » ne la ramène pas.
        assertEquals(listOf("local:1"), file)
        assertTrue(erreurs.isEmpty())
    }

    @Test
    fun `la derniere piste d'un compte ferme quitte la file a sa fin, meme repetee`() {
        for (repetition in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)) {
            son("a")
            if (!estAssemble) {
                assembler()
                garderEtConnaitre("a")
            }
            lecteur.repeatMode = repetition
            jouerEnPause(distante("a"))
            faire { session.disconnect() }
            ecouler()
            assertEquals(listOf("a"), file)

            lecteur.play()
            tourner("la file vide, répétition $repetition") { lecteur.mediaItemCount == 0 }

            faire { session.connect(serveur.adresse, "alice", "secret") }
            attendre("les copies d'alice") { copies.aPresent().cles.isNotEmpty() }
        }
    }

    @Test
    fun `une piste deja finie a la deconnexion sort tout de suite`() {
        son("a")
        assembler()
        garderEtConnaitre("a")
        jouerEnPause(distante("a"))
        lecteur.play()
        tourner("sa fin") { lecteur.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("a"), file)

        faire { session.disconnect() }

        tourner("la file vide") { lecteur.mediaItemCount == 0 }
    }

    @Test
    fun `en aleatoire, tout ce qui n'est pas la piste en cours sort aussi`() {
        val ids = List(30) { "p$it" }
        ids.forEach { son(it, secondes = 20) }
        assembler()
        lecteur.shuffleModeEnabled = true
        jouerEnPause(*ids.map { distante(it) }.toTypedArray(), depuis = 12)

        faire { session.disconnect() }
        tourner("la file rangée") { lecteur.mediaItemCount == 1 }

        assertEquals(listOf("p12"), file)
    }

    @Test
    fun `un autre compte ouvert avant la fin arrete la piste, sans lancer la suivante`() {
        son("a", secondes = 200)
        assembler()
        garderEtConnaitre("a")
        jouerEnPause(distante("a"), locale(1))
        lecteur.play()
        assertTrue(lecteur.playWhenReady)

        changerDeCompte("bob")
        tourner("la file rangée") { "a" !in file }

        assertEquals(listOf("local:1"), file)
        assertFalse(lecteur.playWhenReady)
    }

    @Test
    fun `le meme compte rouvert avant la fin garde sa piste`() {
        son("a", secondes = 20)
        assembler()
        garderEtConnaitre("a")
        jouerEnPause(distante("a"))

        changerDeCompte("alice")
        attendre("les copies d'alice") { copies.aPresent().cles.isNotEmpty() }
        lecteur.play()
        tourner("la fin") { lecteur.playbackState == Player.STATE_ENDED }

        assertEquals(listOf("a"), file)
    }

    @Test
    fun `tant que la session n'est pas relue, la file ne se juge pas`() {
        son("a")
        assembler()
        jouerEnPause(distante("a"), distante("a"))
        val avantRelecture = FileDuCompte(lecteur, compteOuvert = { null })

        avantRelecture.onMediaItemTransition(lecteur.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        assertEquals(2, lecteur.mediaItemCount)

        avantRelecture.sessionChangee()
        assertEquals(1, lecteur.mediaItemCount)
    }

    @Test
    fun `seule dans la file, la piste qui finit ne remplace plus celle du compte ferme`() {
        val piste = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        son(piste, secondes = 20)
        assembler()
        var ouvert: String? = "alice"
        val envois = mutableListOf<String>()
        val envoyeur = CoroutineScope(Dispatchers.Unconfined)
        val suivi = SuiviDeLaFile(lecteur, { ouvert }, { 1 }, "Téléphone de test", envoyeur) { compte, _, _ ->
            envois += compte
            true
        }
        val fileDuCompte = FileDuCompte(lecteur, compteOuvert = { ouvert }, quitterLeCompte = suivi::oublierLeCompte)
        jouerEnPause(distante(piste))
        suivi.onMediaItemTransition(lecteur.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        ecouler()
        assertEquals(listOf("alice"), envois)

        ouvert = null
        fileDuCompte.sessionChangee()
        suivi.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        ecouler()

        assertEquals("elle finit", listOf(piste), file)
        assertEquals(listOf("alice"), envois)
    }

    // L'effacement en deux temps

    @Test
    fun `une copie retiree pendant qu'elle joue se joue jusqu'au bout, puis s'efface`() {
        // Plus que ce que le lecteur lit d'avance, pour que le saut rouvre la copie.
        son("a", secondes = 200)
        son("b")
        assembler()
        garderEtConnaitre("a", "b")
        val cles = pistes().associate { it.pisteId to it.cle!! }
        // « b » n'est ni jouée ni la suivante : elle s'efface tout de suite.
        jouerEnPause(distante("a"), locale(1), distante("b"))

        retirer()
        attendre("les octets de b partis") { cles["b"] !in moteur.cache!!.keys }
        faire { moteur.faireLePoint() }

        assertTrue("disparue des listes", pistes().isEmpty())
        assertTrue("ses octets restent", cles["a"] in moteur.cache!!.keys)
        couper()
        lecteur.seekTo(150_000L)
        tourner("la suite") { lecteur.playbackState == Player.STATE_READY }
        assertTrue(joueSaCopie)
        assertEquals(150_000L, lecteur.currentPosition)

        lecteur.seekTo(1, 0L)
        attendre("les octets quittés") { moteur.cache!!.keys.isEmpty() }
        assertTrue(erreurs.isEmpty())
    }
}
