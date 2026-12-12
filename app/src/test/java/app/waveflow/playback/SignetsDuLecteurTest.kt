package app.waveflow.playback

import app.waveflow.data.remote.EnvoiDesEcoutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** Les signets des pistes longues du serveur (`docs/donnees-personnelles.md`, D29). */
@OptIn(ExperimentalCoroutinesApi::class)
class SignetsDuLecteurTest {

    // --- Les seuils -------------------------------------------------------------

    @Test
    fun `une piste longue reprend a son signet, sauf pres du debut ou de la fin`() {
        val duree = 40 * MINUTE
        assertEquals(12 * MINUTE, ReglesDesSignets.repriseA(duree, positionMs = 0L, signetMs = 12 * MINUTE))
        // Une piste de moins de 10 minutes n'a pas de signet.
        assertNull(ReglesDesSignets.repriseA(9 * MINUTE, positionMs = 0L, signetMs = 4 * MINUTE))
        // Déjà avancée : on ne la ramène pas en arrière.
        assertNull(ReglesDesSignets.repriseA(duree, positionMs = 6_000L, signetMs = 12 * MINUTE))
        // Un signet à moins de 30 s : autant partir du début.
        assertNull(ReglesDesSignets.repriseA(duree, positionMs = 0L, signetMs = 29_000L))
        // À 60 s de la fin : la piste est écoutée.
        assertNull(ReglesDesSignets.repriseA(duree, positionMs = 0L, signetMs = duree - 60_000L))
        assertNull(ReglesDesSignets.repriseA(duree, positionMs = 0L, signetMs = null))
    }

    @Test
    fun `quitter une piste longue pose, efface ou laisse son signet selon la position`() {
        val duree = 40 * MINUTE
        assertEquals(
            ReglesDesSignets.Ecriture.Poser(20 * MINUTE),
            ReglesDesSignets.aLaPosition(duree, 20 * MINUTE),
        )
        assertEquals(ReglesDesSignets.Ecriture.Effacer, ReglesDesSignets.aLaPosition(duree, duree - 30_000L))
        assertEquals(ReglesDesSignets.Ecriture.Rien, ReglesDesSignets.aLaPosition(duree, 10_000L))
        assertEquals(ReglesDesSignets.Ecriture.Rien, ReglesDesSignets.aLaPosition(5 * MINUTE, 3 * MINUTE))
    }

    // --- Le pilote ----------------------------------------------------------------

    @Test
    fun `une piste longue du serveur qui commence saute a son signet et l'annonce`() = runTest {
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = signets(magasin)
        val annonces = mutableListOf<RepriseAuSignet>()
        // Dans la portée du test : advanceUntilIdle ne fait pas tourner backgroundScope.
        val ecoute = launchCollect(signets, annonces)
        val sauts = mutableListOf<Long>()

        signets.pisteCommencee(LECTURE, jouee(positionMs = 0L), toujoursLa = { true }, sauter = { sauts += it })
        advanceUntilIdle()

        assertEquals(listOf(12 * MINUTE), sauts)
        assertEquals(listOf(RepriseAuSignet("remote:$PISTE", PISTE, COMPTE, EPOQUE, 12 * MINUTE, LECTURE)), annonces)
        ecoute.cancel()
    }

    @Test
    fun `la piste quittee pendant la lecture du signet ne saute pas`() = runTest {
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = signets(magasin)
        val annonces = mutableListOf<RepriseAuSignet>()
        // Dans la portée du test : advanceUntilIdle ne fait pas tourner backgroundScope.
        val ecoute = launchCollect(signets, annonces)
        val sauts = mutableListOf<Long>()

        signets.pisteCommencee(LECTURE, jouee(positionMs = 0L), toujoursLa = { false }, sauter = { sauts += it })
        advanceUntilIdle()

        assertTrue(sauts.isEmpty())
        assertTrue(annonces.isEmpty())
        ecoute.cancel()
    }

    @Test
    fun `des donnees effacees pendant la lecture du signet empechent le saut`() = runTest {
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        // L'effacement (D8 bis) passe entre la lecture du signet et le saut.
        magasin.apresLecture = { magasin.epoqueCourante++ }
        val signets = signets(magasin)
        val annonces = mutableListOf<RepriseAuSignet>()
        val ecoute = launchCollect(signets, annonces)
        val sauts = mutableListOf<Long>()

        signets.pisteCommencee(LECTURE, jouee(positionMs = 0L), toujoursLa = { true }, sauter = { sauts += it })
        advanceUntilIdle()

        assertTrue(sauts.isEmpty())
        assertTrue(annonces.isEmpty())
        ecoute.cancel()
    }

