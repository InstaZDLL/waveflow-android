package app.waveflow.data.remote

import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.LectureDesPlaylists
import app.waveflow.data.local.PisteDePlaylistEntity
import app.waveflow.data.local.PlaylistDuServeurEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Les écritures des playlists du serveur en attente, posées sur la projection
 * (`docs/playlists-du-serveur.md`, PL13), dans l'ordre où elles partiront.
 */
@RunWith(RobolectricTestRunner::class)
class EcrituresDesPlaylistsTest {

    @Test
    fun `les ecritures en attente se posent dans l'ordre, et une garde qui ne tient plus ne retire rien`() {
        val ecritures = listOf(
            Ecriture.renommage(PLAYLIST, "Nuit")!!,
            Ecriture.ajout(PLAYLIST, C)!!,
            // [A, B, A, C] : retirer le second A, à sa place.
            Ecriture.retrait(PLAYLIST, position = 2, trackId = A)!!,
            // [A, B, C] : B n'est plus à la place 2, sa garde ne tient pas.
            Ecriture.retrait(PLAYLIST, position = 2, trackId = B)!!,
            // [A, B, C] : C monte en tête.
            Ecriture.deplacement(PLAYLIST, depuis = 2, vers = 0, trackId = C)!!,
        )

        val vue = superposerLesPlaylists(lecture(ecritures)).single()

        assertEquals("Nuit", vue.nom)
        assertEquals(listOf(C, A, B), vue.pistes.map { it.id })
        // Le titre ajouté s'affiche par sa fiche, rangée au geste.
        assertEquals("Midi", vue.pistes.first().title)
    }

    @Test
    fun `une creation en attente se montre en tete, et une suppression retire la playlist`() {
        val ecritures = listOf(
            Ecriture.creationDePlaylist("Neuve", listOf(C))!!,
            Ecriture.suppression(PLAYLIST)!!,
        )

        val vues = superposerLesPlaylists(lecture(ecritures))

        val neuve = vues.single()
        assertTrue(neuve.enAttente)
        assertEquals("Neuve", neuve.nom)
        assertEquals(listOf(C), neuve.pistes.map { it.id })
        assertEquals(listOf(C), titresEnAttente(ecritures.map(::enAttente)))
    }

    @Test
    fun `la file du lecteur ne part que faite de titres du serveur, et pas au-dela de dix mille`() {
        assertNull(fileDuLecteurPour(listOf("remote:$A", "local:3")))
        assertNull(fileDuLecteurPour(List(TITRES_MAX + 1) { "remote:$A" }))
        val ecriture = fileDuLecteurPour(listOf("remote:$A", "remote:$B"))!!
        assertEquals(CIBLE_DE_LA_FILE, ecriture.cible)
        assertEquals(
            """{"track_ids":["$A","$B"],"current":"$B","position_ms":1500,"client":"Pixel"}""",
            ecriture.requete.corps,
        )
    }

    private fun fileDuLecteurPour(mediaIds: List<String>) =
        app.waveflow.playback.fileDuLecteur(mediaIds, indexCourant = 1, positionMs = 1_500L, client = "Pixel")

    private fun lecture(ecritures: List<Ecriture>) = LectureDesPlaylists(
        playlists = listOf(PlaylistDuServeurEntity(COMPTE, PLAYLIST, "Route", null, publique = false, majLeMs = 1L)),
        pistes = listOf(A, B, A).mapIndexed { rang, id -> PisteDePlaylistEntity(COMPTE, PLAYLIST, rang, id) },
        ecritures = ecritures.map(::enAttente),
        fiches = listOf(A to "Aube", B to "Brume", C to "Midi").map { (id, titre) ->
            FicheEntity(COMPTE, SORTE_PISTE, id, titre = titre)
        },
    )

    private var suivante = 0L

    private fun enAttente(ecriture: Ecriture) = EcritureEnAttenteEntity(
        id = ++suivante,
        compte = COMPTE,
        operationId = "op-$suivante",
        methode = ecriture.requete.methode.name,
        chemin = ecriture.requete.chemin,
        corps = ecriture.requete.corps,
        cible = ecriture.cible,
    )

    private companion object {
        const val COMPTE = "https://wf.test#admin"
        const val PLAYLIST = "4fa06051-7b8e-4f90-8b22-4d5e6f708192"
        const val A = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val B = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
        const val C = "2d8f4e3f-5f6c-4d7e-8f10-2b3c4d5e6f70"
    }
}
