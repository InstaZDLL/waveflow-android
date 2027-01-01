package app.waveflow.ui.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.horsligne.Activite
import app.waveflow.horsligne.CauseDAttente
import app.waveflow.horsligne.Commandes
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.Place
import app.waveflow.horsligne.Poids
import app.waveflow.horsligne.RaisonDEchec
import app.waveflow.playback.ReseauDuMoment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que les écrans disent de la musique gardée (HO34 à HO39 de `docs/hors-ligne.md`). */
class VueHorsLigneTest {

    private val jazz = geste(SorteDeGeste.ALBUM, "a1", "Jazz", "t1", "t2", "t3")
    private val route = geste(SorteDeGeste.PLAYLIST, "p1", "Route", "t2", "t4", "t4")
    private val seule = geste(SorteDeGeste.PISTE, "t3", "Titre t3", "t3")

    @Test
    fun `un album ne libere que ce qu'aucun autre geste ne garde`() {
        val vue = vue(listOf(jazz, route, seule), gardee("t1", taille = 5), gardee("t2"), gardee("t3"), gardee("t4"))

        assertEquals(EffetDuRetrait(titres = 1, octets = 5, restent = 2), vue.siOnRetire(jazz))
    }

    @Test
    fun `un doublon de playlist se compte une fois, et reste deux fois dans sa file`() {
        val vue = vue(listOf(route), gardee("t2"), gardee("t4", taille = 7))

        assertEquals(EffetDuRetrait(2, 10_000_007, 0), vue.siOnRetire(route))
        assertEquals(2, vue.bilan(route.pistes).total)
        assertEquals(listOf("t2", "t4", "t4"), vue.titres(route.pistes, "?") { null }.map { it.id })
    }

    @Test
    fun `une piste sans fiche porte le nom de son geste, sinon celui qu'on donne`() {
        val vue = vue(listOf(jazz, seule), gardee("t1", fiche = null), gardee("t2"), gardee("t3", fiche = null))

        assertEquals(listOf("?", "Titre t2", "Titre t3"), vue.titres(jazz.pistes, "?") { null }.map { it.title })
    }

    @Test
    fun `une piste dit tous ceux qui la gardent, et pas son propre geste`() {
        val vue = vue(listOf(jazz, route, seule), gardee("t2"), gardee("t3"))

        assertEquals(listOf("Jazz", "Route"), vue.piste("t2").avec.map { it.titre })
        assertEquals(listOf("Jazz"), vue.piste("t3").avec.map { it.titre })
        assertEquals(PisteDUneLigne(), vue.piste("inconnue"))
    }

    @Test
    fun `un retrait n'annonce que les octets deja recus`() {
        val vue =
            vue(
                listOf(jazz),
                gardee("t1", taille = 5),
                gardee("t2", EtatDePiste.EN_ATTENTE),
                gardee("t3", EtatDePiste.ECHEC),
            )

        assertEquals(EffetDuRetrait(3, 5, 0), vue.siOnRetireTout())
    }

    @Test
    fun `de deux versions d'une piste, c'est l'entiere qui se montre`() {
        val vue = vue(listOf(jazz), gardee("t1"), gardee("t1", EtatDePiste.EN_ATTENTE, rendu = "aac"))

        assertEquals(EtatDePiste.GARDEE, vue.piste("t1").etat)
    }

    @Test
    fun `tant que l'etat n'est pas lu, rien ne s'annonce`() {
        assertFalse(VueHorsLigne(ALICE, EtatHorsLigne.Verification).connue)
        assertFalse(VueHorsLigne(ALICE, EtatHorsLigne.Indisponible).connue)
        assertFalse(VueHorsLigne(null, EtatHorsLigne.Pret(emptyList(), emptyList())).connue)
        assertTrue(VueHorsLigne(ALICE, EtatHorsLigne.Pret(emptyList(), emptyList())).connue)
    }

    // Ce qui retient

    private val enAttente = vue(listOf(jazz), gardee("t1", EtatDePiste.EN_ATTENTE), gardee("t2"))

    private fun attente(
        vue: VueHorsLigne = enAttente,
        commandes: Commandes = Commandes(),
        reseau: ReseauDuMoment = ReseauDuMoment.LIBRE,
        vararg causes: CauseDAttente,
    ) = attenteDe(vue, vue.toutes, Conditions(commandes, Activite(causes = causes.toSet()), reseau))

    @Test
    fun `chaque reseau qui retient a son nom`() {
        assertEquals(Attente.WIFI, attente(reseau = ReseauDuMoment.MOBILE))
        assertEquals(Attente.WIFI_FACTURE, attente(reseau = ReseauDuMoment.WIFI_FACTURE))
        assertEquals(Attente.VPN_FACTURE, attente(reseau = ReseauDuMoment.VPN_FACTURE))
        assertEquals(Attente.RESEAU_FACTURE, attente(reseau = ReseauDuMoment.FACTURE))
        assertEquals(Attente.WIFI_SANS_INTERNET, attente(reseau = ReseauDuMoment.WIFI_SANS_INTERNET))
        assertEquals(Attente.PAS_DE_RESEAU, attente(reseau = ReseauDuMoment.ABSENT))
        assertEquals(Attente.SON_TOUR, attente())
    }

    @Test
    fun `seul un reseau facture offre de continuer`() {
        val facturees = setOf(Attente.WIFI, Attente.WIFI_FACTURE, Attente.VPN_FACTURE, Attente.RESEAU_FACTURE)

        assertEquals(facturees, Attente.entries.filter { it.attendUnAccord }.toSet())
    }

