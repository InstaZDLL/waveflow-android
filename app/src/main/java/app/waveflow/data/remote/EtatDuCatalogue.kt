package app.waveflow.data.remote

/** Une bibliothèque du compte, telle que l'avis de la Bibliothèque la nomme (U13). */
data class BibliothequeDuCompte(
    val id: String,
    val nom: String,
    /** Vrai si la copie en montre quelque chose. */
    val copiee: Boolean,
    /** Vrai si un relevé complet l'attend : sans copie, ou d'une copie que le flux ne rattrape plus. */
    val releveDu: Boolean,
    /** Vrai si trois essais n'ont pas suffi à la relever (U15) : elle attend « Réessayer » ou la relève suivante. */
    val enPause: Boolean = false,
)

/** Ce que fait la relève en ce moment. */
enum class ActiviteDuCatalogue {
    REPOS,

    /** Une relève par le flux d'événements. */
    FLUX,

    /** Un relevé complet : « Catalogue du serveur en cours de lecture… ». */
    RELEVE,

    /** L'estimation qui précède une confirmation. */
    ESTIMATION,
}

/** Comment finit une relève par le flux que quelqu'un attend. */
enum class IssueDuFlux {
    FAITE,

    /** Un relevé complet occupe la relève : celle du flux le suivra, sans qu'on l'attende. */
    APRES_LE_RELEVE,

    /** Elle partira au retour du réseau (C7). */
    SANS_RESEAU,

    /** Voir [PanneDuCatalogue.SERVEUR]. */
    INJOIGNABLE,

    ECHEC,

    /** La session qui la demandait n'est plus ouverte. */
    AUTRE_SESSION,
}

/** Où la dernière relève a échoué. */
enum class PanneDuCatalogue {
    /** « Serveur injoignable » : pas de réponse, une réponse en erreur ou illisible. */
    SERVEUR,

    /** Le téléphone n'a pas pu écrire ou lire sa copie. */
    TELEPHONE,
}

/**
 * Une confirmation à montrer avant de relever sur un réseau facturé (U14).
 *
 * Elle se rend telle quelle à [ReleveDuCatalogue.accepter] ou
 * [ReleveDuCatalogue.refuser]. Les volumes sont en octets ; [enMoSuperieurs]
 * les arrondit comme la confirmation les montre.
 *
 * @property titres le nombre exact de titres des bibliothèques à relever ; `null` s'il n'a pas
 *   tenu dans le budget de l'estimation (Q14).
 * @property volume l'estimation de ce qui reste à recevoir ; `null` si elle est
 *   inconnue.
 * @property plafond le transfert où le relevé s'arrêtera pour redemander.
 * @property dejaRecu ce que les accords d'avant ont déjà reçu ; plus que zéro
 *   dit que cette demande vient d'un plafond atteint.
 */
class DemandeDAccord internal constructor(
    val titres: Long?,
    val volume: Long?,
    val plafond: Long,
    val dejaRecu: Long,
    internal val bibliotheques: Set<String>,
    internal val mesures: MesuresDuCatalogue,
)

/**
 * L'état de la copie du compte ouvert, pour l'avis de la Bibliothèque (U13).
 *
 * @property session la session dont il parle ; `null` sans session.
 * @property demande la confirmation qui attend une réponse, s'il y en a une.
 * @property sousAccord vrai tant qu'un relevé accepté n'a pas abouti.
 */
data class EtatDuCatalogue(
    val session: SessionDesignee? = null,
    val bibliotheques: List<BibliothequeDuCompte> = emptyList(),
    val liaison: Liaison = Liaison.ABSENTE,
    val activite: ActiviteDuCatalogue = ActiviteDuCatalogue.REPOS,
    val panne: PanneDuCatalogue? = null,
    val demande: DemandeDAccord? = null,
    val sousAccord: Boolean = false,
) {
    /**
     * Vrai si « Relever maintenant » a de quoi servir (Q8, Q11) : un relevé
     * complet attend un réseau non facturé, et le téléphone en a un, facturé.
     */
    val peutReleverMaintenant: Boolean
        get() = liaison == Liaison.FACTUREE &&
            bibliotheques.any { it.releveDu } &&
            demande == null &&
            !sousAccord &&
            activite != ActiviteDuCatalogue.ESTIMATION
}
