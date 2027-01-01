package app.waveflow.horsligne

import app.waveflow.data.remote.ServerException
import java.io.IOException

/**
 * Pourquoi une piste ne s'est pas téléchargée (HO22 de `docs/hors-ligne.md`).
 * Le nom s'écrit sur le disque : il ne se renomme pas.
 *
 * @property arreteLaFile la panne vaut pour toutes les pistes : les suivantes
 *   échoueraient de même, et n'essaient pas avant le prochain réveil.
 * @property comptee la panne vient de cette piste : au bout de
 *   [ESSAIS_AU_PLUS] elle s'arrête, au lieu d'attendre sans fin.
 */
enum class RaisonDEchec(val arreteLaFile: Boolean = false, val comptee: Boolean = false) {
    /**
     * Le transfert ne s'est pas ouvert, ou s'est coupé en route. Le serveur
     * venait de répondre : la file continue. Si c'est tout le réseau qui
     * manque, la piste suivante le dira ([SERVEUR_INJOIGNABLE]).
     */
    RESEAU_PERDU,

    /** Le réseau de cet instant est facturé sans accord, ou n'en est pas un (HO15). */
    RESEAU_NON_PERMIS(arreteLaFile = true),

    /** Le serveur ne répond pas, ou un relais répond à sa place. */
    SERVEUR_INJOIGNABLE(arreteLaFile = true),

    /** Le serveur répond, mais ses fichiers n'arrivent pas : les suivants attendraient autant. */
    SERVEUR_MUET(arreteLaFile = true),

    /** `429` : pas maintenant. */
    SERVEUR_OCCUPE(arreteLaFile = true),

    /** Le compte de la piste n'est pas, ou plus, celui de la session (HO30). */
    COMPTE(arreteLaFile = true),

    /** Le téléphone n'a pas pu ranger les octets : plein, le plus souvent. */
    STOCKAGE(arreteLaFile = true),

    /** La copie n'a pas la taille annoncée (HO10). */
    COPIE_INCOMPLETE(comptee = true),

    ERREUR_DU_SERVEUR(comptee = true),

    /** Le serveur ne rend plus cette piste, sans dire pourquoi (HO31). */
    INTROUVABLE(comptee = true),

    /** Une panne qu'on ne sait pas nommer. */
    INATTENDUE(comptee = true),

    /** Une copie annoncée gardée n'est plus entière sur le téléphone (HO11). */
    COPIE_PERDUE,

    /** Le fichier a changé sur le serveur depuis le premier octet (HO24). */
    VERSION_CHANGEE,

    /** Plus rien ne demande cette piste. */
    RETIREE,
    ;

    companion object {
        /** Le premier essai, puis trois réveils (HO22). */
        const val ESSAIS_AU_PLUS = 4
    }
}

/**
 * Une panne que Media3 a raison de retenter tout de suite : il ne retente que
 * les `IOException`. Le message ne dit que la raison, sans la panne d'origine
 * en cause : elle nomme l'adresse du serveur, et Media3 journalise ce qu'il
 * reçoit.
 */
internal class PanneDeTelechargement(val raison: RaisonDEchec) : IOException("Téléchargement interrompu : $raison")

/**
 * Un refus que retenter tout de suite ne changerait pas. Ce n'est pas une
 * `IOException`, et Media3 abandonne donc au premier.
 *
 * @property version ce que le serveur rend à présent, quand la raison est
 *   [RaisonDEchec.VERSION_CHANGEE].
 */
internal class RefusDeTelechargement(
    val raison: RaisonDEchec,
    val version: VersionDuServeur? = null,
) : RuntimeException("Téléchargement refusé : $raison")

/** La raison d'un échec rendu par Media3. */
internal fun raisonDe(echec: Exception?): RaisonDEchec = when (echec) {
    is PanneDeTelechargement -> echec.raison
    is RefusDeTelechargement -> echec.raison
    // La source du réseau n'en laisse passer aucune autre : celle-ci vient du
    // cache, qui n'a pas pu écrire.
    is IOException -> RaisonDEchec.STOCKAGE
    else -> RaisonDEchec.INATTENDUE
}

/** Une panne d'un appel au serveur, dite sans son adresse. */
internal fun ServerException.enPanneDeTelechargement(): Exception = when (this) {
    is ServerException.Unreachable -> PanneDeTelechargement(RaisonDEchec.SERVEUR_INJOIGNABLE)
    // Un `403` refuse cette piste, pas le compte : la file n'a pas à s'arrêter.
    is ServerException.Unauthorized ->
        if (httpCode == INTERDIT) panneDuCode(httpCode) else RefusDeTelechargement(RaisonDEchec.COMPTE)
    is ServerException.Rejected -> panneDuCode(httpCode)
    // Sans réponse du serveur, une `IOException` vient du magasin de la session,
    // qui n'a pas pu enregistrer un jeton neuf. Non éprouvé.
    is ServerException.Unexpected ->
        if (httpCode == null && cause is IOException) {
            PanneDeTelechargement(RaisonDEchec.STOCKAGE)
        } else {
            panneDuCode(httpCode)
        }
}

/** La panne que dit un code HTTP ; `null` pour une réponse illisible. */
internal fun panneDuCode(code: Int?): Exception = when (code) {
    TROP_DE_REQUETES -> RefusDeTelechargement(RaisonDEchec.SERVEUR_OCCUPE)
    ABSENT -> RefusDeTelechargement(RaisonDEchec.INTROUVABLE)
    in RELAIS_SANS_SERVEUR -> PanneDeTelechargement(RaisonDEchec.SERVEUR_INJOIGNABLE)
    else -> PanneDeTelechargement(RaisonDEchec.ERREUR_DU_SERVEUR)
}

private const val TROP_DE_REQUETES = 429
internal const val ABSENT = 404
internal const val INTERDIT = 403

/** Un relais répond, mais ne joint pas le serveur : c'est une absence, pas une erreur de sa part. */
private val RELAIS_SANS_SERVEUR = setOf(502, 503, 504)
