package app.waveflow.data.remote

import app.waveflow.data.local.EcritureEnAttenteEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La position d'un épisode de podcast (`docs/podcasts.md`, P8 à P10) : où elle
 * s'écrit, et dans quel ordre elle se relit.
 *
 * La file est un faux qui se comporte comme celle du lot 18 : une écriture
 * remplace celle de la même cible jamais essayée (D17), une écriture remise
 * reste jusqu'à la relève, et une époque périmée refuse l'écriture (D8 bis).
 */
class SignetsDesEpisodesTest {

    private val file = FauxFile()
    private val positions = PositionsDesEpisodes(epoqueDe = { file.epoque })
    private val signets = SignetsDesEpisodes(
        positions = positions,
        epoqueDe = { file.epoque },
        mettreEnFile = file::mettre,
        ecrituresDe = file::ecritures,
    )

    @Test
    fun `une ecriture acceptee avant un effacement ne remplace pas ce qui a ete lu depuis`() {
        file.epoque = 1
        positions.lues(COMPTE, mapOf(EPISODE to 60_000L), positions.marque(COMPTE))

        // Acceptée par la file sous l'époque d'avant l'effacement.
        positions.ecrite(COMPTE, EPISODE, 90_000L, epoque = 0)

        assertEquals(PositionConnue(60_000L), positions.connue(COMPTE, EPISODE))
    }

