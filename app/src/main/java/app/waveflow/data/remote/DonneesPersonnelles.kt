package app.waveflow.data.remote

import android.database.sqlite.SQLiteException
import android.util.Log
import app.waveflow.data.local.ChangementPerso
import app.waveflow.data.local.DonneesPersoDao
import app.waveflow.data.local.EcouteDuServeurEntity
import app.waveflow.data.local.EcritureEnAttenteEntity
import app.waveflow.data.local.FavoriEntity
import app.waveflow.data.local.NoteEntity
import app.waveflow.data.local.SignetEntity
import app.waveflow.model.ServerSession
import app.waveflow.playback.MagasinDeSignets
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Une entité du serveur, telle qu'un favori ou une note la vise (D23). */
data class EntiteDuServeur(val sorte: String, val id: String)

/**
 * Un favori tel qu'il s'affiche.
 *
 * @property enAttente posé sur le téléphone, pas encore remis : il vient en
 *   tête (D26). Remis, il y reste jusqu'à la relève qui le ramène, sans être
 *   en attente.
 */
data class FavoriVu(val entite: EntiteDuServeur, val enAttente: Boolean)

/**
 * Les données personnelles d'un compte, telles que l'affichage les montre :
 * la projection, puis les écritures en attente du compte par-dessus (D16).
 *
 * @property favoris le plus récent d'abord, ceux en attente en tête.
 * @property signets le plus récemment posé d'abord, ceux en attente en tête.
 * @property historique les dernières écoutes terminées, la plus récente
 *   d'abord (D28).
 */
data class VueDesDonnees(
    val compte: String,
    val favoris: List<FavoriVu> = emptyList(),
    val notes: Map<EntiteDuServeur, Int> = emptyMap(),
    val signets: List<SignetEntity> = emptyList(),
    val historique: List<EcouteDuServeurEntity> = emptyList(),
) {
    private val cles: Set<EntiteDuServeur> = favoris.mapTo(HashSet()) { it.entite }

    fun estFavori(entite: EntiteDuServeur): Boolean = entite in cles

    fun note(entite: EntiteDuServeur): Int = notes[entite] ?: 0

    /** La position du signet de [trackId], ou `null` sans signet. */
    fun signet(trackId: String): Long? = signets.firstOrNull { it.trackId == trackId }?.positionMs
}

/** Ce que l'affichage du compte ouvert peut montrer. */
sealed interface EtatDeLaVue {
    /** La session se relit, ou la vue du compte se lit : rien à montrer encore. */
    data object Chargement : EtatDeLaVue

    /** Aucune session : rien à montrer. */
    data object SansSession : EtatDeLaVue

    /** La base n'a pas pu être lue ; [DonneesPersonnelles.relever] relance sa lecture. */
    data object Illisible : EtatDeLaVue

    data class Prete(val vue: VueDesDonnees) : EtatDeLaVue
}

/** La projection d'un compte, telle que la base la rend. */
data class ProjectionDuCompte(
    val favoris: List<FavoriEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val signets: List<SignetEntity> = emptyList(),
    val historique: List<EcouteDuServeurEntity> = emptyList(),
)

/**
 * Pose [ecritures], dans l'ordre de la file, sur la [projection] de [compte]
 * (D16). Une écriture se lit par sa cible et sa requête, comme elle partira :
 * l'affichage montre exactement ce que le serveur recevra.
 */
fun superposer(
    compte: String,
    projection: ProjectionDuCompte,
    ecritures: List<EcritureEnAttenteEntity>,
): VueDesDonnees = Superposition(compte, projection).apply { ecritures.forEach(::poser) }.vue()

/** La vue de [superposer], écriture après écriture. */
private class Superposition(private val compte: String, private val projection: ProjectionDuCompte) {

    private val favorisRecus = LinkedHashMap<EntiteDuServeur, FavoriVu>().apply {
        projection.favoris.forEach {
            val entite = EntiteDuServeur(it.sorte, it.entiteId)
            put(entite, FavoriVu(entite, enAttente = false))
        }
    }
    private val favorisEnTete = ArrayDeque<FavoriVu>()
    private val notes = projection.notes.associateTo(HashMap()) { EntiteDuServeur(it.sorte, it.entiteId) to it.note }
    private val signetsRecus = LinkedHashMap<String, SignetEntity>().apply {
        projection.signets.forEach { put(it.trackId, it) }
    }
    private val signetsEnTete = ArrayDeque<SignetEntity>()

