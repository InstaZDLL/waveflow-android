package app.waveflow.ui.home

import app.waveflow.data.LibraryStore
import app.waveflow.data.PlayHistoryEntry
import app.waveflow.data.PlayHistoryRepository
import app.waveflow.data.RoomPlayHistoryRepository
import app.waveflow.data.TirageStore
import app.waveflow.data.local.PlayHistoryDao
import app.waveflow.data.local.PlayHistoryEntity
import app.waveflow.model.RemoteSong
import app.waveflow.model.Song
import app.waveflow.suggestion.PisteDeLAppareil
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.Raison
import app.waveflow.suggestion.SansServeur
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.suggestion.SourceDuServeur
import app.waveflow.suggestion.SuggestionEpinglee
import app.waveflow.suggestion.TirageDuJour
import app.waveflow.testing.FakeMusicRepository
import app.waveflow.testing.FauxServeurDeSuggestion
import app.waveflow.testing.MainDispatcherRule
import app.waveflow.testing.SERVEUR_DE_TEST
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * Ce que l'accueil compose à partir de ce que l'appareil sait.
 *
 * L'historique retient des `mediaId`, la bibliothèque contient des morceaux :
 * tout l'écran tient dans la façon dont ces deux listes se rejoignent, et dans
 * ce qui se passe quand elles ne se rejoignent pas.
 *
 * Robolectric parce que les morceaux de test portent une `Uri`, que la JVM
 * seule ne sait pas construire.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeHistory(entrees: List<PlayHistoryEntry>) : PlayHistoryRepository {
        private val flux = MutableStateFlow(entrees)
        override suspend fun record(mediaId: String, playedAtMs: Long) = Unit

        // Comme la requête : la plus récente d'abord, bornée.
        override fun observeRecent(limit: Int): Flow<List<PlayHistoryEntry>> =
            flux.map { lignes -> lignes.sortedByDescending { it.lastPlayedAtMs }.take(limit) }
        override fun observeMostPlayed(limit: Int): Flow<List<PlayHistoryEntry>> = flux

        /** Une écoute de plus, notée comme le ferait le service. */
        fun ecouter(mediaId: String, at: Long) = flux.update { lignes ->
            val avant = lignes.firstOrNull { it.mediaId == mediaId }
            lignes.filterNot { it.mediaId == mediaId } + PlayHistoryEntry(mediaId, at, (avant?.playCount ?: 0) + 1)
        }
    }

    /**
     * Le tirage en mémoire, modifié d'un seul tenant comme `DataStore.edit` : la
     * transformation lit ce qui est enregistré au moment d'écrire.
     */
    private class FakeTirageStore(
        initial: TirageDuJour? = null,
        /** Comme un disque plein : l'écriture est perdue, sans rien lever (S12). */
        private val refuse: Boolean = false,
    ) : TirageStore {
        val flux = MutableStateFlow(initial)

        /** Chaque tirage écrit, dans l'ordre : le dernier ne dit pas tout. */
        val ecrits = mutableListOf<TirageDuJour?>()
        override val tirage: Flow<TirageDuJour?> = flux
        override suspend fun modifier(transform: (TirageDuJour?) -> TirageDuJour?) {
            if (!refuse) ecrits += flux.updateAndGet(transform)
        }
    }

    /** Une horloge qui avance avec le temps virtuel du test, en UTC. */
    private fun TestScope.horlogeVirtuelle(debut: Instant = LE_26_NOVEMBRE_10H) = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = debut.plusMillis(testScheduler.currentTime)
    }

    private fun TestScope.accueil(
        libraryStore: LibraryStore,
        history: PlayHistoryRepository,
        tirages: TirageStore = FakeTirageStore(),
        horloge: Clock = horlogeVirtuelle(),
        serveur: SourceDuServeur = SansServeur,
    ) = HomeViewModel(libraryStore, history, tirages, horloge, mainDispatcherRule.dispatcher, serveur)

    private fun ecoute(mediaId: String, at: Long) = PlayHistoryEntry(mediaId, at, 1)

    private suspend fun TestScope.bibliotheque(vararg pistes: Song): LibraryStore =
        LibraryStore(FakeMusicRepository(flowOf(pistes.toList())), backgroundScope).also { it.load() }

    @Test
    fun `la bande suggere une piste de l'appareil et la garde pour la journee`() =
        runTest(mainDispatcherRule.dispatcher) {
            val tirages = FakeTirageStore()
            val vue = accueil(bibliotheque(song(1), song(2), song(3)), FakeHistory(emptyList()), tirages)

            val bande = vue.state.first { it.suggestion != null }.suggestion!!

            // Rien d'écouté : c'est une jamais écoutée, quelle que soit la sorte du jour.
            assertEquals(SorteDeSuggestion.JamaisEcoutee, bande.kind)
            val garde = tirages.flux.value
            assertEquals(JOUR_DU_26, garde?.jour)
            assertEquals(0, garde?.essais)
            assertEquals(bande.songId, garde?.epinglee?.songId)
        }

    @Test
    fun `une jamais ecoutee datee dit a l'accueil que sa raison est sa date d'ajout`() =
        runTest(mainDispatcherRule.dispatcher) {
            val ajoutee = 1_764_000_000_000L
            val vue = accueil(
                bibliotheque(song(1, addedAtMs = ajoutee), song(2, addedAtMs = ajoutee)),
                FakeHistory(emptyList()),
            )

            val bande = vue.state.first { it.suggestion != null }.suggestion!!

            assertEquals(SorteDeSuggestion.JamaisEcoutee, bande.kind)
            assertEquals(ajoutee, bande.reasonAddedAtMs)
        }

    @Test
    fun `la suggestion du jour revient une fois ecoutee`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S9 : écoutée, elle n'est plus « jamais écoutée » ; un nouveau tirage
            // la remplacerait sous les yeux de l'utilisateur.
            val historique = FakeHistory(emptyList())
            val tirages = FakeTirageStore()
            val vue = accueil(bibliotheque(song(1), song(2), song(3)), historique, tirages)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            val avant = vue.state.value.suggestion!!

            historique.ecouter("local:${avant.songId}", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()

            assertEquals(avant, vue.state.value.suggestion)
            assertEquals(avant.songId, tirages.flux.value?.epinglee?.songId)
        }

    @Test
    fun `un fichier qui refuse d'ecrire ne fait pas changer la bande une fois la piste ecoutee`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S12 : rien n'est épinglé sur disque, l'accueil s'en souvient lui-même.
            val historique = FakeHistory(emptyList())
            val vue = accueil(
                bibliotheque(song(1), song(2), song(3)),
                historique,
                FakeTirageStore(refuse = true),
            )
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            val avant = vue.state.value.suggestion!!

            historique.ecouter("local:${avant.songId}", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()

            assertEquals(avant, vue.state.value.suggestion)
        }

    @Test
    fun `une epinglee disparue de l'appareil ne fait pas oublier celle tiree a sa place`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Le fichier garde la piste 99, effacée depuis, et refuse d'écrire la
            // remplaçante : c'est la mémoire qui la tient, même une fois écoutée.
            val historique = FakeHistory(emptyList())
            val effacee = SuggestionEpinglee(SorteDeSuggestion.JamaisEcoutee, 99, Raison(ajouteeMs = 1))
            val vue = accueil(
                bibliotheque(song(1), song(2), song(3)),
                historique,
                FakeTirageStore(TirageDuJour(JOUR_DU_26, 0, effacee), refuse = true),
            )
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            val avant = vue.state.value.suggestion!!

            historique.ecouter("local:${avant.songId}", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()

            assertEquals(avant, vue.state.value.suggestion)
        }

    @Test
    fun `autre suggestion vaut pour le jour que la bande montre, meme apres un changement de fuseau`() =
        runTest(mainDispatcherRule.dispatcher) {
            // 23 h 30 en UTC ; le voyageur passe à UTC+3, où il est déjà 2 h 30
            // le lendemain. La bande reste sur le 26 jusqu'au minuit qu'elle
            // attend : l'appui doit compter pour le 26, pas pour un 27 qu'elle
            // ne montre pas.
            var fuseau: ZoneId = ZoneOffset.UTC
            val debut = Instant.parse("2026-11-26T23:30:00Z")
            val horloge = object : Clock() {
                override fun getZone(): ZoneId = fuseau
                override fun withZone(zone: ZoneId?): Clock = this
                override fun instant(): Instant = debut.plusMillis(testScheduler.currentTime)
            }
            val tirages = FakeTirageStore()
            val pistes = (1L..30L).map { song(it, addedAtMs = it) }.toTypedArray()
            val vue = accueil(bibliotheque(*pistes), FakeHistory(emptyList()), tirages, horloge)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            fuseau = ZoneOffset.ofHours(3)
            vue.anotherSuggestion()
            runCurrent()

            val garde = tirages.flux.value!!
            assertEquals(JOUR_DU_26, garde.jour)
            assertEquals(1, garde.essais)
        }

    @Test
    fun `un fuseau change pendant l'attente de minuit est rattrape dans l'heure`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Midi en UTC : minuit est à douze heures. Passé à UTC+14, il est
            // déjà 2 h le lendemain ; la bande ne doit pas attendre midi.
            var fuseau: ZoneId = ZoneOffset.UTC
            val debut = Instant.parse("2026-11-26T12:00:00Z")
            val horloge = object : Clock() {
                override fun getZone(): ZoneId = fuseau
                override fun withZone(zone: ZoneId?): Clock = this
                override fun instant(): Instant = debut.plusMillis(testScheduler.currentTime)
            }
            val tirages = FakeTirageStore()
            val vue = accueil(bibliotheque(song(1), song(2)), FakeHistory(emptyList()), tirages, horloge)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals(JOUR_DU_26, tirages.flux.value?.jour)

            fuseau = ZoneOffset.ofHours(14)
            advanceTimeBy(HEURE_MS + 1)
            runCurrent()

            assertEquals(JOUR_DU_26 + 1, tirages.flux.value?.jour)
        }

    @Test
    fun `l'epinglee relue apres une lecture en echec passe avant celle tiree entre-temps`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Au démarrage, la lecture du fichier échoue et rend « aucun tirage » :
            // l'accueil en tire un. Puis la lecture reprend et rend l'épinglée du
            // matin, qui doit rester.
            val tirages = FakeTirageStore()
            val pistes = (1L..30L).map { song(it, addedAtMs = it) }.toTypedArray()
            val vue = accueil(bibliotheque(*pistes), FakeHistory(emptyList()), tirages)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            val tiree = vue.state.value.suggestion!!.songId
            val duMatin = if (tiree == 1L) 2L else 1L

            tirages.flux.value = TirageDuJour(
                JOUR_DU_26,
                0,
                SuggestionEpinglee(SorteDeSuggestion.JamaisEcoutee, duMatin, Raison(ecoutesArtiste = 0, ajouteeMs = 1)),
            )
            runCurrent()

            assertEquals(duMatin, vue.state.value.suggestion?.songId)
            assertEquals(duMatin, tirages.flux.value?.epinglee?.songId)
        }

    @Test
    fun `l'horloge par defaut suit le fuseau du systeme`() {
        val avant = TimeZone.getDefault()
        try {
            val horloge = horlogeDuSysteme()
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
            assertEquals(ZoneId.of("Pacific/Kiritimati"), horloge.zone)
            TimeZone.setDefault(TimeZone.getTimeZone("America/Adak"))
            assertEquals(ZoneId.of("America/Adak"), horloge.zone)
        } finally {
            TimeZone.setDefault(avant)
        }
    }

    @Test
    fun `autre suggestion tire de nouveau et retient le nouveau tirage`() =
        runTest(mainDispatcherRule.dispatcher) {
            val tirages = FakeTirageStore()
            val pistes = (1L..30L).map { song(it, addedAtMs = it) }.toTypedArray()
            val vue = accueil(bibliotheque(*pistes), FakeHistory(emptyList()), tirages)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            vue.anotherSuggestion()
            runCurrent()

            val garde = tirages.flux.value!!
            assertEquals(1, garde.essais)
            assertEquals(vue.state.value.suggestion?.songId, garde.epinglee?.songId)
        }

    @Test
    fun `a minuit l'accueil reste ouvert passe a la suggestion du lendemain`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S2 : la bascule se lit sur l'horloge, sans retour au premier plan.
            val tirages = FakeTirageStore()
            val vue = accueil(
                bibliotheque(song(1), song(2), song(3)),
                FakeHistory(emptyList()),
                tirages,
                horlogeVirtuelle(Instant.parse("2026-11-26T23:59:00Z")),
            )
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals(JOUR_DU_26, tirages.flux.value?.jour)

            advanceTimeBy(MINUTE_MS + 1)
            runCurrent()

            assertEquals(JOUR_DU_26 + 1, tirages.flux.value?.jour)
        }

    @Test
    fun `la derniere ecoute se reprend et ne se repete pas juste en dessous`() =
        runTest(mainDispatcherRule.dispatcher) {
            val magasin = LibraryStore(
                FakeMusicRepository(flowOf(listOf(song(1), song(2), song(3)))),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(
                libraryStore = magasin,
                history = FakeHistory(
                    listOf(ecoute("local:3", 300), ecoute("local:2", 200), ecoute("local:1", 100)),
                ),
            )
            advanceUntilIdle()

            val etat = vue.state.first { !it.isLoading }
            assertEquals(3L, etat.resume?.id)
            // La reprise occupe déjà la première place : la répéter ferait
            // doublon à deux lignes d'intervalle.
            assertEquals(listOf(2L, 1L), etat.recentlyPlayed.map { it.id })
        }

    @Test
    fun `une piste ecoutee puis disparue de l'appareil ne remonte pas`() =
        runTest(mainDispatcherRule.dispatcher) {
            // L'historique garde la trace d'un morceau que le MediaStore ne
            // connaît plus : l'accueil ne peut ni l'afficher ni le jouer.
            val magasin = LibraryStore(
                FakeMusicRepository(flowOf(listOf(song(1)))),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(
                libraryStore = magasin,
                history = FakeHistory(listOf(ecoute("local:99", 900), ecoute("local:1", 100))),
            )
            advanceUntilIdle()

            val etat = vue.state.first { !it.isLoading }
            assertEquals(1L, etat.resume?.id)
            assertEquals(emptyList<Long>(), etat.recentlyPlayed.map { it.id })
        }

    @Test
    fun `une piste du serveur est ignoree faute de savoir la rendre`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Elle est bien notée dans l'historique — ce que le service fait
            // pour les deux sources — mais l'accueil ne parle qu'à l'appareil.
            val magasin = LibraryStore(FakeMusicRepository(flowOf(emptyList())), backgroundScope)
            magasin.load()

            val vue = accueil(
                libraryStore = magasin,
                history = FakeHistory(listOf(ecoute("remote:uuid-a", 900))),
            )
            advanceUntilIdle()

            assertNull(vue.state.first { !it.isLoading }.resume)
        }

    @Test
    fun `un historique illisible coute l'historique, pas la page`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Un flux Room propage l'erreur de sa requête. Sans filet, elle
            // emporterait la collecte entière : l'accueil perdrait aussi les
            // ajouts récents, qui ne doivent pourtant rien à l'historique.
            val magasin = LibraryStore(
                FakeMusicRepository(flowOf(listOf(song(1, albumId = 10, addedAtMs = 100)))),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(
                libraryStore = magasin,
                history = object : PlayHistoryRepository {
                    override suspend fun record(mediaId: String, playedAtMs: Long) = Unit
                    override fun observeRecent(limit: Int): Flow<List<PlayHistoryEntry>> =
                        RoomPlayHistoryRepository(DaoEnPanne()).observeRecent(limit)
                    override fun observeMostPlayed(limit: Int): Flow<List<PlayHistoryEntry>> =
                        flowOf(emptyList())
                },
            )
            advanceUntilIdle()

            val etat = vue.state.first { !it.isLoading }
            assertNull(etat.resume)
            assertEquals(listOf(10L), etat.recentlyAdded.map { it.id })
        }

    /** Un DAO dont la lecture échoue, comme une base devenue illisible. */
    private class DaoEnPanne : PlayHistoryDao {
        override suspend fun record(mediaId: String, playedAtMs: Long) = Unit
        override suspend fun insertIfAbsent(mediaId: String, playedAtMs: Long) = Unit
        override suspend fun countPlay(mediaId: String, playedAtMs: Long) = Unit
        override fun observeRecent(limit: Int): Flow<List<PlayHistoryEntity>> =
            flow { throw IllegalStateException("base illisible") }
        override fun observeMostPlayed(limit: Int): Flow<List<PlayHistoryEntity>> =
            flowOf(emptyList())
    }

    @Test
    fun `les ajouts recents viennent du plus frais au plus ancien`() =
        runTest(mainDispatcherRule.dispatcher) {
            val magasin = LibraryStore(
                FakeMusicRepository(
                    flowOf(
                        listOf(
                            song(1, albumId = 10, addedAtMs = 100),
                            song(2, albumId = 20, addedAtMs = 300),
                            song(3, albumId = 30, addedAtMs = 200),
                        ),
                    ),
                ),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(libraryStore = magasin, history = FakeHistory(emptyList()))
            advanceUntilIdle()

            val etat = vue.state.first { !it.isLoading }
            assertEquals(listOf(20L, 30L, 10L), etat.recentlyAdded.map { it.id })
        }

    @Test
    fun `la reprise mene a son propre album et l'accueil compte la bibliotheque`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Deux albums : « Voir l'album » doit ouvrir celui de la reprise,
            // pas le premier venu.
            val magasin = LibraryStore(
                FakeMusicRepository(
                    flowOf(listOf(song(1, albumId = 10), song(2, albumId = 10), song(3, albumId = 20))),
                ),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(libraryStore = magasin, history = FakeHistory(listOf(ecoute("local:3", 300))))
            advanceUntilIdle()

            val etat = vue.state.first { !it.isLoading }
            assertEquals(20L, etat.resumeAlbum?.id)
            assertEquals(3, etat.songCount)
            assertEquals(2, etat.albumCount)
        }

    @Test
    fun `la mosaique des ajouts ne retient que six albums`() =
        runTest(mainDispatcherRule.dispatcher) {
            val magasin = LibraryStore(
                FakeMusicRepository(
                    flowOf((1L..8L).map { song(it, albumId = it * 10, addedAtMs = it) }),
                ),
                backgroundScope,
            )
            magasin.load()

            val vue = accueil(libraryStore = magasin, history = FakeHistory(emptyList()))
            advanceUntilIdle()

            assertEquals(
                listOf(80L, 70L, 60L, 50L, 40L, 30L),
                vue.state.first {
                    !it.isLoading
                }.recentlyAdded.map { it.id },
            )
        }

    // --- La suggestion du serveur (S18 à S25 de `docs/suggestion-du-jour.md`) ---

    /** Une écoute d'une piste du serveur hier : le serveur passe d'abord (S18). */
    private fun hierAuServeur(id: String) = ecoute("remote:$id", LE_26_NOVEMBRE_10H.toEpochMilli() - JOUR_MS)

    private fun epingleeDuServeur(id: String, adresse: String = SERVEUR_DE_TEST) = TirageDuJour(
        JOUR_DU_26,
        0,
        SuggestionEpinglee(
            SorteDeSuggestion.Oubliee,
            PisteDuServeur(adresse, remoteSong(id)),
            Raison(ecoutes = 3, derniereEcouteMs = 1L),
        ),
    )

    private val SuggestionBand.idDuServeur: String?
        get() = (piste as? PisteDuServeur)?.song?.id

    @Test
    fun `un tirage fait serveur injoignable ne s'epingle pas, et se refait ensuite`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S22 : le serveur passe d'abord mais ne répond pas ; l'appareil
            // répond, sans fixer la journée.
            val historique = FakeHistory(listOf(hierAuServeur("x")))
            val tirages = FakeTirageStore()
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")), panne = true)
            val vue = accueil(bibliotheque(song(1)), historique, tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertEquals(1L, vue.state.value.suggestion?.songId)
            assertNull(tirages.flux.value?.epinglee)

            // Le serveur revient ; le calcul suivant le retrouve, et épingle.
            faux.panne = false
            historique.ecouter("remote:y", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()

            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
            assertEquals("n1", (tirages.flux.value?.epinglee?.piste as? PisteDuServeur)?.song?.id)
        }

    @Test
    fun `l'epinglee du serveur se montre sans reseau, et sa verification se refait`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : hors ligne, la bande reste ; la vérification en échec sera
            // refaite au calcul suivant.
            val historique = FakeHistory(emptyList())
            val faux = FauxServeurDeSuggestion(panne = true)
            val vue =
                accueil(bibliotheque(song(1)), historique, FakeTirageStore(epingleeDuServeur("p")), serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertEquals("p", vue.state.value.suggestion?.idDuServeur)
            assertEquals(listOf("p"), faux.demandesDePiste)

            historique.ecouter("local:1", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()

            assertEquals("p", vue.state.value.suggestion?.idDuServeur)
            assertEquals(listOf("p", "p"), faux.demandesDePiste)
        }

    @Test
    fun `une epinglee que le serveur ne connait plus fait tirer de nouveau`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : la vérification reçoit une 404.
            val tirages = FakeTirageStore(epingleeDuServeur("p"))
            val vue = accueil(
                bibliotheque(song(1)),
                FakeHistory(emptyList()),
                tirages,
                serveur = FauxServeurDeSuggestion(),
            )
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertEquals(1L, vue.state.value.suggestion?.songId)
            assertEquals(1L, tirages.flux.value?.epinglee?.songId)
        }

    @Test
    fun `l'epinglee du serveur n'est verifiee qu'une fois`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S25 : une requête à l'ouverture, pas une par calcul.
            val historique = FakeHistory(emptyList())
            val faux = FauxServeurDeSuggestion(pistes = mapOf("p" to remoteSong("p")))
            val vue =
                accueil(bibliotheque(song(1)), historique, FakeTirageStore(epingleeDuServeur("p")), serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            historique.ecouter("local:1", LE_26_NOVEMBRE_10H.toEpochMilli())
            runCurrent()
            historique.ecouter("local:1", LE_26_NOVEMBRE_10H.toEpochMilli() + 1)
            runCurrent()

            assertEquals("p", vue.state.value.suggestion?.idDuServeur)
            assertEquals(listOf("p"), faux.demandesDePiste)
        }

    @Test
    fun `une piste du serveur tout juste tiree n'est pas verifiee`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S25 : le mix vient de la donner ; une fois épinglée, elle revient
            // sans qu'on la redemande.
            val tirages = FakeTirageStore()
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
            val vue = accueil(bibliotheque(), FakeHistory(listOf(hierAuServeur("x"))), tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
            assertEquals("n1", (tirages.flux.value?.epinglee?.piste as? PisteDuServeur)?.song?.id)
            assertTrue(faux.demandesDePiste.isEmpty())
        }

    @Test
    fun `une piste qu'un serveur ne connait plus vaut encore sur un autre`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : le premier serveur ne connaît plus « p » ; le second, sur
            // lequel on se connecte ensuite, a une piste « p » à lui.
            val tirages = FakeTirageStore(epingleeDuServeur("p"))
            val faux = FauxServeurDeSuggestion()
            val vue = accueil(bibliotheque(song(1)), FakeHistory(emptyList()), tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals(1L, vue.state.value.suggestion?.songId)

            faux.pistes = mapOf("p" to remoteSong("p"))
            faux.serveur.value = AUTRE_SERVEUR
            tirages.flux.value = epingleeDuServeur("p", AUTRE_SERVEUR)
            runCurrent()

            assertEquals("p", vue.state.value.suggestion?.idDuServeur)
            assertEquals(listOf("p", "p"), faux.demandesDePiste)
        }

    @Test
    fun `une verification revenue apres un changement de serveur ne retire rien`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : la vérification de « p » part vers le premier serveur ; on
            // passe au second avant la réponse, qui ne vaut donc pas pour le
            // premier. De retour sur lui, l'épinglée restée sur disque revient,
            // et « p » est vérifiée de nouveau. Rien sur l'appareil : le second
            // serveur ne tire rien, et n'écrit rien par-dessus.
            val tirages = FakeTirageStore(epingleeDuServeur("p"))
            val attente = CompletableDeferred<Unit>()
            val faux = FauxServeurDeSuggestion(attente = attente)
            val vue = accueil(bibliotheque(), FakeHistory(emptyList()), tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals("p", vue.state.value.suggestion?.idDuServeur)

            faux.serveur.value = AUTRE_SERVEUR
            attente.complete(Unit)
            runCurrent()
            assertNull(vue.state.value.suggestion)
            assertTrue(tirages.ecrits.isEmpty())

            faux.pistes = mapOf("p" to remoteSong("p"))
            faux.serveur.value = SERVEUR_DE_TEST
            runCurrent()

            assertEquals("p", vue.state.value.suggestion?.idDuServeur)
            assertEquals(listOf("p", "p"), faux.demandesDePiste)
        }

    @Test
    fun `un tirage revenu apres un changement de serveur ne s'epingle pas sous l'ancien`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : le tirage part avec le premier serveur ; on passe au second
            // avant la réponse, qui vient donc de lui. Elle ne se montre pas, ni
            // ne s'écrit sous l'adresse du premier ; le calcul suivant tire de
            // nouveau, pour le second.
            val tirages = FakeTirageStore()
            val attente = CompletableDeferred<Unit>()
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")), attente = attente)
            val vue = accueil(bibliotheque(), FakeHistory(listOf(hierAuServeur("x"))), tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            faux.serveur.value = AUTRE_SERVEUR
            attente.complete(Unit)
            runCurrent()

            val adresses = tirages.ecrits.map { (it?.epinglee?.piste as? PisteDuServeur)?.serveur }
            assertEquals(listOf<String?>(AUTRE_SERVEUR), adresses)
            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
        }

    @Test
    fun `un tirage tombe sur l'appareil apres un changement de compte ne s'epingle pas`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : le tirage part sous le premier compte, dont le mix ne rend
            // rien, et finit sur une piste de l'appareil ; on est passé au
            // second entre-temps. Ce choix, fait d'après les réponses du
            // premier, ne s'épingle pas : le calcul suivant tire pour le second,
            // dont le mix offre « n1 ».
            val compte = MutableStateFlow<String?>(SERVEUR_DE_TEST)
            val attente = CompletableDeferred<Unit>()
            val source = object : SourceDuServeur {
                override val serveur: Flow<String?> = compte

                override suspend fun jamaisEcoutees(limite: Int): List<RemoteSong> {
                    // La requête part vers la session ouverte à son départ.
                    val vers = compte.value
                    if (vers == SERVEUR_DE_TEST) attente.await()
                    return if (vers == AUTRE_SERVEUR) listOf(remoteSong("n1")) else emptyList()
                }

                override suspend fun voisines(trackId: String, limite: Int): List<RemoteSong> = emptyList()

                override suspend fun piste(trackId: String): RemoteSong? = null
            }
            val tirages = FakeTirageStore()
            val vue = accueil(bibliotheque(song(1)), FakeHistory(listOf(hierAuServeur("x"))), tirages, serveur = source)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            compte.value = AUTRE_SERVEUR
            attente.complete(Unit)
            runCurrent()

            val ecrites = tirages.ecrits.map { it?.epinglee?.piste }
            assertEquals(listOf<Any?>(PisteDuServeur(AUTRE_SERVEUR, remoteSong("n1"))), ecrites)
            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
        }

    /** Les requêtes que le faux serveur a reçues, toutes sortes confondues. */
    private val FauxServeurDeSuggestion.demandes: Int
        get() = demandesJamais.size + demandesDeVoisines.size + demandesDePiste.size

    @Test
    fun `la bande d'un compte ne se montre plus sous un autre dont le tirage attend`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : la bande est tirée sous le premier compte ; on passe au
            // second, dont le serveur ne répond pas. Tant que son tirage attend,
            // la bande du premier ne se montre pas : le second serveur ne
            // connaît pas sa piste.
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
            val vue = accueil(bibliotheque(), FakeHistory(listOf(hierAuServeur("x"))), serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
            val avant = faux.demandes

            faux.attente = CompletableDeferred()
            faux.serveur.value = AUTRE_SERVEUR
            runCurrent()

            assertTrue(faux.demandes > avant)
            assertNull(vue.state.value.suggestion)
        }

    @Test
    fun `avec le meme compte la bande reste quand le serveur ne repond pas`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S23 : « Autre suggestion » fait tirer de nouveau, et le serveur ne
            // répond pas. Le compte n'a pas changé : la bande reste, jouable.
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
            val vue = accueil(bibliotheque(), FakeHistory(listOf(hierAuServeur("x"))), serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()
            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
            val avant = faux.demandes

            faux.attente = CompletableDeferred()
            vue.anotherSuggestion()
            runCurrent()

            assertTrue(faux.demandes > avant)
            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
        }

    @Test
    fun `au premier chargement de la bibliotheque rien n'est tire ni demande au serveur`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S8 : tant que le MediaStore n'a pas répondu, la bibliothèque paraît
            // vide ; l'épinglée de l'appareil ne cède pas pour autant au serveur.
            val pistes = MutableSharedFlow<List<Song>>()
            val magasin = LibraryStore(FakeMusicRepository(pistes), backgroundScope).also { it.load() }
            val epinglee = SuggestionEpinglee(SorteDeSuggestion.JamaisEcoutee, 1L, Raison())
            val tirages = FakeTirageStore(TirageDuJour(JOUR_DU_26, 0, epinglee))
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")))
            val vue = accueil(magasin, FakeHistory(emptyList()), tirages, serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertNull(vue.state.value.suggestion)
            assertTrue(faux.demandesJamais.isEmpty())
            assertEquals(1L, tirages.flux.value?.epinglee?.songId)

            pistes.emit(listOf(song(1), song(2)))
            runCurrent()

            assertEquals(1L, vue.state.value.suggestion?.songId)
            assertTrue(faux.demandesJamais.isEmpty())
        }

    @Test
    fun `l'accueil n'attend pas le serveur pour s'afficher`() =
        runTest(mainDispatcherRule.dispatcher) {
            // S25 : le premier tirage attend le mix ; la bibliothèque, non.
            val attente = CompletableDeferred<Unit>()
            val faux = FauxServeurDeSuggestion(jamais = listOf(remoteSong("n1")), attente = attente)
            val vue = accueil(bibliotheque(song(1)), FakeHistory(listOf(hierAuServeur("x"))), serveur = faux)
            backgroundScope.launch { vue.state.collect {} }
            runCurrent()

            assertEquals(false, vue.state.value.isLoading)
            assertEquals(1, vue.state.value.songCount)
            assertNull(vue.state.value.suggestion)

            attente.complete(Unit)
            runCurrent()

            assertEquals("n1", vue.state.value.suggestion?.idDuServeur)
        }

    private companion object {
        val LE_26_NOVEMBRE_10H: Instant = Instant.parse("2026-11-26T10:00:00Z")
        val JOUR_DU_26: Long = LocalDate.of(2026, 11, 26).toEpochDay()
        const val MINUTE_MS = 60_000L
        const val HEURE_MS = 3_600_000L
        const val JOUR_MS = 86_400_000L
        const val AUTRE_SERVEUR = "https://autre.example"
    }
}

/** Le morceau de l'appareil que la bande propose. */
private val SuggestionBand.songId: Long
    get() = (piste as PisteDeLAppareil).song.id
