package app.waveflow.data

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.waveflow.data.remote.cleDuCompteRelue
import app.waveflow.model.RemoteReplayGain
import app.waveflow.model.RemoteSong
import app.waveflow.suggestion.IdDeLAppareil
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.PisteEpinglee
import app.waveflow.suggestion.Raison
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.suggestion.SuggestionEpinglee
import app.waveflow.suggestion.TirageDuJour
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import java.io.IOException

/**
 * Le tirage de la suggestion du jour, tel qu'il survit au redémarrage.
 *
 * Interface pour que les tests de l'accueil n'aient pas à écrire sur disque.
 */
interface TirageStore {

    /** Le tirage enregistré, nul s'il n'y en a jamais eu ou qu'il est illisible. */
    val tirage: Flow<TirageDuJour?>

    /**
     * Change le tirage d'après ce qui est enregistré **au moment d'écrire**, dans
     * la même opération : c'est ce qui permet à [epingler] de ne rien écraser.
     * Une écriture en échec est notée et perdue, sans rien lever (S12).
     */
    suspend fun modifier(transform: (TirageDuJour?) -> TirageDuJour?)
}

/**
 * Le tirage dans un DataStore à lui, à part des préférences : ce n'est pas un
 * choix de l'utilisateur, et il change chaque jour.
 *
 * Le [dataStore] est reçu et non fabriqué ici, pour la raison que donne
 * [DataStorePreferencesStore].
 */