    @Test
    fun `une position s'ecrit sous la cible des episodes, par la route des signets`() = runTest {
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))

        val ecrite = file.lignes.single()
        assertEquals("podcast-bookmark:$EPISODE", ecrite.cible)
        assertEquals("PUT", ecrite.methode)
        assertEquals("api/v2/bookmarks/$EPISODE", ecrite.chemin)
        assertEquals("""{"position_ms":754000}""", ecrite.corps)
    }

    @Test
    fun `l'effacement passe aussi par la file`() = runTest {
        assertTrue(signets.effacerSignet(COMPTE, 0, EPISODE))

        val ecrite = file.lignes.single()
        assertEquals("DELETE", ecrite.methode)
        assertEquals("podcast-bookmark:$EPISODE", ecrite.cible)
    }

    @Test
    fun `une ecriture pas encore remise l'emporte sur ce que le serveur a rendu`() = runTest {
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis = positions.marque(COMPTE))
        file.lignes += ligne(EPISODE, 300_000L, remise = false)

        assertEquals(300_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `un effacement pas encore remis ne laisse aucune position`() = runTest {
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis = positions.marque(COMPTE))
        file.lignes += ligne(EPISODE, positionMs = null, remise = false)

        assertNull(signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `la memoire l'emporte sur une ecriture deja remise`() = runTest {
        // Remise puis relue : le serveur a rendu une position plus récente,
        // posée depuis un autre appareil.
        file.lignes += ligne(EPISODE, 300_000L, remise = true)
        positions.lues(COMPTE, mapOf(EPISODE to 500_000L), depuis = positions.marque(COMPTE))

        assertEquals(500_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `sans memoire, la derniere ecriture remise sert encore`() = runTest {
        // L'application relancée : la mémoire est vide, la relève n'a pas
        // encore retiré l'écriture remise.
        file.lignes += ligne(EPISODE, 300_000L, remise = true)

        assertEquals(300_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `sans rien, aucune position`() = runTest {
        assertNull(signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une position effacee par le serveur se lit comme telle`() = runTest {
        file.lignes += ligne(EPISODE, 300_000L, remise = true)
        positions.lues(COMPTE, mapOf(EPISODE to null), depuis = positions.marque(COMPTE))

        assertNull(
            "la mémoire dit « aucune position », la ligne remise ne revient pas",
            signets.signet(COMPTE, EPISODE),
        )
    }

    @Test
    fun `l'ecriture du telephone remplace en memoire ce que le serveur avait rendu`() = runTest {
        // Lue avec la vue, puis écrite et remise : sans l'écho, la mémoire
        // garderait la position d'avant, qui passe devant l'écriture remise.
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis = positions.marque(COMPTE))
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))
        file.remettreTout()

        assertEquals(754_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une lecture partie avant une ecriture ne la remplace pas`() = runTest {
        val depuis = positions.marque(COMPTE)
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))
        file.remettreTout()

        // La réponse porte la position d'avant l'écriture.
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis)

        assertEquals(754_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une ecriture encore en file au depart d'une lecture garde sa position, meme remise ensuite`() = runTest {
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))
        val depuis = positions.marque(COMPTE)
        val enAttente = episodesEnAttente(file.ecritures(COMPTE))

        // Le serveur n'a pas encore reçu l'écriture : sa réponse porte la
        // position d'avant. Remise ensuite, l'écriture passe derrière la
        // mémoire, qui ne doit donc pas avoir pris cette réponse.
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis, enAttente)
        file.remettreTout()

        assertEquals(754_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une lecture partie plus tot, finie apres une plus recente, ne remplace pas ce qu'elle a range`() = runTest {
        // A part quand la position attend encore dans la file.
        file.lignes += ligne(EPISODE, 754_000L, remise = false)
        val departA = positions.marque(COMPTE)
        val attenteA = episodesEnAttente(file.ecritures(COMPTE))
        // Remise, puis un autre appareil avance : B part après, et finit avant A.
        file.remettreTout()
        file.releve()
        val departB = positions.marque(COMPTE)
        positions.lues(COMPTE, mapOf(EPISODE to 900_000L), departB, episodesEnAttente(file.ecritures(COMPTE)))

        positions.lues(COMPTE, mapOf(EPISODE to 754_000L), departA, attenteA)

        assertEquals(900_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `seules les positions d'episode pas encore remises sont en attente`() {
        val enAttente = episodesEnAttente(
            listOf(
                ligne(EPISODE, 1_000L, remise = false),
                ligne(AUTRE_EPISODE, 2_000L, remise = true),
                ligne(EPISODE, 3_000L, remise = false).copy(cible = Ecriture.cibleDuSignet(TROISIEME_EPISODE)),
            ),
        )

        assertEquals(mapOf(EPISODE to 1_000L), enAttente)
    }

    @Test
    fun `apres un redemarrage, une position encore en file survit a sa remise puis a la releve`() = runTest {
        // Écrite avant la mort du processus : la file la tient, la mémoire,
        // neuve, ne sait rien.
        file.lignes += ligne(EPISODE, 754_000L, remise = false)
        val depuis = positions.marque(COMPTE)
        val enAttente = episodesEnAttente(file.ecritures(COMPTE))

        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis, enAttente)
        file.remettreTout()
        file.releve()

        assertEquals(754_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une lecture partie avant un effacement ne range rien`() = runTest {
        val depuis = positions.marque(COMPTE)
        file.effacer()

        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis)

        assertNull(positions.connue(COMPTE, EPISODE))
    }

    @Test
    fun `une ecriture acceptee juste avant un effacement ne revit pas en memoire`() = runTest {
        // L'effacement passe entre l'entrée dans la file et l'écho : la
        // position garde l'époque sous laquelle la file l'a prise.
        val pressee = SignetsDesEpisodes(
            positions = positions,
            epoqueDe = { file.epoque },
            mettreEnFile = { compte, epoque, ecriture ->
                file.mettre(compte, epoque, ecriture).also { file.effacer() }
            },
            ecrituresDe = file::ecritures,
        )

        assertTrue(pressee.poserSignet(COMPTE, 0, EPISODE, 754_000L))

        assertNull(pressee.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une lecture partie apres une ecriture la remplace`() = runTest {
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))
        file.remettreTout()

        positions.lues(COMPTE, mapOf(EPISODE to 900_000L), depuis = positions.marque(COMPTE))

        assertEquals(900_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `une ecriture refusee par la file ne laisse rien en memoire`() = runTest {
        file.epoque = 1

        assertFalse(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))

        assertTrue(file.lignes.isEmpty())
        assertNull(positions.connue(COMPTE, EPISODE))
    }

    @Test
    fun `des donnees effacees emportent les positions en memoire`() = runTest {
        // D8 bis : l'effacement vide la file ; l'écho d'une écriture jamais
        // remise ne doit pas lui survivre.
        assertTrue(signets.poserSignet(COMPTE, 0, EPISODE, 754_000L))
        file.effacer()

        assertNull(signets.signet(COMPTE, EPISODE))

        // Ce que le serveur rend ensuite se garde de nouveau.
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis = positions.marque(COMPTE))
        assertEquals(100_000L, signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `chaque compte a ses positions`() = runTest {
        positions.lues(COMPTE, mapOf(EPISODE to 100_000L), depuis = positions.marque(COMPTE))

        assertNull(signets.signet(AUTRE_COMPTE, EPISODE))
    }

    @Test
    fun `le signet d'une piste de meme identifiant n'est pas celui de l'episode`() = runTest {
        file.lignes += EcritureEnAttenteEntity(
            compte = COMPTE,
            operationId = "op-piste",
            methode = "PUT",
            chemin = "api/v2/bookmarks/$EPISODE",
            corps = """{"position_ms":42000}""",
            cible = Ecriture.cibleDuSignet(EPISODE),
        )

        assertNull(signets.signet(COMPTE, EPISODE))
    }

    @Test
    fun `un identifiant qui n'est pas un UUID ne s'ecrit pas`() = runTest {
        assertFalse(signets.poserSignet(COMPTE, 0, "pas-un-uuid", 754_000L))
        assertTrue(file.lignes.isEmpty())
    }

    private fun ligne(episode: String, positionMs: Long?, remise: Boolean) = EcritureEnAttenteEntity(
        compte = COMPTE,
        operationId = "op-${file.lignes.size}",
        methode = if (positionMs == null) "DELETE" else "PUT",
        chemin = "api/v2/bookmarks/$episode",
        corps = positionMs?.let { """{"position_ms":$it}""" },
        cible = cibleDuSignetDEpisode(episode),
        essayee = remise,
        remise = remise,
    )

    /** La file du lot 18, réduite à ce qu'en voit le magasin. */
    private class FauxFile {
        val lignes = mutableListOf<EcritureEnAttenteEntity>()
        var epoque = 0

        fun mettre(compte: String, epoqueDeLEcriture: Int, ecriture: Ecriture): Boolean {
            if (epoqueDeLEcriture != epoque) return false
            // D17 : une écriture jamais essayée est remplacée ; une essayée reste.
            lignes.removeAll { it.compte == compte && it.cible == ecriture.cible && !it.essayee }
            lignes += EcritureEnAttenteEntity(
                compte = compte,
                operationId = "op-${lignes.size}",
                methode = ecriture.requete.methode.name,
                chemin = ecriture.requete.chemin,
                corps = ecriture.requete.corps,
                cible = ecriture.cible,
            )
            return true
        }

        fun ecritures(compte: String): List<EcritureEnAttenteEntity> = lignes.filter { it.compte == compte }

        /** D8 bis : la file se vide et l'époque avance. */
        fun effacer() {
            lignes.clear()
            epoque++
        }

        fun remettreTout() {
            lignes.replaceAll { it.copy(essayee = true, remise = true) }
        }

        /** La relève retire les écritures remises. */
        fun releve() {
            lignes.removeAll { it.remise }
        }
    }

    private companion object {
        const val COMPTE = "https://musique.test/|ana"
        const val AUTRE_COMPTE = "https://musique.test/|bea"
        const val EPISODE = "7d2c1b9a-3e4f-4a5b-8c6d-1e2f3a4b5c6d"
        const val AUTRE_EPISODE = "8e3d2c0b-4f5a-4b6c-9d7e-2f3a4b5c6d7e"
        const val TROISIEME_EPISODE = "9f4e3d1c-5a6b-4c7d-8e8f-3a4b5c6d7e8f"
    }
}
