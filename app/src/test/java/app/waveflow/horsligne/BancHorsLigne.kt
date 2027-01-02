package app.waveflow.horsligne

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.waveflow.data.local.ComplementEntity
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.HorsLigneDatabase
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.cleDuCompte
import app.waveflow.testing.FakeServerApi
import app.waveflow.testing.FakeSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Le moteur entier sur la JVM : vrai `DownloadManager`, vrai cache, vraies
 * bases sur le disque, et un faux serveur au bout du réseau. Les fils sont les
 * vrais aussi : un test attend un état, il ne l'avance pas.
 *
 * L'application de Robolectric n'est pas la nôtre : son moteur à elle ouvrirait
 * les mêmes fichiers.
 */
@Config(application = Application::class)
internal abstract class BancHorsLigne {

    protected val context: Context = ApplicationProvider.getApplicationContext()
    protected val serveur = FauxServeurDeFichiers()
    protected val droit = DroitDuTest()
    protected val magasinDeSession = FakeSessionStore()
    protected lateinit var session: ServerSessionRepository
    protected lateinit var moteur: MoteurHorsLigne
    private lateinit var portee: CoroutineScope

    /** Ce que le téléphone a de libre. */
    @Volatile
    protected var libres = 100_000_000_000L

    /** L'heure du suivi, qu'un test avance. */
    @Volatile
    protected var heure = 1_800_000_000_000L
    private var boucle: Job? = null

    protected val compte: String get() = cleDuCompte(serveur.adresse, "alice")
    protected val autreCompte: String get() = cleDuCompte(serveur.adresse, "bob")

    protected class DroitDuTest : DroitDePartir {
        @Volatile
        var regle: (PisteGardeeEntity) -> Boolean = { true }
        override val changements = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

        override fun causes(piste: PisteGardeeEntity, reste: Long, etat: EtatDuMoteur) =
            if (regle(piste)) emptySet() else setOf(CauseDAttente.RESEAU)

        override fun reseau() = Liaison.LIBRE
    }

