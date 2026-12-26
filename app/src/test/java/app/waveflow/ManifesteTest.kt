package app.waveflow

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Ce que déclare le manifeste de l'application, et rien de plus. Celui que les
 * tests reçoivent, fusionné, y ajoute les paquets de leurs propres outils.
 *
 * Robolectric ne filtre pas les paquets visibles : ce test tient la
 * déclaration, pas son effet. Que l'Assistant soit alors tenu pour fiable a été
 * vu sur l'appareil (R16 de `docs/recherche-vocale.md`).
 */
class ManifesteTest {

    @Test
    fun `R16 l'application Google est declaree visible, et elle seule`() {
        // Gradle lance les tests depuis le dossier du module.
        val manifeste = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val visibles = manifeste.getElementsByTagName("queries").item(0) as Element?
        val paquets = visibles?.getElementsByTagName("*")

        assertEquals(
            listOf("com.google.android.googlequicksearchbox"),
            List(paquets?.length ?: 0) { (paquets!!.item(it) as Element).getAttribute("android:name") },
        )
    }
}
