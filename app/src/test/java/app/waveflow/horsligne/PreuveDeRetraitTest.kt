package app.waveflow.horsligne

import app.waveflow.data.local.DepartDAlbumEntity
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.ListeDuJournalEntity
import app.waveflow.data.remote.PlaylistRelue
import org.junit.Assert.assertEquals
import org.junit.Test

/** La seule règle qui laisse effacer une piste à la suite du serveur (HO4 de `docs/hors-ligne.md`), cas par cas. */
class PreuveDeRetraitTest {

    // Une playlist

    private val liste = ListeDuJournalEntity(gesteId = 1, pistes = "t2", vues = "t1 t2", auBout = true)
    private val horsDeLaListe = Indice.HorsDeLaListe(
        lue = liste,
        enBase = liste,
        relue = PlaylistRelue(listOf("t2"), majLeMs = 5),
        connue = 5,
        ecritureEnAttente = false,
        suivies = setOf("b1"),
    )

    private fun verdict(indice: Indice, rendue: FicheDuSuivi? = FICHE) = preuveDuRetrait(Constat("t1", rendue, indice))

    @Test
    fun `vue dans la playlist, absente de la derniere liste et encore rendue, elle est partie`() {
        assertEquals(Verdict.PARTIE, verdict(horsDeLaListe))
    }

    @Test
    fun `que le serveur ne rend pas, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe, rendue = null))
    }

    @Test
    fun `jamais vue par le journal, elle reste`() {
        val jamaisVue = liste.copy(vues = "t2")
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = jamaisVue, enBase = jamaisVue)))
    }

    @Test
    fun `que la derniere liste porte, elle reste`() {
        val portee = liste.copy(pistes = "t2 t1")
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = portee, enBase = portee)))
    }

    @Test
    fun `sans derniere liste lisible, elle reste`() {
        val trou = liste.copy(pistes = null)
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = trou, enBase = trou)))
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = null, enBase = null)))
    }

    @Test
    fun `une liste arrivee apres la lecture ne prouve rien`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = liste.copy(pistes = "t2 t3"))))
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = null)))
    }

    @Test
    fun `que la playlist relue porte encore, ou qui ne se relit pas, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(relue = PlaylistRelue(listOf("t1", "t2"), 5))))
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(relue = null)))
    }

    @Test
    fun `une playlist videe a bien perdu ses pistes`() {
        val videe = liste.copy(pistes = "")
        assertEquals(
            Verdict.PARTIE,
            verdict(horsDeLaListe.copy(lue = videe, enBase = videe, relue = PlaylistRelue(emptyList(), 5))),
        )
    }

    @Test
    fun `une playlist relue plus ancienne que celle deja connue, ou sans date, ne prouve rien`() {
        val relue = PlaylistRelue(listOf("t2"), majLeMs = 5)
        assertEquals(Verdict.PARTIE, verdict(horsDeLaListe.copy(relue = relue.copy(majLeMs = 6))))
        assertEquals("Une sauvegarde", Verdict.RESTE, verdict(horsDeLaListe.copy(relue = relue.copy(majLeMs = 4))))
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(relue = relue.copy(majLeMs = null))))
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(connue = null)))
    }

    @Test
    fun `tant que le journal a une suite, elle reste`() {
        val coupee = liste.copy(auBout = false)
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(lue = coupee, enBase = coupee)))
    }

    @Test
    fun `sans tete retenue pour dire une restauration, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(suivies = setOf("b2"))))
        assertEquals("Ni savoir d'où elle vient", Verdict.RESTE, verdict(horsDeLaListe, FICHE.copy(version = null)))
    }

    @Test
    fun `tant qu'une ecriture du telephone attend sur la playlist, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLaListe.copy(ecritureEnAttente = true)))
    }

    // Un album

    private val ailleurs = FICHE.copy(albumId = "a2")
    private val horsDeLAlbum = Indice.HorsDeLAlbum(
        album = "a1",
        albumRendu = true,
        page = setOf("t2"),
        depart = DepartDAlbumEntity(gesteId = 1, pisteId = "t1", vueLeMs = 0, album = "a2"),
        prefereesEntieres = emptySet(),
        relueLe = CONFIRMATION_MS,
    )

    @Test
    fun `dans un autre album a deux releves, elle est partie`() {
        assertEquals(Verdict.PARTIE, verdict(horsDeLAlbum, ailleurs))
    }

    @Test
    fun `dans un autre album pour la premiere fois, ou depuis trop peu, elle attend`() {
        assertEquals(Verdict.A_CONFIRMER, verdict(horsDeLAlbum.copy(depart = null), ailleurs))
        assertEquals(Verdict.A_CONFIRMER, verdict(horsDeLAlbum.copy(relueLe = CONFIRMATION_MS - 1), ailleurs))
        assertEquals(
            "Une horloge qui recule",
            Verdict.A_CONFIRMER,
            verdict(horsDeLAlbum.copy(relueLe = -1), ailleurs),
        )
        val troisieme = ailleurs.copy(albumId = "a3")
        assertEquals("Encore un autre album", Verdict.A_CONFIRMER, verdict(horsDeLAlbum, troisieme))
    }

    @Test
    fun `quand l'album a disparu avec ses etiquettes, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum.copy(albumRendu = false), ailleurs))
    }

    @Test
    fun `que la page de l'album montre encore, ou qui ne se relit pas, elle reste dans l'album`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum.copy(page = setOf("t1", "t2")), ailleurs))
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum.copy(page = null), ailleurs))
    }

    @Test
    fun `sans album, ou toujours dans le sien, elle reste`() {
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum, FICHE.copy(albumId = null)))
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum, FICHE))
        assertEquals(Verdict.RESTE, verdict(horsDeLAlbum, rendue = null))
    }

    @Test
    fun `devenue une autre version, elle part quand la preferee est la, entiere`() {
        val version = FICHE.copy(versionDe = "t3")
        assertEquals(Verdict.A_CONFIRMER, verdict(horsDeLAlbum, version))
        assertEquals(Verdict.A_CONFIRMER, verdict(horsDeLAlbum.copy(prefereesEntieres = setOf("t2")), version))
        assertEquals(Verdict.PARTIE, verdict(horsDeLAlbum.copy(prefereesEntieres = setOf("t3")), version))
    }

    private companion object {
        val VERSION = VersionDuServeur("h1", 1, FicheGardee(titre = "t1", dureeMs = 1, bibliotheque = "b1"))
        val FICHE = FicheDuSuivi(albumId = "a1", versionDe = null, disque = 1, numero = 1, version = VERSION)
    }
}