    @Before
    fun preparer() {
        ShadowLog.clear()
        serveur.demarrer()
        val connectivite = context.getSystemService(ConnectivityManager::class.java)
        val valide = ShadowNetworkCapabilities.newInstance()
        shadowOf(valide).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivite).setNetworkCapabilities(connectivite.activeNetwork, valide)
        session = ServerSessionRepository(FakeServerApi(), magasinDeSession, "Téléphone de test")
        runBlocking { session.connect(serveur.adresse, "alice", "secret") }
    }

    @After
    fun ranger() {
        if (boucle != null) arreter()
        serveur.web.shutdown()
    }

    /** Le client du moteur ; un test sur un réseau muet n'attend pas trente secondes. */
    protected var http = ServerHttp()

    /** Combien de fois Media3 retente tout de suite. */
    protected var relances = 1

    protected fun demarrer(droit: DroitDePartir = this.droit) {
        moteur = MoteurHorsLigne(
            context = context,
            http = http,
            session = session,
            playlists = playlists,
            droit = droit,
            principal = Handler(Looper.getMainLooper()).asCoroutineDispatcher(),
            relances = relances,
            octetsLibres = { libres },
            horloge = { heure },
        )
        portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        boucle = portee.launch { moteur.tourner() }
        attendre("le contrôle du démarrage") { etat() !is EtatHorsLigne.Verification }
        if (droit === this.droit) {
            attendre("l'écoute du droit") { this.droit.changements.subscriptionCount.value > 0 }
        }
    }

    /** Ce qui lit encore le moteur s'arrête avant lui. */
    protected open fun avantDArreter() = Unit

    /** Ce que laisse la mort du processus : les fichiers, et rien d'autre. */
    protected fun arreter() {
        avantDArreter()
        portee.cancel()
        faire { moteur.fermer() }
        boucle = null
    }

    protected fun redemarrer(entre: () -> Unit = {}) {
        arreter()
        entre()
        demarrer()
    }

    /** Fait [geste] sur un autre fil, en laissant vivre le fil principal. */
    protected fun <T> faire(geste: suspend () -> T): T {
        val resultat = CoroutineScope(Dispatchers.Default).async { geste() }
        try {
            attendre("la fin du geste") { resultat.isCompleted }
            return runBlocking { resultat.await() }
        } finally {
            resultat.cancel()
        }
    }

    protected fun attendre(quoi: String, condition: () -> Boolean) {
        val limite = System.nanoTime() + PATIENCE_NS
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > limite) fail("Toujours pas : $quoi. ${runCatching { pistes() }.getOrNull()}")
            Thread.sleep(PAUSE_MS)
        }
    }

    protected fun attendreSansLeFilPrincipal(condition: () -> Boolean) {
        val limite = System.nanoTime() + PATIENCE_NS
        while (!condition()) {
            if (System.nanoTime() > limite) fail("Toujours pas. ${pistes()}")
            Thread.sleep(PAUSE_MS)
        }
    }

    /** Laisse à un téléchargement de trop le temps de se montrer. */
    protected fun laisserPasser() {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(PAUSE_MS)
        }
    }

    protected fun garder(
        vararg pistes: String,
        sorte: SorteDeGeste = SorteDeGeste.ALBUM,
        cible: String = "a1",
        compte: String = this.compte,
    ): SuiteDuGeste = faire { moteur.garder(compte, Geste(sorte, cible, titre = "Album"), pistes.toList()) }

    /** Ce que la projection et la file des écritures diraient. */
    protected class PlaylistsDuTest : EtatDesPlaylists {
        val montrees = ConcurrentHashMap<String, Set<String>>()

        /** Celle de p1, comme le faux serveur la donne. */
        @Volatile
        var date: Long? = 1

        @Volatile
        var enAttente = false

        override suspend fun montrees(compte: String, playlist: String) = montrees[playlist].orEmpty()

        override suspend fun dateConnue(compte: String, playlist: String) = date

        override suspend fun ecritureEnAttente(compte: String, playlist: String) = enAttente
    }

    protected val playlists = PlaylistsDuTest()

    /** Une playlist gardée, entière, que le journal a déjà montrée telle quelle. */
    protected fun garderLaPlaylist(vararg pistes: String) {
        pistes.forEach { serveur.poser(it) }
        serveur.playlists["p1"] = pistes.toList()
        demarrer()
        garder(*pistes, sorte = SorteDeGeste.PLAYLIST, cible = "p1")
        attendreGardees(*pistes)
        releverLeJournal("p1", pistes.toList())
        // La tête, retenue, dira une restauration : sans elle, aucun retrait ne se juge.
        releverLeCatalogue()
        serveur.appels.clear()
    }

    protected fun garderLAlbum(vararg pistes: String) {
        pistes.forEach { serveur.poser(it) }
        demarrer()
        garder(*pistes)
        attendreGardees(*pistes)
        releverLeCatalogue(tete = 1)
        serveur.appels.clear()
    }

    protected fun toutesLa(vararg pistes: String) {
        assertEquals(pistes.toSet(), pistes().map { it.pisteId }.toSet())
        assertEquals(pistes.size, moteur.cache!!.keys.size)
    }

    private var tete = 1L

    /** Une relève du catalogue vient de finir, et le suivi après elle. */
    protected fun releverLeCatalogue(
        tete: Long = this.tete,
        compte: String = this.compte,
        autres: Map<String, Long> = emptyMap(),
    ) {
        this.tete = tete
        val avant = moteur.passages.value
        moteur.catalogueReleve(compte, mapOf("b1" to tete) + autres)
        attendre("la fin du suivi") { moteur.passages.value > avant }
    }

    /** Le journal vient de dire [listes] de la playlist [cible], et le suivi est passé. */
    protected fun releverLeJournal(cible: String, vararg listes: List<String>?) {
        recevoirLeJournal(cible, *listes)
        suivreLeJournal()
    }

    /** Toute une relève du journal, avant que le suivi passe. */
    protected fun recevoirLeJournal(cible: String, vararg listes: List<String>?) {
        moteur.journalCommence()
        faire {
            moteur.noterLesListes(compte, listes.map { cible to it })
            moteur.noterLeBout(compte)
        }
    }

    /** Les deux relèves d'une synchronisation : [releverLeJournal], puis le catalogue, qui n'a pas bougé. */
    protected fun synchroniser(cible: String, vararg listes: List<String>?) {
        releverLeJournal(cible, *listes)
        releverLeCatalogue()
    }

    protected fun suivreLeJournal() {
        val avant = moteur.passages.value
        moteur.journalReleve(compte)
        attendre("la fin du suivi") { moteur.passages.value > avant }
    }

    /** Les pistes du geste sur [cible], dans l'ordre. */
    protected fun contenu(cible: String): List<String> = geste(cible).pistes

    protected fun geste(cible: String): GesteGarde =
        (etat() as EtatHorsLigne.Pret).gestes.single { it.geste.cibleId == cible }

    protected fun retirer(sorte: SorteDeGeste = SorteDeGeste.ALBUM, cible: String = "a1") =
        faire { moteur.retirer(compte, sorte, cible) }

    /** « Continuer sur les données mobiles », pour tout ce que montre la page. */
    protected fun accorder(): SuiteDuGeste =
        faire { moteur.continuerSurMobiles(compte, pistes().map { it.pisteId }) }

    protected fun changerDeCompte(utilisateur: String) = faire {
        session.disconnect()
        session.connect(serveur.adresse, utilisateur, "secret")
    }

    /** Le même changement, depuis un fil du faux serveur. */
    protected fun changerDeCompteSurCeFil(utilisateur: String) = runBlocking {
        session.disconnect()
        session.connect(serveur.adresse, utilisateur, "secret")
    }

    protected fun etat(compte: String = this.compte): EtatHorsLigne =
        runBlocking { moteur.observer(compte).first() }

    protected fun pistes(compte: String = this.compte): List<PisteGardeeEntity> =
        (etat(compte) as EtatHorsLigne.Pret).pistes

    protected fun piste(id: String): PisteGardeeEntity = pistes().single { it.pisteId == id }

    protected fun attendreGardees(vararg ids: String) = attendre("${ids.toList()} gardées") {
        ids.all { id -> piste(id).etatLu == EtatDePiste.GARDEE }
    }

    protected fun attendreEnPanne(id: String, raison: RaisonDEchec, essais: Int? = null) =
        attendre("$id en panne : $raison") {
            piste(id).let {
                it.cause == raison.name && it.etatLu != EtatDePiste.EN_COURS && (essais ?: it.essais) == it.essais
            }
        }

    /** Les octets de la copie, lus dans le cache comme le ferait un lecteur sans réseau. */
    protected fun octetsGardes(cle: String): ByteArray {
        val sortie = ByteArrayOutputStream()
        moteur.cache!!.getCachedSpans(cle).forEach { sortie.write(it.file!!.readBytes()) }
        return sortie.toByteArray()
    }

    protected fun verifierLaCopie(id: String, attendus: ByteArray) {
        val ligne = piste(id)
        assertEquals(EtatDePiste.GARDEE, ligne.etatLu)
        assertArrayEquals(attendus, octetsGardes(ligne.cle!!))
    }

    protected val dossier: File get() = MagasinHorsLigne.dossier(context)
    protected val baseDesFiches: File get() = context.getDatabasePath(HorsLigneDatabase.NAME)
    protected val baseDeMedia3: File get() = context.getDatabasePath(MagasinHorsLigne.INDEX)

    /** Les fichiers de musique sur le disque, sans celui où le cache se nomme. */
    protected fun fichiersDeMusique(): List<File> =
        dossier.walkTopDown().filter { it.isFile && it.extension == "exo" }.toList()

    protected fun supprimer(base: File) {
        listOf("", "-wal", "-shm", "-journal").forEach { File(base.path + it).delete() }
    }

    protected fun <T> sur(base: File, geste: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openDatabase(base.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.geste() }

    /** L'état que Media3 a noté pour le premier téléchargement. */
    protected fun etatDansMedia3(): String = sur(baseDeMedia3) {
        rawQuery("SELECT state FROM ExoPlayerDownloads", null).use {
            it.moveToFirst()
            it.getString(0)
        }
    }

    /** Ce que la base dit des pochettes et des paroles, tous comptes confondus. */
    protected fun complements(): List<ComplementEntity> = sur(baseDesFiches) {
        rawQuery("SELECT compte, sorte, cible, etat, essais, contenu FROM complements", null).use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        ComplementEntity(
                            it.getString(0),
                            it.getString(1),
                            it.getString(2),
                            it.getString(3),
                            it.getInt(4),
                            it.getString(5),
                        ),
                    )
                }
            }
        }
    }

    private companion object {
        const val PATIENCE_NS = 30_000_000_000L
        const val PAUSE_MS = 10L
    }
}