    @Test
    fun `une piste de l'appareil, ou jouee sans session, n'a pas de signet`() = runTest {
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = signets(magasin)

        signets.pisteCommencee(LECTURE, jouee(mediaId = "content://media/12"), toujoursLa = { true }, sauter = {})
        signets.pisteCommencee(LECTURE, jouee(compte = EnvoiDesEcoutes.SANS_COMPTE), toujoursLa = { true }, sauter = {})
        signets.pisteLaissee(jouee(compte = EnvoiDesEcoutes.SANS_COMPTE, positionMs = 20 * MINUTE))
        advanceUntilIdle()

        assertEquals(0, magasin.lectures)
        assertTrue(magasin.ecritures.isEmpty())
    }

    @Test
    fun `une radio n'a jamais de signet, meme longue et sous un compte`() = runTest {
        // Le même identifiant qu'une piste qui a un signet : seul le mediaId les sépare
        // (D9 de `docs/radios.md`).
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = signets(magasin)
        val sauts = mutableListOf<Long>()

        signets.pisteCommencee(LECTURE, jouee(mediaId = "radio:$PISTE"), toujoursLa = {
            true
        }, sauter = { sauts += it })
        signets.pisteLaissee(jouee(mediaId = "radio:$PISTE", positionMs = 20 * MINUTE))
        signets.pisteFinie(jouee(mediaId = "radio:$PISTE", positionMs = 40 * MINUTE))
        advanceUntilIdle()

        assertTrue(sauts.isEmpty())
        assertEquals(0, magasin.lectures)
        assertTrue(magasin.ecritures.isEmpty())
    }

    @Test
    fun `quitter, finir ou repartir du debut ecrivent sous le compte de la piste`() = runTest {
        val magasin = FauxMagasin()
        val signets = signets(magasin)

        signets.pisteLaissee(jouee(positionMs = 20 * MINUTE))
        signets.pisteLaissee(jouee(positionMs = 40 * MINUTE - 30_000L))
        signets.pisteFinie(jouee(positionMs = 0L))
        signets.depuisLeDebut(RepriseAuSignet("remote:$PISTE", PISTE, AUTRE_COMPTE, 7, 12 * MINUTE, LECTURE))
        advanceUntilIdle()

        // Chacune avec l'époque lue quand la piste a commencé (D8 bis).
        assertEquals(
            listOf(
                "poser $COMPTE#$EPOQUE $PISTE ${20 * MINUTE}",
                "effacer $COMPTE#$EPOQUE $PISTE",
                "effacer $COMPTE#$EPOQUE $PISTE",
                "effacer $AUTRE_COMPTE#7 $PISTE",
            ),
            magasin.ecritures,
        )
    }

    @Test
    fun `depuis le debut rend le refus de la base, pour que l'ecran le dise`() = runTest {
        val signets = signets(FauxMagasin(refuser = true))

        val efface = signets.depuisLeDebut(
            RepriseAuSignet("remote:$PISTE", PISTE, COMPTE, EPOQUE, 12 * MINUTE, LECTURE),
        )

        assertFalse(efface.await())
    }

