package app.waveflow.data.remote

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.waveflow.model.ServerSession
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Là où la session survit au redémarrage.
 *
 * Interface pour que les tests n'aient pas à écrire sur disque.
 */
interface SessionStore {
    suspend fun read(): ServerSession

    /**
     * Écrit [session]. Une session ouverte retire son compte des fermetures
     * pour effacer, dans la même écriture : une reconnexion annule
     * l'effacement confirmé de ce compte, et de lui seul
     * (`docs/donnees-personnelles.md`, D8 ter). Elle retire aussi la demande
     * de connexion en attente (`docs/connexion-navigateur.md`, C6).
     */
    suspend fun write(session: ServerSession)

    /** Ferme la session ; les fermetures pour effacer restent. */
    suspend fun clear()

    /**
     * Ferme la session et range [compte] parmi les fermetures pour effacer,
     * en une seule écriture : la fermeture et la confirmation de l'effacement
     * atteignent le disque ensemble, ou pas du tout (D8 ter).
     */
    suspend fun fermerPourEffacer(compte: String)

    /**
     * Les comptes fermés pour être effacés, et pas rouverts depuis.
     *
     * @throws IOException si le fichier ne se lit pas : la lecture ne sait
     *   pas quels comptes sont fermés, et ne doit pas répondre « aucun ».
     */
    suspend fun fermeesPourEffacer(): Set<String>

    /** Retire [comptes] des fermetures pour effacer : leurs données sont effacées. */
    suspend fun oublierLesFermetures(comptes: Set<String>)

    /**
     * La connexion demandée au navigateur, encore en attente ; `null` s'il n'y
     * en a pas, ou si elle ne se lit pas (`docs/connexion-navigateur.md`, C3).
     */
    suspend fun demandeDeConnexion(): DemandeDeConnexion?

    /** Range [demande], à la place de celle qui attendait (C4). */
    suspend fun ecrireLaDemande(demande: DemandeDeConnexion)

    /** @throws IOException si le retrait n'atteint pas le disque : il n'est alors pas fait (C8). */
    suspend fun retirerLaDemande()
}

/**
 * Session rangée dans un DataStore de préférences.
 *
 * Le stockage n'est pas chiffré : il repose sur le bac à sable applicatif et le
 * chiffrement de l'appareil. `security-crypto`, la seule brique androidx qui
 * offrirait mieux, n'est jamais sortie d'alpha et n'est plus maintenue. Un
 * appareil rooté ou déverrouillé donne donc accès au jeton de rafraîchissement ;
 * la contrepartie est qu'il se révoque depuis le serveur.
 *
 * Hors de Room à dessein : ce n'est pas de la donnée relationnelle, et surtout
 * ça n'a rien à faire dans une sauvegarde de playlists.
 */
class DataStoreSessionStore internal constructor(private val dataStore: DataStore<Preferences>) : SessionStore {

    constructor(context: Context) : this(context.applicationContext.sessionDataStore)

