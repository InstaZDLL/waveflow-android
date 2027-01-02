package app.waveflow.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.ChangementPerso
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.EcouteEnAttenteEntity
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.FavoriEntity
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.local.WaveFlowDatabase
import app.waveflow.model.ServerSession
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import app.waveflow.testing.FausseMusiqueGardee
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.Collections

/**
 * La relève des données personnelles face à un serveur de test qui répond
 * comme `waveflow-server` (`docs/donnees-personnelles.md`, D1 à D13).
 *
 * La projection est la vraie base Room, dans le fichier de l'application
 * ([WaveFlowDatabase.build]), et les requêtes partent par le vrai client HTTP.
 */
@RunWith(RobolectricTestRunner::class)
class ReleveDesDonneesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var base: WaveFlowDatabase
    private val dao: DonneesPersoDao get() = base.donneesPersoDao()

    /** Ce que le serveur a reçu, dans l'ordre. */
    private val recues: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())

    /**
     * Ce que le serveur rend, selon le jeton (un par compte) et la requête :
     * `null` pour la réponse par défaut, un instantané vide et un journal vide.
     */
    @Volatile
    private var repondre: (jeton: String, requete: RecordedRequest) -> MockResponse? = { _, _ -> null }

    /** Le curseur que la base portait quand l'accusé est arrivé, et celui qu'il annonçait. */
    private val accuses: MutableList<Pair<Long?, Long>> = Collections.synchronizedList(mutableListOf())

    /** L'appareil que chaque accusé nommait. */
    private val appareilsAccuses: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Le compte dont [accuses] lit le curseur. */
    @Volatile
    private var compteAccuse: String? = null

    @Before
    fun setUp() {
        effacerLaBase()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recues += request
                val jeton = request.getHeader("Authorization").orEmpty().removePrefix("Bearer ")
                val chemin = request.requestUrl!!.encodedPath
                if (chemin.endsWith("/api/v2/sync/ack")) {
                    val corps = JSONObject(request.body.readUtf8())
                    val annonce = corps.getLong("cursor")
                    appareilsAccuses += corps.getString("device_id")
                    val ecrit = compteAccuse?.let { runBlocking { dao.curseur(it) } }
                    accuses += ecrit to annonce
                    return MockResponse().setResponseCode(204)
                }
                repondre(jeton, request)?.let { return it }
                return when {
                    chemin.endsWith("/api/v2/sync/snapshot") -> json(instantane(curseur = 0))
                    chemin.endsWith("/api/v2/sync/changes") -> json(page(suivant = curseurDe(request)))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        base = WaveFlowDatabase.build(context)
    }

    @After
    fun tearDown() {
        base.close()
        server.shutdown()
        effacerLaBase()
    }

    @Test
    fun `la premiere releve prend l'instantane, sans ce que le client ne garde pas, puis le journal`() = runTest {
        repondre = { _, requete ->
            if (requete.path!!.contains("snapshot")) json(INSTANTANE_COMPLET) else null
        }
        val releve = releve()

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        val compte = compteDe("admin")
        // Le favori d'une sorte inconnue ne se garde pas (D23).
        assertEquals(
            listOf("album" to ALBUM, "track" to PISTE),
            dao.observerFavoris(compte).first().map { it.sorte to it.entiteId },
        )
        assertEquals(4, dao.observerNotes(compte).first().single().note)
        // Le signal « en cours » ne fait pas partie de l'historique (D7).
        assertEquals(listOf(2_000L), dao.observerHistorique(compte, 50).first().map { it.joueLeMs })
        assertEquals(754_000L, dao.signet(compte, PISTE)!!.positionMs)
        // La piste du signet donne sa fiche (D27).
        assertEquals("Aube Grise", dao.fiche(compte, "track", PISTE)!!.titre)
        assertEquals(42L, dao.curseur(compte))
        // Le journal est lu depuis le curseur de l'instantané.
        assertTrue(recues.any { it.path == "/api/v2/sync/changes?after=42&limit=500" })
    }

    @Test
    fun `une page relue ne change rien a la projection`() = runTest {
        // Le même journal, quel que soit le curseur demandé : la seconde
        // relève reçoit exactement la page déjà appliquée (D4).
        repondre = { _, requete ->
            if (requete.path!!.contains("changes")) json(PAGE_DE_CHANGEMENTS) else null
        }
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 5))
        releve.releve()
        val avant = projection(compte)

        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 5))
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(avant, projection(compte))
        assertEquals(1, avant.historique.size)
        assertEquals(10L, dao.curseur(compte))
    }

    @Test
    fun `l'accuse part apres l'ecriture du curseur qu'il annonce`() = runTest {
        repondre = { _, requete ->
            if (requete.path!!.contains("changes")) json(PAGE_DE_CHANGEMENTS) else null
        }
        val releve = releve()
        val compte = compteDe("admin")
        compteAccuse = compte
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 5))

        releve.releve()

        // Quand l'accusé arrive, la base porte déjà le curseur qu'il annonce (D13).
        assertEquals(listOf<Pair<Long?, Long>>(10L to 10L), accuses.toList())
        assertEquals(listOf("appareil-1"), appareilsAccuses.toList())
    }

    @Test
    fun `l'accuse part pour le dernier curseur ecrit, meme si la page suivante echoue`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        compteAccuse = compte
        repondre = { _, requete ->
            // L'instantané s'écrit, puis le journal ne répond plus.
            if (requete.path!!.contains("changes")) MockResponse().setResponseCode(500) else null
        }

        assertEquals(ReleveDesDonnees.Issue.Echec, releve.releve())
        // La relève suivante n'avance plus : elle n'accuse pas deux fois.
        repondre = { _, _ -> null }
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(listOf<Pair<Long?, Long>>(0L to 0L), accuses.toList())
    }

    @Test
    fun `l'accuse part aussi quand la page suivante est illisible`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        compteAccuse = compte
        repondre = { _, requete ->
            // L'instantané s'écrit, puis le journal répond un corps illisible.
            if (requete.path!!.contains("changes")) json("{pas du json") else null
        }

        // La panne repart vers l'appelant, qui la tait (releveGardee)…
        assertTrue(runCatching { releve.releve() }.isFailure)
        // … mais l'instantané écrit a été accusé, une fois.
        repondre = { _, _ -> null }
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(listOf<Pair<Long?, Long>>(0L to 0L), accuses.toList())
    }

    @Test
    fun `les ecritures remises quittent l'affichage avec la derniere page de la releve qui les ramene`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        val ecritures = base.ecrituresEnAttenteDao()
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        // Une plus ancienne, pas encore remise : elle reste.
        ecritures.ajouter(ecritureDe(compte), plafond = 10)
        ecritures.ajouter(ecritureDe(compte, cible = "bookmark:$PISTE"), plafond = 10)
        ecritures.marquerRemise(ecritures.toutes().last().id)
        val pendantLaPremierePage = mutableListOf<Int>()
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(
                    """{"changes":[],"next_cursor":5,"has_more":true}""",
                )
                "/api/v2/sync/changes?after=5&limit=500" -> {
                    // La première page ne porte peut-être pas encore l'écriture remise.
                    pendantLaPremierePage += runBlocking { ecritures.toutes().size }
                    json(page(suivant = 8))
                }
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(listOf(2), pendantLaPremierePage)
        assertEquals(listOf("favorite:track:$PISTE"), ecritures.toutes().map { it.cible })
    }

    @Test
    fun `une playlist relue emporte ses ecritures remises, meme si la page suivante echoue`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        val ecritures = base.ecrituresEnAttenteDao()
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        // Un retrait remis : la playlist relue le porte déjà, la superposition ne le rejoue pas.
        ecritures.ajouter(ecritureDe(compte, cible = "playlist:$PLAYLIST:retrait:1"), plafond = 10)
        ecritures.marquerRemise(ecritures.toutes().last().id)
        // Remise aussi, mais d'une autre cible : elle attend la dernière page.
        ecritures.ajouter(ecritureDe(compte, cible = "bookmark:$PISTE"), plafond = 10)
        ecritures.marquerRemise(ecritures.toutes().last().id)
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(
                    """{"changes":[${changementDePlaylist()}],"next_cursor":5,"has_more":true}""",
                )
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                "/api/v2/sync/changes?after=5&limit=500" -> erreur(500, "internal")
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.Echec, releve.releve())

        assertEquals(5L, dao.curseur(compte))
        assertEquals(listOf("bookmark:$PISTE"), ecritures.toutes().map { it.cible })
    }

    @Test
    fun `une ecoute du journal sans submission est illisible`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            when {
                requete.path == "/api/v2/sync/changes?after=3&limit=500" -> json(
                    page(
                        suivant = 7,
                        """{"entity_type":"scrobble","entity_id":"$PISTE","action":"append",""" +
                            """"payload":{"track_id":"$PISTE","played_at":9},"changed_at":9}""",
                    ),
                )
                requete.path!!.contains("snapshot") -> json(INSTANTANE_COMPLET)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        // Rien ne dit qu'elle est terminée : la projection se reprend d'un instantané (D4, D7).
        assertTrue(recues.any { it.path!!.contains("snapshot") })
        assertEquals(listOf(2_000L), dao.observerHistorique(compte, 50).first().map { it.joueLeMs })
    }

    @Test
    fun `une releve dont le compte est efface pendant la requete jette la reponse et n'accuse rien`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        repondre = { _, requete ->
            if (requete.path!!.contains("snapshot")) {
                // L'utilisateur efface ses données pendant que l'instantané arrive (D6).
                runBlocking { releve.effacerLeCompte(compte) }
                json(INSTANTANE_COMPLET)
            } else {
                null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.Echec, releve.releve())

        assertTrue(dao.observerFavoris(compte).first().isEmpty())
        assertNull(dao.curseur(compte))
        assertTrue(recues.none { it.path == "/api/v2/sync/ack" })
    }

    @Test
    fun `les fiches du catalogue ne se rangent que sous le compte ouvert, et plus apres la deconnexion`() = runTest {
        val session = sessionOuverte()
        val releve = releve(session)
        val admin = compteDe("admin")
        val bruno = compteDe("bruno")

        releve.rangerLesFiches(
            admin,
            releve.effacement(admin),
            listOf(FicheEntity(admin, "track", PISTE, titre = "Ouvert"), FicheEntity(bruno, "track", PISTE)),
        )
        releve.rangerLesFiches(bruno, releve.effacement(bruno), listOf(FicheEntity(bruno, "album", ALBUM)))
        val avant = releve.effacement(admin)
        session.disconnect()
        // La réponse d'une requête partie avant la déconnexion (D8 bis).
        releve.rangerLesFiches(admin, avant, listOf(FicheEntity(admin, "album", ALBUM, titre = "Tardive")))

        assertEquals("Ouvert", dao.fiche(admin, "track", PISTE)?.titre)
        assertNull(dao.fiche(bruno, "track", PISTE))
        assertNull(dao.fiche(bruno, "album", ALBUM))
        assertNull(dao.fiche(admin, "album", ALBUM))
    }

    @Test
    fun `une fiche d'une requete partie avant l'effacement ne se range pas apres la reconnexion`() = runTest {
        val releve = releve()
        val admin = compteDe("admin")
        val avant = releve.effacement(admin)

        // « Se déconnecter et effacer », puis le même compte se reconnecte :
        // la session de test reste ouverte sous lui.
        releve.effacerLeCompte(admin)

        assertFalse(releve.rangerLesFiches(admin, avant, listOf(FicheEntity(admin, "album", ALBUM, titre = "Tardive"))))
        assertNull(dao.fiche(admin, "album", ALBUM))
        assertTrue(releve.rangerLesFiches(admin, releve.effacement(admin), listOf(FicheEntity(admin, "album", ALBUM))))
    }

    @Test
    fun `un curseur expire fait remplacer la projection par un instantane`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        dao.insererFavoris(listOf(FavoriEntity(compte, "track", PERIME, poseLeMs = 1)))
        repondre = { _, requete ->
            when {
                requete.path == "/api/v2/sync/changes?after=3&limit=500" ->
                    erreur(409, "cursor_expired")
                requete.path!!.contains("snapshot") -> json(INSTANTANE_COMPLET)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(setOf(PISTE, ALBUM), dao.observerFavoris(compte).first().map { it.entiteId }.toSet())
        assertEquals(42L, dao.curseur(compte))
    }

    @Test
    fun `un 409 d'un autre code n'est qu'un echec, la projection reste`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        dao.insererFavoris(listOf(FavoriEntity(compte, "track", PERIME, poseLeMs = 1)))
        repondre = { _, requete -> if (requete.path!!.contains("changes")) erreur(409, "conflict") else null }

        assertEquals(ReleveDesDonnees.Issue.Echec, releve.releve())

        assertEquals(listOf(PERIME), dao.observerFavoris(compte).first().map { it.entiteId })
        assertEquals(3L, dao.curseur(compte))
        assertTrue(recues.none { it.path!!.contains("snapshot") })
    }

    @Test
    fun `un changement connu illisible fait reprendre un instantane, un inconnu passe`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            when {
                requete.path == "/api/v2/sync/changes?after=3&limit=500" -> json(
                    page(
                        suivant = 7,
                        ignore("playlist"),
                        // Une note sans sa valeur : la projection ne peut plus être sûre (D4).
                        """{"entity_type":"rating","entity_id":"$PISTE","action":"upsert",""" +
                            """"payload":{"entity_type":"track","entity_id":"$PISTE"},"changed_at":1}""",
                    ),
                )
                requete.path!!.contains("snapshot") -> json(INSTANTANE_COMPLET)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertTrue(recues.any { it.path!!.contains("snapshot") })
        assertEquals(42L, dao.curseur(compte))
    }

    @Test
    fun `les changements d'une sorte que le client ne garde pas s'ignorent et le curseur avance`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            if (requete.path == "/api/v2/sync/changes?after=3&limit=500") {
                json(
                    page(
                        suivant = 8,
                        ignore("queue"),
                        // Un corps qui n'est pas un objet ne fait pas rejeter la page.
                        """{"entity_type":"share","entity_id":"s1","action":"delete","payload":null,"changed_at":1}""",
                    ),
                )
            } else {
                null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(8L, dao.curseur(compte))
        assertTrue(recues.none { it.path!!.contains("snapshot") })
    }

    @Test
    fun `chaque compte garde ce qu'il a recu, et l'effacement d'un compte ne touche que lui`() = runTest {
        // Deux comptes d'un même serveur, et le même nom sur un autre serveur
        // (le même hôte, sous un autre chemin) : trois clés (D1).
        val ailleurs = server.url("/ailleurs").toString().trimEnd('/')
        repondre = { jeton, requete ->
            if (requete.path!!.contains("snapshot")) {
                val favori = when {
                    requete.path!!.startsWith("/ailleurs/") -> ARTISTE
                    jeton == "wfa_bruno" -> ALBUM
                    else -> PISTE
                }
                val entree = """{"entity_type":"track","entity_id":"$favori","starred_at":1}"""
                json(instantane(curseur = 1, favoris = entree))
            } else {
                null
            }
        }
        releve(sessionOuverte("admin")).releve()
        releve(sessionOuverte("bruno")).releve()
        val releveAilleurs = releve(sessionOuverte("admin", ailleurs))
        releveAilleurs.releve()
        val admin = compteDe("admin")
        val bruno = compteDe("bruno")
        val adminAilleurs = cleDuCompte(ailleurs, "admin")
        base.ecrituresEnAttenteDao().ajouter(ecritureDe(admin), plafond = 10)
        base.ecrituresEnAttenteDao().ajouter(ecritureDe(bruno), plafond = 10)
        base.ecoutesEnAttenteDao().ajouter(
            EcouteEnAttenteEntity(operationId = "e", compte = admin, trackId = PISTE, playedAtMs = 1),
            plafond = 10,
        )

        assertEquals(listOf(PISTE), dao.observerFavoris(admin).first().map { it.entiteId })
        assertEquals(listOf(ALBUM), dao.observerFavoris(bruno).first().map { it.entiteId })
        assertEquals(listOf(ARTISTE), dao.observerFavoris(adminAilleurs).first().map { it.entiteId })

        releveAilleurs.effacerLeCompte(admin)

        assertTrue(dao.observerFavoris(admin).first().isEmpty())
        assertNull(dao.curseur(admin))
        assertTrue(base.ecrituresEnAttenteDao().observer(admin).first().isEmpty())
        assertEquals(listOf(ALBUM), dao.observerFavoris(bruno).first().map { it.entiteId })
        assertEquals(1L, dao.curseur(bruno))
        assertEquals(1, base.ecrituresEnAttenteDao().observer(bruno).first().size)
        assertEquals(listOf(ARTISTE), dao.observerFavoris(adminAilleurs).first().map { it.entiteId })
        // Les écoutes en attente sont des écoutes faites : elles restent (D8 bis).
        assertEquals(1, base.ecoutesEnAttenteDao().toutes().size)
    }

    @Test
    fun `un jeton refuse se renouvelle et la releve fait un second essai`() = runTest {
        repondre = { jeton, _ -> if (jeton == "wfa_admin") erreur(401, "unauthorized") else null }
        val releve = releve()

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(0L, dao.curseur(compteDe("admin")))
        assertEquals(listOf("wfa_admin", "wfa_1"), jetonsDesInstantanes())
    }

    @Test
    fun `l'instantane projette les playlists du compte, doublons et fiches compris`() = runTest {
        repondre = { _, requete ->
            if (requete.path!!.contains("snapshot")) json(instantaneAvecPlaylist(curseur = 42)) else null
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve().releve())

        val lue = base.playlistsDuServeurDao().lire(compteDe("admin")) { emptyList() }
        assertEquals("Route", lue.playlists.single().nom)
        assertEquals(listOf(PISTE, ALBUM, PISTE), lue.pistes.sortedBy { it.rang }.map { it.trackId })
        assertEquals(setOf("Aube Grise", "Midi"), lue.fiches.map { it.titre }.toSet())
    }

    @Test
    fun `un changement de playlist du journal la relit une fois par page`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(
                    page(suivant = 8, changementDePlaylist(), changementDePlaylist()),
                )
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(1, recues.count { it.path == "/api/v2/playlists/$PLAYLIST" })
        val lue = base.playlistsDuServeurDao().lire(compte) { emptyList() }
        assertEquals("Route", lue.playlists.single().nom)
        assertEquals(listOf(PISTE, ALBUM, PISTE), lue.pistes.sortedBy { it.rang }.map { it.trackId })
        assertEquals(8L, dao.curseur(compte))
    }

    @Test
    fun `une playlist qui revient dans une page ne se remplace qu'une fois`() = runTest {
        val appliques = Collections.synchronizedList(mutableListOf<ChangementPerso>())
        val reelle = dao
        val espion = object : DonneesPersoDao by reelle {
            override suspend fun appliquer(
                compte: String,
                curseur: Long,
                changements: List<ChangementPerso>,
                remisesJusqua: Long?,
                remisesRelues: Long?,
            ) {
                appliques += changements
                reelle.appliquer(compte, curseur, changements, remisesJusqua, remisesRelues)
            }
        }
        val releve = ReleveDesDonnees(dao = espion, api = HttpSynchroApi(), session = sessionOuverte())
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(
                    page(suivant = 8, changementDePlaylist(), changementDePlaylist(), changementDePlaylist()),
                )
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        // Relue une fois, elle porte déjà ses changements suivants : la remplacer
        // trois fois retirerait et réinsérerait trois fois toute la playlist.
        assertEquals(1, appliques.count { it is ChangementPerso.PlaylistRemplacee })
        assertEquals("Route", base.playlistsDuServeurDao().lire(compte) { emptyList() }.playlists.single().nom)
    }

    @Test
    fun `une playlist que le serveur ne rend plus quitte la projection`() = runTest {
        repondre = { _, requete ->
            if (requete.path!!.contains("snapshot")) json(instantaneAvecPlaylist(curseur = 3)) else null
        }
        val releve = releve()
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())
        val compte = compteDe("admin")
        repondre = { _, requete ->
            if (requete.path == "/api/v2/sync/changes?after=3&limit=500") {
                json(page(suivant = 8, changementDePlaylist()))
            } else {
                null
            }
        }

        // Le serveur répond 404 par défaut : elle n'est plus visible du compte.
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertTrue(base.playlistsDuServeurDao().lire(compte) { emptyList() }.playlists.isEmpty())
        assertEquals(8L, dao.curseur(compte))
    }

    @Test
    fun `une relecture de playlist en echec fait echouer la page, sans avancer le curseur`() = runTest {
        val releve = releve()
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(page(suivant = 8, changementDePlaylist()))
                "/api/v2/playlists/$PLAYLIST" -> erreur(500, "internal")
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.Echec, releve.releve())

        assertEquals(3L, dao.curseur(compte))
    }

    // La musique gardée (HO4 de `docs/hors-ligne.md`)

    @Test
    fun `la derniere liste d'une playlist se range avant le curseur`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        val curseurs = mutableListOf<Long?>()
        musique.avant = { curseurs += dao.curseur(compte) }
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" ->
                    json(page(suivant = 8, changementDePlaylist(), changementDePlaylist(ALBUM, PISTE)))
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(
            listOf("listes {$PLAYLIST=[$PISTE], $PLAYLIST=[$ALBUM, $PISTE]}", "playlists [$PLAYLIST], sans []"),
            musique.dits,
        )
        assertEquals(listOf("journal"), musique.releves)
        assertEquals(setOf(compte), musique.comptes)
        assertEquals(listOf<Long?>(3, 3), curseurs)
        assertEquals(8L, dao.curseur(compte))
    }

    /** La playlist se relit après toute la page : ce que le serveur rend alors l'emporte sur une suppression passée. */
    @Test
    fun `une playlist supprimee puis recreee dans une page reste presente`() = runTest {
        val compte = compteDe("admin")
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val supprimee = """{"entity_type":"playlist","entity_id":"$PLAYLIST",""" +
            """"action":"delete","payload":{},"changed_at":2}"""
        val pages = listOf(
            arrayOf(changementDePlaylist(), supprimee, changementDePlaylist()),
            arrayOf(supprimee, changementDePlaylist()),
        )
        for (changements in pages) {
            // Rien du cas d'avant ne doit passer pour le résultat de celui-ci.
            dao.effacerLeCompte(compte)
            musique.dits.clear()
            assertTrue(base.playlistsDuServeurDao().lire(compte) { emptyList() }.playlists.isEmpty())
            dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
            repondre = { _, requete ->
                when (requete.path) {
                    "/api/v2/sync/changes?after=3&limit=500" -> json(page(suivant = 8, *changements))
                    "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                    else -> null
                }
            }

            assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

            assertEquals("playlists [$PLAYLIST], sans []", musique.dits.last())
            val lue = base.playlistsDuServeurDao().lire(compte) { emptyList() }
            assertEquals("Route", lue.playlists.single().nom)
            assertEquals(listOf(PISTE, ALBUM, PISTE), lue.pistes.sortedBy { it.rang }.map { it.trackId })
        }
    }

    @Test
    fun `une liste qui ne se range pas retient le curseur, et la page se relit`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val compte = compteDe("admin")
        dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
        musique.avant = { throw IOException("base pleine") }
        repondre = { _, requete ->
            when (requete.path) {
                "/api/v2/sync/changes?after=3&limit=500" -> json(page(suivant = 8, changementDePlaylist()))
                "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                else -> null
            }
        }

        assertTrue(runCatching { releve.releve() }.isFailure)
        assertEquals(3L, dao.curseur(compte))
        assertEquals(emptyList<String>(), musique.releves)

        musique.avant = {}
        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())
        assertEquals(8L, dao.curseur(compte))
        assertEquals(listOf("listes {$PLAYLIST=[$PISTE]}", "playlists [$PLAYLIST], sans []"), musique.dits)
        assertEquals(setOf(compte), musique.comptes)
    }

    @Test
    fun `une playlist sans track_ids lisibles se relit, et sa liste se dit inconnue`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val compte = compteDe("admin")
        for ((rang, liste) in listOf("null", "{}", "[1]", """["$PISTE",null]""").withIndex()) {
            dao.poserCurseur(app.waveflow.data.local.CurseurDeSynchroEntity(compte, 3))
            val changement = changementDePlaylist().replace("""["$PISTE"]""", liste)
            repondre = { _, requete ->
                when (requete.path) {
                    "/api/v2/sync/changes?after=3&limit=500" -> json(page(suivant = 8, changement))
                    "/api/v2/playlists/$PLAYLIST" -> json(PLAYLIST_RELUE)
                    else -> null
                }
            }

            assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

            assertEquals(List(rang + 1) { "listes {$PLAYLIST=null}" }, musique.dits.filter { "listes" in it })
            assertEquals(setOf(compte), musique.comptes)
        }
        assertTrue("Le journal reste lisible", recues.none { it.path!!.contains("snapshot") })
    }

    @Test
    fun `un instantane rompt la suite du journal, avant de poser son curseur`() = runTest {
        val musique = FausseMusiqueGardee()
        val releve = releve(musique = musique)
        val compte = compteDe("admin")
        val curseurs = mutableListOf<Long?>()
        musique.avant = { curseurs += dao.curseur(compte) }
        repondre = { _, requete -> if (requete.path!!.contains("snapshot")) json(INSTANTANE_COMPLET) else null }

        assertEquals(ReleveDesDonnees.Issue.AJour, releve.releve())

        assertEquals(listOf("instantané [$ALBUM]"), musique.dits)
        assertEquals(setOf(compte), musique.comptes)
        assertEquals(listOf<Long?>(null), curseurs)
    }

    private fun jetonsDesInstantanes(): List<String> = recues
        .filter { it.path!!.contains("snapshot") }
        .map { it.getHeader("Authorization").orEmpty().removePrefix("Bearer ") }

    private data class Projection(
        val favoris: List<FavoriEntity>,
        val notes: List<app.waveflow.data.local.NoteEntity>,
        val historique: List<app.waveflow.data.local.EcouteDuServeurEntity>,
        val signets: List<app.waveflow.data.local.SignetEntity>,
    )

    private suspend fun projection(compte: String) = Projection(
        favoris = dao.observerFavoris(compte).first(),
        notes = dao.observerNotes(compte).first(),
        historique = dao.observerHistorique(compte, 500).first(),
        signets = dao.observerSignets(compte).first(),
    )

    private suspend fun releve(
        session: ServerSessionRepository? = null,
        musique: MusiqueGardee = SansMusiqueGardee,
    ) = ReleveDesDonnees(
        dao = dao,
        api = HttpSynchroApi(),
        session = session ?: sessionOuverte(),
        musique = musique,
    )

    private fun compteDe(username: String) = cleDuCompte(server.url("/").toString().trimEnd('/'), username)

    private fun ecritureDe(compte: String, cible: String = "favorite:track:$PISTE") = EcritureEnAttenteEntity(
        compte = compte,
        operationId = "op-$compte-$cible",
        methode = "PUT",
        chemin = "api/v2/favorites/track/$PISTE",
        corps = null,
        cible = cible,
    )

    /** Une session ouverte ; son jeton nomme le compte, pour que le serveur de test les distingue. */
    private suspend fun sessionOuverte(
        username: String = "admin",
        serverUrl: String = server.url("/").toString().trimEnd('/'),
    ): ServerSessionRepository = ServerSessionRepository(
        api = FakeServerApi(),
        store = FakeSessionStore(
            stored = ServerSession.Connected(
                serverUrl = serverUrl,
                username = username,
                accessToken = "wfa_$username",
                refreshToken = "wfr_stocke",
                deviceId = "appareil-1",
                accessExpiresAtMs = Long.MAX_VALUE,
            ),
        ),
        deviceName = "Pixel de test",
        now = { 0L },
    ).also { it.restore() }

    private fun effacerLaBase() {
        val fichier = context.getDatabasePath("waveflow.db")
        listOf("", "-shm", "-wal", "-journal").forEach { File(fichier.path + it).delete() }
    }

    private companion object {
        const val PISTE = "0b6f2c1e-3d4a-4b5c-8d9e-0f1a2b3c4d5e"
        const val ALBUM = "1c7f3d2e-4e5b-4c6d-9e0f-1a2b3c4d5e6f"
        const val ARTISTE = "2d8f4e3f-5f6c-4d7e-8f10-2b3c4d5e6f70"
        const val PERIME = "3e9f5f40-6a7d-4e8f-9a11-3c4d5e6f7081"
        const val PLAYLIST = "4fa06051-7b8e-4f90-8b22-4d5e6f708192"

        /** Une playlist du compte : deux fois la même piste, la place compte. */
        val PLAYLIST_RELUE = """
            {
              "id": "$PLAYLIST", "name": "Route", "comment": null, "public": false, "updated_at": 5,
              "songs": [
                {"id": "$PISTE", "title": "Aube Grise", "duration_ms": 1000},
                {"id": "$ALBUM", "title": "Midi", "duration_ms": 1000},
                {"id": "$PISTE", "title": "Aube Grise", "duration_ms": 1000}
              ]
            }
        """.trimIndent()

        fun instantaneAvecPlaylist(curseur: Long): String =
            """{"cursor":$curseur,"favorites":[],"ratings":[],"history":[],"bookmarks":[],""" +
                """"playlists":[$PLAYLIST_RELUE],"shares":[],"queue":null}"""

        /** Le journal d'une playlist : ses `track_ids` stockés, masqués compris, qu'on ne montre pas (PL5). */
        fun changementDePlaylist(vararg pistes: String = arrayOf(PISTE)): String =
            """{"entity_type":"playlist","entity_id":"$PLAYLIST","action":"upsert",""" +
                """"payload":{"id":"$PLAYLIST","name":"Route","track_ids":[${pistes.joinToString(",") {
                    "\"$it\""
                }}]},""" +
                """"changed_at":1}"""

        fun json(corps: String): MockResponse =
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(corps)

        fun erreur(statut: Int, code: String): MockResponse = MockResponse().setResponseCode(statut)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"code":"$code","message":"Réponse $statut"}""")

        fun curseurDe(requete: RecordedRequest): Long =
            requete.requestUrl!!.queryParameter("after")!!.toLong()

        fun instantane(curseur: Long, favoris: String = ""): String =
            """{"cursor":$curseur,"favorites":[$favoris],"ratings":[],"history":[],"bookmarks":[],""" +
                """"playlists":[],"shares":[],"queue":null}"""

        /** Un changement d'une sorte que le client ne garde pas (D9). */
        fun ignore(sorte: String): String =
            """{"entity_type":"$sorte","entity_id":"$ALBUM","action":"upsert","payload":{},"changed_at":1}"""

        fun page(suivant: Long, vararg changements: String): String =
            """{"changes":[${changements.joinToString(",")}],"next_cursor":$suivant,"has_more":false}"""

        val INSTANTANE_COMPLET = """
            {
              "cursor": 42,
              "favorites": [
                {"entity_type": "album", "entity_id": "$ALBUM", "starred_at": 300},
                {"entity_type": "track", "entity_id": "$PISTE", "starred_at": 200},
                {"entity_type": "playlist", "entity_id": "$ARTISTE", "starred_at": 100}
              ],
              "ratings": [{"entity_type": "track", "entity_id": "$PISTE", "rating": 4, "updated_at": 10}],
              "history": [
                {"track_id": "$PISTE", "submission": true, "played_at": 2000},
                {"track_id": "$PISTE", "submission": false, "played_at": 3000}
              ],
              "bookmarks": [
                {
                  "position_ms": 754000, "comment": null, "created_at": 5, "updated_at": 6,
                  "song": {"id": "$PISTE", "title": "Aube Grise", "album": "Nuit Blanche", "duration_ms": 3600000}
                }
              ],
              "playlists": [{"id": "$ALBUM", "name": "Route", "tracks": []}],
              "shares": [],
              "queue": null
            }
        """.trimIndent()

        /** Une page de chaque sorte gardée, curseur suivant à 10. */
        val PAGE_DE_CHANGEMENTS = page(
            suivant = 10,
            """{"entity_type":"favorite","entity_id":"$ALBUM","action":"upsert",""" +
                """"payload":{"entity_type":"album","entity_id":"$ALBUM","starred":true},"changed_at":7}""",
            """{"entity_type":"rating","entity_id":"$PISTE","action":"upsert",""" +
                """"payload":{"entity_type":"track","entity_id":"$PISTE","rating":3},"changed_at":8}""",
            """{"entity_type":"scrobble","entity_id":"$PISTE","action":"append",""" +
                """"payload":{"track_id":"$PISTE","submission":true,"played_at":9},"changed_at":9}""",
            """{"entity_type":"bookmark","entity_id":"$PISTE","action":"upsert",""" +
                """"payload":{"track_id":"$PISTE","position_ms":61000,"comment":null},"changed_at":10}""",
        )
    }
}
