package app.waveflow.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.waveflow.model.AppPreferences
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.ModeDeGain
import app.waveflow.model.PlaybackSpeed
import app.waveflow.model.Prereglage
import app.waveflow.model.ReglagesEgaliseur
import app.waveflow.model.ReglagesReplayGain
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamQuality
import app.waveflow.model.ThemeChoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException

/**
 * Les préférences de l'application, telles qu'elles survivent au redémarrage.
 *
 * Un flux plutôt qu'une lecture ponctuelle : le thème s'applique à toute
 * l'interface, et un écran qui le change doit repeindre celui d'à côté sans
 * qu'on ait à les faire dialoguer.
 *
 * Interface pour que les tests n'aient pas à écrire sur disque, et pour que
 * l'écran de réglages ne dépende pas de DataStore.
 */
interface PreferencesStore {

    val preferences: Flow<AppPreferences>

    suspend fun setTheme(choice: ThemeChoice)

    /**
     * Change la vitesse de lecture.
     *
     * Écrite ici et non posée sur le lecteur : c'est le service qui observe la
     * préférence et l'applique, si bien que le réglage tient même quand aucun
     * écran n'est ouvert — la lecture démarrée depuis Android Auto ou la
     * notification part à la bonne vitesse.
     */
    suspend fun setPlaybackSpeed(speed: Float)

    /**
     * Change la qualité de lecture des pistes du serveur.
     *
     * Comme la vitesse, c'est le service qui l'observe : une file lancée depuis
     * Android Auto doit partir dans la qualité choisie, écran fermé.
     *
     * Choisir un profil fixe quitte la qualité automatique ; ses deux profils
     * par réseau restent pour la prochaine fois (Q1 de
     * `docs/qualite-automatique.md`).
     */
    suspend fun setStreamQuality(quality: StreamQuality)

    /** Fait suivre le réseau à la qualité de lecture, avec les profils déjà choisis pour chacun. */
    suspend fun setAutomaticQuality()

    /** Change le profil que la qualité automatique prend sur ce réseau. */
    suspend fun setQualityOn(network: StreamNetwork, quality: StreamQuality)

    /**
     * Change les réglages du ReplayGain, d'après ceux qui sont enregistrés.
     *
     * Une transformation et non une valeur : elle s'applique à ce que le fichier
     * contient **au moment d'écrire**, dans la même opération. Deux gestes
     * rapprochés — couper la saturation, puis bouger la pré-amplification — ne
     * peuvent donc pas s'écraser l'un l'autre, comme le feraient deux valeurs
     * entières bâties sur le même état lu avant.
     *
     * Comme la vitesse, c'est le service qui l'observe et l'applique, écran
     * fermé compris. Voir `docs/audio-avance.md`, A3 et A4.
     */
    suspend fun updateReplayGain(transform: (ReglagesReplayGain) -> ReglagesReplayGain)

    /** Change les réglages de l'égaliseur, comme [updateReplayGain]. */
    suspend fun updateEqualizer(transform: (ReglagesEgaliseur) -> ReglagesEgaliseur)

    /**
     * Le filtre de source que garde [compte], une clé de compte ;
     * [FiltreDeSource.Tout] s'il n'a jamais choisi (`docs/bibliotheque-unifiee.md`, U2).
     */
    fun filtreDeSource(compte: String): Flow<FiltreDeSource>

    /** Garde [filtre] pour [compte], et pour lui seul. */
    suspend fun setFiltreDeSource(compte: String, filtre: FiltreDeSource)

    /**
     * Retire le filtre de [compte], sa clé comprise : elle porte l'adresse du
     * serveur et l'identité du compte.
     *
     * @throws IOException si le fichier refuse : contrairement à un réglage
     *   perdu, un effacement manqué doit se savoir et se reprendre.
     */
    suspend fun oublierLeFiltre(compte: String)
}

/**
 * Préférences rangées dans un DataStore, à part de la session serveur.
 *
 * Deux fichiers et non un seul : la session porte un jeton qu'on efface à la
 * déconnexion, les préférences décrivent des choix qui n'ont aucune raison de
 * disparaître avec elle.
 *
 * Le [dataStore] est reçu et non fabriqué ici. Le délégué `preferencesDataStore`
 * mémorise son instance **par nom de fichier, pour toute la machine virtuelle** :
 * une classe qui l'appellerait elle-même rendrait deux tests successifs
 * dépendants l'un de l'autre, le second relisant ce que le premier a écrit,
 * sans qu'effacer le fichier n'y change rien. Voir [preferencesStoreOf] pour
 * l'instance de l'application.
 */
