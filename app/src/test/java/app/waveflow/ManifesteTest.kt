package app.waveflow

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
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

    private val visibles by lazy {
        // Gradle lance les tests depuis le dossier du module.
        val manifeste = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val declaration = manifeste.getElementsByTagName("queries").item(0) as Element
        val enfants = declaration.childNodes
        List(enfants.length) { enfants.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE }
            .map { it as Element }
    }

    @Test
    fun `R16 l'application Google est declaree visible, et elle seule`() {
        assertEquals(
            listOf("com.google.android.googlequicksearchbox"),
            visibles.filter { it.tagName != "intent" }.map { it.getAttribute("android:name") },
        )
    }

    /** Sans cette ligne, le navigateur par défaut ne se nomme pas (B2 de `docs/connexion-navigateur.md`). */
    @Test
    fun `les navigateurs qui ouvrent un onglet sont visibles, et eux seuls par intention`() {
        val intentions = visibles.filter { it.tagName == "intent" }.map { it.getElementsByTagName("*") }

        assertEquals(
            listOf(listOf("android.support.customtabs.action.CustomTabsService")),
            intentions.map { noeuds ->
                List(noeuds.length) { (noeuds.item(it) as Element).getAttribute("android:name") }
            },
        )
    }
}
