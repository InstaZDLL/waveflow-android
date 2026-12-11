package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.FicheEntity
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteReplayGain
import app.waveflow.model.RemoteSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Les fiches des entités du serveur que les données personnelles nomment par
 * leur seul identifiant (D27 de `docs/donnees-personnelles.md`).
 *
 * Une fiche se demande pour une ligne composée à l'écran ([demander]), et la
 * demande s'annule avec la composition qui l'a faite. Au plus [EN_VOL]
 * requêtes partent ensemble, pour toute l'application ; une même fiche n'est
 * jamais demandée deux fois à la fois, et une fiche connue ne se redemande
 * pas.
 *
 * @param effacement le nombre d'effacements d'un compte, lu avant la requête.
 * @param ranger range les fiches lues sous un compte, s'il n'a pas été effacé
 *   depuis la lecture d'[effacement] (D8 bis) ; vrai si elles sont rangées.
 */
class FichesDuServeur(
    private val dao: DonneesPersoDao,
    private val api: CatalogApi,
    private val session: ServerSessionRepository,
    private val portee: CoroutineScope,
    private val effacement: suspend (compte: String) -> Int = { 0 },
    private val ranger: suspend (compte: String, effacement: Int, fiches: List<FicheEntity>) -> Boolean =
        { _, _, fiches ->
            dao.rangerLesReponses(fiches)
            true
        },
) {

    private val places = Semaphore(EN_VOL)

    /** Les demandes en vol, par fiche. Lues et écrites sous [verrou]. */
    private val enVol = mutableMapOf<Cle, Demande>()
    private val verrou = Mutex()

    private data class Cle(val compte: String, val entite: EntiteDuServeur)

    /**
     * Une requête en vol, lancée dans [portee] et non dans la composition qui
     * l'a demandée, et le nombre de lignes qui l'attendent : la dernière qui
     * s'en va l'annule. [attentes] se lit et s'écrit sous [verrou].
     */
    private class Demande(val travail: Deferred<Boolean>) {
        var attentes = 1
    }

    /** Les fiches connues de [compte], par entité. */
    fun fiches(compte: String): Flow<Map<EntiteDuServeur, FicheEntity>> =
        dao.observerFiches(compte).map { fiches -> fiches.associateBy { EntiteDuServeur(it.sorte, it.entiteId) } }

    /**
     * Demande la fiche de [entite] sous [compte], si elle n'est pas connue, et
     * attend sa réponse. Appelée par la composition d'une ligne : l'annuler
     * (la ligne sort de l'écran) laisse partir la requête pour les autres
     * lignes qui l'attendent, et l'annule s'il n'en reste aucune.
     *
     * Une erreur se tait : la ligne reste en attente, et la prochaine
     * composition redemande (D27), ou la ligne elle-même, qu'on touche.
     *
     * @return faux si la fiche n'a pas pu être lue ni rangée, ou si la base
     *   ne dit pas si elle est connue : la ligne le dit, et propose de
     *   réessayer.
     */
    suspend fun demander(compte: String, entite: EntiteDuServeur): Boolean {
        if (entite.sorte !in SORTES_D_ENTITES) return true
        return when (connue(compte, entite)) {
            true -> true
            false -> attendre(compte, entite)
            null -> false
        }
    }

    /** Attend la requête de [entite], lancée par la première ligne qui la veut. */
    private suspend fun attendre(compte: String, entite: EntiteDuServeur): Boolean {
        val cle = Cle(compte, entite)
        val demande = verrou.withLock {
            enVol[cle]?.also { it.attentes++ }
                ?: Demande(lancer(compte, entite)).also { enVol[cle] = it }
        }
        demande.travail.start()
        return try {
            demande.travail.await()
        } finally {
            // Même annulée, la ligne doit rendre sa place : sinon la requête
            // resterait comptée pour une ligne qui ne l'attend plus.
            withContext(NonCancellable) {
                verrou.withLock {
                    demande.attentes--
                    if (demande.attentes == 0) {
                        demande.travail.cancel()
                        if (enVol[cle] === demande) enVol.remove(cle)
                    }
                }
            }
        }
    }

    /** Le nombre de lignes qui attendent la fiche de [entite] : 0 si aucune requête n'est en vol. */
    internal suspend fun attentes(compte: String, entite: EntiteDuServeur): Int =
        verrou.withLock { enVol[Cle(compte, entite)]?.attentes ?: 0 }

    /** La requête, prête à partir dans [portee] quand la première ligne l'attend. */
    private fun lancer(compte: String, entite: EntiteDuServeur): Deferred<Boolean> =
        portee.async(start = CoroutineStart.LAZY) { places.withPermit { chercher(compte, entite) } }

    /** Vrai si la fiche de [entite] est rangée ; `null` si la base ne le dit pas. */
    private suspend fun connue(compte: String, entite: EntiteDuServeur): Boolean? = try {
        dao.fiche(compte, entite.sorte, entite.id) != null
    } catch (panne: SQLiteException) {
        Log.w(TAG, "Fiche illisible", panne)
        null
    }

    /**
     * La requête elle-même, sous le compte demandé ; rien sous un autre (D1).
     * Sa réponse ne se range pas si le compte a été effacé pendant qu'elle
     * était en vol (D8 bis).
     *
     * @return vrai si la fiche est connue au retour.
     */
    private suspend fun chercher(compte: String, entite: EntiteDuServeur): Boolean = try {
        // Une autre demande a pu la ranger depuis que la ligne a regardé.
        when (connue(compte, entite)) {
            true -> true
            null -> false
            false -> {
                val effacementAuDepart = effacement(compte)
                // Sans jeton de ce compte, rien n'est lu.
                val fiche = chercherAvecUnSecondJeton(compte, entite)
                fiche != null && ranger(compte, effacementAuDepart, listOf(fiche))
            }
        }
    } catch (annule: CancellationException) {
        throw annule
    } catch (echec: ServerException) {
        Log.i(TAG, "Fiche non reçue : ${entite.sorte} ${entite.id}", echec)
        false
    } catch (panne: SQLiteException) {
        Log.w(TAG, "Fiche non rangée", panne)
        false
    } catch (panne: Exception) {
        // La requête tourne dans [portee], hors de toute composition : une
        // panne imprévue (le magasin de la session, par exemple) ne doit
        // pas faire tomber l'application. La ligne reste en attente.
        Log.w(TAG, "Fiche non lue", panne)
        false
    }

    private suspend fun chercherAvecUnSecondJeton(compte: String, entite: EntiteDuServeur): FicheEntity? {
        val premier = session.authorize()?.takeIf { it.compte == compte } ?: return null
        return try {
            lire(premier, entite)
        } catch (refuse: ServerException.Unauthorized) {
            session.expireAccessToken(premier.accessToken)
            val renouvele = session.authorize()?.takeIf { it.compte == compte } ?: throw refuse
            lire(renouvele, entite)
        }
    }

    /** La fiche lue sur le serveur ; absente sur un `404` (D27). */
    private suspend fun lire(appel: AuthorizedCall, entite: EntiteDuServeur): FicheEntity {
        val absente = FicheEntity(appel.compte, entite.sorte, entite.id, absente = true)
        return try {
            when (entite.sorte) {
                SORTE_PISTE -> api.track(appel.serverUrl, appel.accessToken, entite.id)?.ficheDe(appel.compte)
                    ?: absente
                SORTE_ALBUM -> api.album(appel.serverUrl, appel.accessToken, entite.id).album.ficheDe(appel.compte)
                else -> api.artist(appel.serverUrl, appel.accessToken, entite.id).artist.ficheDe(appel.compte)
            }
        } catch (refus: ServerException.Rejected) {
            if (refus.httpCode != HTTP_NOT_FOUND) throw refus
            absente
        }
    }

    internal companion object {
        private const val TAG = "FichesDuServeur"

        /** D27 : quatre requêtes au plus, pour toute l'application. */
        const val EN_VOL = 4

        private const val HTTP_NOT_FOUND = 404
    }
}

