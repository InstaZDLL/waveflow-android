package app.waveflow.data.remote

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.SignetEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakePreferencesStore
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FausseMusiqueGardee
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Les écritures du lecteur face à l'effacement d'un compte
 * (`docs/donnees-personnelles.md`, D8 bis, D29) : la file est la vraie table
 * Room.
 */
@RunWith(RobolectricTestRunner::class)
class DonneesPersonnellesTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var base: WaveFlowDatabase

    /** La portée des magasins de session : sur le disque, comme le vrai. */
    private val portee = CoroutineScope(Job() + Dispatchers.IO)

    @Before
    fun setUp() {
        effacerLaBase()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        portee.cancel()
        base.close()
        effacerLaBase()
    }

    @Test
    fun `un signet d'une lecture commencee avant l'effacement de son compte n'entre pas en file`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        // La piste commence sous admin.
        val epoque = donnees.epoque(COMPTE)

        session.disconnect()
        donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE))
        // Elle joue encore : la pause, puis la fin.
        val pose = donnees.poserSignet(COMPTE, epoque, PISTE, 20 * MINUTE)
        val efface = donnees.effacerSignet(COMPTE, epoque, PISTE)

        assertFalse(pose)
        assertFalse(efface)
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
        // Une lecture commencée après l'effacement écrit de nouveau.
        assertTrue(donnees.poserSignet(COMPTE, donnees.epoque(COMPTE), PISTE, 20 * MINUTE))
    }

    @Test
    fun `une simple deconnexion garde le signet de la piste en cours pour la reconnexion`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        val epoque = donnees.epoque(COMPTE)

        session.disconnect()

        assertTrue(donnees.poserSignet(COMPTE, epoque, PISTE, 20 * MINUTE))
        assertEquals(listOf(COMPTE), base.ecrituresEnAttenteDao().toutes().map { it.compte })
    }

    @Test
    fun `un coeur ou une note d'un compte qui n'est plus ouvert ne s'ecrit ni sous lui ni sous le suivant`() =
        runTest {
            val session = sessionOuverte()
            val donnees = donnees(session)
            // Le toucher part sous admin ; avant qu'il ait le verrou, bruno se connecte.
            session.disconnect()
            session.connect(URL_DU_SERVEUR, "bruno", "secret")

            assertFalse(donnees.basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))
            assertFalse(donnees.noter(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE), 4))
            assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
            // Sous le compte ouvert, le cœur s'écrit.
            assertTrue(donnees.basculerFavori(BRUNO, EntiteDuServeur(SORTE_PISTE, PISTE)))
        }

    @Test
    fun `un effacement reessaye apres la reouverture du compte ne touche pas ses donnees`() = runTest {
        val session = sessionOuverte()
        val donnees = donnees(session)
        // « Se déconnecter et effacer » : la demande vaut pour la session fermée.
        session.disconnect()
        val demande = donnees.ouvertures(COMPTE)
        // Avant « Réessayer », admin se reconnecte et touche un cœur.
        session.connect(URL_DU_SERVEUR, "admin", "secret")
        assertTrue(donnees.basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))

        assertFalse(donnees.effacerLesDonnees(COMPTE, demande))
        // Puis se déconnecte simplement : la demande reste d'une autre session.
        session.disconnect()
        assertFalse(donnees.effacerLesDonnees(COMPTE, demande))

        assertEquals(listOf(COMPTE), base.ecrituresEnAttenteDao().toutes().map { it.compte })
        // La demande de cette déconnexion-ci efface.
        assertTrue(donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)))
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
    }

    @Test
    fun `un effacement confirme puis interrompu par la fin du processus est repris au demarrage`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also {
            it.restore()
            it.connect(URL_DU_SERVEUR, "admin", "secret")
        }
        assertTrue(donnees(session).basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))
        // « Se déconnecter et effacer » : le processus meurt après la fermeture.
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))

        val relue = sessionSur(magasin)
        relue.restore(reprendre = donnees(relue)::reprendreLesEffacements)

        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
        assertEquals("rien à reprendre au démarrage d'après", emptySet<String>(), magasin.fermeesPourEffacer())
    }

    @Test
    fun `un compte qui refuse de s'effacer n'empeche pas d'effacer les suivants`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also { it.restore() }
        for ((nom, compte) in listOf("admin" to COMPTE, "bruno" to BRUNO)) {
            session.connect(URL_DU_SERVEUR, nom, "secret")
            assertTrue(donnees(session).basculerFavori(compte, EntiteDuServeur(SORTE_PISTE, PISTE)))
            assertTrue(session.disconnect(session.designee(), pourEffacer = true))
        }
        val reprise = donnees(
            session,
            effacerLaCopie = { if (it == COMPTE) throw SQLiteException("copie illisible") },
        )

        assertEquals(setOf(BRUNO), reprise.reprendreLesEffacements(linkedSetOf(COMPTE, BRUNO)))

        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
    }

    @Test
    fun `l'effacement d'un compte retire son filtre, et celui d'aucun autre`() = runTest {
        val session = sessionOuverte()
        val reglages = FakePreferencesStore()
        reglages.setFiltreDeSource(BRUNO, FiltreDeSource.Appareil)
        val donnees = donnees(session, effacerLesReglages = reglages::oublierLeFiltre)
        assertTrue(FiltresDesComptes(reglages, donnees).garder(session.designee()!!, FiltreDeSource.Serveur))

        // Une simple déconnexion le garde (U5).
        session.disconnect()
        assertEquals(FiltreDeSource.Serveur, reglages.filtreDeSource(COMPTE).first())

        assertTrue(donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)))
        assertEquals(FiltreDeSource.Tout, reglages.filtreDeSource(COMPTE).first())
        assertEquals(FiltreDeSource.Appareil, reglages.filtreDeSource(BRUNO).first())
    }

    @Test
    fun `des reglages en panne n'empechent pas d'effacer le reste, et l'effacement se reprend`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also { it.restore() }
        for ((nom, compte) in listOf("admin" to COMPTE, "bruno" to BRUNO)) {
            session.connect(URL_DU_SERVEUR, nom, "secret")
            assertTrue(donnees(session).basculerFavori(compte, EntiteDuServeur(SORTE_PISTE, PISTE)))
            assertTrue(session.disconnect(session.designee(), pourEffacer = true))
        }
        val enPanne = donnees(session, effacerLesReglages = { if (it == COMPTE) throw IOException("disque plein") })

        // Sur le moment : l'échec se dit, le reste est effacé quand même.
        val panne = runCatching { enPanne.effacerLesDonnees(COMPTE, enPanne.ouvertures(COMPTE)) }.exceptionOrNull()
        assertTrue("$panne", panne is SQLiteException)
        assertEquals(listOf(BRUNO), base.ecrituresEnAttenteDao().toutes().map { it.compte })
        assertEquals(setOf(COMPTE, BRUNO), magasin.fermeesPourEffacer())

        // Au démarrage suivant, toujours en panne : l'autre compte s'efface et sort des fermetures.
        val relue = sessionSur(magasin)
        relue.restore(reprendre = enPanne::reprendreLesEffacements)
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
        assertEquals(setOf(COMPTE), magasin.fermeesPourEffacer())

        // Réglages réparés, le démarrage d'après finit.
        val oublies = mutableListOf<String>()
        val encore = sessionSur(magasin)
        encore.restore(
            reprendre = donnees(encore, effacerLesReglages = { oublies += it })::reprendreLesEffacements,
        )
        assertEquals(listOf(COMPTE), oublies)
        assertEquals(emptySet<String>(), magasin.fermeesPourEffacer())
    }

    @Test
    fun `une copie qui refuse de s'effacer ne retient pas le filtre`() = runTest {
        val session = sessionOuverte().also { it.disconnect() }
        val oublies = mutableListOf<String>()
        val donnees = donnees(
            session,
            effacerLaCopie = { throw SQLiteException("copie illisible") },
            effacerLesReglages = { oublies += it },
        )

        assertTrue(runCatching { donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)) }.isFailure)

        assertEquals(listOf(COMPTE), oublies)
    }

    /** HO34 de `docs/hors-ligne.md` : la même époque et la même reprise que le reste. */
    @Test
    fun `une musique gardee qui refuse de s'effacer laisse partir le reste, et se reprend au demarrage`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also { it.restore() }
        session.connect(URL_DU_SERVEUR, "admin", "secret")
        val musique = FausseMusiqueGardee()
        musique.avant = { throw IOException("disque plein") }
        val donnees = donnees(session, musique = musique)
        assertTrue(donnees.basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))

        assertTrue(runCatching { donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)) }.isFailure)
        assertTrue(base.ecrituresEnAttenteDao().toutes().isEmpty())
        assertEquals(setOf(COMPTE), magasin.fermeesPourEffacer())

        musique.avant = {}
        val relue = sessionSur(magasin)
        relue.restore(reprendre = donnees(relue, musique = musique)::reprendreLesEffacements)
        assertEquals(listOf("effacer"), musique.dits)
        assertEquals(setOf(COMPTE), musique.comptes)
        assertEquals(emptySet<String>(), magasin.fermeesPourEffacer())
    }

    @Test
    fun `un compte rouvert avant l'effacement garde sa musique`() = runTest {
        val session = sessionOuverte()
        val musique = FausseMusiqueGardee()
        val donnees = donnees(session, musique = musique)
        val ouvertures = donnees.ouvertures(COMPTE)
        session.disconnect()
        session.connect(URL_DU_SERVEUR, "admin", "secret")

        assertFalse(donnees.effacerLesDonnees(COMPTE, ouvertures))

        assertEquals(emptyList<String>(), musique.dits)
    }

    @Test
    fun `un filtre choisi avant l'effacement et ecrit apres ne revient pas`() = runTest {
        val session = sessionOuverte()
        val reglages = FakePreferencesStore()
        val donnees = donnees(session, effacerLesReglages = reglages::oublierLeFiltre)
        val filtres = FiltresDesComptes(reglages, donnees)
        val auToucher = session.designee()!!
        session.disconnect()
        assertTrue(donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)))

        assertFalse(filtres.garder(auToucher, FiltreDeSource.Serveur))
        // Pas même sous une session rouverte du même compte : ce n'est plus celle du toucher.
        session.connect(URL_DU_SERVEUR, "admin", "secret")
        assertFalse(filtres.garder(auToucher, FiltreDeSource.Serveur))

        assertEquals(FiltreDeSource.Tout, reglages.filtreDeSource(COMPTE).first())
    }

    @Test
    fun `un reglage en train de s'ecrire se finit avant l'effacement, qui le retire`() = runTest {
        val session = sessionOuverte()
        val reglages = FakePreferencesStore()
        val efface = CompletableDeferred<Unit>()
        val donnees = donnees(
            session,
            effacerLesReglages = {
                reglages.oublierLeFiltre(it)
                efface.complete(Unit)
            },
        )
        val commence = CompletableDeferred<Unit>()
        val disque = CompletableDeferred<Unit>()
        val ecriture = launch {
            val _ = donnees.reglerSous(session.designee()!!) {
                commence.complete(Unit)
                disque.await()
                reglages.setFiltreDeSource(COMPTE, FiltreDeSource.Serveur)
            }
        }
        commence.await()
        session.disconnect()
        val effacement = launch { val _ = donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)) }

        // En temps réel : sans le verrou, l'effacement passerait pendant ce temps.
        val passe = withContext(Dispatchers.Default) { withTimeoutOrNull(500) { efface.await() } }
        assertNull("l'effacement n'a pas attendu l'écriture", passe)
        disque.complete(Unit)
        ecriture.join()
        effacement.join()

        assertEquals(FiltreDeSource.Tout, reglages.filtreDeSource(COMPTE).first())
    }

    @Test
    fun `une reconnexion au compte annule son effacement confirme`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also {
            it.restore()
            it.connect(URL_DU_SERVEUR, "admin", "secret")
        }
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))
        // Avant l'effacement, admin se reconnecte, touche un cœur, puis se
        // déconnecte simplement ; le processus meurt.
        session.connect(URL_DU_SERVEUR, "admin", "secret")
        assertTrue(donnees(session).basculerFavori(COMPTE, EntiteDuServeur(SORTE_PISTE, PISTE)))
        session.disconnect()

        val relue = sessionSur(magasin)
        relue.restore(reprendre = donnees(relue)::reprendreLesEffacements)

        assertEquals(listOf(COMPTE), base.ecrituresEnAttenteDao().toutes().map { it.compte })
    }

    @Test
    fun `un effacement fait n'est plus a reprendre au demarrage`() = runTest {
        val magasin = magasin()
        val session = sessionSur(magasin).also {
            it.restore()
            it.connect(URL_DU_SERVEUR, "admin", "secret")
        }
        val donnees = donnees(session)
        assertTrue(session.disconnect(session.designee(), pourEffacer = true))

        assertTrue(donnees.effacerLesDonnees(COMPTE, donnees.ouvertures(COMPTE)))

        assertEquals(emptySet<String>(), magasin.fermeesPourEffacer())
    }

    @Test
    fun `la vue se relit a chaque ecriture, meme quand le nombre de lignes ne change pas`() = runTest {
        val donnees = donnees(sessionOuverte())
        val dao = base.donneesPersoDao()
        dao.insererSignets(listOf(SignetEntity(COMPTE, PISTE, 10 * MINUTE, commentaire = null, majLeMs = 1)))
        val vue = MutableStateFlow<VueDesDonnees?>(null)
        backgroundScope.launch(Dispatchers.Default) { donnees.vue(COMPTE).collect { vue.value = it } }
        attendre { vue.value?.signet(PISTE) == 10 * MINUTE }

        // La relève déplace le signet : la ligne remplacée, autant de lignes qu'avant.
        dao.insererSignets(listOf(SignetEntity(COMPTE, PISTE, 20 * MINUTE, commentaire = null, majLeMs = 2)))

        attendre { vue.value?.signet(PISTE) == 20 * MINUTE }
    }

    @Test
    fun `une vue tombee sur une base illisible le dit, et repart a la releve suivante`() = runTest {
        val pannes = AtomicInteger(1)
        val illisibleUneFois = object : DonneesPersoDao by base.donneesPersoDao() {
            override fun observerLaVue(compte: String): Flow<Long> = if (pannes.getAndDecrement() > 0) {
                flow { throw SQLiteException("disque illisible") }
            } else {
                base.donneesPersoDao().observerLaVue(compte)
            }
        }
        val donnees = donnees(sessionOuverte(), illisibleUneFois)
        val etat = MutableStateFlow<EtatDeLaVue>(EtatDeLaVue.Chargement)
        backgroundScope.launch(Dispatchers.Default) { donnees.etatOuvert.collect { etat.value = it } }
        attendre { etat.value == EtatDeLaVue.Illisible }

        // La page des favoris s'ouvre, ou son Réessayer est touché.
        donnees.relever()

        attendre { etat.value is EtatDeLaVue.Prete }
    }

    @Test
    fun `pendant la relecture de la session la vue charge, puis dit l'absence de session`() = runTest {
        val session = ServerSessionRepository(
            api = FakeServerApi(),
            store = FakeSessionStore(),
            deviceName = "Pixel de test",
            now = { 0L },
        )
        val donnees = donnees(session)

        // Pas « sans session » au démarrage : la session n'est pas encore relue.
        assertEquals(EtatDeLaVue.Chargement, donnees.etatOuvert.first())
        session.restore()
        assertEquals(EtatDeLaVue.SansSession, donnees.etatOuvert.first())
    }

    /** Attend [condition] en temps réel : Room tourne sur ses propres fils. */
    private suspend fun attendre(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            while (!condition()) delay(10)
        }
    }

    private fun donnees(
        session: ServerSessionRepository,
        dao: DonneesPersoDao = base.donneesPersoDao(),
        effacerLaCopie: suspend (String) -> Unit = {},
        effacerLesReglages: suspend (String) -> Unit = {},
        musique: MusiqueGardee = SansMusiqueGardee,
    ) = DonneesPersonnelles(
        dao = dao,
        file = FileDesEcritures(
            file = base.ecrituresEnAttenteDao(),
            api = HttpSynchroApi(),
            session = session,
            reseau = object : SuiviDuReseau {
                override fun ouvrir(retour: () -> Unit) = AutoCloseable {}
            },
            ouverte = base::fileDEcrituresOuverte,
        ),
        releve = ReleveDesDonnees(
            base.donneesPersoDao(),
            HttpSynchroApi(),
            session,
            effacerLaCopie,
            effacerLesReglages,
            musique,
        ),
        session = session,
    )

    private suspend fun sessionOuverte(): ServerSessionRepository = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(
            stored = ServerSession.Connected(
                serverUrl = URL_DU_SERVEUR,
                username = "admin",
                accessToken = "wfa_admin",
                refreshToken = "wfr_stocke",
                deviceId = "appareil-1",
                accessExpiresAtMs = Long.MAX_VALUE,
            ),
        ),
        deviceName = "Pixel de test",
        now = { 0L },
    ).also { it.restore() }

    /** Un magasin de session sur un fichier neuf : le disque que retrouve un « redémarrage ». */
    private fun magasin() = DataStoreSessionStore(
        PreferenceDataStoreFactory.create(scope = portee) { dossier.newFolder().resolve("session.preferences_pb") },
    )

    /** Une session sur [magasin], pas encore relue : au test de dire ce que la relecture reprend. */
    private fun sessionSur(magasin: SessionStore) = ServerSessionRepository(
        api = FakeServerApi(),
        store = magasin,
        deviceName = "Pixel de test",
        now = { 0L },
    )

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    private companion object {
        const val URL_DU_SERVEUR = "https://musique.example"
        val COMPTE = cleDuCompte(URL_DU_SERVEUR, "admin")
        val BRUNO = cleDuCompte(URL_DU_SERVEUR, "bruno")
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val MINUTE = 60_000L
    }
}
