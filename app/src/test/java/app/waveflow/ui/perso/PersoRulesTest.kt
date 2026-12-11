package app.waveflow.ui.perso

import app.waveflow.data.local.EcouteDuServeurEntity
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.FavoriEntity
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.NoteEntity
import app.waveflow.data.local.SignetEntity
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.FavoriVu
import app.waveflow.data.remote.ProjectionDuCompte
import app.waveflow.data.remote.VueDesDonnees
import app.waveflow.data.remote.superposer
import app.waveflow.playback.LectureEnCours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Les règles des données personnelles qui ne dessinent rien
 * (`docs/donnees-personnelles.md`, D16, D23 à D29).
 */
class PersoRulesTest {

    // --- L'affichage pose la file sur la projection (D16) ----------------------

    @Test
    fun `un favori en attente passe en tete, un retrait en attente cache le favori recu`() {
        val projection = ProjectionDuCompte(
            favoris = listOf(favori("album", "a1"), favori("track", "t1")),
        )
        val vue = superposer(
            COMPTE,
            projection,
            listOf(
                ecriture("PUT", "favorite:artist:r1"),
                ecriture("DELETE", "favorite:track:t1"),
            ),
        )

        assertEquals(
            listOf(EntiteDuServeur("artist", "r1") to true, EntiteDuServeur("album", "a1") to false),
            vue.favoris.map { it.entite to it.enAttente },
        )
    }

    @Test
    fun `la derniere ecriture d'une cible l'emporte, la note zero efface`() {
        val projection = ProjectionDuCompte(notes = listOf(NoteEntity(COMPTE, "track", "t1", 4)))
        val vue = superposer(
            COMPTE,
            projection,
            listOf(
                ecriture("PUT", "rating:track:t1", """{"rating":2}"""),
                ecriture("PUT", "rating:track:t1", """{"rating":0}"""),
                ecriture("PUT", "rating:album:a1", """{"rating":5}"""),
            ),
        )

        assertEquals(0, vue.note(EntiteDuServeur("track", "t1")))
        assertEquals(5, vue.note(EntiteDuServeur("album", "a1")))
    }

    @Test
    fun `un signet en attente remplace celui recu, et passe en tete`() {
        val projection = ProjectionDuCompte(
            signets = listOf(signet("t1", 60_000L), signet("t2", 90_000L)),
        )
        val vue = superposer(
            COMPTE,
            projection,
            listOf(ecriture("PUT", "bookmark:t2", """{"position_ms":120000,"comment":null}""")),
        )

        assertEquals(listOf("t2" to 120_000L, "t1" to 60_000L), vue.signets.map { it.trackId to it.positionMs })
    }

    // --- Les notes (D25) --------------------------------------------------------

    @Test
    fun `toucher l'etoile de la note en cours l'efface, une autre la pose`() {
        assertEquals(0, noteApresToucher(courante = 3, touchee = 3))
        assertEquals(4, noteApresToucher(courante = 3, touchee = 4))
        assertEquals(1, noteApresToucher(courante = 0, touchee = 1))
    }

    @Test
    fun `sans session, ni coeur ni etoiles`() {
        assertNull(persoDe(null, EntiteDuServeur("track", "t1"), { _, _ -> }, { _, _, _ -> }))
        // Une piste de l'appareil n'a pas de données personnelles (D23).
        assertNull(pisteDuServeur("content://media/external/audio/media/12"))
        // Une radio n'est pas une entité du serveur : ni cœur ni note (D9 de `docs/radios.md`).
        assertNull(pisteDuServeur("radio:t1"))
        assertEquals(EntiteDuServeur("track", "t1"), pisteDuServeur("remote:t1"))
    }

    // --- La page des favoris (D26 à D29) ----------------------------------------

    @Test
    fun `la page range chaque favori dans sa section et cache ce que le serveur dit absent`() {
        val vue = VueDesDonnees(
            compte = COMPTE,
            favoris = listOf(
                FavoriVu(EntiteDuServeur("track", "t1"), enAttente = true),
                FavoriVu(EntiteDuServeur("track", "t2"), enAttente = false),
                FavoriVu(EntiteDuServeur("album", "a1"), enAttente = false),
                FavoriVu(EntiteDuServeur("artist", "r1"), enAttente = false),
            ),
            signets = listOf(signet("t3", 754_000L)),
            historique = listOf(
                EcouteDuServeurEntity(COMPTE, "t1", 2_000L),
                EcouteDuServeurEntity(COMPTE, "t1", 1_000L),
            ),
        )
        val fiches = mapOf(
            EntiteDuServeur("track", "t1") to FicheEntity(COMPTE, "track", "t1", titre = "Aube"),
            EntiteDuServeur("track", "t2") to FicheEntity(COMPTE, "track", "t2", absente = true),
        )

        val page = pageDesFavoris(vue, fiches)

        assertEquals(listOf("t3"), page.reprendre.map { it.entite.id })
        assertEquals(754_000L, page.reprendre.single().positionMs)
        // t2 n'existe plus sur le serveur : il ne s'affiche pas.
        assertEquals(listOf("t1"), page.titres.map { it.entite.id })
        assertTrue(page.titres.single().enAttente)
        assertEquals("Aube", page.titres.single().fiche?.titre)
        assertEquals(listOf("a1"), page.albums.map { it.entite.id })
        assertEquals(listOf("r1"), page.artistes.map { it.entite.id })
        // La même piste deux fois dans l'historique : deux lignes, deux clés.
        assertEquals(listOf("t1@2000", "t1@1000"), page.historique.map { it.cle })
    }

