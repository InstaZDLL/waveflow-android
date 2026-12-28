package app.waveflow.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.ModeDeGain
import app.waveflow.model.PlaybackSpeed
import app.waveflow.model.Prereglage
import app.waveflow.model.ReglagesEgaliseur
import app.waveflow.model.ReglagesReplayGain
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamQuality
import app.waveflow.model.ThemeChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/**
 * Ce que l'application retrouve au démarrage suivant.
 *
 * Le vrai DataStore, sur un vrai fichier : c'est l'écriture puis la relecture
 * qui se jouent ici, et un faux ne prouverait que sa propre cohérence.
 *
 * Robolectric parce que le magasin journalise ses échecs de lecture : sans lui,
 * `android.util.Log` lève au lieu d'écrire, et l'erreur se déguise en panne du
 * code testé.
 */
@RunWith(RobolectricTestRunner::class)
class PreferencesStoreTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private val fichier: File get() = File(dossier.root, "preferences.preferences_pb")

    /**
     * Ouvre un magasin sur le fichier du test, puis le referme.
     *
     * DataStore refuse deux instances actives sur un même fichier ; la portée
     * doit donc être annulée **et terminée** avant la suivante. C'est aussi ce
     * qui rend le second appel fidèle à un relancement de l'application :
     * rien ne subsiste en mémoire d'une fois sur l'autre.
     */
    private suspend fun <T> avecUnMagasin(bloc: suspend (PreferencesStore) -> T): T {
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val magasin = DataStorePreferencesStore(
                PreferenceDataStoreFactory.create(scope = portee) { fichier },
            )
            return bloc(magasin)
        } finally {
            portee.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    @Test
    fun `sans rien de choisi l'application suit le systeme`() = runTest {
        // Le défaut n'est pas un troisième choix de politesse : tant que
        // l'utilisateur n'a rien dit, suivre l'appareil est ce qu'il attend.
        val theme = avecUnMagasin { it.preferences.first().theme }

        assertEquals(ThemeChoice.System, theme)
    }

    @Test
    fun `le theme choisi survit a la relecture`() = runTest {
        avecUnMagasin { it.setTheme(ThemeChoice.Dark) }

        // Un second magasin, comme au lancement suivant : c'est le fichier qui
        // doit porter le choix, et non l'objet qui l'a reçu.
        val theme = avecUnMagasin { it.preferences.first().theme }

        assertEquals(ThemeChoice.Dark, theme)
    }

    /**
     * Un magasin dont la lecture échoue [echecs] fois avant de rendre [theme].
     *
     * Le `DataStore` est une interface : le faux ici n'est pas un raccourci de
     * test, c'est la seule façon de provoquer une panne de lecture qu'un vrai
     * fichier ne produira pas sur commande.
     */
    private fun magasinDefaillant(echecs: Int, theme: ThemeChoice): PreferencesStore {
        var tentatives = 0
        val flux = flow {
            if (tentatives++ < echecs) throw IOException("disque indisponible")
            emit(preferencesOf(stringPreferencesKey("theme") to theme.name))
        }
        return DataStorePreferencesStore(
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flux
                override suspend fun updateData(
                    transform: suspend (Preferences) -> Preferences,
                ): Preferences = throw UnsupportedOperationException("lecture seule")
            },
        )
    }

    @Test
    fun `une lecture en echec rend le defaut puis se rattrape`() = runTest {
        // Sans reprise, la collecte se termine sur l'erreur et le partage en
        // aval se fige : l'utilisateur pourrait changer de thème sans que rien
        // ne bouge, sa préférence écrite mais jamais relue.
        val magasin = magasinDefaillant(echecs = 1, theme = ThemeChoice.Dark)

        val vus = magasin.preferences.take(2).toList().map { it.theme }

        assertEquals(listOf(ThemeChoice.System, ThemeChoice.Dark), vus)
    }

    @Test
    fun `une lecture durablement en echec laisse l'application sur le defaut`() = runTest {
        // Et ne la fait pas tomber : la portée du ViewModel n'a pas de
        // gestionnaire d'exception, une erreur qui remonterait jusqu'à elle
        // emporterait l'application entière — pour un thème.
        val magasin = magasinDefaillant(echecs = Int.MAX_VALUE, theme = ThemeChoice.Dark)

        // `toList` rend la main : le flux se termine au lieu de reprendre sans
        // fin. Et il n'aura rien laissé passer d'autre que le défaut.
        val vus = magasin.preferences.toList().map { it.theme }

        assertEquals(setOf(ThemeChoice.System), vus.toSet())
    }

    @Test
    fun `la vitesse de lecture survit a la relecture`() = runTest {
        // C'est là toute sa raison d'être persistée : qui écoute ses podcasts à
        // ×1,5 ne veut pas le redire à chaque lancement.
        avecUnMagasin { it.setPlaybackSpeed(1.5f) }

        val vitesse = avecUnMagasin { it.preferences.first().playbackSpeed }

        assertEquals(1.5f, vitesse, 0f)
    }

    @Test
    fun `sans rien de choisi la lecture est a vitesse normale`() = runTest {
        val vitesse = avecUnMagasin { it.preferences.first().playbackSpeed }

        assertEquals(PlaybackSpeed.NORMALE, vitesse, 0f)
    }

    @Test
    fun `une vitesse aberrante ecrite dans le fichier est ramenee dans les bornes`() = runTest {
        // Le cas se présente si une version future élargit les bornes puis
        // qu'on redescend : l'ancienne lit une vitesse qu'elle ne sait pas
        // tenir, et l'appliquer telle quelle rendrait la lecture inaudible.
        // Écrit ici sans passer par `setPlaybackSpeed`, qui borne déjà : c'est
        // la relecture qu'on éprouve, pas l'écriture.
        val magasin = magasinFige(preferencesOf(floatPreferencesKey("playback_speed") to 8f))

        val vitesse = magasin.preferences.first().playbackSpeed

        assertEquals(PlaybackSpeed.MAX, vitesse, 0f)
    }

    @Test
    fun `une vitesse aberrante n'est pas meme ecrite dans le fichier`() = runTest {
        // La relecture borne déjà, et suffirait à protéger l'application. Ce
        // qu'on garde ici, c'est le **fichier** : une valeur aberrante gravée
        // sur le disque survivrait à une version future aux bornes plus larges,
        // qui la relirait alors sans rien pour l'arrêter.
        //
        // Lu sous la clé brute et non par `preferences` : celui-ci borne à la
        // relecture, et rendrait le test vert quoi qu'on ait écrit.
        val brut = avecUnMagasinBrut { magasin, dataStore ->
            magasin.setPlaybackSpeed(8f)
            dataStore.data.first()[floatPreferencesKey("playback_speed")]
        }

        assertEquals(PlaybackSpeed.MAX, brut!!, 0f)
    }

    /** Comme [avecUnMagasin], mais donne aussi le DataStore sous-jacent. */
    private suspend fun <T> avecUnMagasinBrut(
        bloc: suspend (PreferencesStore, DataStore<Preferences>) -> T,
    ): T {
        val portee = CoroutineScope(Job() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = portee) { fichier }
            return bloc(DataStorePreferencesStore(dataStore), dataStore)
        } finally {
            portee.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    @Test
    fun `une vitesse qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        // Les appelants lancent dans la portée de leur ViewModel, qui n'a pas de
        // gestionnaire d'exception : sans cette retenue, un disque plein
        // emporterait l'application entière — pour une vitesse de lecture.
        //
        // Ne lève pas : c'est tout ce qui est demandé. Le choix est perdu, et
        // l'écran le dit en restant sur l'ancienne valeur.
        magasinIncapableDEcrire().setPlaybackSpeed(1.5f)
    }

    @Test
    fun `un theme qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        // Un test à part et non deux appels dans le même : la seule assertion
        // est qu'il ne soit rien levé, et deux appels à la suite verraient le
        // premier lever pour les deux. La seconde écriture n'aurait alors
        // jamais été éprouvée.
        magasinIncapableDEcrire().setTheme(ThemeChoice.Dark)
    }

    /** Un magasin dont toute écriture échoue, la lecture restant possible. */
    private fun magasinIncapableDEcrire(): PreferencesStore =
        DataStorePreferencesStore(
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flow { emit(preferencesOf()) }
                override suspend fun updateData(
                    transform: suspend (Preferences) -> Preferences,
                ): Preferences = throw IOException("disque plein")
            },
        )

    @Test
    fun `une vitesse d'un autre type que le sien ne fait pas tomber la collecte`() = runTest {
        // Le fichier peut porter une clé au type qu'on n'attend pas : une
        // version future qui l'aurait changée, puis un retour en arrière. La
        // lecture par `this[cle]` est un cast non vérifié, et ce qu'elle lève
        // passerait **après** le `catch`, posé en amont de la conversion.
        val magasin = magasinFige(preferencesOf(stringPreferencesKey("playback_speed") to "vite"))

        val prefs = magasin.preferences.first()

        assertEquals(PlaybackSpeed.NORMALE, prefs.playbackSpeed, 0f)
    }

    @Test
    fun `un theme d'un autre type que le sien ne fait pas tomber la collecte`() = runTest {
        // Un test à part : les deux lectures sont distinctes, et réunies ici la
        // première lèverait pour les deux — la seconde n'aurait jamais été
        // éprouvée. Ce trou-là précède la vitesse de lecture.
        val magasin = magasinFige(preferencesOf(floatPreferencesKey("theme") to 2f))

        val prefs = magasin.preferences.first()

        assertEquals(ThemeChoice.System, prefs.theme)
    }

    /** Un magasin en lecture seule, sur un contenu écrit à la main. */
    private fun magasinFige(contenu: Preferences): PreferencesStore =
        DataStorePreferencesStore(
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flow { emit(contenu) }
                override suspend fun updateData(
                    transform: suspend (Preferences) -> Preferences,
                ): Preferences = throw UnsupportedOperationException("lecture seule")
            },
        )

    @Test
    fun `changer de theme se voit sans rouvrir le fichier`() = runTest {
        // Un flux, et non une lecture ponctuelle : l'écran qui change le thème
        // et celui qui l'applique ne se parlent pas, ils observent le même
        // flux. Sans cette propagation il faudrait redémarrer pour voir l'effet
        // de son propre choix.
        val vus = avecUnMagasin { magasin ->
            buildList {
                magasin.setTheme(ThemeChoice.Light)
                add(magasin.preferences.first().theme)
                magasin.setTheme(ThemeChoice.Dark)
                add(magasin.preferences.first().theme)
            }
        }

        assertEquals(listOf(ThemeChoice.Light, ThemeChoice.Dark), vus)
    }

    @Test
    fun `sans rien de choisi la lecture est en qualite d'origine`() = runTest {
        // Ne toucher à rien ne doit rien changer à ce qu'on entendait avant que
        // le réglage n'existe.
        val qualite = avecUnMagasin { it.preferences.first().streamQuality }

        assertEquals(StreamQuality.Original, qualite)
    }

    @Test
    fun `la qualite de lecture survit a la relecture`() = runTest {
        avecUnMagasin { it.setStreamQuality(StreamQuality.Economie) }

        val qualite = avecUnMagasin { it.preferences.first().streamQuality }

        assertEquals(StreamQuality.Economie, qualite)
    }

    @Test
    fun `un profil inconnu du fichier retombe sur l'original`() = runTest {
        // Un profil qu'une version future aurait ajouté, puis un retour en
        // arrière. Retomber sur un autre profil transcodé déciderait à la place
        // de l'utilisateur de ce qu'il perd en fidélité.
        val magasin = magasinFige(preferencesOf(stringPreferencesKey("stream_quality") to "Personnalise"))

        assertEquals(StreamQuality.Original, magasin.preferences.first().streamQuality)
    }

    @Test
    fun `une qualite d'un autre type que le sien ne fait pas tomber la collecte`() = runTest {
        val magasin = magasinFige(preferencesOf(floatPreferencesKey("stream_quality") to 1f))

        assertEquals(StreamQuality.Original, magasin.preferences.first().streamQuality)
    }

    @Test
    fun `une qualite qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        // Un test à part, pour la raison déjà dite plus haut : une assertion
        // « rien n'est levé » ne supporte qu'un seul appel.
        magasinIncapableDEcrire().setStreamQuality(StreamQuality.Economie)
    }

    @Test
    fun `la qualite automatique et ses deux profils survivent a la relecture`() = runTest {
        avecUnMagasin {
            it.setAutomaticQuality()
            it.setQualityOn(StreamNetwork.Unmetered, StreamQuality.Haute)
            it.setQualityOn(StreamNetwork.Metered, StreamQuality.Original)
        }

        val relues = avecUnMagasin { it.preferences.first() }

        assertTrue(relues.automaticQuality)
        assertEquals(StreamQuality.Haute, relues.unmeteredQuality)
        assertEquals(StreamQuality.Original, relues.meteredQuality)
    }

    @Test
    fun `choisir un profil fixe quitte l'automatique sans perdre ses profils`() = runTest {
        // Q1 : on retrouve ses deux profils en revenant à Automatique.
        avecUnMagasin {
            it.setAutomaticQuality()
            it.setQualityOn(StreamNetwork.Metered, StreamQuality.Haute)
            it.setStreamQuality(StreamQuality.Economie)
        }

        val relues = avecUnMagasin { it.preferences.first() }

        assertFalse(relues.automaticQuality)
        assertEquals(StreamQuality.Economie, relues.streamQuality)
        assertEquals(StreamQuality.Haute, relues.meteredQuality)
    }

    @Test
    fun `le filtre de source se garde par compte et survit a la relecture`() = runTest {
        avecUnMagasin {
            it.setFiltreDeSource(ALICE, FiltreDeSource.Serveur)
            it.setFiltreDeSource(BRUNO, FiltreDeSource.Appareil)
        }

        avecUnMagasin {
            assertEquals(FiltreDeSource.Serveur, it.filtreDeSource(ALICE).first())
            assertEquals(FiltreDeSource.Appareil, it.filtreDeSource(BRUNO).first())
            assertEquals("jamais choisi", FiltreDeSource.Tout, it.filtreDeSource("$ALICE-bis").first())
        }
    }

    @Test
    fun `oublier le filtre d'un compte retire sa cle, et rien d'autre`() = runTest {
        avecUnMagasin {
            it.setTheme(ThemeChoice.Dark)
            it.setFiltreDeSource(ALICE, FiltreDeSource.Serveur)
            it.setFiltreDeSource(BRUNO, FiltreDeSource.Appareil)
            it.oublierLeFiltre(ALICE)
        }

        // Le fichier lui-même : une valeur remise à « Tout » y laisserait l'adresse et le compte.
        val ecrit = fichier.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(ALICE in ecrit)
        assertTrue(BRUNO in ecrit)
        avecUnMagasin {
            assertEquals(FiltreDeSource.Appareil, it.filtreDeSource(BRUNO).first())
            assertEquals(ThemeChoice.Dark, it.preferences.first().theme)
        }
    }

    @Test
    fun `un filtre qui ne s'oublie pas le dit a l'appelant`() = runTest {
        val panne = runCatching { magasinIncapableDEcrire().oublierLeFiltre(ALICE) }.exceptionOrNull()

        assertTrue("$panne", panne is IOException)
    }

    @Test
    fun `un filtre de source inconnu ou d'un autre type montre tout`() = runTest {
        // Une version plus récente ne doit pas cacher la moitié de la bibliothèque (U2).
        val inconnu = magasinFige(preferencesOf(stringPreferencesKey("source_filter:$ALICE") to "Voisins"))
        val illisible = magasinFige(preferencesOf(floatPreferencesKey("source_filter:$ALICE") to 1f))

        assertEquals(FiltreDeSource.Tout, inconnu.filtreDeSource(ALICE).first())
        assertEquals(FiltreDeSource.Tout, illisible.filtreDeSource(ALICE).first())
    }

    @Test
    fun `un filtre de source qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        magasinIncapableDEcrire().setFiltreDeSource(ALICE, FiltreDeSource.Serveur)
    }

    @Test
    fun `un profil par reseau inconnu du fichier retombe sur son defaut`() = runTest {
        val magasin = magasinFige(
            preferencesOf(
                stringPreferencesKey("stream_quality_unmetered") to "Personnalise",
                stringPreferencesKey("stream_quality_metered") to "Personnalise",
            ),
        )

        val lues = magasin.preferences.first()

        assertEquals(StreamQuality.Original, lues.unmeteredQuality)
        assertEquals(StreamQuality.Economie, lues.meteredQuality)
    }

    // ---------------------------------------------------------------------
    // Le son : ReplayGain et égaliseur (`docs/audio-avance.md`, A2 et A3)
    // ---------------------------------------------------------------------

    @Test
    fun `sans rien de choisi le ReplayGain est actif en mode automatique et l'egaliseur coupe`() = runTest {
        val lues = avecUnMagasin { it.preferences.first() }

        // La décision du 25/11 : actif d'emblée, comme le `GainMode::Auto` du bureau.
        assertEquals(ReglagesReplayGain(actif = true, mode = ModeDeGain.Automatique), lues.replayGain)
        assertEquals(ReglagesEgaliseur.PAR_DEFAUT, lues.equalizer)
        assertFalse(lues.equalizer.actif)
    }

    @Test
    fun `le ReplayGain choisi survit a la relecture`() = runTest {
        val choisi = ReglagesReplayGain(
            actif = false,
            mode = ModeDeGain.ParAlbum,
            preampliDb = 4.5f,
            gainParDefautDb = -3f,
            eviterSaturation = false,
        )
        avecUnMagasin { it.updateReplayGain { choisi } }

        assertEquals(choisi, avecUnMagasin { it.preferences.first().replayGain })
    }

    @Test
    fun `l'egaliseur choisi survit a la relecture, prereglage ou personnalise`() = runTest {
        avecUnMagasin { magasin ->
            magasin.updateEqualizer { it.avecActif(true).avecPrereglage(Prereglage.Rock) }
        }
        val rock = avecUnMagasin { it.preferences.first().equalizer }
        assertTrue(rock.actif)
        assertEquals(Prereglage.Rock, rock.prereglage)
        assertEquals(Prereglage.Rock.bandesDb, rock.bandesDb)

        avecUnMagasin { magasin -> magasin.updateEqualizer { it.avecBande(2, -4.5f) } }
        val perso = avecUnMagasin { it.preferences.first().equalizer }
        assertEquals(null, perso.prereglage)
        assertEquals(listOf(5f, 4f, -4.5f, -1f, 1f, 5f), perso.bandesDb)
    }

    /** Deux gestes à la suite : le second part de ce que le premier a écrit. */
    @Test
    fun `deux reglages du ReplayGain a la suite se cumulent`() = runTest {
        val relus = avecUnMagasin { magasin ->
            magasin.updateReplayGain { it.copy(eviterSaturation = false) }
            magasin.updateReplayGain { it.copy(preampliDb = 3f) }
            magasin.preferences.first().replayGain
        }

        assertFalse(relus.eviterSaturation)
        assertEquals(3f, relus.preampliDb, 0f)
    }

    @Test
    fun `une pre-amplification aberrante n'est pas meme ecrite dans le fichier`() = runTest {
        // Lu sous la clé brute : `preferences` borne à la relecture, et rendrait
        // le test vert quoi qu'on ait écrit.
        val brut = avecUnMagasinBrut { magasin, dataStore ->
            magasin.updateReplayGain { it.copy(preampliDb = 40f, gainParDefautDb = Float.NaN) }
            dataStore.data.first().let {
                it[floatPreferencesKey("replaygain_preamp_db")] to it[floatPreferencesKey("replaygain_fallback_db")]
            }
        }

        assertEquals(15f, brut.first!!, 0f)
        assertEquals(0f, brut.second!!, 0f)
    }

    @Test
    fun `des reglages du son aberrants dans le fichier relisent leur borne ou leur defaut`() = runTest {
        val magasin = magasinFige(
            preferencesOf(
                floatPreferencesKey("replaygain_preamp_db") to -99f,
                floatPreferencesKey("replaygain_fallback_db") to Float.POSITIVE_INFINITY,
                // Un mode écrit par une version future.
                stringPreferencesKey("replaygain_mode") to "ParPiste",
                // Une valeur au-delà de ±12 dB, une autre au-delà du dixième.
                stringPreferencesKey("equalizer_bands_db") to "40.0,0.04,0,0,0,-3.26",
                stringPreferencesKey("equalizer_preset") to "vaporwave",
            ),
        )

        val lues = magasin.preferences.first()

        assertEquals(-15f, lues.replayGain.preampliDb, 0f)
        assertEquals(0f, lues.replayGain.gainParDefautDb, 0f)
        assertEquals(ModeDeGain.Automatique, lues.replayGain.mode)
        assertEquals(listOf(12f, 0f, 0f, 0f, 0f, -3.3f), lues.equalizer.bandesDb)
        // Un préréglage inconnu : un réglage personnalisé, aux bandes gardées.
        assertEquals(null, lues.equalizer.prereglage)
    }

    @Test
    fun `des bandes qui ne sont pas six ou illisibles relisent l'egaliseur plat`() = runTest {
        for (bandes in listOf("1,2,3", "1,2,3,4,5,6,7", "1,2,trois,4,5,6", "")) {
            val lues = magasinFige(
                preferencesOf(
                    booleanPreferencesKey("equalizer") to true,
                    stringPreferencesKey("equalizer_bands_db") to bandes,
                ),
            ).preferences.first().equalizer

            assertEquals("« $bandes »", ReglagesEgaliseur.PAR_DEFAUT.bandesDb, lues.bandesDb)
            // L'interrupteur, lui, reste ce qu'il était.
            assertTrue("« $bandes »", lues.actif)
        }
    }

    @Test
    fun `un reglage du son qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        magasinIncapableDEcrire().updateReplayGain { it.copy(actif = false) }
    }

    @Test
    fun `un egaliseur qui ne s'ecrit pas ne fait pas tomber l'appelant`() = runTest {
        magasinIncapableDEcrire().updateEqualizer { it.avecActif(true) }
    }

    private companion object {
        const val ALICE = "https://musique.test#alice"
        const val BRUNO = "https://musique.test#bruno"
    }
}
