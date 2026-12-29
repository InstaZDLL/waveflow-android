package app.waveflow.ui.search

import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.ContenuDuCatalogue
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.model.RemoteSearchResults
import app.waveflow.testing.SESSION_DE_TEST
import app.waveflow.testing.copieDe
import app.waveflow.testing.song
import app.waveflow.testing.titreCopie
import app.waveflow.ui.library.ActionDuMessage
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LectureDeLaCopie
import app.waveflow.ui.library.ListesMelees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ce que la recherche montre selon la session, le filtre, la permission, les
 * copies et ce qui a déjà répondu (`docs/bibliotheque-unifiee.md`, U5, U6, U19
 * à U21).
 */
@RunWith(RobolectricTestRunner::class)
class VueDeLaRechercheTest {

    private val lue = Library(isLoading = false, songs = listOf(song(1L, "Aube"), song(2L, "Brume")))
    private val copie = copieDe(titres = listOf(titreCopie("s1", "Aube claire")))
    private val autreSession = SessionDesignee(SESSION_DE_TEST.compte, SESSION_DE_TEST.ouvertures + 1)

    private fun catalogue(vararg ids: String) =
        EtatDuCatalogue(SESSION_DE_TEST, ids.map { BibliothequeDuCompte(it, it, copiee = true, releveDu = false) })

    private fun etat(
        filtre: FiltreDeSource = FiltreDeSource.Tout,
        appareil: Library = lue,
        contenu: ContenuDuCatalogue.Pret? = copie,
        catalogue: EtatDuCatalogue? = catalogue("b1"),
        lecture: LectureDeLaCopie = LectureDeLaCopie.PRETE,
        session: SessionDesignee? = SESSION_DE_TEST,
    ) = EtatDeLaBibliotheque(session, filtre, ListesMelees(appareil, contenu), lecture, catalogue)

    /** Ce que le ViewModel publierait pour [requete] sous [etat]. */
    private fun trouver(requete: String, etat: EtatDeLaBibliotheque, sansPermission: Boolean = false): Trouvaille {
        val source = sourceCherchee(etat, sansPermission)
        val fonds = Fonds(etat.session, source, etat.listes)
        return Trouvaille(requete, fonds, IndexDeRecherche(etat.listes, source).chercher(requete))
    }

    private fun vue(
        requete: String,
        etat: EtatDeLaBibliotheque,
        reponse: ReponseDuServeur? = null,
        sansPermission: Boolean = false,
    ) = vueDeLaRecherche(requete, etat, trouver(requete.trim(), etat, sansPermission), reponse, sansPermission)

    private val VueDeLaRecherche.titres get() = resultats.titres.sous(FiltreDeSource.Tout).size

    private fun reponse(demande: DemandeAuServeur, vararg titres: String) = ReponseDuServeur(
        demande,
        TrouveSurLeServeur(RemoteSearchResults(songs = titres.map { titreCopie(it, it).titre })),
    )

    @Test
    fun `la recherche suit le filtre, et la marque ne vaut que sous tout`() {
        val comptes = FiltreDeSource.entries.associateWith { vue("aube", etat(it)) }

        assertEquals(2, comptes.getValue(FiltreDeSource.Tout).titres)
        assertEquals(1, comptes.getValue(FiltreDeSource.Appareil).titres)
        assertEquals(1, comptes.getValue(FiltreDeSource.Serveur).titres)
        assertEquals(listOf(FiltreDeSource.Tout), comptes.filterValues { it.marques }.keys.toList())
        assertTrue(comptes.values.all { it.session == SESSION_DE_TEST && it.message == null })
    }

    @Test
    fun `sans session, l'appareil seul, sans filtre, ni marque, ni bouton`() {
        val vue = vue("aube", etat(FiltreDeSource.Serveur, contenu = null, session = null, catalogue = null))

        assertNull(vue.session)
        assertFalse(vue.marques)
        assertEquals(1, vue.titres)
        assertEquals(PartieDuServeur.Absente, vue.serveur)
    }

