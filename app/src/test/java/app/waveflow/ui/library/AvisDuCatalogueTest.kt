package app.waveflow.ui.library

import app.waveflow.data.remote.ActiviteDuCatalogue
import app.waveflow.data.remote.BibliothequeDuCompte
import app.waveflow.data.remote.DemandeDAccord
import app.waveflow.data.remote.EtatDuCatalogue
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.MesuresDuCatalogue
import app.waveflow.data.remote.PanneDuCatalogue
import app.waveflow.data.remote.PoidsDesListes
import app.waveflow.testing.SESSION_DE_TEST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** L'avis au-dessus des listes, et la confirmation d'un relevé (`docs/bibliotheque-unifiee.md`, U13 et U14). */
class AvisDuCatalogueTest {

    private fun bibliotheque(nom: String, copiee: Boolean, releveDu: Boolean = !copiee) =
        BibliothequeDuCompte(nom, nom, copiee, releveDu)

    private val neuve = listOf(bibliotheque("Rock", copiee = false))
    private val entiere = listOf(bibliotheque("Rock", copiee = true))
    private val rejointe = entiere + bibliotheque("Jazz", copiee = false)
    private val perimee = listOf(bibliotheque("Rock", copiee = true, releveDu = true))

    private fun etat(
        bibliotheques: List<BibliothequeDuCompte>,
        liaison: Liaison = Liaison.FACTUREE,
        activite: ActiviteDuCatalogue = ActiviteDuCatalogue.REPOS,
        panne: PanneDuCatalogue? = null,
        sousAccord: Boolean = false,
    ) = EtatDuCatalogue(SESSION_DE_TEST, bibliotheques, liaison, activite, panne, sousAccord = sousAccord)

    private fun avis(etat: EtatDuCatalogue?, illisible: Boolean = false) = avisDe(etat, illisible)

    private val attente = "Le catalogue du serveur se lira sur un réseau non facturé (Wi-Fi)."
    private val lecture = Avis("Catalogue du serveur en cours de lecture…")

    @Test
    fun `une copie entiere, sans session ou sans rien savoir encore ne dit rien`() {
        for (liaison in Liaison.entries) assertNull(liaison.name, avis(etat(entiere, liaison)))
        assertNull(avis(null))
        assertNull(avis(EtatDuCatalogue()))
        assertNull("une relève par le flux ne se dit pas", avis(etat(entiere, activite = ActiviteDuCatalogue.FLUX)))
        assertNull("un compte sans bibliothèque n'attend rien", avis(etat(emptyList(), Liaison.LIBRE)))
    }

    @Test
    fun `avant le premier releve, le catalogue attend un reseau, et le bouton demande un reseau facture`() {
        assertEquals(Avis(attente, ActionDeLAvis.RELEVER), avis(etat(neuve)))
        assertEquals("sans réseau, le bouton ne partirait sur rien", Avis(attente), avis(etat(neuve, Liaison.ABSENTE)))
        assertEquals("ses bibliothèques sont inconnues", Avis(attente), avis(etat(emptyList(), Liaison.ABSENTE)))
    }

    @Test
    fun `une bibliotheque rejointe est nommee, aux memes conditions`() {
        val jazz = "La bibliothèque « Jazz » se lira sur un réseau non facturé (Wi-Fi)."

        assertEquals(Avis(jazz, ActionDeLAvis.RELEVER), avis(etat(rejointe)))
        assertEquals(Avis(jazz), avis(etat(rejointe, Liaison.ABSENTE)))
        assertEquals(
            "Les bibliothèques « Jazz », « Folk » et « Rap » se liront sur un réseau non facturé (Wi-Fi).",
            avis(etat(rejointe + bibliotheque("Folk", false) + bibliotheque("Rap", false)))?.texte,
        )
    }

    @Test
    fun `une copie que le flux ne rattrape plus se dit incomplete`() {
        assertEquals(Avis("Catalogue du serveur incomplet", ActionDeLAvis.RELEVER), avis(etat(perimee)))
        assertEquals(Avis("Catalogue du serveur incomplet"), avis(etat(perimee, Liaison.ABSENTE)))
    }

    @Test
    fun `un releve du qui a deja son reseau se reessaie, au lieu d'attendre un Wi-Fi`() {
        val attendu = Avis("Catalogue du serveur incomplet", ActionDeLAvis.REESSAYER)

        for (dues in listOf(neuve, rejointe, perimee)) {
            val enPause = dues.map { it.copy(enPause = it.releveDu) }
            assertEquals(attendu, avis(etat(enPause, Liaison.LIBRE)))
        }
    }

