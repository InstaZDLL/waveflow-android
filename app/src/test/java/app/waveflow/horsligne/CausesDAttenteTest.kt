package app.waveflow.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import app.waveflow.horsligne.CauseDAttente.COMPTE
import app.waveflow.horsligne.CauseDAttente.LIMITE
import app.waveflow.horsligne.CauseDAttente.PAUSE
import app.waveflow.horsligne.CauseDAttente.RESEAU
import app.waveflow.horsligne.CauseDAttente.STOCKAGE
import app.waveflow.horsligne.CauseDAttente.TEMPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce qui retient une piste, règle par règle (HO15 à HO17 et HO23 de `docs/hors-ligne.md`). */
class CausesDAttenteTest {

    private val go = 1_000_000_000L
    private val piste = PisteGardeeEntity(
        compte = "alice",
        pisteId = "t1",
        rendu = "raw",
        etat = EtatDePiste.EN_ATTENTE.name,
    )
    private val enCours = piste.copy(etat = EtatDePiste.EN_COURS.name)
    private val gardee = piste.copy(etat = EtatDePiste.GARDEE.name)

    private fun causes(
        piste: PisteGardeeEntity = this.piste,
        reste: Long = 1,
        commandes: Commandes = Commandes(),
        place: Place = Place(prise = 0, libre = 100 * go),
        compte: String? = "alice",
        liaison: Liaison? = Liaison.LIBRE,
        tenu: Boolean = true,
    ) = causesDAttente(piste, reste, EtatDuMoteur(compte, commandes, place), liaison, tenu)

    @Test
    fun `sans rien qui la retienne, une piste part`() {
        assertEquals(emptySet<CauseDAttente>(), causes())
    }

    @Test
    fun `les causes se cumulent, et en lever une ne leve pas les autres`() {
        val toutes = causes(
            commandes = Commandes(pause = true, limite = 5 * go),
            place = Place(prise = 5 * go, libre = go),
            compte = "bob",
            liaison = Liaison.FACTUREE,
            tenu = false,
        )
        assertEquals(setOf(PAUSE, TEMPS, COMPTE, RESEAU, LIMITE, STOCKAGE), toutes)

        val sansPause = causes(
            commandes = Commandes(pause = false, limite = 5 * go),
            place = Place(prise = 5 * go, libre = go),
            compte = "bob",
            liaison = Liaison.FACTUREE,
            tenu = false,
        )
        assertEquals(toutes - PAUSE, sansPause)
    }

    @Test
    fun `un reseau facture demande un accord, pour la piste ou pour toujours`() {
        assertEquals(setOf(RESEAU), causes(liaison = Liaison.FACTUREE))
        assertEquals(emptySet<CauseDAttente>(), causes(piste.copy(accordMobile = true), liaison = Liaison.FACTUREE))
        assertEquals(
            emptySet<CauseDAttente>(),
            causes(liaison = Liaison.FACTUREE, commandes = Commandes(mobilesToujours = true)),
        )
    }

    @Test
    fun `aucun accord ne fait partir sans reseau, ni avant de l'avoir mesure`() {
        val accordee = piste.copy(accordMobile = true)
        val toujours = Commandes(mobilesToujours = true)
        assertEquals(setOf(RESEAU), causes(accordee, commandes = toujours, liaison = Liaison.ABSENTE))
        assertEquals(setOf(RESEAU), causes(accordee, commandes = toujours, liaison = null))
    }

    @Test
    fun `une piste tient dans la limite a l'octet pres`() {
        val commandes = Commandes(limite = 5 * go)
        val place = Place(prise = 5 * go - 100, libre = 100 * go)
        assertEquals(emptySet<CauseDAttente>(), causes(reste = 100, commandes = commandes, place = place))
        assertEquals(setOf(LIMITE), causes(reste = 101, commandes = commandes, place = place))
    }

    @Test
    fun `sans limite, seul le telephone borne`() {
        val place = Place(prise = 900 * go, libre = go + 100)
        val commandes = Commandes(limite = null)
        assertEquals(emptySet<CauseDAttente>(), causes(reste = 100, commandes = commandes, place = place))
        assertEquals(setOf(STOCKAGE), causes(reste = 101, commandes = commandes, place = place))
    }

    @Test
    fun `une piste deja partie ne s'arrete pas pour la place libre, mais pour la limite`() {
        val place = Place(prise = 5 * go, libre = go)
        assertEquals(emptySet<CauseDAttente>(), causes(enCours, reste = 100, place = place))
        assertEquals(
            setOf(LIMITE),
            causes(enCours, reste = 100, place = place, commandes = Commandes(limite = 5 * go)),
        )
    }

    @Test
    fun `la pochette d'une piste gardee attend la place libre, pas la limite`() {
        val commandes = Commandes(limite = 5 * go)
        assertEquals(
            emptySet<CauseDAttente>(),
            causes(gardee, reste = 0, commandes = commandes, place = Place(prise = 6 * go, libre = 2 * go)),
        )
        assertEquals(
            setOf(STOCKAGE),
            causes(gardee, reste = 0, commandes = commandes, place = Place(prise = 6 * go, libre = go - 1)),
        )
    }

    @Test
    fun `une reserve compte des deux cotes`() {
        assertEquals(Place(prise = 30, libre = 70), Place(prise = 10, libre = 90).reserver(20))
    }

    @Test
    fun `les commandes se relisent telles qu'ecrites, et valent leurs defauts sans ligne`() {
        LimiteDePlace.CHOIX.forEach { limite ->
            val commandes = Commandes(pause = true, mobilesToujours = true, limite = limite)
            assertEquals(commandes, Commandes.lire(commandes.enLignes()))
        }
        assertEquals(Commandes(pause = false, mobilesToujours = false, limite = 10 * go), Commandes.lire(emptyList()))
    }

    @Test
    fun `avant toute mesure, rien ne part`() {
        val droit = DroitSelonLesCauses { EtatDeLiaison(Liaison.LIBRE) }
        val etat = EtatDuMoteur("alice", Commandes(), Place(0, 100 * go))
        assertEquals(setOf(TEMPS, RESEAU), droit.causes(piste, 1, etat))

        droit.liaison.value = EtatDeLiaison(Liaison.LIBRE)
        droit.tenir(Tenant.ECRAN)
        droit.tenir(Tenant.SERVICE)
        assertEquals(emptySet<CauseDAttente>(), droit.causes(piste, 1, etat))

        droit.lacher(Tenant.ECRAN)
        assertEquals(emptySet<CauseDAttente>(), droit.causes(piste, 1, etat))
        droit.lacher(Tenant.SERVICE)
        assertEquals(setOf(TEMPS), droit.causes(piste, 1, etat))
    }

    @Test
    fun `une ouverture se juge sur le reseau de cet instant, pas sur le dernier annonce`() {
        var reseau = Liaison.LIBRE
        val droit = DroitSelonLesCauses { EtatDeLiaison(reseau) }
        droit.liaison.value = EtatDeLiaison(Liaison.LIBRE)
        assertTrue(droit.reseauConvient(piste, Commandes()))

        reseau = Liaison.FACTUREE
        assertFalse(droit.reseauConvient(piste, Commandes()))
        assertTrue(droit.reseauConvient(piste.copy(accordMobile = true), Commandes()))
    }
}