    @Test
    fun `un accord donne, a la piste ou a toutes, laisse voir ce qui retient encore`() {
        val accordee = vue(listOf(jazz), gardee("t1", EtatDePiste.EN_ATTENTE, accord = true))

        assertEquals(
            Attente.LIMITE,
            attente(accordee, Commandes(), ReseauDuMoment.MOBILE, CauseDAttente.LIMITE),
        )
        assertEquals(
            Attente.LIMITE,
            attente(enAttente, Commandes(mobilesToujours = true), ReseauDuMoment.MOBILE, CauseDAttente.LIMITE),
        )
    }

    @Test
    fun `la pause passe avant le reseau, et le reseau avant la place`() {
        assertEquals(
            Attente.PAUSE,
            attente(enAttente, Commandes(pause = true), ReseauDuMoment.MOBILE, CauseDAttente.LIMITE),
        )
        assertEquals(Attente.WIFI, attente(enAttente, Commandes(), ReseauDuMoment.MOBILE, CauseDAttente.LIMITE))
        assertEquals(
            Attente.STOCKAGE,
            attente(enAttente, Commandes(), ReseauDuMoment.LIBRE, CauseDAttente.STOCKAGE),
        )
    }

    @Test
    fun `le serveur qui a fait revenir une piste se dit`() {
        fun revenue(raison: RaisonDEchec) =
            attente(vue(listOf(jazz), gardee("t1", EtatDePiste.EN_ATTENTE, cause = raison)))

        assertEquals(Attente.SERVEUR_MUET, revenue(RaisonDEchec.SERVEUR_MUET))
        assertEquals(Attente.SERVEUR_INJOIGNABLE, revenue(RaisonDEchec.SERVEUR_INJOIGNABLE))
        assertEquals(Attente.SERVEUR_OCCUPE, revenue(RaisonDEchec.SERVEUR_OCCUPE))
    }

    @Test
    fun `une piste en route, ou plus rien en attente, ne dit aucune attente`() {
        val enRoute = vue(listOf(jazz), gardee("t1", EtatDePiste.EN_COURS), gardee("t2", EtatDePiste.EN_ATTENTE))

        assertNull(attente(enRoute, reseau = ReseauDuMoment.MOBILE))
        assertNull(attente(vue(listOf(jazz), gardee("t1")), reseau = ReseauDuMoment.MOBILE))
    }

    // Ce qui ne tient pas (HO17)

    private fun poids(prise: Long, libre: Long) = Poids(Place(prise, libre), emptyMap())

    @Test
    fun `ce qui depasse la limite ou le telephone s'annonce avec ce qui reste`() {
        val go = 1_000_000_000L

        assertNull(manqueDePlace(2 * go, 0, poids(3 * go, 50 * go), 5 * go))
        assertEquals(
            Manque(2 * go + 1, 2 * go, parLaLimite = true),
            manqueDePlace(2 * go + 1, 0, poids(3 * go, 50 * go), 5 * go),
        )
        // Un gigaoctet reste toujours libre sur le téléphone.
        assertEquals(
            Manque(2 * go, go, parLaLimite = false),
            manqueDePlace(2 * go, 0, poids(0, 2 * go), limite = null),
        )
        // Ce qui attend déjà passera d'abord.
        assertEquals(
            Manque(2 * go, go, parLaLimite = true),
            manqueDePlace(2 * go, 3 * go, poids(go, 50 * go), 5 * go),
        )
    }

    @Test
    fun `ce qui est deja demande reserve ce qu'il lui reste a recevoir`() {
        val demandees = vue(
            listOf(jazz),
            gardee("t1").copy(id = 1, taille = 100),
            gardee("t2", EtatDePiste.EN_ATTENTE).copy(id = 2, taille = 100),
            gardee("t3", EtatDePiste.EN_COURS).copy(id = 3, taille = 100),
            gardee("t4", EtatDePiste.ECHEC).copy(id = 4, taille = 100),
        )

        assertEquals(200L, demandees.promis(poids(0, 0)))
        assertEquals(110L, demandees.promis(poids(0, 0).copy(partiels = mapOf(2L to 60L, 3L to 30L))))
    }

    // La déconnexion (HO34)

    @Test
    fun `la deconnexion ne parle que de ce que son compte a recu`() {
        val garde = vue(listOf(jazz), gardee("t1"))
        val poids = Poids(Place(30, 100), mapOf(ALICE to 10L, BOB to 20L))

        assertEquals(MusiqueDuCompte.Gardee(10), musiqueDuCompte(garde, poids))
        assertEquals(MusiqueDuCompte.Aucune, musiqueDuCompte(vue(emptyList()), poids))
        assertEquals(MusiqueDuCompte.Illisible, musiqueDuCompte(garde, null))
        // Pesé trop tôt : ce qui se télécharge n'y est pas encore.
        assertEquals(MusiqueDuCompte.Illisible, musiqueDuCompte(garde, Poids(Place(20, 100), mapOf(BOB to 20L))))
        assertEquals(
            MusiqueDuCompte.Illisible,
            musiqueDuCompte(VueHorsLigne(ALICE, EtatHorsLigne.Indisponible), poids),
        )
        assertEquals(
            MusiqueDuCompte.Aucune,
            musiqueDuCompte(VueHorsLigne(null, EtatHorsLigne.Verification), poids),
        )
    }
}