    override suspend fun read(): ServerSession = dataStore.data
        // Un fichier illisible ou corrompu remonte en IOException. La lecture a
        // lieu au démarrage, hors de toute portée qui rattraperait : mieux vaut
        // repartir déconnecté et redemander le mot de passe que ne pas démarrer.
        .catch { error ->
            if (error is IOException) {
                Log.w(TAG, "Session illisible, on repart déconnecté", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { it.toSession() }
        .first()

    override suspend fun write(session: ServerSession) {
        when (session) {
            is ServerSession.Disconnected -> clear()
            is ServerSession.Connected -> dataStore.edit {
                it[FERMEES_POUR_EFFACER]?.let { fermees ->
                    it[FERMEES_POUR_EFFACER] = fermees - cleDuCompte(session.serverUrl, session.username)
                }
                it[SERVER_URL] = session.serverUrl
                it[USERNAME] = session.username
                it[ACCESS_TOKEN] = session.accessToken
                it[REFRESH_TOKEN] = session.refreshToken
                it[DEVICE_ID] = session.deviceId
                it[ACCESS_EXPIRES_AT] = session.accessExpiresAtMs
                it.remove(DEMANDE)
            }
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.oublierLaSession() }
    }

    override suspend fun fermerPourEffacer(compte: String) {
        dataStore.edit {
            it.oublierLaSession()
            it[FERMEES_POUR_EFFACER] = (it[FERMEES_POUR_EFFACER] ?: emptySet()) + compte
        }
    }

    // Sans le repli de [read] : une lecture ratée n'est pas une liste vide.
    override suspend fun fermeesPourEffacer(): Set<String> = dataStore.data.first()[FERMEES_POUR_EFFACER] ?: emptySet()

    override suspend fun oublierLesFermetures(comptes: Set<String>) {
        dataStore.edit { prefs ->
            prefs[FERMEES_POUR_EFFACER]?.let { prefs[FERMEES_POUR_EFFACER] = it - comptes }
        }
    }

    override suspend fun demandeDeConnexion(): DemandeDeConnexion? {
        val texte = try {
            dataStore.data.first()[DEMANDE] ?: return null
        } catch (illisible: IOException) {
            Log.w(TAG, "Demande de connexion illisible, elle est à refaire", illisible)
            return null
        }
        return try {
            Json.decodeFromString<DemandeDeConnexion>(texte)
        } catch (_: SerializationException) {
            // Sans l'exception : son message cite le texte, donc les secrets (E2).
            Log.w(TAG, "Demande de connexion d'une autre forme, elle est à refaire")
            null
        }
    }

    override suspend fun ecrireLaDemande(demande: DemandeDeConnexion) {
        dataStore.edit { it[DEMANDE] = Json.encodeToString(demande) }
    }

    override suspend fun retirerLaDemande() {
        dataStore.edit { it.remove(DEMANDE) }
    }

    private fun MutablePreferences.oublierLaSession() {
        SESSION.forEach { remove(it) }
    }

    /**
     * Une session partiellement écrite vaut pas de session : sans l'un de ces
     * champs, aucun appel authentifié n'aboutirait, et mieux vaut redemander le
     * mot de passe que boucler sur des 401.
     */
    private fun Preferences.toSession(): ServerSession {
        val serverUrl = this[SERVER_URL] ?: return ServerSession.Disconnected
        val username = this[USERNAME] ?: return ServerSession.Disconnected
        val accessToken = this[ACCESS_TOKEN] ?: return ServerSession.Disconnected
        val refreshToken = this[REFRESH_TOKEN] ?: return ServerSession.Disconnected
        val deviceId = this[DEVICE_ID] ?: return ServerSession.Disconnected

        return ServerSession.Connected(
            serverUrl = serverUrl,
            username = username,
            accessToken = accessToken,
            refreshToken = refreshToken,
            deviceId = deviceId,
            accessExpiresAtMs = this[ACCESS_EXPIRES_AT] ?: 0L,
        )
    }

    private companion object {
        const val TAG = "SessionStore"

        val SERVER_URL = stringPreferencesKey("server_url")
        val USERNAME = stringPreferencesKey("username")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val ACCESS_EXPIRES_AT = longPreferencesKey("access_expires_at")

        /** Les clés de la session : une fermeture les retire, et elles seules. */
        val SESSION = listOf(SERVER_URL, USERNAME, ACCESS_TOKEN, REFRESH_TOKEN, DEVICE_ID, ACCESS_EXPIRES_AT)

        /** Les comptes fermés pour être effacés (D8 ter), sous leur clé ([cleDuCompte]). */
        val FERMEES_POUR_EFFACER = stringSetPreferencesKey("fermees_pour_effacer")

        /** La connexion demandée au navigateur, en une valeur : jamais à moitié écrite. */
        val DEMANDE = stringPreferencesKey("demande_de_connexion")
    }
}

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "session_serveur",
)
