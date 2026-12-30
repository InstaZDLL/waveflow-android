package app.waveflow.ui.server.catalog

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ObjectInputStream

/**
 * La vue ouverte de l'écran Serveur, relue d'un état sauvé : le sien, ou celui
 * d'une version où l'écran montrait encore le catalogue.
 */
class VueDuServeurTest {

    private val porte = SaverScope { true }

    private fun garder(vue: VueDuServeur): Any? = with(VueDuServeurSaver) { porte.save(vue) }

    @Test
    fun `chaque vue se garde par son nom, et se relit`() {
        // Un nom, et non la constante : sérialisée, elle rendrait l'état
        // illisible le jour où sa vue s'en va.
        assertEquals(listOf("Radios", "Podcasts"), VueDuServeur.entries.map(::garder))
        VueDuServeur.entries.forEach { assertEquals(it, VueDuServeurSaver.restore(garder(it)!!)) }
    }

    @Test
    fun `un nom inconnu ramene aux radios`() {
        assertEquals(VueDuServeur.Radios, VueDuServeurSaver.restore("Albums"))
    }

    @Test
    fun `l'etat d'une version qui montrait le catalogue se relit`() {
        // Android relit tout l'état d'un bloc : une constante disparue ne
        // coûterait pas cette vue, mais la réouverture de l'application.
        val vues = listOf("Albums", "Artistes", "Radios", "Podcasts").map { VueDuServeurSaver.restore(relire(it)) }

        assertEquals(
            listOf(VueDuServeur.Radios, VueDuServeur.Radios, VueDuServeur.Radios, VueDuServeur.Podcasts),
            vues,
        )
    }

    /**
     * Relit la constante [nom] telle que l'ancienne version l'a écrite : les
     * octets de `ObjectOutputStream`, posés ici un à un pour ne rien devoir à
     * l'énumération d'aujourd'hui.
     */
    private fun relire(nom: String): Any {
        val octets = byteArrayOf(0xAC.toByte(), 0xED.toByte(), 0, 5) +
            0x7E + classe("app.waveflow.ui.server.catalog.CatalogView") +
            classe("java.lang.Enum") + 0x70 +
            0x74 + chaine(nom)
        return ObjectInputStream(ByteArrayInputStream(octets)).use { it.readObject() }
    }

    /** Une énumération décrite : son nom, un numéro de version nul, ni champ ni annotation. */
    private fun classe(nom: String): ByteArray =
        byteArrayOf(0x72) + chaine(nom) + ByteArray(8) + 0x12 + ByteArray(2) + 0x78

    private fun chaine(texte: String): ByteArray =
        byteArrayOf(0, texte.length.toByte()) + texte.encodeToByteArray()
}