    @Test
    fun `sans permission, le serveur seul, sans filtre ni marque, meme sous appareil`() {
        val vue = vue("aube", etat(FiltreDeSource.Appareil), sansPermission = true)

        assertNull(vue.session)
        assertFalse(vue.marques)
        assertEquals(1, vue.titres)
        assertNull("aucun filtre où revenir", vue("zzz", etat(), sansPermission = true).message?.action)
    }

    @Test
    fun `une requete blanche invite, et ne demande rien`() {
        for (filtre in FiltreDeSource.entries) {
            val vue = vue("  ", etat(filtre, contenu = null))
            assertEquals("Cherchez un titre, un album ou un artiste.", vue.message?.titre)
            assertEquals(PartieDuServeur.Absente, vue.serveur)
        }
    }

    @Test
    fun `l'invite ne promet de se passer du reseau que si tout est copie`() {
        fun detail(etat: EtatDeLaBibliotheque) = vue("", etat).message!!.detail
        val promesse = "ne passe pas par le réseau"

        assertTrue(promesse in detail(etat(FiltreDeSource.Tout)))
        assertTrue(promesse in detail(etat(FiltreDeSource.Appareil, contenu = null)))
        assertFalse(promesse in detail(etat(FiltreDeSource.Tout, contenu = null)))
        assertFalse(promesse in detail(etat(FiltreDeSource.Serveur, catalogue = catalogue("b1", "b2"))))
        assertFalse(promesse in detail(etat(FiltreDeSource.Tout, catalogue = null)))
    }

    @Test
    fun `ce qui repond a autre chose ne se montre pas, et rien ne se dit absent`() {
        val etat = etat()
        val bonne = trouver("aube", etat)
        val autres = listOf(
            null,
            Trouvaille("aube", bonne.fonds.copy(session = autreSession), bonne.resultats),
            Trouvaille("aube", bonne.fonds.copy(source = FiltreDeSource.Appareil), bonne.resultats),
        )

        for (autre in autres) {
            val vue = vueDeLaRecherche("aube", etat, autre, null, sansPermission = false)
            assertEquals(0, vue.titres)
            assertNull(vue.message)
        }
    }

    @Test
    fun `d'une frappe a l'autre, les resultats d'avant restent, et rien ne se dit absent`() {
        val etat = etat()
        fun enAttente(requete: String, davant: String) =
            vueDeLaRecherche(requete, etat, trouver(davant, etat), null, sansPermission = false)

        val pleine = enAttente("aubes", davant = "aube")
        assertEquals(2, pleine.titres)
        assertNull(pleine.message)
        assertNull("le vide d'avant n'est pas celui d'ici", enAttente("aube", davant = "zzz").message)

        // Effacée, la requête ne laisse que l'invite.
        val effacee = enAttente(" ", davant = "aube")
        assertEquals(0, effacee.titres)
        assertNotNull(effacee.message)
    }

    @Test
    fun `quand les listes changent, les resultats restent, mais un vide ne se dit plus`() {
        val etat = etat()
        val suivant = etat(contenu = copieDe(titres = listOf(titreCopie("s9", "Zzz"))))

        val pleine = vueDeLaRecherche("aube", suivant, trouver("aube", etat), null, sansPermission = false)
        val vide = vueDeLaRecherche("zzz", suivant, trouver("zzz", etat), null, sansPermission = false)

        assertEquals(2, pleine.titres)
        assertNull(vide.message)
        assertNotNull(vue("zzz", etat).message)
    }

    @Test
    fun `un appareil pas lu ne se dit pas sans resultat`() {
        val enLecture = Library(isLoading = true)
        for (filtre in listOf(FiltreDeSource.Tout, FiltreDeSource.Appareil)) {
            assertEquals("Lecture de la bibliothèque…", vue("zzz", etat(filtre, enLecture)).message?.titre)
        }
        val tout = vue("aube", etat(appareil = enLecture))
        assertEquals("le serveur se montre dessous", 1, tout.titres)
        assertNull(vue("aube", etat(FiltreDeSource.Serveur, enLecture)).message)
    }

