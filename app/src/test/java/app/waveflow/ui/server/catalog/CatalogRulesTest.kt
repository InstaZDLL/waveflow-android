package app.waveflow.ui.server.catalog

import androidx.compose.ui.unit.dp
import app.waveflow.testing.remoteSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Les règles du catalogue, sans écran. */
class CatalogRulesTest {

    @Test
    fun `une page ne prend que le detail demande pour elle`() {
        assertEquals(RemotePage.Waiting, remotePageOf(DetailState(id = "b", value = "B"), "a", connected = true))
        assertEquals(RemotePage.Waiting, remotePageOf(DetailState<String>(), "a", connected = true))
        assertEquals(RemotePage.Ready("A"), remotePageOf(DetailState(id = "a", value = "A"), "a", connected = true))
    }

    @Test
    fun `une page attend son chargement, puis dit son echec`() {
        assertEquals(
            RemotePage.Waiting,
            remotePageOf(DetailState<String>(id = "a", isLoading = true), "a", connected = true),
        )
        assertEquals(
            RemotePage.Failed("Serveur injoignable."),
            remotePageOf(DetailState<String>(id = "a", errorMessage = "Serveur injoignable."), "a", connected = true),
        )
        // Ni valeur, ni chargement, ni message : le serveur n'a rien rendu.
        assertEquals(
            RemotePage.Failed("Introuvable sur le serveur."),
            remotePageOf(DetailState<String>(id = "a"), "a", connected = true),
        )
    }

    @Test
    fun `sans session, une page le dit, meme sans avoir jamais demande son detail`() {
        // Le ViewModel neuf d'un processus restauré sans session : aucun
        // identifiant, la route ne demandant rien tant qu'il n'y a pas de session.
        assertEquals(RemotePage.Failed(SESSION_CLOSED), remotePageOf(DetailState<String>(), "a", connected = false))
    }

    @Test
    fun `la ligne d'un album compte ses pistes et sa duree, et se tait sans piste`() {
        val pistes = listOf(remoteSong(id = "a", durationMs = 90_000L), remoteSong(id = "b", durationMs = 150_000L))

        assertEquals("Album · 2 titres · 4 min", remoteMetaLine(pistes))
        assertNull(remoteMetaLine(emptyList()))
    }

    @Test
    fun `deux colonnes de tuiles sur un telephone, davantage quand la place le permet`() {
        assertEquals(2, albumColumnsFor(320.dp, 20.dp))
        assertEquals(2, albumColumnsFor(411.dp, 24.dp))
        assertEquals(4, albumColumnsFor(800.dp, 24.dp))
    }
}