    fun poser(ecriture: EcritureEnAttenteEntity) {
        when (val changement = changementDe(ecriture, maintenantMs = 0L)) {
            is ChangementPerso.FavoriPose -> favori(
                EntiteDuServeur(changement.sorte, changement.entiteId),
                pose = true,
                enAttente = !ecriture.remise,
            )
            is ChangementPerso.FavoriRetire -> favori(
                EntiteDuServeur(changement.sorte, changement.entiteId),
                pose = false,
                enAttente = false,
            )
            is ChangementPerso.NotePosee -> notes[EntiteDuServeur(changement.sorte, changement.entiteId)] =
                changement.note
            is ChangementPerso.NoteEffacee -> notes.remove(EntiteDuServeur(changement.sorte, changement.entiteId))
            is ChangementPerso.SignetPose -> signet(changement.trackId, changement.positionMs)
            is ChangementPerso.SignetEfface -> signet(changement.trackId, null)
            // Les playlists se superposent à part (`docs/playlists-du-serveur.md`, PL13).
            is ChangementPerso.EcouteTerminee, is ChangementPerso.PlaylistRemplacee,
            is ChangementPerso.PlaylistSupprimee, null,
            -> Unit
        }
    }

    private fun favori(entite: EntiteDuServeur, pose: Boolean, enAttente: Boolean) {
        favorisRecus.remove(entite)
        favorisEnTete.removeAll { it.entite == entite }
        // La plus récente d'abord.
        if (pose) favorisEnTete.addFirst(FavoriVu(entite, enAttente))
    }

    /** Pose le signet de [piste] à [position], ou l'efface sans position. */
    private fun signet(piste: String, position: Long?) {
        signetsRecus.remove(piste)
        signetsEnTete.removeAll { it.trackId == piste }
        if (position != null) {
            signetsEnTete.addFirst(SignetEntity(compte, piste, position, commentaire = null, majLeMs = 0L))
        }
    }

    fun vue() = VueDesDonnees(
        compte = compte,
        favoris = favorisEnTete + favorisRecus.values,
        notes = notes,
        signets = signetsEnTete + signetsRecus.values,
        historique = projection.historique,
    )
}

/**
 * Ce que fait [ecriture] à l'affichage (D16), lue par sa cible et sa requête
 * comme elle part. [maintenantMs] date un favori ou un signet posés.
 */
private fun changementDe(ecriture: EcritureEnAttenteEntity, maintenantMs: Long): ChangementPerso? {
    val cible = ecriture.cible.split(':')
    val pose = ecriture.methode == MethodeDEcriture.PUT.name
    val entite = cible.takeIf { it.size == PARTIES_D_UNE_ENTITE }?.let { EntiteDuServeur(it[1], it[2]) }
    val piste = cible.takeIf { it.size == PARTIES_D_UNE_PISTE }?.get(1)
    return when {
        cible.first() == "favorite" && entite != null -> if (pose) {
            ChangementPerso.FavoriPose(entite.sorte, entite.id, maintenantMs)
        } else {
            ChangementPerso.FavoriRetire(entite.sorte, entite.id)
        }
        cible.first() == "rating" && entite != null ->
            champ(ecriture.corps, "rating")?.toInt()?.takeIf { it > 0 }
                ?.let { ChangementPerso.NotePosee(entite.sorte, entite.id, it) }
                ?: ChangementPerso.NoteEffacee(entite.sorte, entite.id)
        cible.first() == "bookmark" && piste != null ->
            champ(ecriture.corps, "position_ms")?.takeIf { pose }
                ?.let { ChangementPerso.SignetPose(piste, it, commentaire = null, majLeMs = maintenantMs) }
                ?: ChangementPerso.SignetEfface(piste)
        else -> null
    }
}

/** `favorite:<sorte>:<id>`, `rating:<sorte>:<id>`. */
private const val PARTIES_D_UNE_ENTITE = 3

/** `bookmark:<piste>`. */
private const val PARTIES_D_UNE_PISTE = 2