    @Test
    fun `un appareil en echec le dit et se relit, le serveur dessous`() {
        val enEchec = Library(isLoading = false, songs = lue.songs, errorMessage = "Panne")
        val tout = vue("aube", etat(appareil = enEchec))

        assertEquals(ActionDuMessage.RELIRE_L_APPAREIL, tout.message?.action)
        assertEquals("l'appareil en échec ne se montre pas", 1, tout.titres)
        assertEquals(0, vue("aube", etat(FiltreDeSource.Appareil, enEchec)).titres)
    }

    @Test
    fun `une copie pas lue, ou un compte pas connu, ne se dit pas sans resultat`() {
        val enCours = vue("zzz", etat(contenu = null, lecture = LectureDeLaCopie.EN_COURS))
        assertEquals("Lecture de la bibliothèque…", enCours.message?.titre)
        assertEquals("rien ne dit encore ce qui manque", PartieDuServeur.Absente, enCours.serveur)

        val inconnu = vue("zzz", etat(FiltreDeSource.Serveur, contenu = null, catalogue = null))
        assertEquals("Lecture de la bibliothèque…", inconnu.message?.titre)
        assertEquals(PartieDuServeur.Absente, inconnu.serveur)
    }

    @Test
    fun `rien trouve sous un filtre propose de revenir a tout`() {
        val appareil = vue("zzz", etat(FiltreDeSource.Appareil))
        val serveur = vue("zzz", etat(FiltreDeSource.Serveur))
        val tout = vue("zzz", etat())

        assertEquals("Aucun résultat sur l'appareil pour « zzz ».", appareil.message?.titre)
        assertEquals("Aucun résultat sur le serveur pour « zzz ».", serveur.message?.titre)
        assertEquals(ActionDuMessage.TOUT_MONTRER, appareil.message?.action)
        assertEquals(ActionDuMessage.TOUT_MONTRER, serveur.message?.action)
        assertEquals("Aucun résultat pour « zzz ».", tout.message?.titre)
        assertNull(tout.message?.action)
    }

    @Test
    fun `tout copie, ni bouton ni appel`() {
        for (filtre in FiltreDeSource.entries) assertNull(demandeAuServeur(etat(filtre), "aube", false))
    }

    @Test
    fun `sans aucune copie, une demande pour tout le compte`() {
        val illisible = etat(contenu = null, lecture = LectureDeLaCopie.ILLISIBLE)

        assertEquals(DemandeAuServeur(SESSION_DE_TEST, "aube", null), demandeAuServeur(illisible, " aube ", false))
        assertNull(demandeAuServeur(etat(FiltreDeSource.Appareil, contenu = null), "aube", false))
        assertNotNull(demandeAuServeur(etat(FiltreDeSource.Appareil, contenu = null), "aube", sansPermission = true))
    }

    @Test
    fun `une bibliotheque rejointe apres la copie se demande seule`() {
        // Le compte la dit copiée ; la liste ne la montre pas encore, et c'est elle qui compte.
        val etat = etat(catalogue = catalogue("b1", "b2"))

        assertEquals(setOf("b2"), demandeAuServeur(etat, "aube", false)?.bibliotheques)
    }

    @Test
    fun `sous tout, le bouton reste meme quand la liste repond, et cede la place a sa reponse`() {
        val etat = etat(contenu = null)
        val propose = vue("aube", etat).serveur as PartieDuServeur.Proposee

        assertEquals("aube", propose.demande.requete)
        val montree = vue("aube", etat, reponse(propose.demande, "x")).serveur as PartieDuServeur.Montree
        assertNull(montree.message)
        // La réponse d'une autre requête, d'une autre session ou d'autres bibliothèques ramène le bouton.
        for (autre in listOf(
            propose.demande.copy(requete = "aub"),
            propose.demande.copy(session = autreSession),
            propose.demande.copy(bibliotheques = setOf("b2")),
        )) {
            assertEquals(propose, vue("aube", etat, reponse(autre, "x")).serveur)
        }
    }

