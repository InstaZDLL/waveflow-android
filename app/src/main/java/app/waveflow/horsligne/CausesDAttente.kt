package app.waveflow.horsligne

import app.waveflow.data.local.CommandeEntity
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.Liaison

/**
 * Ce qui retient une piste (HO23 de `docs/hors-ligne.md`). Une piste peut en
 * avoir plusieurs, et ne part que lorsqu'aucune ne reste : en lever une ne lève
 * jamais les autres.
 */
enum class CauseDAttente {
    /** L'utilisateur a mis en pause. */
    PAUSE,

    /**
     * Rien ne tient l'application en vie pour télécharger : ni écran, ni
     * service, ni travail de fond. C'est ce que laisse un temps épuisé (HO21).
     */
    TEMPS,

    /** Le compte ouvert n'est pas celui de la piste (HO30). */
    COMPTE,

    /** Pas de réseau, ou un réseau facturé sans accord (HO15). */
    RESEAU,

    /** La limite choisie est atteinte (HO16). */
    LIMITE,

    /** Il resterait moins de [LimiteDePlace.LIBRE_AU_MOINS] sur le téléphone (HO16). */
    STOCKAGE,
    ;

    companion object {
        /** Celles de la place : elles arrêtent la file à la première piste qui ne tient pas (HO17). */
        internal val DE_PLACE = setOf(LIMITE, STOCKAGE)
    }
}

/** Les limites de place que propose l'application, en octets ; `null` pour aucune (HO16). */
object LimiteDePlace {
    const val GO = 1_000_000_000L

    val CHOIX: List<Long?> = listOf(5 * GO, 10 * GO, 20 * GO, 50 * GO, null)

    const val PAR_DEFAUT = 10 * GO

    /** Ce qu'un téléchargement doit laisser libre sur le téléphone. */
    const val LIBRE_AU_MOINS = GO
}

/**
 * Ce que l'utilisateur a demandé, tenu dans `hors_ligne.db`.
 *
 * @property mobilesToujours autorise toujours un réseau facturé (HO15).
 * @property limite en octets ; `null` pour aucune.
 */
data class Commandes(
    val pause: Boolean = false,
    val mobilesToujours: Boolean = false,
    val limite: Long? = LimiteDePlace.PAR_DEFAUT,
) {
    internal fun enLignes() = listOf(
        CommandeEntity(PAUSE, if (pause) 1 else 0),
        CommandeEntity(MOBILES, if (mobilesToujours) 1 else 0),
        CommandeEntity(LIMITE, limite ?: SANS_LIMITE),
    )

    internal companion object {
        private const val PAUSE = "pause"
        private const val MOBILES = "mobiles_toujours"
        private const val LIMITE = "limite"
        private const val SANS_LIMITE = -1L

        fun lire(lignes: List<CommandeEntity>): Commandes {
            val valeurs = lignes.associate { it.nom to it.valeur }
            val limite = valeurs[LIMITE] ?: LimiteDePlace.PAR_DEFAUT
            return Commandes(
                pause = valeurs[PAUSE] == 1L,
                mobilesToujours = valeurs[MOBILES] == 1L,
                limite = limite.takeIf { it >= 0 },
            )
        }
    }
}

/**
 * La place, tous comptes compris.
 *
 * @property prise ce qui est gardé, plus ce qu'il reste à recevoir aux pistes
 *   parties : deux pistes qui partent ensemble ne comptent pas sur les mêmes
 *   octets.
 * @property libre ce que le téléphone a de libre, moins la même réserve.
 */
data class Place(val prise: Long, val libre: Long) {
    fun reserver(reste: Long) = Place(prise + reste, libre - reste)
}

/**
 * Ce que pèse la musique gardée.
 *
 * @property place celle de tous les comptes, pochettes comprises.
 * @property parCompte la musique reçue de chaque compte, pistes en route comprises.
 * @property aVenir ce que les pistes demandées par chaque compte prendront encore,
 *   lu avec le reste : une piste qui finit ne se compte pas des deux côtés.
 */
data class Poids(val place: Place, val parCompte: Map<String, Long>, val aVenir: Map<String, Long> = emptyMap()) {
    fun de(compte: String?): Long = parCompte[compte] ?: 0L

    fun desAutresQue(compte: String?): Long = (parCompte - setOfNotNull(compte)).values.sum()
}

/** Ce que le moteur sait de lui-même au moment de décider. */
data class EtatDuMoteur(val compte: String?, val commandes: Commandes, val place: Place) {
    fun reserver(reste: Long) = copy(place = place.reserver(reste))
}

/**
 * Tout ce qui retient [piste], sans rien lire ni attendre.
 *
 * Une piste déjà partie ne se juge pas sur la place libre du téléphone : HO16
 * ne parle que de commencer, et si le téléphone se remplit pendant ce temps,
 * l'écriture le dira. Une piste déjà gardée est là pour sa pochette ou ses
 * paroles (HO27) : la limite ne les retient pas, mais leur poids compte ensuite
 * contre les pistes suivantes.
 *
 * @param reste les octets qu'il lui manque ; un de plus que rien quand sa
 *   taille n'est pas connue.
 * @param liaison `null` tant que le réseau n'a pas été lu.
 * @param tenu quelque chose tient l'application en vie pour télécharger.
 */
internal fun causesDAttente(
    piste: PisteGardeeEntity,
    reste: Long,
    etat: EtatDuMoteur,
    liaison: Liaison?,
    tenu: Boolean,
): Set<CauseDAttente> = buildSet {
    if (etat.commandes.pause) add(CauseDAttente.PAUSE)
    if (!tenu) add(CauseDAttente.TEMPS)
    if (piste.compte != etat.compte) add(CauseDAttente.COMPTE)
    if (!reseauPermis(piste, etat.commandes, liaison)) add(CauseDAttente.RESEAU)
    val limite = etat.commandes.limite
    if (piste.etatLu != EtatDePiste.GARDEE && limite != null && etat.place.prise + reste > limite) {
        add(CauseDAttente.LIMITE)
    }
    if (piste.etatLu != EtatDePiste.EN_COURS && etat.place.libre - reste < LimiteDePlace.LIBRE_AU_MOINS) {
        add(CauseDAttente.STOCKAGE)
    }
}

/** HO15 : le réseau non facturé, ou un accord. */
internal fun reseauPermis(piste: PisteGardeeEntity, commandes: Commandes, liaison: Liaison?): Boolean = when (liaison) {
    null, Liaison.ABSENTE -> false
    Liaison.LIBRE -> true
    Liaison.FACTUREE -> commandes.mobilesToujours || piste.accordMobile
}
