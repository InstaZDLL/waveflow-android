package app.waveflow.ui.horsligne

import android.net.Uri
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.Liaison
import app.waveflow.horsligne.Activite
import app.waveflow.horsligne.CauseDAttente
import app.waveflow.horsligne.Commandes
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.GesteGarde
import app.waveflow.horsligne.LimiteDePlace
import app.waveflow.horsligne.Poids
import app.waveflow.horsligne.RaisonDEchec
import app.waveflow.horsligne.reseauPermis
import app.waveflow.model.RemoteReplayGain
import app.waveflow.model.RemoteSong
import app.waveflow.playback.ReseauDuMoment

/*
 * Ce que les écrans disent de la musique gardée, sans rien dessiner (HO34 à
 * HO39 de `docs/hors-ligne.md`).
 */

/** Ce que désigne un geste, et de quoi le nommer. */
data class CibleGardee(val sorte: SorteDeGeste, val id: String, val titre: String? = null)

val GesteGarde.cible: CibleGardee
    get() = CibleGardee(
        sorte = SorteDeGeste.entries.firstOrNull { it.name == geste.sorte } ?: SorteDeGeste.PISTE,
        id = geste.cibleId,
        titre = geste.titre,
    )

/**
 * Ce qu'une ligne montre d'une piste.
 *
 * @property etat `null` si rien ne la garde.
 * @property echec la cause, pour une piste en échec.
 * @property introuvable le serveur ne la rend plus (HO31) ; une copie gardée se
 *   joue toujours.
 * @property avec les albums et les playlists qui la gardent : tant qu'il y en a,
 *   elle ne se retire pas seule (HO37).
 */
data class PisteDUneLigne(
    val etat: EtatDePiste? = null,
    val echec: RaisonDEchec? = null,
    val avec: List<CibleGardee> = emptyList(),
    val introuvable: Boolean = false,
)

/**
 * Où en est un ensemble de pistes, chacune comptée une fois.
 *
 * @property octets ce que pèsent celles déjà gardées.
 * @property demandees combien ont un geste qui les garde.
 */
data class Bilan(
    val total: Int,
    val gardees: Int,
    val enCours: Int,
    val enAttente: Int,
    val echecs: Int,
    val octets: Long,
) {
    val demandees: Int get() = gardees + enCours + enAttente + echecs

    /** Une seule icône pour tout l'ensemble ; `null` si rien n'en est gardé. */
    val etat: EtatDePiste?
        get() = when {
            demandees == 0 -> null
            enCours > 0 -> EtatDePiste.EN_COURS
            enAttente > 0 -> EtatDePiste.EN_ATTENTE
            echecs > 0 -> EtatDePiste.ECHEC
            else -> EtatDePiste.GARDEE
        }
}

/**
 * Ce que ferait un retrait.
 *
 * @property restent les pistes qu'un autre geste garde encore.
 */
data class EffetDuRetrait(val titres: Int, val octets: Long, val restent: Int)

/**
 * La musique gardée du compte [compte], rangée pour se lire par piste et par
 * album sans reparcourir la base.
 *
 * Une instance ne parle que d'un compte : un écran qui la montre et le geste
 * qu'il déclenche portent le même.
 *
 * @property compte `null` sans session, et tant qu'on ne le sait pas.
 * @property sessionRelue faux au démarrage : la session se dit fermée sans qu'on
 *   en sache rien, et la musique du téléphone n'est encore celle de personne.
 */
@Suppress("TooManyFunctions") // Une question d'écran par fonction, toutes sur le même état.
class VueHorsLigne(val compte: String?, val etat: EtatHorsLigne, val sessionRelue: Boolean = true) {

    private val pret = etat as? EtatHorsLigne.Pret

    /** Faux tant qu'on ne sait pas ce qui est gardé : rien ne s'annonce, ni ne se propose. */
    val connue: Boolean get() = compte != null && pret != null

    val gestes: List<GesteGarde> get() = pret?.gestes.orEmpty()

    /** Deux lignes pour une piste : c'est la copie entière qu'on joue, et qu'on montre (HO33). */
    private val pistes: Map<String, PisteGardeeEntity> = buildMap {
        for (ligne in pret?.pistes.orEmpty()) {
            if (this[ligne.pisteId]?.etatLu != EtatDePiste.GARDEE) put(ligne.pisteId, ligne)
        }
    }

    private val parCible = gestes.associateBy { it.cible.sorte to it.cible.id }

    private val porteurs: Map<String, List<CibleGardee>> = buildMap<String, MutableList<CibleGardee>> {
        for (geste in gestes) {
            for (piste in geste.pistes.toSet()) getOrPut(piste) { mutableListOf() } += geste.cible
        }
    }

    val toutes: Set<String> get() = pistes.keys

