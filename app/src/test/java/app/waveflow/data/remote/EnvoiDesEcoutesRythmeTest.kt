package app.waveflow.data.remote

import app.waveflow.data.local.EcouteEnAttenteEntity
import app.waveflow.data.local.EcoutesEnAttenteDao
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Le rythme des tournées après un échec (`docs/ecoutes-vers-le-serveur.md`,
 * N11), en temps virtuel.
 *
 * Rien ici ne part sur un vrai fil : ni Room, ni OkHttp. Une attente réelle
 * laisserait `runTest` avancer son horloge pendant qu'une requête est en vol,
 * et une tournée partirait avant son heure sans que le test le voie. La file
 * est donc un faux qui borne et range comme la table ([FileEnMemoire]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EnvoiDesEcoutesRythmeTest {

    @Test
    fun `apres chaque echec l'attente double, jusqu'a son plafond`() = runTest {
        val serveur = ServeurEnPanne(this)
        val envoi = demarrer(serveur)

        envoi.noter(PISTE, ecouteeLeMs = 1L)
        advanceTimeBy(3 * HEURE_MS)
        runCurrent()

        // Les écarts : 30 s, 1 min, 2, 4, 8, 16, puis 30 min au plus.
        assertEquals(
            listOf(0L, 30L, 90L, 210L, 450L, 930L, 1_890L, 3_690L, 5_490L, 7_290L, 9_090L),
            serveur.essaisAMs.map { it / 1_000 },
        )
    }

    @Test
    fun `un envoi reussi ramene l'attente au minimum`() = runTest {
        val serveur = ServeurEnPanne(this)
        val envoi = demarrer(serveur)

        // Trois échecs : à 0, 30 et 90 s. L'attente suivante serait de 2 min.
        envoi.noter(PISTE, ecouteeLeMs = 1L)
        advanceTimeBy(100_000)
        runCurrent()
        serveur.enPanne = false
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("reçue à 210 s", 1, serveur.recues)

        // Une autre écoute, le serveur de nouveau en panne : l'échec ne
        // reprend pas la progression d'avant.
        serveur.enPanne = true
        val avant = serveur.essaisAMs.size
        envoi.noter(PISTE, ecouteeLeMs = 2L)
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()

        val apres = serveur.essaisAMs.drop(avant).map { it - serveur.essaisAMs[avant] }
        assertEquals(listOf(0L, 30_000L), apres)
    }

    @Test
    fun `une file deja remplie au demarrage attend le minimum apres son premier echec`() = runTest {
        // Le redémarrage : des écoutes restées en file, la session relue du
        // disque. La première tournée lit l'une et l'autre ; aucun réveil du
        // démarrage ne doit écourter l'attente qui suit son échec.
        val serveur = ServeurEnPanne(this)
        val file = FileEnMemoire()
        file.inserer(
            EcouteEnAttenteEntity(
                operationId = "0d3c5e7a-1b2c-4d5e-8f90-a1b2c3d4e5f6",
                compte = cleDuCompte(ADRESSE, UTILISATEUR),
                trackId = PISTE.removePrefix("remote:"),
                playedAtMs = 1L,
            ),
        )

        demarrer(serveur, file)
        advanceTimeBy(40_000)
        runCurrent()

        assertEquals(listOf(0L, 30_000L), serveur.essaisAMs)
    }

    @Test
    fun `une ecoute notee avant le demarrage de la boucle attend aussi le minimum`() = runTest {
        // Le réveil de cette écoute précède la première tournée, qui la lit
        // déjà : il ne doit pas relancer l'essai raté.
        val serveur = ServeurEnPanne(this)
        val envoi = creer(serveur, FileEnMemoire())
        envoi.noter(PISTE, ecouteeLeMs = 1L)

        backgroundScope.launch { envoi.tourner() }
        runCurrent()
        advanceTimeBy(40_000)
        runCurrent()

        assertEquals(listOf(0L, 30_000L), serveur.essaisAMs)
    }

    @Test
    fun `un retour du reseau d'un suivi precedent ne relance pas l'essai suivant`() = runTest {
        // Le réseau revient pendant un envoi qui réussit : ce retour ne vaut
        // plus rien une fois la file vidée. Gardé, il relancerait aussitôt la
        // prochaine écoute en échec, au lieu de la laisser attendre (N12).
        val serveur = ServeurEnPanne(this).apply { enPanne = false }
        val suivi = SuiviEnMemoire()
        serveur.avantChaqueEssai = { numero -> if (numero == 1) suivi.revient() }
        val envoi = demarrer(serveur, reseau = suivi)

        envoi.noter(PISTE, ecouteeLeMs = 1L)
        runCurrent()
        assertEquals("reçue, suivi fermé", 1 to false, serveur.recues to suivi.ouvert)
        serveur.enPanne = true
        envoi.noter(PISTE, ecouteeLeMs = 2L)
        runCurrent()

        attendreLEcheance(serveur)
    }

    @Test
    fun `un retour du reseau vu pendant un envoi reussi ne relance pas l'echec suivant du meme suivi`() = runTest {
        // Deux écoutes, un seul suivi. Le réseau change pendant l'envoi de la
        // première, qui réussit ; la seconde, entrée en file sans réveil,
        // échoue sur ce même réseau. Le retour, déjà vieux, ne doit pas la
        // relancer aussitôt.
        val serveur = ServeurEnPanne(this).apply { enPanne = false }
        val suivi = SuiviEnMemoire()
        val file = FileEnMemoire()
        serveur.avantChaqueEssai = { numero ->
            if (numero == 1) {
                file.inserer(
                    EcouteEnAttenteEntity(
                        operationId = "1f2e3d4c-5b6a-4789-8a9b-0c1d2e3f4a5b",
                        compte = cleDuCompte(ADRESSE, UTILISATEUR),
                        trackId = PISTE.removePrefix("remote:"),
                        playedAtMs = 2L,
                    ),
                )
                suivi.revient()
            } else {
                serveur.enPanne = true
            }
        }
        val envoi = demarrer(serveur, file, reseau = suivi)

        envoi.noter(PISTE, ecouteeLeMs = 1L)
        runCurrent()
        assertEquals("un seul suivi pour les deux", 1, suivi.ouvertures)

        attendreLEcheance(serveur)
    }

    /**
     * Un essai réussi puis un essai raté, au même instant : le suivant attend
     * l'échéance, ni plus tôt ni plus tard.
     */
    private fun TestScope.attendreLEcheance(serveur: ServeurEnPanne) {
        val rate = serveur.essaisAMs.last()
        assertEquals("réussi, puis raté", 2, serveur.essaisAMs.size)
        advanceTimeBy(EnvoiDesEcoutes.ATTENTE_MIN.inWholeMilliseconds - 1)
        runCurrent()
        assertEquals("aucun essai avant l'échéance", 2, serveur.essaisAMs.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(rate + EnvoiDesEcoutes.ATTENTE_MIN.inWholeMilliseconds, serveur.essaisAMs.getOrNull(2))
    }

    private suspend fun TestScope.demarrer(
        serveur: ServeurEnPanne,
        file: FileEnMemoire = FileEnMemoire(),
        reseau: SuiviDuReseau = SuiviDuReseau { AutoCloseable {} },
    ): EnvoiDesEcoutes {
        val envoi = creer(serveur, file, reseau)
        backgroundScope.launch { envoi.tourner() }
        // La première tournée part, sur la file telle qu'elle est.
        runCurrent()
        return envoi
    }

    private suspend fun creer(
        serveur: ServeurEnPanne,
        file: FileEnMemoire,
        reseau: SuiviDuReseau = SuiviDuReseau { AutoCloseable {} },
    ): EnvoiDesEcoutes {
        val session = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(
                stored = ServerSession.Connected(
                    serverUrl = ADRESSE,
                    username = UTILISATEUR,
                    accessToken = "wfa_stocke",
                    refreshToken = "wfr_stocke",
                    deviceId = "appareil-1",
                    accessExpiresAtMs = Long.MAX_VALUE,
                ),
            ),
            deviceName = "Pixel de test",
            now = { 0L },
        ).also { it.restore() }
        return EnvoiDesEcoutes(
            file = file,
            api = serveur,
            session = session,
            reseau = reseau,
        )
    }

    /**
     * Un serveur injoignable tant que [enPanne], qui note l'heure de chaque
     * essai. [avantChaqueEssai] reçoit le numéro de l'essai, à partir de 1.
     */
    private class ServeurEnPanne(private val scope: TestScope) : EcoutesApi {
        var enPanne = true
        var avantChaqueEssai: suspend (numero: Int) -> Unit = {}
        val essaisAMs = mutableListOf<Long>()
        var recues = 0
            private set

        override suspend fun envoyer(
            serverUrl: String,
            accessToken: String,
            operationId: String,
            trackId: String,
            playedAtMs: Long,
        ) {
            essaisAMs += scope.currentTime
            avantChaqueEssai(essaisAMs.size)
            if (enPanne) throw ServerException.Unreachable("Pas de réseau.")
            recues++
        }

        override suspend fun signalerEnCours(serverUrl: String, accessToken: String, trackId: String) =
            error("Le rythme de la file ne passe pas par le signal en cours")
    }

    /** Le suivi du réseau, que le test fait revenir quand il l'est. */
    private class SuiviEnMemoire : SuiviDuReseau {
        private var retour: (() -> Unit)? = null
        var ouvertures = 0
            private set
        val ouvert: Boolean get() = retour != null

        override fun ouvrir(retour: () -> Unit): AutoCloseable {
            ouvertures++
            this.retour = retour
            return AutoCloseable { this.retour = null }
        }

        /** Le réseau revient : ne compte que si le suivi est ouvert. */
        fun revient() {
            retour?.invoke()
        }
    }

    /** La table, en mémoire : même ordre, même plafond, mêmes essais. */
    private class FileEnMemoire : EcoutesEnAttenteDao {
        private val lignes = mutableListOf<EcouteEnAttenteEntity>()
        private var suivant = 1L

        override suspend fun inserer(ecoute: EcouteEnAttenteEntity) {
            if (lignes.none { it.operationId == ecoute.operationId }) lignes += ecoute.copy(id = suivant++)
        }

        override suspend fun retirerAuDelaDe(plafond: Int) {
            while (lignes.size > plafond) lignes.removeAt(0)
        }

        override suspend fun premiere(compte: String) = lignes.firstOrNull { it.compte == compte }

        override suspend fun retirer(id: Long) {
            lignes.removeAll { it.id == id }
        }

        override suspend fun compterUnEssai(id: Long) {
            lignes.replaceAll { if (it.id == id) it.copy(essais = it.essais + 1) else it }
        }

        override suspend fun retirerSiEpuisee(id: Long, plafond: Int): Int {
            val avant = lignes.size
            lignes.removeAll { it.id == id && it.essais >= plafond }
            return avant - lignes.size
        }

        override suspend fun toutes() = lignes.toList()
    }

    private companion object {
        const val PISTE = "remote:0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val HEURE_MS = 3_600_000L
        const val ADRESSE = "https://musique.test"
        const val UTILISATEUR = "alice"
    }
}