class DataStoreTirageStore(
    private val dataStore: DataStore<Preferences>,
) : TirageStore {

    /**
     * Les écritures réussies, comptées : c'est ce qui réveille une lecture
     * abandonnée.
     */
    private val ecritures = MutableStateFlow(0L)

    /**
     * Comme les préférences : une lecture en échec rend « aucun tirage » et
     * reprend, trois fois. Un fichier encore illisible après elles n'est plus
     * relu de lui-même — boucler sur une corruption durable ne servirait à rien
     * —, mais le flux ne se termine pas : terminé, il figerait la bande, et
     * « Autre suggestion » écrirait sans que rien ne bouge. Il attend la
     * prochaine écriture réussie, preuve que le fichier se lit de nouveau
     * (`edit` le lit d'abord), et repart de là. Une écriture réussie pendant la
     * lecture en échec la relance aussitôt.
     */
    override val tirage: Flow<TirageDuJour?> = flow {
        while (true) {
            val vues = ecritures.value
            emitAll(lecture())
            ecritures.first { it != vues }
        }
    }

    /** Une lecture du fichier, qui se termine quand les reprises sont épuisées. */
    private fun lecture(): Flow<TirageDuJour?> = dataStore.data
        .retryWhen { erreur, tentative ->
            Log.w(TAG, "Tirage illisible, aucun tirage", erreur)
            emit(emptyPreferences())
            val reprendre = tentative < MAX_TENTATIVES
            if (reprendre) delay(DELAI_REPRISE_MS)
            reprendre
        }
        .catch { emit(emptyPreferences()) }
        .map { it.enTirage() }

    override suspend fun modifier(transform: (TirageDuJour?) -> TirageDuJour?) {
        try {
            dataStore.edit { fichier ->
                val apres = transform(fichier.enTirage())
                fichier.clear()
                if (apres != null) fichier.ecrire(apres)
            }
            ecritures.update { it + 1 }
        } catch (erreur: IOException) {
            Log.w(TAG, "Tirage non enregistré", erreur)
        }
    }

    private fun MutablePreferences.ecrire(tirage: TirageDuJour) {
        this[JOUR] = tirage.jour
        this[ESSAIS] = tirage.essais
        val epinglee = tirage.epinglee ?: return
        this[SORTE] = epinglee.sorte.name
        when (val piste = epinglee.piste) {
            is IdDeLAppareil -> this[PISTE] = piste.songId
            is PisteDuServeur -> ecrire(piste)
        }
        val raison = epinglee.raison
        raison.ecoutes?.let { this[ECOUTES] = it }
        raison.derniereEcouteMs?.let { this[DERNIERE_ECOUTE] = it }
        raison.artisteAncre?.let { this[ARTISTE_ANCRE] = it }
        raison.ecoutesArtiste?.let { this[ECOUTES_ARTISTE] = it }
        raison.ajouteeMs?.let { this[AJOUTEE] = it }
    }

    /** Une piste du serveur, entière : la bande se redessine sans réseau (S23). */
    private fun MutablePreferences.ecrire(piste: PisteDuServeur) {
        val song = piste.song
        this[SERVEUR] = piste.serveur
        this[PISTE_DU_SERVEUR] = song.id
        // Borné comme à la lecture : un titre plus long ferait tenir l'épinglée
        // pour absente au prochain démarrage.
        this[TITRE] = song.title.take(NOM_MAX)
        song.artist?.let { this[ARTISTE] = it }
        song.album?.let { this[ALBUM] = it }
        song.albumId?.let { this[ALBUM_ID] = it }
        song.artworkUri?.let { this[POCHETTE] = it.toString() }
        this[DUREE] = song.durationMs
        song.replayGain.trackGainDb?.let { this[GAIN_TITRE] = it }
        song.replayGain.trackPeak?.let { this[PIC_TITRE] = it }
        song.replayGain.albumGainDb?.let { this[GAIN_ALBUM] = it }
        song.replayGain.albumPeak?.let { this[PIC_ALBUM] = it }
    }

    /**
     * Ce que le fichier ne sait pas dire vaut « aucun tirage », ou « rien
     * d'épinglé » : le jour reprend alors à sa première suggestion, ce qui ne
     * coûte rien. Lu par la carte et avec `as?`, comme les préférences, pour
     * qu'une clé d'un autre type ne lève pas.
     */
    private fun Preferences.enTirage(): TirageDuJour? {
        val valeurs = asMap()
        val jour = valeurs[JOUR] as? Long ?: return null
        val essais = (valeurs[ESSAIS] as? Int)?.takeIf { it >= 0 } ?: return null
        val sorte = (valeurs[SORTE] as? String)?.let { nom -> SorteDeSuggestion.entries.firstOrNull { it.name == nom } }
        val piste: PisteEpinglee? = (valeurs[PISTE] as? Long)?.let(::IdDeLAppareil) ?: pisteDuServeur(valeurs)
        val epinglee = if (sorte != null && piste != null) {
            SuggestionEpinglee(
                sorte = sorte,
                piste = piste,
                raison = Raison(
                    ecoutes = valeurs[ECOUTES] as? Int,
                    derniereEcouteMs = valeurs[DERNIERE_ECOUTE] as? Long,
                    // Un nom d'artiste sans fin n'est pas un nom : écarté plutôt
                    // que porté jusqu'à l'écran.
                    artisteAncre = (valeurs[ARTISTE_ANCRE] as? String)?.takeIf { it.length <= NOM_MAX },
                    ecoutesArtiste = valeurs[ECOUTES_ARTISTE] as? Long,
                    ajouteeMs = valeurs[AJOUTEE] as? Long,
                ),
            )
        } else {
            null
        }
        return TirageDuJour(jour, essais, epinglee)
    }

    /**
     * La piste du serveur épinglée, nulle sans son serveur, son identifiant ou
     * son titre. Un texte démesuré n'est pas porté jusqu'à l'écran : écarté s'il
     * est facultatif, il fait tenir l'épinglée pour absente sinon.
     */
    private fun pisteDuServeur(valeurs: Map<Preferences.Key<*>, Any>): PisteDuServeur? {
        fun texte(cle: Preferences.Key<String>, max: Int = NOM_MAX) =
            (valeurs[cle] as? String)?.takeIf { it.length <= max }
        val serveur = texte(SERVEUR, ADRESSE_MAX)
        val id = texte(PISTE_DU_SERVEUR)
        val titre = texte(TITRE)
        if (serveur == null || id == null || titre == null) return null
        return PisteDuServeur(
            // Écrite avant que la clé ne prenne l'adresse normalisée, elle
            // désigne encore le même compte.
            cleDuCompteRelue(serveur),
            RemoteSong(
                id = id,
                title = titre,
                album = texte(ALBUM),
                albumId = texte(ALBUM_ID),
                artist = texte(ARTISTE),
                trackNumber = null,
                durationMs = valeurs[DUREE] as? Long ?: 0L,
                artworkUri = texte(POCHETTE, ADRESSE_MAX)?.toUri(),
                replayGain = RemoteReplayGain(
                    trackGainDb = valeurs[GAIN_TITRE] as? Double,
                    trackPeak = valeurs[PIC_TITRE] as? Double,
                    albumGainDb = valeurs[GAIN_ALBUM] as? Double,
                    albumPeak = valeurs[PIC_ALBUM] as? Double,
                ),
            ),
        )
    }

    private companion object {
        const val TAG = "TirageStore"

        val JOUR = longPreferencesKey("jour")
        val ESSAIS = intPreferencesKey("essais")
        val SORTE = stringPreferencesKey("sorte")
        val PISTE = longPreferencesKey("piste")
        val ECOUTES = intPreferencesKey("ecoutes")
        val DERNIERE_ECOUTE = longPreferencesKey("derniere_ecoute")
        val ARTISTE_ANCRE = stringPreferencesKey("artiste_ancre")
        val ECOUTES_ARTISTE = longPreferencesKey("ecoutes_artiste")
        val AJOUTEE = longPreferencesKey("ajoutee")

        // L'épinglée du serveur (S23).
        val SERVEUR = stringPreferencesKey("serveur")
        val PISTE_DU_SERVEUR = stringPreferencesKey("piste_du_serveur")
        val TITRE = stringPreferencesKey("titre")
        val ARTISTE = stringPreferencesKey("artiste")
        val ALBUM = stringPreferencesKey("album")
        val ALBUM_ID = stringPreferencesKey("album_id")
        val POCHETTE = stringPreferencesKey("pochette")
        val DUREE = longPreferencesKey("duree")
        val GAIN_TITRE = doublePreferencesKey("gain_titre")
        val PIC_TITRE = doublePreferencesKey("pic_titre")
        val GAIN_ALBUM = doublePreferencesKey("gain_album")
        val PIC_ALBUM = doublePreferencesKey("pic_album")

        /** Bien au-delà d'un nom d'artiste réel. */
        const val NOM_MAX = 512

        /** Bien au-delà d'une adresse de serveur ou de pochette réelle. */
        const val ADRESSE_MAX = 2048

        const val MAX_TENTATIVES = 3L
        const val DELAI_REPRISE_MS = 200L
    }
}

/** Le tirage de l'application, sur son fichier. */
fun tirageStoreOf(context: Context): TirageStore =
    DataStoreTirageStore(context.applicationContext.tirageDataStore)

private val Context.tirageDataStore by preferencesDataStore(name = "suggestion_du_jour")
