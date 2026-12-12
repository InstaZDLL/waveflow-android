package app.waveflow.data.remote

import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.playback.MagasinDeSignets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/*
 * La position dans un épisode de podcast (`docs/podcasts.md`, P8 à P10). Le
 * serveur la garde dans un signet, comme celle d'une piste, mais ne la met ni
 * dans l'instantané ni dans le journal : elle se relit dans le `position_ms`
 * de l'épisode, et dans la file d'écritures pour ce que le téléphone n'a pas
 * encore remis.
 */

/**
 * La position d'un épisode, posée ([ms]) ou effacée (`null`), telle que la
 * mémoire la connaît.
 */
data class PositionConnue(val ms: Long?)

/**
 * Les positions des épisodes, en mémoire, par compte : celles que le serveur
 * vient de rendre avec la vue ou une page, et celles que le téléphone vient
 * d'écrire (P10).
 *
 * Une lecture du serveur ne remplace pas une position que le serveur
 * n'avait pas encore quand sa requête est partie : sa réponse porte la
 * position d'avant. Chaque écriture prend un numéro ; une lecture note le
 * numéro courant avant de partir ([marque]), et ses positions ne passent que
 * sur les épisodes écrits avant lui, et dont l'écriture était déjà remise au
 * serveur (voir [lues]). Chaque lecture prend aussi un numéro à son départ :
 * une lecture partie plus tôt, qui finit après une plus récente, ne remplace
 * pas ce que celle-ci a rangé.
 *
 * Chaque position porte l'époque du compte quand elle est entrée ([epoqueDe],
 * D8 bis de `docs/donnees-personnelles.md`) : des données effacées depuis
 * l'emportent avec elles, comme la file d'écritures qu'elles ont vidée. Une
 * lecture partie avant l'effacement ne range rien.
 */
class PositionsDesEpisodes(private val epoqueDe: (compte: String) -> Int = { 0 }) {

    private data class Entree(val position: PositionConnue, val ecriteA: Long, val epoque: Int, val lueA: Long = 0L)

    private val entrees = HashMap<Pair<String, String>, Entree>()

    private var horloge = 0L

    private var departs = 0L

    /**
     * Ce qu'une lecture note avant de partir : le numéro de la dernière
     * écriture, l'époque du compte, et son propre numéro de départ.
     */
    data class Depart(val horloge: Long, val epoque: Int, val numero: Long = 0L)

    /** À lire avant de demander des épisodes au serveur sous [compte]. */
    @Synchronized
    fun marque(compte: String): Depart = Depart(horloge, epoqueDe(compte), ++departs)

    /**
     * Le téléphone vient d'écrire la position de [episodeId] sous [compte] :
     * [positionMs], ou effacée. [epoque] est celle sous laquelle la file l'a
     * acceptée : un effacement survenu depuis l'a déjà emportée, et elle ne
     * remplace pas ce qu'une lecture a rangé depuis.
     */
    @Synchronized
    fun ecrite(compte: String, episodeId: String, positionMs: Long?, epoque: Int) {
        if (epoque != epoqueDe(compte)) return
        horloge++
        entrees[compte to episodeId] = Entree(PositionConnue(positionMs), ecriteA = horloge, epoque = epoque)
    }

    /**
     * Le serveur a rendu [positions] sous [compte], pour une requête partie à
     * [depuis]. Rien ne se range si les données du compte ont été effacées
     * depuis. Pour les épisodes de [enAttente], dont une écriture n'était pas
     * encore remise au départ, c'est la position de cette écriture qui se
     * range : la réponse ne peut pas la contenir, et la mémoire, préférée à
     * l'écriture une fois remise, ramènerait la position d'avant. Rangée, elle
     * survit à la relève qui retirera l'écriture remise, même quand la mémoire
     * ne la tenait pas encore (après un redémarrage).
     */
    @Synchronized
    fun lues(
        compte: String,
        positions: Map<String, Long?>,
        depuis: Depart,
        enAttente: Map<String, Long?> = emptyMap(),
    ) {
        val epoque = epoqueDe(compte)
        if (epoque != depuis.epoque) return
        positions.forEach { (episodeId, lue) ->
            val positionMs = if (episodeId in enAttente) enAttente[episodeId] else lue
            val cle = compte to episodeId
            val actuelle = entrees[cle]?.takeIf { it.epoque == epoque }
            val plusRecente = actuelle != null && (actuelle.ecriteA > depuis.horloge || actuelle.lueA > depuis.numero)
            if (!plusRecente) {
                entrees[cle] = Entree(
                    PositionConnue(positionMs),
                    ecriteA = actuelle?.ecriteA ?: 0L,
                    epoque = epoque,
                    lueA = depuis.numero,
                )
            }
        }
    }

