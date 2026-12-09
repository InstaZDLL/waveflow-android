package app.waveflow.data

import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.model.RemoteReplayGain
import app.waveflow.model.RemoteSong
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.Raison
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.suggestion.SuggestionEpinglee
import app.waveflow.suggestion.TirageDuJour
import app.waveflow.suggestion.apresUnAppui
import app.waveflow.suggestion.epingler
import app.waveflow.suggestion.pour
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/**
 * Le tirage de la suggestion du jour, tel qu'il survit au redémarrage (S9 à S11
 * de `docs/suggestion-du-jour.md`).
 *
 * Le vrai DataStore sur un vrai fichier, comme pour les préférences ; Robolectric
 * pour que le journal des échecs n'y lève pas.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TirageStoreTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private val fichier: File get() = File(dossier.root, "suggestion_du_jour.preferences_pb")

    private val epinglee = SuggestionEpinglee(
        sorte = SorteDeSuggestion.Oubliee,
        songId = 42,
        raison = Raison(ecoutes = 7, derniereEcouteMs = 1_700_000_000_000, artisteAncre = "Nina Simone"),
    )

    /** Un magasin ouvert sur le fichier du test, refermé ensuite : un redémarrage entre deux appels. */
    private suspend fun <T> avecUnMagasin(bloc: suspend (DataStoreTirageStore, Fichier) -> T): T {
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = portee) { fichier }
            return bloc(DataStoreTirageStore(dataStore), Fichier { dataStore.edit(it) })
        } finally {
            portee.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    /** Écrire dans le fichier par-dessous le magasin, comme une autre version l'aurait fait. */
    private fun interface Fichier {
        suspend fun ecrire(transform: suspend (MutablePreferences) -> Unit)
    }

    @Test
    fun `sans rien d'enregistre il n'y a pas de tirage`() = runTest {
        assertNull(avecUnMagasin { magasin, _ -> magasin.tirage.first() })
    }

    @Test
    fun `le tirage et sa raison survivent au redemarrage`() = runTest {
        val tirage = TirageDuJour(jour = 20_418, essais = 2, epinglee = epinglee)
        avecUnMagasin { magasin, _ -> magasin.modifier { tirage } }

        assertEquals(tirage, avecUnMagasin { magasin, _ -> magasin.tirage.first() })
    }

    @Test
    fun `un nouvel enregistrement ne garde rien de l'ancienne raison`() = runTest {
        // Les champs de la raison sont facultatifs : une épinglée qui n'en a pas
        // ne doit pas hériter de ceux de la précédente.
        val sansRaison = TirageDuJour(20_419, 0, SuggestionEpinglee(SorteDeSuggestion.JamaisEcoutee, 7, Raison()))
        avecUnMagasin { magasin, _ ->
            magasin.modifier { TirageDuJour(20_418, 2, epinglee) }
            magasin.modifier { sansRaison }
        }

        assertEquals(sansRaison, avecUnMagasin { magasin, _ -> magasin.tirage.first() })
    }

    @Test
    fun `une sorte inconnue ou un nom demesure n'epinglent rien`() = runTest {
        val relu = avecUnMagasin { magasin, fichier ->
            magasin.modifier { TirageDuJour(20_418, 1, epinglee) }
            // Une version future aurait ajouté une sorte.
            fichier.ecrire { it[stringPreferencesKey("sorte")] = "Radio" }
            magasin.tirage.first()
        }
        assertEquals(TirageDuJour(20_418, 1, null), relu)

        val demesure = avecUnMagasin { magasin, fichier ->
            magasin.modifier { TirageDuJour(20_418, 1, epinglee) }
            fichier.ecrire { it[stringPreferencesKey("artiste_ancre")] = "x".repeat(10_000) }
            magasin.tirage.first()
        }
        assertNull(demesure?.epinglee?.raison?.artisteAncre)
        assertEquals(42L, demesure?.epinglee?.songId)
    }

    /** Une piste du serveur, avec tout ce que la bande et le lecteur en lisent (S23). */
    private val duServeur = SuggestionEpinglee(
        sorte = SorteDeSuggestion.JamaisEcoutee,
        piste = PisteDuServeur(
            serveur = "https://musique.example",
            song = RemoteSong(
                id = "8f1c-2a",
                title = "Ailleurs",
                album = "Bleu",
                albumId = "album-1",
                artist = "Nina Simone",
                trackNumber = null,
                durationMs = 245_000L,
                artworkUri = "https://musique.example/api/v2/artwork/abc".toUri(),
                replayGain = RemoteReplayGain(
                    trackGainDb = -6.5,
                    trackPeak = 0.98,
                    albumGainDb = -7.0,
                    albumPeak = 0.99,
                ),
            ),
        ),
        raison = Raison(ajouteeMs = 1_700_000_000_000),
    )

    @Test
    fun `l'epinglee du serveur ecrite sous l'ancienne cle reste celle de son compte`() = runTest {
        // Avant que la clé ne prenne l'adresse normalisée, une adresse saisie
        // avec un « / » final l'y gardait. Relue telle quelle, l'épinglée ne
        // serait plus reconnue par la session du même compte.
        val ancienne = duServeur.copy(
            piste = (duServeur.piste as PisteDuServeur).copy(serveur = "https://musique.example/#alice"),
        )
        avecUnMagasin { magasin, _ ->
            magasin.modifier { TirageDuJour(jour = 20_418, essais = 0, epinglee = ancienne) }
        }

        val relue = avecUnMagasin { magasin, _ -> magasin.tirage.first() }?.epinglee?.piste as PisteDuServeur
        assertEquals(cleDuCompte("https://musique.example", "alice"), relue.serveur)
        assertEquals("https://musique.example#alice", relue.serveur)
    }

    @Test
    fun `l'epinglee du serveur survit au redemarrage, entiere`() = runTest {
        // S23 : de quoi redessiner la bande et jouer la piste sans réseau.
        val tirage = TirageDuJour(jour = 20_418, essais = 0, epinglee = duServeur)
        avecUnMagasin { magasin, _ -> magasin.modifier { tirage } }

        assertEquals(tirage, avecUnMagasin { magasin, _ -> magasin.tirage.first() })
    }

    @Test
    fun `une piste du serveur sans adresse lisible n'epingle rien, un album demesure se tait`() = runTest {
        val sansAdresse = avecUnMagasin { magasin, fichier ->
            magasin.modifier { TirageDuJour(20_418, 0, duServeur) }
            fichier.ecrire { it[stringPreferencesKey("serveur")] = "x".repeat(10_000) }
            magasin.tirage.first()
        }
        assertEquals(TirageDuJour(20_418, 0, null), sansAdresse)

        val albumDemesure = avecUnMagasin { magasin, fichier ->
            magasin.modifier { TirageDuJour(20_418, 0, duServeur) }
            fichier.ecrire { it[stringPreferencesKey("album")] = "x".repeat(10_000) }
            magasin.tirage.first()
        }
        val piste = albumDemesure?.epinglee?.piste as? PisteDuServeur
        assertNull(piste?.song?.album)
        assertEquals("Ailleurs", piste?.song?.title)
    }

    @Test
    fun `un titre demesure du serveur est borne a l'ecriture, et l'epinglee survit`() = runTest {
        val long = "x".repeat(600)
        val piste = duServeur.piste as PisteDuServeur
        val avecTitreLong = duServeur.copy(piste = piste.copy(song = piste.song.copy(title = long)))

        val relu = avecUnMagasin { magasin, _ ->
            magasin.modifier { TirageDuJour(20_418, 0, avecTitreLong) }
            magasin.tirage.first()
        }

        assertEquals(long.take(512), (relu?.epinglee?.piste as? PisteDuServeur)?.song?.title)
    }

    @Test
    fun `une cle d'un autre type ne leve pas`() = runTest {
        val relu = avecUnMagasin { magasin, fichier ->
            fichier.ecrire { it[stringPreferencesKey("jour")] = "hier" }
            magasin.tirage.first()
        }
        assertNull(relu)

        val autre = avecUnMagasin { magasin, fichier ->
            fichier.ecrire { it.clear() }
            fichier.ecrire { it[longPreferencesKey("jour")] = 20_418 }
            magasin.tirage.first()
        }
        // Le jour sans les appuis : illisible, le jour reprend à zéro.
        assertNull(autre)
    }

    @Test
    fun `un tirage d'un autre jour est perime`() {
        // S10
        val hier = TirageDuJour(20_417, 3, epinglee)
        assertEquals(TirageDuJour(20_418), hier.pour(20_418))
        assertEquals(hier, hier.pour(20_417))
        assertEquals(TirageDuJour(20_418), null.pour(20_418))
    }

    @Test
    fun `un appui ajoute un essai et efface l'epinglee, meme le lendemain`() {
        // S11
        assertEquals(TirageDuJour(20_418, 4), TirageDuJour(20_418, 3, epinglee).apresUnAppui(20_418))
        assertEquals(TirageDuJour(20_418, 1), TirageDuJour(20_417, 3, epinglee).apresUnAppui(20_418))
        assertEquals(TirageDuJour(20_418, 1), null.apresUnAppui(20_418))
    }

    @Test
    fun `un tirage ne s'epingle que sur l'etat d'ou il vient`() {
        // S11 : le tirage a été fait sur (20 418, 0, rien) ; un appui l'a précédé
        // dans le fichier. L'écriture du tirage ne doit pas le défaire.
        val depuis = TirageDuJour(20_418, 0)
        val apresLAppui = TirageDuJour(20_418, 1)

        assertEquals(apresLAppui, apresLAppui.epingler(depuis, epinglee, aujourdhui = 20_418))
        assertEquals(TirageDuJour(20_418, 0, epinglee), depuis.epingler(depuis, epinglee, aujourdhui = 20_418))
        // Rien d'enregistré, ou un tirage d'hier : c'est bien le premier du jour.
        assertEquals(TirageDuJour(20_418, 0, epinglee), null.epingler(depuis, epinglee, aujourdhui = 20_418))
        assertEquals(
            TirageDuJour(20_418, 0, epinglee),
            TirageDuJour(20_417, 5).epingler(depuis, epinglee, aujourdhui = 20_418),
        )
    }

    @Test
    fun `le tirage de la veille n'ecrase pas un appui du lendemain`() {
        // Tiré à 23 h 59 min 59 s, écrit après un appui fait à minuit passé.
        val lendemain = TirageDuJour(20_419, 1)

        assertEquals(lendemain, lendemain.epingler(TirageDuJour(20_418), epinglee, aujourdhui = 20_419))
    }

    @Test
    fun `un tirage fait pour un jour pas encore arrive ne s'ecrit pas`() {
        // Tiré pour le 20 419, l'horloge est revenue au 20 418 avant l'écriture :
        // l'écrire effacerait les trois appuis du jour.
        val duJour = TirageDuJour(20_418, 3)

        assertEquals(duJour, duJour.epingler(TirageDuJour(20_419), epinglee, aujourdhui = 20_418))
    }

    @Test
    fun `un tirage date d'un jour pas encore arrive est perime`() {
        // L'horloge avançait d'un jour, puis a été remise à l'heure : croire ce
        // tirage bloquerait toute épinglée jusqu'à demain.
        val enAvance = TirageDuJour(20_419, 3)

        assertEquals(
            TirageDuJour(20_418, 0, epinglee),
            enAvance.epingler(TirageDuJour(20_418), epinglee, aujourdhui = 20_418),
        )
    }

    @Test
    fun `l'appui suivi de l'ecriture du tirage precedent garde l'appui, sur le vrai fichier`() = runTest {
        val relu = avecUnMagasin { magasin, _ ->
            val depuis = TirageDuJour(20_418, 0)
            magasin.modifier { it.apresUnAppui(20_418) }
            magasin.modifier { it.epingler(depuis, epinglee, aujourdhui = 20_418) }
            magasin.tirage.first()
        }

        assertEquals(TirageDuJour(20_418, 1), relu)
    }

    /**
     * Un DataStore dont les [echecs] premières lectures échouent, comme un disque
     * momentanément indisponible, puis qui se lit et s'écrit normalement.
     */
    private class DataStoreCapricieux(private var echecs: Int) : DataStore<Preferences> {
        private val contenu = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = flow {
            if (echecs > 0) {
                echecs--
                throw IOException("disque indisponible")
            }
            emitAll(contenu)
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(contenu.value).also { contenu.value = it }
    }

    @Test
    fun `une ecriture reussie apres une lecture abandonnee parvient a l'accueil`() = runTest {
        // Quatre lectures en échec épuisent les reprises ; « Autre suggestion »
        // s'écrit ensuite sans peine. La bande doit le voir, sans attendre un
        // retour sur l'accueil.
        val magasin = DataStoreTirageStore(DataStoreCapricieux(echecs = 4))
        val vus = mutableListOf<TirageDuJour?>()
        backgroundScope.launch { magasin.tirage.collect { vus += it } }
        advanceTimeBy(SECONDE_MS)
        runCurrent()
        assertNull(vus.last())

        magasin.modifier { it.apresUnAppui(20_418) }
        runCurrent()

        assertEquals(TirageDuJour(20_418, 1), vus.last())
    }

    private companion object {
        const val SECONDE_MS = 1_000L
    }
}