    val enCours: List<PisteGardeeEntity> get() = pistes.values.filter { it.etatLu == EtatDePiste.EN_COURS }

    fun piste(id: String): PisteDUneLigne {
        val ligne = pistes[id] ?: return PisteDUneLigne()
        return PisteDUneLigne(
            etat = ligne.etatLu,
            echec = ligne.raison.takeIf { ligne.etatLu == EtatDePiste.ECHEC },
            avec = porteurs[id].orEmpty().filter { it.sorte != SorteDeGeste.PISTE },
            introuvable = ligne.introuvable,
        )
    }

    fun geste(sorte: SorteDeGeste, id: String): GesteGarde? = parCible[sorte to id]

    fun bilan(ids: Collection<String>): Bilan {
        val distinctes = ids.toSet()
        val siennes = distinctes.mapNotNull { pistes[it] }
        fun combien(etat: EtatDePiste) = siennes.count { it.etatLu == etat }
        return Bilan(
            total = distinctes.size,
            gardees = combien(EtatDePiste.GARDEE),
            enCours = combien(EtatDePiste.EN_COURS),
            enAttente = combien(EtatDePiste.EN_ATTENTE),
            echecs = combien(EtatDePiste.ECHEC),
            octets = siennes.octetsGardes(),
        )
    }

    /** La pochette d'un geste : celle du premier de ses titres qui en a une. */
    fun pochetteDe(geste: GesteGarde, pochette: (String) -> Uri?): Uri? =
        geste.pistes.firstNotNullOfOrNull { pistes[it]?.fiche?.pochette }?.let(pochette)

    /** HO31 : combien de [geste] le serveur ne rend plus ; aucun si c'est l'album ou la playlist qui manque. */
    fun introuvables(geste: GesteGarde): Int =
        if (geste.geste.introuvable) 0 else geste.pistes.toSet().count { pistes[it]?.introuvable == true }

    fun enEchec(ids: Collection<String>): List<PisteGardeeEntity> =
        ids.toSet().mapNotNull { pistes[it] }.filter { it.etatLu == EtatDePiste.ECHEC }

    /** HO36 : ce qui s'en va avec [geste], et lui seul. */
    fun siOnRetire(geste: GesteGarde): EffetDuRetrait {
        val (partent, restent) = geste.pistes.toSet().partition { porteurs[it].orEmpty().size <= 1 }
        return EffetDuRetrait(partent.size, partent.mapNotNull { pistes[it] }.octetsGardes(), restent.size)
    }

    fun siOnRetireTout() = EffetDuRetrait(pistes.size, pistes.values.octetsGardes(), restent = 0)

    /** Les pistes de [ids] qui attendent un accord pour partir sur un réseau facturé (HO15). */
    fun sansAccord(ids: Collection<String>, commandes: Commandes): List<PisteGardeeEntity> =
        ids.toSet().mapNotNull { pistes[it] }
            .filter { it.etatLu == EtatDePiste.EN_ATTENTE && !reseauPermis(it, commandes, Liaison.FACTUREE) }

    /** La raison que porte la première de [ids] qui attend : le serveur l'a fait revenir. */
    internal fun raisonDAttente(ids: Collection<String>): RaisonDEchec? =
        ids.firstNotNullOfOrNull { id -> pistes[id]?.takeIf { it.etatLu == EtatDePiste.EN_ATTENTE } }?.raison

    /**
     * Les titres de [ids], dans leur ordre et doublons compris, lisibles sans le
     * serveur (HO39).
     *
     * @param sansNom le nom d'une piste dont la fiche n'est pas encore arrivée,
     *   et que son geste ne nomme pas : la file et le lecteur le montrent aussi.
     */
    fun titres(ids: List<String>, sansNom: String, pochette: (String) -> Uri?): List<RemoteSong> = ids.map { id ->
        val geste = geste(SorteDeGeste.PISTE, id)?.geste
        pistes[id]?.fiche.enTitre(id, pochette).let {
            if (it.title.isBlank()) it.copy(title = geste?.titre ?: sansNom, artist = geste?.artiste) else it
        }
    }

    private fun Collection<PisteGardeeEntity>.octetsGardes() =
        filter { it.etatLu == EtatDePiste.GARDEE }.sumOf { it.taille ?: 0L }
}

private val PisteGardeeEntity.raison: RaisonDEchec?
    get() = RaisonDEchec.entries.firstOrNull { it.name == cause }

private fun FicheGardee?.enTitre(id: String, pochette: (String) -> Uri?) = RemoteSong(
    id = id,
    title = this?.titre.orEmpty(),
    album = this?.album,
    albumId = this?.albumId,
    artist = this?.artiste,
    trackNumber = this?.numero,
    durationMs = this?.dureeMs ?: 0L,
    artworkUri = this?.pochette?.let(pochette),
    replayGain = RemoteReplayGain(this?.gainDePiste, this?.picDePiste, this?.gainDAlbum, this?.picDAlbum),
    artistId = this?.artisteId,
)