/** La fiche de cet album, rangée sous [compte] (D27). */
fun RemoteAlbum.ficheDe(compte: String): FicheEntity = FicheEntity(
    compte = compte,
    sorte = SORTE_ALBUM,
    entiteId = id,
    titre = title,
    artiste = artist,
    artisteId = artistId,
    annee = year,
    pochette = artworkUri?.toString(),
)

/** La fiche de cet artiste, rangée sous [compte] (D27). */
fun RemoteArtist.ficheDe(compte: String): FicheEntity = FicheEntity(
    compte = compte,
    sorte = SORTE_ARTISTE,
    entiteId = id,
    titre = name,
    pochette = artworkUri?.toString(),
)

/**
 * La piste que décrit cette fiche, pour la lancer depuis la page des favoris ;
 * `null` pour une fiche d'album ou d'artiste, ou absente du serveur.
 */
fun FicheEntity.versPiste(): RemoteSong? = takeIf { sorte == SORTE_PISTE && !absente }?.let {
    RemoteSong(
        id = entiteId,
        title = titre,
        album = album,
        albumId = albumId,
        artist = artiste,
        trackNumber = numero,
        durationMs = dureeMs,
        artworkUri = pochette?.let(Uri::parse),
        replayGain = RemoteReplayGain(gainPisteDb, cretePiste, gainAlbumDb, creteAlbum),
        artistId = artisteId,
    )
}
