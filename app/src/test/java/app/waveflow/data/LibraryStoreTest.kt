package app.waveflow.data

import app.waveflow.model.Library
import app.waveflow.model.Song
import app.waveflow.testing.FakeMusicRepository
import app.waveflow.testing.song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LibraryStoreTest {

    /**
     * Le store reçoit d'ordinaire une portée de vie du processus. En test on
     * lui donne la portée d'arrière-plan — annulée avec le test — en dispatch
     * immédiat, pour que `load()` prenne effet sans attendre.
     */
    private fun TestScope.testStoreScope(): CoroutineScope =
        backgroundScope + UnconfinedTestDispatcher(testScheduler)

    @Test
    fun `le chargement expose les morceaux et leurs regroupements`() = runTest {
        val songs = listOf(
            song(id = 1L, albumId = 100L, artistId = 10L),
            song(id = 2L, albumId = 100L, artistId = 10L),
            song(id = 3L, albumId = 200L, artistId = 20L),
        )
        val store = LibraryStore(FakeMusicRepository(flowOf(songs)), testStoreScope())

        store.load()
        advanceUntilIdle()

        val library = store.library.value
        assertEquals(false, library.isLoading)
        assertEquals(3, library.songs.size)
        assertEquals(2, library.albums.size)
        assertEquals(2, library.artists.size)
        assertEquals(songs[1], library.songsById[2L])
    }

    /** Une liste qui compte ses lectures : une vue calculée après coup la relit. */
    private class ListeComptee(private val contenu: List<Song>) : AbstractList<Song>() {
        var lectures = 0
        override val size: Int get() = contenu.size
        override fun get(index: Int): Song = contenu[index].also { lectures++ }
    }

    /** Les vues que l'écran lit pendant sa composition, sur le fil principal. */
    private fun vuesDe(library: Library) =
        listOf(library.albums, library.albumsByArtist, library.artists, library.songsByArtist)

    @Test
    fun `une bibliotheque publiee a deja ses vues rangees`() = runTest {
        val songs = ListeComptee(listOf(song(id = 1L), song(id = 2L)))
        val store = LibraryStore(FakeMusicRepository(flowOf(songs)), testStoreScope())
        store.load()
        advanceUntilIdle()

        songs.lectures = 0
        assertTrue(vuesDe(store.library.value).all { it.size == 2 })
        assertEquals(0, songs.lectures)
    }

    @Test
    fun `une relance et un echec gardent des vues deja rangees`() = runTest {
        val songs = ListeComptee(listOf(song(id = 1L), song(id = 2L)))
        val relance = CompletableDeferred<Unit>()
        var essais = 0
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    if (essais++ == 0) emit(songs) else relance.await()
                    error("illisible")
                },
            ),
            testStoreScope(),
        )
        store.load()
        advanceUntilIdle()

        assertEquals("illisible", store.library.value.errorMessage)
        songs.lectures = 0
        assertTrue(vuesDe(store.library.value).all { it.size == 2 })
        assertEquals("après l'échec", 0, songs.lectures)

        store.retry()
        advanceUntilIdle()
        assertTrue(store.library.value.isLoading)
        songs.lectures = 0
        assertTrue(vuesDe(store.library.value).all { it.size == 2 })
        assertEquals("pendant la relance", 0, songs.lectures)
    }

    @Test
    fun `seule une lecture qui en suit une autre est une relecture`() = runTest {
        val suite = CompletableDeferred<Unit>()
        var essais = 0
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    when (essais++) {
                        0 -> awaitCancellation()
                        1 -> error("illisible")
                        2 -> {
                            suite.await()
                            error("encore illisible")
                        }
                    }
                    emit(listOf(song(id = 1L)))
                },
            ),
            testStoreScope(),
        )
        store.load()
        advanceUntilIdle()
        assertEquals("la première", false, store.library.value.relecture)

        store.retry()
        advanceUntilIdle()
        assertEquals("illisible", store.library.value.errorMessage)
        assertEquals("en échec, rien ne se lit", false, store.library.value.relecture)

        store.retry()
        advanceUntilIdle()
        assertTrue(store.library.value.isLoading)
        assertTrue(store.library.value.relecture)

        // Sinon l'écran dirait « Lecture… » à la place de ce second échec.
        suite.complete(Unit)
        advanceUntilIdle()
        assertEquals("encore illisible", store.library.value.errorMessage)
        assertEquals("la relecture finit aussi en échec", false, store.library.value.relecture)

        store.retry()
        advanceUntilIdle()
        assertEquals(1, store.library.value.songs.size)
        assertEquals(false, store.library.value.relecture)
    }

    @Test
    fun `une premiere lecture relancee avant d'aboutir reste une premiere lecture`() = runTest {
        val store = LibraryStore(FakeMusicRepository(flow { awaitCancellation() }), testStoreScope())
        store.load()
        advanceUntilIdle()

        store.retry()
        advanceUntilIdle()

        assertTrue(store.library.value.isLoading)
        assertEquals(false, store.library.value.relecture)
    }

    @Test
    fun `une erreur de lecture arrete le chargement et remonte le message`() = runTest {
        val store = LibraryStore(
            FakeMusicRepository(flow { throw SecurityException("permission révoquée") }),
            testStoreScope(),
        )

        store.load()
        advanceUntilIdle()

        val library = store.library.value
        assertEquals(false, library.isLoading)
        assertEquals("permission révoquée", library.errorMessage)
    }

    @Test
    fun `charger deux fois n'interroge la source qu'une fois`() = runTest {
        var subscriptions = 0
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    subscriptions++
                    emit(listOf(song(id = 1L)))
                    // Comme le vrai dépôt, adossé à un ContentObserver : le
                    // flux reste ouvert au lieu de se terminer.
                    awaitCancellation()
                },
            ),
            testStoreScope(),
        )

        store.load()
        store.load()
        advanceUntilIdle()

        assertEquals(
            "c'est tout l'intérêt du store partagé : une seule requête MediaStore",
            1,
            subscriptions,
        )
    }

    /** Un appareil qui tient un morceau, et ne le montre qu'avec l'accès, comme le MediaStore. */
    private class AppareilGarde(portee: CoroutineScope, echoue: Boolean = false) {
        var accorde = false
        var lectures = 0
        val suite = CompletableDeferred<Unit>()
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    lectures++
                    if (!accorde && echoue) throw SecurityException("refusé")
                    if (accorde) suite.await()
                    emit(if (accorde) listOf(song(id = 1L)) else emptyList())
                    awaitCancellation()
                },
            ),
            portee,
            accesAccorde = { accorde },
        )
    }

    @Test
    fun `l'acces accorde refait la lecture commencee sans lui, une seule fois`() = runTest {
        val appareil = AppareilGarde(testStoreScope())
        val store = appareil.store
        // Le service, démarré avant l'accord.
        store.load()
        store.load()
        advanceUntilIdle()
        assertEquals("sans accès, rien à refaire", 1, appareil.lectures)

        appareil.accorde = true
        store.load()
        advanceUntilIdle()
        assertTrue(store.library.value.isLoading)
        assertEquals("celle-ci se fait avec l'accès", false, store.library.value.sansAcces)
        assertTrue("les lignes du serveur restent sous « Tout »", store.library.value.relecture)

        appareil.suite.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, store.library.value.songs.size)
        assertEquals(false, store.library.value.isLoading)

        // Chaque écran gardé le redemande.
        store.load()
        advanceUntilIdle()
        assertEquals(2, appareil.lectures)
    }

    @Test
    fun `lue sans l'acces, la bibliotheque ne se dit ni vide ni en echec`() = runTest {
        for (echoue in listOf(false, true)) {
            val store = AppareilGarde(testStoreScope(), echoue).store
            store.load()
            advanceUntilIdle()

            val library = store.library.value
            assertTrue(library.sansAcces)
            assertTrue("reste à lire", library.isLoading)
            assertTrue("l'écran a déjà montré le serveur", library.relecture)
            assertEquals(false, library.isEmpty)
            assertEquals(null, library.errorMessage)
        }
    }

    @Test
    fun `load repart apres une observation terminee en erreur`() = runTest {
        var attempts = 0
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    attempts++
                    if (attempts == 1) throw SecurityException("permission révoquée")
                    emit(listOf(song(id = 1L)))
                },
            ),
            testStoreScope(),
        )

        store.load()
        advanceUntilIdle()

        // La permission est ré-accordée depuis les paramètres : la porte
        // rappelle load(), qui ne doit pas se croire encore en cours.
        store.load()
        advanceUntilIdle()

        assertEquals(2, attempts)
        assertEquals(null, store.library.value.errorMessage)
        assertEquals(1, store.library.value.songs.size)
    }

    @Test
    fun `retry relance la lecture apres une erreur`() = runTest {
        var attempts = 0
        val store = LibraryStore(
            FakeMusicRepository(
                flow {
                    attempts++
                    if (attempts == 1) throw SecurityException("permission révoquée")
                    emit(listOf(song(id = 1L)))
                },
            ),
            testStoreScope(),
        )

        store.load()
        advanceUntilIdle()
        assertTrue(store.library.value.errorMessage != null)

        store.retry()
        advanceUntilIdle()

        val library = store.library.value
        assertEquals(null, library.errorMessage)
        assertEquals(1, library.songs.size)
    }
}