    /** La position connue de [episodeId] sous [compte], ou `null` si la mémoire n'en sait rien. */
    @Synchronized
    fun connue(compte: String, episodeId: String): PositionConnue? =
        entrees[compte to episodeId]?.takeIf { it.epoque == epoqueDe(compte) }?.position
}

/**
 * Les signets des épisodes, pour [app.waveflow.playback.SignetsDuLecteur] :
 * ses seuils et son pilote sont ceux des pistes (P8), seul le magasin change.
 *
 * @param epoqueDe l'époque d'un compte (D8 bis de
 *   `docs/donnees-personnelles.md`), celle des données personnelles.
 * @param mettreEnFile met une écriture dans la file du lot 18, sous un compte
 *   et s'il n'a pas été effacé depuis l'époque donnée ; faux si elle n'y est
 *   pas entrée.
 * @param ecrituresDe la file d'écritures d'un compte, dans l'ordre.
 */
class SignetsDesEpisodes(
    private val positions: PositionsDesEpisodes,
    private val epoqueDe: (compte: String) -> Int,
    private val mettreEnFile: suspend (compte: String, epoque: Int, ecriture: Ecriture) -> Boolean,
    private val ecrituresDe: suspend (compte: String) -> List<EcritureEnAttenteEntity>,
) : MagasinDeSignets {

    override fun epoque(compte: String): Int = epoqueDe(compte)

    /**
     * La position de [trackId], un épisode, sous [compte] (P10) : la dernière
     * écriture pas encore remise, sinon la mémoire, sinon la dernière
     * écriture remise ; `null` sans position.
     */
    override suspend fun signet(compte: String, trackId: String): Long? {
        val cible = cibleDuSignetDEpisode(trackId)
        val siennes = ecrituresDe(compte).filter { it.cible == cible }
        siennes.lastOrNull { !it.remise }?.let { return positionDeLEcriture(it) }
        positions.connue(compte, trackId)?.let { return it.ms }
        return siennes.lastOrNull()?.let(::positionDeLEcriture)
    }

    override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long): Boolean =
        ecrire(compte, epoque, trackId, Ecriture.signetDEpisode(trackId, positionMs), positionMs)

    override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String): Boolean =
        ecrire(compte, epoque, trackId, Ecriture.sansSignetDEpisode(trackId), positionMs = null)

    private suspend fun ecrire(
        compte: String,
        epoque: Int,
        episodeId: String,
        ecriture: Ecriture?,
        positionMs: Long?,
    ): Boolean {
        if (ecriture == null) return false
        return mettreEnFile(compte, epoque, ecriture).also { enFile ->
            if (enFile) positions.ecrite(compte, episodeId, positionMs, epoque)
        }
    }
}

/** Ce que laisse [ecriture] : sa position si elle en pose une, `null` si elle efface. */
private fun positionDeLEcriture(ecriture: EcritureEnAttenteEntity): Long? {
    if (ecriture.methode != MethodeDEcriture.PUT.name) return null
    val corps = ecriture.corps ?: return null
    return runCatching {
        (Json.parseToJsonElement(corps) as JsonObject)["position_ms"]?.jsonPrimitive?.longOrNull
    }.getOrNull()
}

/**
 * Pose la position de l'épisode [episodeId] (P9) : la requête d'un signet de
 * piste, `PUT /api/v2/bookmarks/<id>`, sous une cible propre aux épisodes,
 * que l'affichage des données personnelles ne lit pas.
 */
fun Ecriture.Companion.signetDEpisode(episodeId: String, positionMs: Long): Ecriture? =
    signet(episodeId, positionMs)?.copy(cible = cibleDuSignetDEpisode(episodeId))

/** Efface la position de l'épisode [episodeId] (P9) ; voir [signetDEpisode]. */
fun Ecriture.Companion.sansSignetDEpisode(episodeId: String): Ecriture? =
    sansSignet(episodeId)?.copy(cible = cibleDuSignetDEpisode(episodeId))

/** `podcast-bookmark:<id>` : une cible que l'affichage des données personnelles ignore (P9). */
fun cibleDuSignetDEpisode(episodeId: String) = "$CIBLE_DES_EPISODES$episodeId"

/**
 * Les épisodes dont la file tient une écriture de position pas encore remise
 * au serveur, avec la position de la dernière ([ecritures] dans l'ordre) :
 * posée, ou `null` si elle efface.
 */
fun episodesEnAttente(ecritures: List<EcritureEnAttenteEntity>): Map<String, Long?> =
    ecritures.filter { !it.remise && it.cible.startsWith(CIBLE_DES_EPISODES) }
        .associate { it.cible.removePrefix(CIBLE_DES_EPISODES) to positionDeLEcriture(it) }

private const val CIBLE_DES_EPISODES = "podcast-bookmark:"