    @Test
    fun `les ecritures partent dans l'ordre du lecteur, meme si la base tarde sur la premiere`() = runTest {
        val porte = CompletableDeferred<Unit>()
        // La pause à 2:00 traîne en base ; l'arrêt à 4:00 vient après elle.
        val magasin = FauxMagasin(avantDePoser = { if (it == 2 * MINUTE) porte.await() })
        val signets = signets(magasin)

        signets.pisteLaissee(jouee(positionMs = 2 * MINUTE))
        signets.pisteLaissee(jouee(positionMs = 4 * MINUTE))
        advanceUntilIdle()
        porte.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf("poser $COMPTE#$EPOQUE $PISTE ${2 * MINUTE}", "poser $COMPTE#$EPOQUE $PISTE ${4 * MINUTE}"),
            magasin.ecritures,
        )
    }

    @Test
    fun `une piste finie puis reprise aussitot ne relit pas le signet qu'on efface`() = runTest {
        val porte = CompletableDeferred<Unit>()
        // L'effacement de la fin traîne en base ; la répétition commence.
        val magasin = FauxMagasin(mapOf((COMPTE to PISTE) to 4 * MINUTE), avantDEffacer = { porte.await() })
        val signets = signets(magasin)
        val sauts = mutableListOf<Long>()

        signets.pisteFinie(jouee(positionMs = 40 * MINUTE))
        signets.pisteCommencee(LECTURE, jouee(positionMs = 0L), toujoursLa = { true }, sauter = { sauts += it })
        advanceUntilIdle()
        porte.complete(Unit)
        advanceUntilIdle()

        assertTrue(sauts.isEmpty())
    }

    // --- Les épisodes de podcast (docs/podcasts.md, P8 et P9) --------------------

    @Test
    fun `un episode reprend et s'ecrit par le magasin des episodes, pas par celui des pistes`() = runTest {
        val pistes = FauxMagasin(mapOf((COMPTE to PISTE) to 20 * MINUTE))
        val episodes = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = SignetsDuLecteur(
            pistes,
            portee = this,
            filDuLecteur = EmptyCoroutineContext,
            magasinDesEpisodes = episodes,
        )
        val sauts = mutableListOf<Long>()
        val episode = jouee(mediaId = "episode:$PISTE")

        signets.pisteCommencee(LECTURE, episode, toujoursLa = { true }, sauter = { sauts += it })
        signets.pisteLaissee(episode.copy(positionMs = 15 * MINUTE))
        signets.pisteFinie(episode.copy(positionMs = 40 * MINUTE))
        advanceUntilIdle()

        assertEquals("la position de l'épisode, pas celle de la piste", listOf(12 * MINUTE), sauts)
        assertEquals(
            listOf("poser $COMPTE#$EPOQUE $PISTE ${15 * MINUTE}", "effacer $COMPTE#$EPOQUE $PISTE"),
            episodes.ecritures,
        )
        assertEquals(0, pistes.lectures)
        assertTrue(pistes.ecritures.isEmpty())
    }

    @Test
    fun `sans magasin des episodes, un episode n'a pas de signet`() = runTest {
        val pistes = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = signets(pistes)
        val sauts = mutableListOf<Long>()
        val episode = jouee(mediaId = "episode:$PISTE")

        signets.pisteCommencee(LECTURE, episode, toujoursLa = { true }, sauter = { sauts += it })
        signets.pisteLaissee(episode.copy(positionMs = 15 * MINUTE))
        advanceUntilIdle()

        assertTrue(sauts.isEmpty())
        assertEquals(0, pistes.lectures)
        assertTrue(pistes.ecritures.isEmpty())
    }

    @Test
    fun `depuis le debut efface la position de l'episode dans son magasin`() = runTest {
        val pistes = FauxMagasin()
        val episodes = FauxMagasin(mapOf((COMPTE to PISTE) to 12 * MINUTE))
        val signets = SignetsDuLecteur(
            pistes,
            portee = this,
            filDuLecteur = EmptyCoroutineContext,
            magasinDesEpisodes = episodes,
        )

        val efface = signets.depuisLeDebut(
            RepriseAuSignet("episode:$PISTE", PISTE, COMPTE, EPOQUE, 12 * MINUTE, LECTURE),
        )
        advanceUntilIdle()

        assertTrue(efface.await())
        assertEquals(listOf("effacer $COMPTE#$EPOQUE $PISTE"), episodes.ecritures)
        assertTrue(pistes.ecritures.isEmpty())
    }

    private fun TestScope.signets(magasin: MagasinDeSignets) =
        SignetsDuLecteur(magasin, portee = this, filDuLecteur = EmptyCoroutineContext)

    private fun CoroutineScope.launchCollect(
        signets: SignetsDuLecteur,
        annonces: MutableList<RepriseAuSignet>,
    ) = launch(start = CoroutineStart.UNDISPATCHED) {
        signets.reprises.collect { annonces += it }
    }

    private fun jouee(
        mediaId: String = "remote:$PISTE",
        compte: String = COMPTE,
        positionMs: Long = 0L,
    ) = PisteJouee(mediaId = mediaId, compte = compte, epoque = EPOQUE, dureeMs = 40 * MINUTE, positionMs = positionMs)

    /** Un magasin en mémoire, qui note ce qu'on lui demande. */
    private class FauxMagasin(
        signets: Map<Pair<String, String>, Long> = emptyMap(),
        private val avantDePoser: suspend (Long) -> Unit = {},
        private val avantDEffacer: suspend () -> Unit = {},
        /** La base refuse toute écriture, comme `FileDesEcritures.mettreEnFile`. */
        private val refuser: Boolean = false,
    ) : MagasinDeSignets {
        private val signets = signets.toMutableMap()
        var lectures = 0
        val ecritures = mutableListOf<String>()
        var epoqueCourante = EPOQUE

        /** Ce qui se passe juste après la lecture d'un signet. */
        var apresLecture: () -> Unit = {}

        override fun epoque(compte: String): Int = epoqueCourante

        override suspend fun signet(compte: String, trackId: String): Long? {
            lectures++
            return signets[compte to trackId].also { apresLecture() }
        }

        override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long): Boolean {
            avantDePoser(positionMs)
            if (refuser) return false
            signets[compte to trackId] = positionMs
            ecritures += "poser $compte#$epoque $trackId $positionMs"
            return true
        }

        override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String): Boolean {
            avantDEffacer()
            if (refuser) return false
            signets.remove(compte to trackId)
            ecritures += "effacer $compte#$epoque $trackId"
            return true
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val PISTE = "0b6f3c8e-1d2a-4c5b-9e7f-0a1b2c3d4e5f"
        const val COMPTE = "https://musique.example|admin"
        const val AUTRE_COMPTE = "https://musique.example|bruno"
        const val EPOQUE = 2
        const val LECTURE = 7L
    }
}