    @Test
    fun `un releve qui part tout seul se dit en cours, des le flux qui le precede`() {
        for (dues in listOf(neuve, rejointe, perimee)) {
            assertEquals(lecture, avis(etat(dues, Liaison.LIBRE)))
            assertEquals(lecture, avis(etat(dues, Liaison.LIBRE, ActiviteDuCatalogue.FLUX)))
        }
    }

    @Test
    fun `un releve en cours se dit, comme la premiere lecture des bibliotheques`() {
        for (dues in listOf(neuve, rejointe, perimee)) {
            assertEquals(lecture, avis(etat(dues, activite = ActiviteDuCatalogue.RELEVE)))
        }
        assertEquals(lecture, avis(etat(emptyList(), activite = ActiviteDuCatalogue.FLUX)))
        assertEquals(
            Avis("Volume du catalogue en cours d'estimation…"),
            avis(etat(neuve, activite = ActiviteDuCatalogue.ESTIMATION)),
        )
    }

    @Test
    fun `sous un accord, le releve reprend sur tout reseau et ne se propose plus`() {
        assertEquals(lecture, avis(etat(neuve, sousAccord = true)))
        assertEquals(
            Avis("La lecture du catalogue reprendra au retour du réseau."),
            avis(etat(neuve, Liaison.ABSENTE, sousAccord = true)),
        )
    }

    @Test
    fun `une panne se dit et se reessaie, meme avant le premier releve`() {
        val injoignable = Avis("Serveur injoignable", ActionDeLAvis.REESSAYER)
        for (connues in listOf(emptyList(), neuve, entiere, perimee)) {
            assertEquals(injoignable, avis(etat(connues, panne = PanneDuCatalogue.SERVEUR)))
        }

        val telephone = "La copie du catalogue ne se lit pas, ou ne s'écrit pas, sur ce téléphone."
        assertEquals(
            Avis(telephone, ActionDeLAvis.REESSAYER),
            avis(etat(entiere, panne = PanneDuCatalogue.TELEPHONE)),
        )
        assertEquals(Avis(telephone, ActionDeLAvis.REESSAYER), avis(etat(entiere), illisible = true))
    }

    // --- La confirmation -------------------------------------------------------

    private fun texte(titres: Long?, volume: Long?, plafond: Long, dejaRecu: Long = 0): String {
        val mesures = MesuresDuCatalogue(emptyMap(), PoidsDesListes())
        val confirmation = confirmationDe(DemandeDAccord(titres, volume, plafond, dejaRecu, emptySet(), mesures))
        // Le français groupe les milliers par une espace fine insécable.
        return "${confirmation.titre} ${confirmation.texte}".replace('\u202F', ' ').replace('\u00A0', ' ')
    }

    @Test
    fun `la confirmation donne les titres, l'estimation et le plafond, arrondis au-dessus`() {
        val question = "Relever le catalogue du serveur sur le réseau mobile ?"

        assertEquals(
            "$question 12 412 titres, environ 8 Mo. Le relevé s'arrêtera vers 12 Mo pour vous redemander.",
            texte(12_412, volume = 7_000_001, plafond = 11_000_001),
        )
        assertEquals(
            "$question 12 412 titres, volume inconnu. Le relevé s'arrêtera vers 5 Mo pour vous redemander.",
            texte(12_412, volume = null, plafond = 5_000_000),
        )
        assertEquals(
            "$question Volume inconnu. Le relevé s'arrêtera vers 5 Mo pour vous redemander.",
            texte(null, volume = null, plafond = 5_000_000),
        )
    }

    @Test
    fun `au plafond, la demande dit ce qui est recu et ce qui reste`() {
        val question = "Continuer la lecture du catalogue ?"

        assertEquals(
            "$question 12,4 Mo reçus sur le réseau mobile. Il reste environ 4 Mo à lire ; " +
                "le relevé s'arrêtera de nouveau vers 6 Mo pour redemander. Continuer ?",
            texte(12_412, volume = 3_900_000, plafond = 5_850_000, dejaRecu = 12_300_001),
        )
        assertEquals(
            "$question 5,0 Mo reçus sur le réseau mobile. Volume restant inconnu ; " +
                "le relevé s'arrêtera de nouveau vers 5 Mo pour redemander. Continuer ?",
            texte(12_412, volume = null, plafond = 5_000_000, dejaRecu = 5_000_000),
        )
    }
}