/** Un champ entier du corps d'une écriture, tel que [Ecriture] l'a écrit. */
private fun champ(corps: String?, cle: String): Long? = corps?.let {
    runCatching { (Json.parseToJsonElement(it) as JsonObject)[cle]?.jsonPrimitive?.long }.getOrNull()
}

/**
 * Les données personnelles, pour les écrans et le lecteur : ce qu'ils
 * montrent ([vue]) et ce qu'ils écrivent, mis en file (D14) sous le compte
 * qui l'a fait.
 */
@Suppress("TooManyFunctions") // Un geste par fonction, tous sous le verrou de l'effacement (D8 bis).
class DonneesPersonnelles(
    private val dao: DonneesPersoDao,
    private val file: FileDesEcritures,
    private val releve: ReleveDesDonnees,
    private val session: ServerSessionRepository,
) : MagasinDeSignets {

    /**
     * Sérialise les mises en file et l'effacement d'un compte. Deux touchers
     * rapides du cœur lisent chacun l'état que l'autre a laissé, au lieu de
     * poser deux fois le même favori ; et une écriture entre en file avant
     * l'effacement de son compte, qui la retire, ou après, qui la refuse
     * (D8 bis).
     */
    private val bascule = Mutex()

    /**
     * Le nombre d'effacements de chaque compte depuis le démarrage : son
     * époque. Écrit sous [bascule], lu partout. Le processus qui meurt
     * emporte le lecteur qui l'avait lue : la mémoire suffit.
     */
    private val epoques = ConcurrentHashMap<String, Int>()

    /** Le compte ouvert, `null` sans session. */
    val compteOuvert: Flow<String?> = session.session.map(::compteDe).distinctUntilChanged()

    /**
     * Ce que montre l'affichage pour [compte] (D16), relu à chaque écriture
     * sur sa projection ou sa file. Les deux se lisent ensemble : lues à
     * part, une relève passée entre les deux rendrait un signet effacé, pris
     * dans la projection d'avant elle et plus masqué par la file d'après.
     */
    fun vue(compte: String): Flow<VueDesDonnees> = dao.observerLaVue(compte)
        .conflate()
        .map { lireLaVue(compte) }

    private suspend fun lireLaVue(compte: String): VueDesDonnees =
        dao.lireLaVue(compte, HISTORIQUE_AFFICHE).let {
            superposer(compte, ProjectionDuCompte(it.favoris, it.notes, it.signets, it.historique), it.ecritures)
        }

    /** Avancée par [relever] quand la lecture de la vue est tombée. */
    private val relanceDeLaVue = MutableStateFlow(0)

    /** Vrai depuis que la lecture de la vue est tombée, jusqu'à sa relance ou au compte suivant. */
    private val vueEnPanne = AtomicBoolean(false)

    /**
     * L'affichage du compte ouvert. Tant que la session se relit, il charge :
     * pas « sans session » au démarrage. Tombée sur une base illisible, sa
     * lecture repart à la relève suivante ([relever]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val etatOuvert: Flow<EtatDeLaVue> = combine(session.restored, compteOuvert, relanceDeLaVue) { relue, compte, _ ->
        relue to compte
    }.flatMapLatest { (relue, compte) ->
        when {
            !relue -> flowOf(EtatDeLaVue.Chargement)
            // Le drapeau et le compte se collectent à part : le drapeau peut
            // passer avant le compte qu'il suit. Une session ouverte charge
            // encore, son compte arrive. Course non éprouvée sous runTest.
            compte == null && compteDe(session.session.value) != null -> flowOf(EtatDeLaVue.Chargement)
            compte == null -> flowOf(EtatDeLaVue.SansSession)
            // Rien plutôt que la vue du compte d'avant, et une base illisible
            // ne coupe pas l'observation des comptes qui suivent.
            else -> vue(compte)
                .map<VueDesDonnees, EtatDeLaVue>(EtatDeLaVue::Prete)
                .onStart {
                    vueEnPanne.set(false)
                    emit(EtatDeLaVue.Chargement)
                }
                .catch {
                    Log.w(TAG, "Données personnelles illisibles", it)
                    vueEnPanne.set(true)
                    emit(EtatDeLaVue.Illisible)
                }
        }
    }

    /**
     * Pose ou retire le favori [entite] de [compte], celui que l'écran
     * montrait au toucher, selon ce que l'affichage montre (D16).
     *
     * @return faux si [compte] n'est plus le compte ouvert quand le verrou est
     *   pris (l'action ne passe pas au compte suivant, D24), ou pour une
     *   entité que le serveur ne prend pas (D23).
     */
    suspend fun basculerFavori(compte: String, entite: EntiteDuServeur): Boolean = bascule.withLock {
        if (!estOuvert(compte, entite)) return@withLock false
        val pose = !lireLaVue(compte).estFavori(entite)
        val ecriture = Ecriture.favori(entite.sorte, entite.id, pose) ?: return@withLock false
        file.mettreEnFile(compte, ecriture)
    }

    /**
     * Pose la note [note] (0 efface) sur [entite], sous [compte], celui que
     * l'écran montrait au toucher (D25) ; refusée comme [basculerFavori] si
     * ce n'est plus le compte ouvert.
     */
    suspend fun noter(compte: String, entite: EntiteDuServeur, note: Int): Boolean = bascule.withLock {
        // Sous le verrou : un compte lu ouvert ne s'efface pas avant la mise en file.
        if (!estOuvert(compte, entite)) return@withLock false
        val ecriture = Ecriture.note(entite.sorte, entite.id, note) ?: return@withLock false
        file.mettreEnFile(compte, ecriture)
    }

    /**
     * Met [ecriture] en file sous [compte], celui que l'écran montrait au
     * toucher ; refusée comme [basculerFavori] si ce n'est plus le compte
     * ouvert. [avant] passe sous le même verrou, juste avant la mise en file :
     * la fiche d'un titre ajouté à une playlist s'y range, et l'effacement du
     * compte ne la laisse pas derrière lui (`docs/playlists-du-serveur.md`, PL8).
     */
    suspend fun ecrire(compte: String, ecriture: Ecriture, avant: suspend () -> Unit = {}): Boolean =
        bascule.withLock {
            if (compteDe(session.session.value) != compte) {
                Log.i(TAG, "Action d'un compte qui n'est plus ouvert : ${ecriture.cible}")
                return@withLock false
            }
            avant()
            file.mettreEnFile(compte, ecriture)
        }

    /**
     * Écrit par [regler] un réglage du compte de [demandee], la session que
     * l'écran montrait au toucher. Sous le même verrou que l'effacement : le
     * réglage s'écrit avant lui, qui le retire, ou jamais, sa session étant
     * fermée (E4 de `docs/bibliotheque-unifiee.md`).
     *
     * @return faux si [demandee] n'est plus la session ouverte.
     */
    suspend fun reglerSous(demandee: SessionDesignee, regler: suspend () -> Unit): Boolean = bascule.withLock {
        if (session.designee() != demandee) {
            Log.i(TAG, "Réglage d'une session qui n'est plus ouverte")
            return@withLock false
        }
        regler()
        true
    }

    /** Vrai si [compte] est encore le compte ouvert ; à lire sous [bascule]. */
    private fun estOuvert(compte: String, entite: EntiteDuServeur): Boolean =
        (compteDe(session.session.value) == compte).also {
            if (!it) Log.i(TAG, "Action d'un compte qui n'est plus ouvert : ${entite.sorte} ${entite.id}")
        }

    /** Le signet de [trackId] sous [compte], tel que l'affichage le montre ; `null` sans. */
    override suspend fun signet(compte: String, trackId: String): Long? = lireLaVue(compte).signet(trackId)

    /** L'époque de [compte] : le lecteur la lit quand une piste commence, avec son compte (D29). */
    override fun epoque(compte: String): Int = epoques[compte] ?: 0

    /**
     * Pose le signet de [trackId] sous [compte], le compte de la piste, s'il
     * n'a pas été effacé depuis [epoque] (D29).
     */
    override suspend fun poserSignet(compte: String, epoque: Int, trackId: String, positionMs: Long): Boolean =
        Ecriture.signet(trackId, positionMs)?.let { mettreEnFileDepuis(compte, epoque, it) } ?: false

    /** Efface le signet de [trackId] sous [compte], s'il n'a pas été effacé depuis [epoque] (D29). */
    override suspend fun effacerSignet(compte: String, epoque: Int, trackId: String): Boolean =
        Ecriture.sansSignet(trackId)?.let { mettreEnFileDepuis(compte, epoque, it) } ?: false

    /**
     * Met [ecriture] en file sous [compte] si ses données n'ont pas été
     * effacées depuis [epoque] : une lecture commencée avant l'effacement ne
     * recrée rien (D8 bis). Une simple déconnexion ne change pas l'époque :
     * l'écriture attend la reconnexion du compte (D18). Les signets passent par
     * là, la file du lecteur (`docs/playlists-du-serveur.md`, PL26), et les
     * positions des épisodes de podcast (P9 de `docs/podcasts.md`).
     */
    suspend fun mettreEnFileDepuis(compte: String, epoque: Int, ecriture: Ecriture): Boolean =
        bascule.withLock {
            if (epoque(compte) != epoque) {
                Log.i(TAG, "Écriture d'un compte effacé depuis : ${ecriture.cible}")
                false
            } else {
                file.mettreEnFile(compte, ecriture)
            }
        }

    /** Relance une relève (D10), et la lecture de la vue si elle est tombée. */
    fun relever() {
        if (vueEnPanne.compareAndSet(true, false)) relanceDeLaVue.update { it + 1 }
        releve.reveiller()
    }

    /** Le nombre d'ouvertures de [compte] : la marque d'une demande d'effacement ([effacerLesDonnees]). */
    fun ouvertures(compte: String): Int = session.ouvertures(compte)

    /**
     * Efface tout ce que [compte] garde sur le téléphone (D8 bis), après les
     * mises en file en cours ; celles qui suivent, d'une lecture commencée
     * avant, sont refusées : l'époque du compte avance d'abord, même si
     * l'effacement échoue ensuite.
     *
     * La demande vaut pour la session fermée quand [compte] avait été ouvert
     * [ouvertures] fois. Si le compte est ouvert, ou s'est rouvert depuis
     * (un réessai après la reconnexion), elle est abandonnée : ses données
     * sont de nouveau celles d'une session, et ses écritures pas encore
     * envoyées.
     *
     * Fait, l'effacement n'est plus à reprendre au démarrage (D8 ter) ;
     * hors de [bascule], que la relecture de la session prend après le
     * verrou de la session.
     *
     * @return faux si la demande est abandonnée.
     */
    suspend fun effacerLesDonnees(compte: String, ouvertures: Int): Boolean {
        val efface = bascule.withLock {
            if (compteDe(session.session.value) == compte || session.ouvertures(compte) != ouvertures) {
                Log.i(TAG, "Effacement abandonné : le compte s'est rouvert depuis la demande")
                false
            } else {
                epoques.merge(compte, 1, Int::plus)
                releve.effacerLeCompte(compte)
                true
            }
        }
        if (efface) session.effacementFait(SessionDesignee(compte, ouvertures))
        return efface
    }

    /**
     * Efface [fermees], les comptes fermés pour être effacés dont le
     * processus est mort avant l'effacement (D8 ter). Appelé par la
     * relecture de la session, avant qu'elle la publie : aucune écriture,
     * aucune relève ne passe pendant ce temps.
     *
     * @return les comptes effacés ; celui qu'une base refuse d'effacer attend
     *   le démarrage suivant, sans retenir les autres.
     */
    suspend fun reprendreLesEffacements(fermees: Set<String>): Set<String> = bascule.withLock {
        val effaces = mutableSetOf<String>()
        for (compte in fermees) {
            epoques.merge(compte, 1, Int::plus)
            try {
                releve.effacerLeCompte(compte)
                effaces += compte
                Log.i(TAG, "Effacement interrompu par la fin du processus : repris")
            } catch (panne: SQLiteException) {
                Log.w(TAG, "Effacement confirmé non repris", panne)
            }
        }
        effaces
    }

    private fun compteDe(session: ServerSession): String? =
        (session as? ServerSession.Connected)?.let(SuggestionsDuCatalogue::compteDe)

    companion object {
        /** D28. */
        const val HISTORIQUE_AFFICHE = 50

        private const val TAG = "DonneesPersonnelles"
    }
}