class DataStorePreferencesStore(
    private val dataStore: DataStore<Preferences>,
) : PreferencesStore {

    /**
     * Ces préférences décorent l'application, elles ne la conditionnent pas :
     * une lecture en échec doit rendre les valeurs par défaut, jamais empêcher
     * de démarrer.
     *
     * On reprend au lieu de renoncer. Laisser l'erreur passer terminerait la
     * collecte, et un flux terminé fige le partage en aval : l'utilisateur
     * pourrait encore changer de thème sans que rien ne bouge à l'écran, sa
     * préférence étant bien écrite mais jamais relue. Un fichier
     * momentanément illisible se répare donc de lui-même ; un fichier
     * durablement cassé laisse l'application sur ses valeurs par défaut après
     * [MAX_TENTATIVES], sans boucler indéfiniment sur une cause qui ne
     * disparaîtra pas.
     */
    private val lues: Flow<Preferences> = dataStore.data
        .retryWhen { error, tentative ->
            val reprendre = tentative < MAX_TENTATIVES
            // Un fichier illisible remonte en IOException ; le reste n'est pas
            // prévu et mérite d'être vu, mais ni l'un ni l'autre ne justifie
            // d'emporter l'application.
            if (error is IOException) {
                Log.w(TAG, "Préférences illisibles, valeurs par défaut", error)
            } else {
                Log.e(TAG, "Lecture des préférences en échec", error)
            }
            emit(emptyPreferences())
            if (reprendre) delay(DELAI_REPRISE_MS)
            reprendre
        }
        // Les tentatives épuisées, on tient sur les valeurs par défaut plutôt
        // que de laisser remonter dans la portée du ViewModel, qui n'a pas de
        // gestionnaire et ferait tomber l'application.
        .catch { emit(emptyPreferences()) }

    override val preferences: Flow<AppPreferences> = lues.map { it.toAppPreferences() }

    // Relu par la carte et par `as?`, comme les autres : voir [toAppPreferences].
    override fun filtreDeSource(compte: String): Flow<FiltreDeSource> =
        lues.map { FiltreDeSource.de(it.asMap()[cleDuFiltre(compte)] as? String) }.distinctUntilChanged()

    override suspend fun setFiltreDeSource(compte: String, filtre: FiltreDeSource) =
        ecrire("Filtre de source") { it[cleDuFiltre(compte)] = filtre.name }

    // Sans [ecrire], qui tairait la panne.
    override suspend fun oublierLeFiltre(compte: String) {
        dataStore.edit { it.remove(cleDuFiltre(compte)) }
    }

    override suspend fun setTheme(choice: ThemeChoice) =
        ecrire("Thème") { it[THEME] = choice.name }

    /**
     * La vitesse est bornée à l'écriture **et** à la relecture.
     *
     * Aux deux bouts et non à un seul : borner en écrivant protège le fichier
     * de ce que l'appelant apporte, borner en lisant protège l'application de
     * ce que le fichier contient déjà — une version future aux bornes plus
     * larges, ou un fichier abîmé.
     */
    override suspend fun setPlaybackSpeed(speed: Float) =
        ecrire("Vitesse de lecture") { it[PLAYBACK_SPEED] = PlaybackSpeed.borner(speed) }

    /**
     * Écrite par son nom, comme le thème : voir [StreamQuality] pour ce que cela
     * interdit. Le profil et la sortie de la qualité automatique tiennent dans
     * une seule écriture : l'écran ne doit jamais relire l'un sans l'autre.
     */
    override suspend fun setStreamQuality(quality: StreamQuality) =
        ecrire("Qualité de lecture") {
            it[STREAM_QUALITY] = quality.name
            it[AUTOMATIC_QUALITY] = false
        }

    /**
     * Une clé à part plutôt qu'un quatrième nom sous [STREAM_QUALITY] : une
     * version antérieure, qui ne la connaît pas, retrouve le dernier profil fixe
     * au lieu de retomber sur l'original.
     */
    override suspend fun setAutomaticQuality() =
        ecrire("Qualité automatique") { it[AUTOMATIC_QUALITY] = true }

    override suspend fun setQualityOn(network: StreamNetwork, quality: StreamQuality) =
        ecrire("Qualité sur ${network.label}") { it[network.cle()] = quality.name }

    /**
     * Lu, transformé et écrit dans la même opération : voir l'interface. Borné à
     * l'écriture **et** à la relecture, comme la vitesse (A3).
     */
    override suspend fun updateReplayGain(transform: (ReglagesReplayGain) -> ReglagesReplayGain) =
        ecrire("ReplayGain") { fichier ->
            val nouveau = transform(fichier.asMap().reglagesReplayGain()).bornes()
            fichier[REPLAYGAIN_ACTIF] = nouveau.actif
            fichier[REPLAYGAIN_MODE] = nouveau.mode.name
            fichier[REPLAYGAIN_PREAMPLI] = nouveau.preampliDb
            fichier[REPLAYGAIN_PAR_DEFAUT] = nouveau.gainParDefautDb
            fichier[REPLAYGAIN_SATURATION] = nouveau.eviterSaturation
        }

    /**
     * Les six bandes s'écrivent ensemble, en une chaîne : une bande ne peut pas
     * être relue d'un réglage et sa voisine d'un autre. Le préréglage s'écrit par
     * sa clé, celle du bureau ; [PERSONNALISE] pour un réglage fait à la main.
     */
    override suspend fun updateEqualizer(transform: (ReglagesEgaliseur) -> ReglagesEgaliseur) =
        ecrire("Égaliseur") { fichier ->
            val nouveau = transform(fichier.asMap().reglagesEgaliseur())
            fichier[EGALISEUR_ACTIF] = nouveau.actif
            fichier[EGALISEUR_BANDES] = nouveau.bandesDb.joinToString(SEPARATEUR_BANDES)
            fichier[EGALISEUR_PREREGLAGE] = nouveau.prereglage?.cle ?: PERSONNALISE
        }

    /**
     * Écrit une préférence sans faire tomber celui qui la demande.
     *
     * L'échec d'écriture est retenu ici, comme l'est déjà celui de lecture. Les
     * appelants lancent dans la portée de leur ViewModel, laquelle n'a pas de
     * gestionnaire d'exception : un disque plein y ferait tomber l'application
     * entière — pour un thème ou une vitesse de lecture. Le choix est alors
     * simplement perdu, ce que l'écran dit de lui-même en restant sur l'ancienne
     * valeur, le flux n'ayant rien émis.
     *
     * `IOException` et non tout le reste : une annulation traverse elle aussi
     * `edit`, et l'avaler ferait survivre une écriture à la portée qui l'a
     * demandée.
     *
     * @param quoi ce qu'on tentait d'enregistrer, pour que le journal dise
     *   lequel des réglages a été perdu.
     */
    private suspend fun ecrire(quoi: String, transform: (MutablePreferences) -> Unit) {
        try {
            dataStore.edit(transform)
        } catch (erreur: IOException) {
            Log.w(TAG, "$quoi non enregistré", erreur)
        }
    }

    /**
     * Ce que le fichier ne sait pas dire vaut le défaut.
     *
     * Un nom de thème inconnu, une vitesse hors bornes : le cas se présente si
     * une version future en ajoute puis qu'on redescend, l'ancienne lisant
     * alors une valeur qu'elle ne connaît pas. Lever ici rendrait
     * l'application inutilisable pour un réglage d'apparence.
     */
    private fun Preferences.toAppPreferences(): AppPreferences {
        // Lues par la carte et non par `this[cle]`, dont le cast n'est pas
        // vérifié : une clé portant un autre type que le sien y lève une
        // `ClassCastException`. Elle surviendrait **après** le `catch`, posé en
        // amont de cette conversion, et emporterait l'application dans la
        // portée du ViewModel — pour une préférence. `as?` retombe sur le
        // défaut sans rien lever, et sans terminer le flux : le fichier reste
        // relu, si bien qu'un autre réglage change encore.
        //
        // Le cas se présente si une version future change le type d'une clé
        // puis qu'on redescend.
        val valeurs = asMap()

        return AppPreferences(
            theme = (valeurs[THEME] as? String)
                ?.let { name -> ThemeChoice.entries.firstOrNull { it.name == name } }
                ?: AppPreferences().theme,
            playbackSpeed = (valeurs[PLAYBACK_SPEED] as? Float)
                ?.let(PlaybackSpeed::borner)
                ?: AppPreferences().playbackSpeed,
            // Un profil inconnu retombe sur l'original, jamais sur un autre
            // profil transcodé : ne pas savoir ce qu'on a choisi ne doit pas
            // décider à la place de l'utilisateur de ce qu'il perd en fidélité.
            streamQuality = (valeurs[STREAM_QUALITY] as? String)?.enProfil()
                ?: AppPreferences().streamQuality,
            automaticQuality = valeurs[AUTOMATIC_QUALITY] as? Boolean
                ?: AppPreferences().automaticQuality,
            unmeteredQuality = (valeurs[StreamNetwork.Unmetered.cle()] as? String)?.enProfil()
                ?: AppPreferences().unmeteredQuality,
            meteredQuality = (valeurs[StreamNetwork.Metered.cle()] as? String)?.enProfil()
                ?: AppPreferences().meteredQuality,
            replayGain = valeurs.reglagesReplayGain(),
            equalizer = valeurs.reglagesEgaliseur(),
        )
    }

    /**
     * Le ReplayGain enregistré, chaque valeur absente ou illisible valant son
     * défaut. Les ajustements sont bornés à la relecture ; un mode inconnu relit
     * Automatique (A3).
     */
    private fun Map<Preferences.Key<*>, Any>.reglagesReplayGain(): ReglagesReplayGain {
        val defaut = ReglagesReplayGain()
        return ReglagesReplayGain(
            actif = this[REPLAYGAIN_ACTIF] as? Boolean ?: defaut.actif,
            mode = (this[REPLAYGAIN_MODE] as? String)
                ?.let { nom -> ModeDeGain.entries.firstOrNull { it.name == nom } }
                ?: defaut.mode,
            preampliDb = this[REPLAYGAIN_PREAMPLI] as? Float ?: defaut.preampliDb,
            gainParDefautDb = this[REPLAYGAIN_PAR_DEFAUT] as? Float ?: defaut.gainParDefautDb,
            eviterSaturation = this[REPLAYGAIN_SATURATION] as? Boolean ?: defaut.eviterSaturation,
        ).bornes()
    }

    /**
     * L'égaliseur enregistré. Des bandes illisibles, ou qui ne sont pas six,
     * relisent l'égaliseur plat (A3) ; un préréglage inconnu relit un réglage
     * personnalisé, qui garde les bandes telles qu'elles sont.
     */
    private fun Map<Preferences.Key<*>, Any>.reglagesEgaliseur(): ReglagesEgaliseur {
        val defaut = ReglagesEgaliseur.PAR_DEFAUT
        val actif = this[EGALISEUR_ACTIF] as? Boolean ?: defaut.actif
        val bandes = (this[EGALISEUR_BANDES] as? String)
            ?.split(SEPARATEUR_BANDES)
            ?.map { it.toFloatOrNull() ?: return defaut.avecActif(actif) }
            ?: return defaut.avecActif(actif)
        return ReglagesEgaliseur.de(actif, bandes, Prereglage.deCle(this[EGALISEUR_PREREGLAGE] as? String))
    }

    private fun String.enProfil(): StreamQuality? = StreamQuality.entries.firstOrNull { it.name == this }

    /** Chaque réseau a sa clé, nommée ici et non d'après l'entrée : la renommer ne perd rien. */
    private fun StreamNetwork.cle(): Preferences.Key<String> = when (this) {
        StreamNetwork.Unmetered -> UNMETERED_QUALITY
        StreamNetwork.Metered -> METERED_QUALITY
    }

    private companion object {
        const val TAG = "PreferencesStore"

        val THEME = stringPreferencesKey("theme")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val STREAM_QUALITY = stringPreferencesKey("stream_quality")
        val AUTOMATIC_QUALITY = booleanPreferencesKey("stream_quality_automatic")
        val UNMETERED_QUALITY = stringPreferencesKey("stream_quality_unmetered")
        val METERED_QUALITY = stringPreferencesKey("stream_quality_metered")

        val REPLAYGAIN_ACTIF = booleanPreferencesKey("replaygain")
        val REPLAYGAIN_MODE = stringPreferencesKey("replaygain_mode")
        val REPLAYGAIN_PREAMPLI = floatPreferencesKey("replaygain_preamp_db")
        val REPLAYGAIN_PAR_DEFAUT = floatPreferencesKey("replaygain_fallback_db")
        val REPLAYGAIN_SATURATION = booleanPreferencesKey("replaygain_prevent_clipping")

        val EGALISEUR_ACTIF = booleanPreferencesKey("equalizer")
        val EGALISEUR_BANDES = stringPreferencesKey("equalizer_bands_db")
        val EGALISEUR_PREREGLAGE = stringPreferencesKey("equalizer_preset")

        /** Le point décimal de `Float.toString` ne se confond pas avec ce séparateur. */
        const val SEPARATEUR_BANDES = ","
        const val PERSONNALISE = "custom"

        fun cleDuFiltre(compte: String) = stringPreferencesKey("source_filter:$compte")

        /** Trois reprises : de quoi passer un incident, pas une corruption. */
        const val MAX_TENTATIVES = 3L
        const val DELAI_REPRISE_MS = 200L
    }
}

/** Les préférences de l'application, sur leur fichier. */
fun preferencesStoreOf(context: Context): PreferencesStore =
    DataStorePreferencesStore(context.applicationContext.preferencesDataStore)

private val Context.preferencesDataStore by preferencesDataStore(name = "preferences")