    @Test
    fun `une fiche d'un autre compte ne se prend pas, meme absente`() {
        // Le même identifiant sous deux comptes : bruno a gardé sa fiche,
        // absente chez lui, et admin a la piste en favori (D1).
        val vue = VueDesDonnees(compte = COMPTE, favoris = listOf(FavoriVu(EntiteDuServeur("track", "t1"), false)))
        val fiches = mapOf(EntiteDuServeur("track", "t1") to FicheEntity(AUTRE_COMPTE, "track", "t1", absente = true))

        val page = pageDesFavoris(vue, fiches)

        assertEquals(listOf("t1"), page.titres.map { it.entite.id })
        // Sans fiche du compte : la ligne demande la sienne.
        assertNull(page.titres.single().fiche)
    }

    @Test
    fun `une ecriture remise reste sur l'affichage sans etre en attente`() {
        val vue = superposer(
            COMPTE,
            ProjectionDuCompte(signets = listOf(signet("t1", 12 * 60_000L))),
            listOf(
                ecriture("PUT", "favorite:track:t2").copy(remise = true),
                ecriture("DELETE", "bookmark:t1").copy(remise = true),
            ),
        )

        assertEquals(listOf(EntiteDuServeur("track", "t2") to false), vue.favoris.map { it.entite to it.enAttente })
        assertNull(vue.signet("t1"))
    }

    // --- La piste en cours et son compte (N3, D24) --------------------------------

    @Test
    fun `le coeur du lecteur ne s'offre que sous le compte de la lecture`() {
        val vue = VueDesDonnees(compte = COMPTE)
        val perso: (EntiteDuServeur) -> PersoDeLEntite? = { persoDe(vue, it, { _, _ -> }, { _, _, _ -> }) }

        assertEquals(false, persoDeLaPiste("remote:t1", LectureEnCours(1, "remote:t1", COMPTE), vue, perso)?.favori)
        // Commencée sous un autre compte, elle continue après la connexion à celui-ci.
        assertNull(persoDeLaPiste("remote:t1", LectureEnCours(1, "remote:t1", AUTRE_COMPTE), vue, perso))
        // Commencée pendant que la session se relisait : son compte n'est pas su.
        assertNull(persoDeLaPiste("remote:t1", LectureEnCours(1, "remote:t1", null), vue, perso))
        // Le service parle déjà d'une autre piste que celle que montre l'écran.
        assertNull(persoDeLaPiste("remote:t1", LectureEnCours(2, "remote:t2", COMPTE), vue, perso))
        assertNull(persoDeLaPiste("content://media/12", LectureEnCours(3, "content://media/12", COMPTE), vue, perso))
    }

    @Test
    fun `les actions du coeur et de la note portent le compte de la vue`() {
        val touches = mutableListOf<String>()
        val perso = persoDe(
            VueDesDonnees(compte = COMPTE),
            EntiteDuServeur("track", "t1"),
            { compte, _ -> touches += "favori $compte" },
            { compte, _, note -> touches += "note $note $compte" },
        )!!

        perso.onBasculerFavori()
        perso.onNoter(4)

        assertEquals(listOf("favori $COMPTE", "note 4 $COMPTE"), touches)
    }

    @Test
    fun `une ligne sans fiche est indisponible tant que l'observation des fiches est tombee`() {
        val avecFiche = EntiteDuServeur("track", "t1")
        val sansFiche = EntiteDuServeur("track", "t2")
        val vue = VueDesDonnees(compte = COMPTE, favoris = listOf(avecFiche, sansFiche).map { FavoriVu(it, false) })
        val fiches = mapOf(avecFiche to FicheEntity(COMPTE, "track", "t1", titre = "Aube"))

        val enPanne = pageDesFavoris(vue, fiches, fichesEnPanne = true).titres
        val saine = pageDesFavoris(vue, fiches).titres

        assertEquals(listOf(false, true), enPanne.map { it.ficheIndisponible })
        assertEquals(listOf(false, false), saine.map { it.ficheIndisponible })
    }

    @Test
    fun `une page sans rien est vide`() {
        assertTrue(pageDesFavoris(VueDesDonnees(COMPTE), emptyMap()).vide)
    }

    private fun favori(sorte: String, id: String) = FavoriEntity(COMPTE, sorte, id, 0L)

    private fun signet(piste: String, positionMs: Long) = SignetEntity(COMPTE, piste, positionMs, null, 0L)

    private fun ecriture(methode: String, cible: String, corps: String? = null) = EcritureEnAttenteEntity(
        compte = COMPTE,
        operationId = "op-$cible-$corps",
        methode = methode,
        chemin = "api/v2/x",
        corps = corps,
        cible = cible,
    )

    private companion object {
        const val COMPTE = "https://musique.example|admin"
        const val AUTRE_COMPTE = "https://musique.example|bruno"
    }
}