    @Test
    fun `sous serveur, sans bouton, une reponse d'avant se dit en cours`() {
        val etat = etat(FiltreDeSource.Serveur, contenu = null)
        val demande = demandeAuServeur(etat, "aube", false)!!

        val partie = vue("aube", etat, reponse(demande.copy(requete = "aub"), "x")).serveur as PartieDuServeur.Montree

        assertEquals("Recherche sur le serveur…", partie.message?.titre)
        assertTrue(partie.reponse.trouve.resultats.isEmpty)
    }

    @Test
    fun `la partie du serveur dit son echec et son absence de resultat`() {
        val etat = etat(contenu = null)
        val demande = demandeAuServeur(etat, "aube", false)!!
        fun message(reponse: ReponseDuServeur) = (vue("aube", etat, reponse).serveur as PartieDuServeur.Montree).message

        assertEquals("Panne", message(ReponseDuServeur(demande, erreur = "Panne"))?.detail)
        assertEquals("Aucun résultat sur le serveur.", message(ReponseDuServeur(demande))?.titre)
        val plein = reponse(demande, "x")
        assertNull("ce qui est déjà lu reste", message(plein.copy(erreur = "Panne")))
        assertNull(message(plein.copy(enCours = true)))
    }

    @Test
    fun `sous serveur, une seule phrase dit que rien n'est trouve`() {
        val etat = etat(FiltreDeSource.Serveur, contenu = null)
        val vue = vue("zzz", etat, ReponseDuServeur(demandeAuServeur(etat, "zzz", false)!!))

        assertNull(vue.message)
        val message = (vue.serveur as PartieDuServeur.Montree).message
        assertEquals("Aucun résultat sur le serveur pour « zzz ».", message?.titre)
        assertEquals(ActionDuMessage.TOUT_MONTRER, message?.action)
    }

    @Test
    fun `le serveur ne parle pas pour une copie pas encore cherchee`() {
        val etat = etat(FiltreDeSource.Serveur, catalogue = catalogue("b1", "b2"))
        val reponse = ReponseDuServeur(demandeAuServeur(etat, "aube", false)!!)

        val avant = vueDeLaRecherche("aube", etat, null, reponse, sansPermission = false)

        assertNull((avant.serveur as PartieDuServeur.Montree).message)
        val apres = vue("aube", etat, reponse).serveur as PartieDuServeur.Montree
        assertEquals("Rien d'autre sur le serveur.", apres.message?.titre)
    }

    @Test
    fun `sous tout, la liste ne dit pas aucun resultat avant le serveur, ni malgre lui`() {
        val etat = etat(contenu = null)
        val demande = demandeAuServeur(etat, "zzz", false)!!
        val muettes = listOf(
            reponse(demande, "x"),
            ReponseDuServeur(demande, enCours = true),
            ReponseDuServeur(demande, erreur = "Panne"),
        )

        for (reponse in muettes) assertNull(vue("zzz", etat, reponse).message)
        assertEquals("Aucun résultat pour « zzz ».", vue("zzz", etat, ReponseDuServeur(demande)).message?.titre)
    }

    @Test
    fun `pendant que les sources se melent, rien ne se dit absent de tout`() {
        val melees = ListesMelees(Library(isLoading = true), copie)
        fun enMelange(filtre: FiltreDeSource) = EtatDeLaBibliotheque(
            SESSION_DE_TEST,
            filtre,
            ListesMelees(lue, enAttendant = melees),
            LectureDeLaCopie.PRETE,
            catalogue("b1"),
        )

        // « Aube claire » n'est que dans la copie, que « Tout » ne tient pas encore.
        assertNull(vue("claire", enMelange(FiltreDeSource.Tout)).message)
        assertNotNull(vue("claire", enMelange(FiltreDeSource.Appareil)).message)
        assertEquals(1, vue("claire", enMelange(FiltreDeSource.Serveur)).titres)
    }
}