/** Ce que fait le moteur, et ce qui le retient, pour le compte ouvert. */
internal data class Conditions(
    val commandes: Commandes = Commandes(),
    val activite: Activite = Activite(),
    val reseau: ReseauDuMoment = ReseauDuMoment.LIBRE,
)

/** Pourquoi rien ne part, en une seule phrase : la cause que l'utilisateur peut lever d'abord (HO23). */
internal enum class Attente {
    PAUSE,

    /** HO15 : sur les données mobiles. */
    WIFI,
    WIFI_FACTURE,
    VPN_FACTURE,
    RESEAU_FACTURE,

    /** HO42. */
    WIFI_SANS_INTERNET,
    PAS_DE_RESEAU,
    LIMITE,
    STOCKAGE,
    SERVEUR_INJOIGNABLE,

    /** Il répond, mais ses fichiers n'arrivent pas ; il se retente seul. */
    SERVEUR_MUET,
    SERVEUR_OCCUPE,

    /** Rien ne la retient : son tour vient. */
    SON_TOUR,
    ;

    /** « Continuer » s'offre : un accord suffirait. */
    val attendUnAccord: Boolean get() = this in setOf(WIFI, WIFI_FACTURE, VPN_FACTURE, RESEAU_FACTURE)
}

/** Ce qui retient celles de [ids] qui attendent ; `null` si aucune n'attend, ou si l'une d'elles est en route. */
internal fun attenteDe(vue: VueHorsLigne, ids: Collection<String>, conditions: Conditions): Attente? {
    val bilan = vue.bilan(ids)
    return when {
        bilan.enAttente == 0 -> null
        conditions.commandes.pause -> Attente.PAUSE
        bilan.enCours > 0 -> null
        else -> attenteDuReseau(vue, ids, conditions) ?: attenteDeLaPlace(conditions) ?: attenteDuServeur(vue, ids)
    }
}

private fun attenteDuReseau(vue: VueHorsLigne, ids: Collection<String>, conditions: Conditions): Attente? =
    when (conditions.reseau) {
        ReseauDuMoment.ABSENT -> Attente.PAS_DE_RESEAU
        ReseauDuMoment.WIFI_SANS_INTERNET -> Attente.WIFI_SANS_INTERNET
        ReseauDuMoment.LIBRE -> null
        else -> conditions.reseau.attente.takeIf { vue.sansAccord(ids, conditions.commandes).isNotEmpty() }
    }

private fun attenteDeLaPlace(conditions: Conditions): Attente? = when {
    CauseDAttente.LIMITE in conditions.activite.causes -> Attente.LIMITE
    CauseDAttente.STOCKAGE in conditions.activite.causes -> Attente.STOCKAGE
    else -> null
}

private fun attenteDuServeur(vue: VueHorsLigne, ids: Collection<String>): Attente = when (vue.raisonDAttente(ids)) {
    RaisonDEchec.SERVEUR_INJOIGNABLE, RaisonDEchec.RESEAU_PERDU -> Attente.SERVEUR_INJOIGNABLE
    RaisonDEchec.SERVEUR_MUET -> Attente.SERVEUR_MUET
    RaisonDEchec.SERVEUR_OCCUPE -> Attente.SERVEUR_OCCUPE
    RaisonDEchec.STOCKAGE -> Attente.STOCKAGE
    else -> Attente.SON_TOUR
}

private val ReseauDuMoment.attente: Attente
    get() = when (this) {
        ReseauDuMoment.MOBILE -> Attente.WIFI
        ReseauDuMoment.WIFI_FACTURE -> Attente.WIFI_FACTURE
        ReseauDuMoment.VPN_FACTURE -> Attente.VPN_FACTURE
        else -> Attente.RESEAU_FACTURE
    }

/**
 * Ce qui manquerait pour garder [voulu] octets de plus (HO17).
 *
 * @property disponible ce qui tient encore.
 * @property parLaLimite c'est la limite choisie qui arrête, et non le téléphone.
 */
internal data class Manque(val voulu: Long, val disponible: Long, val parLaLimite: Boolean)

/** @param promis ce que des pistes déjà demandées prendront encore d'abord. */
internal fun manqueDePlace(voulu: Long, promis: Long, poids: Poids, limite: Long?): Manque? {
    val surLeTelephone = poids.place.libre - LimiteDePlace.LIBRE_AU_MOINS - promis
    val sousLaLimite = limite?.let { it - poids.place.prise - promis }
    val disponible = listOfNotNull(surLeTelephone, sousLaLimite).min()
    if (voulu <= disponible) return null
    return Manque(voulu, disponible.coerceAtLeast(0L), parLaLimite = disponible == sousLaLimite)
}
