package app.waveflow.ui.server

import app.waveflow.data.remote.ChoixDeConnexion
import app.waveflow.data.remote.EchecDuNavigateur
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.hoteAnnonce

private const val HTTP_INTERDIT = 403

/** Le `code` du serveur quand il n'accepte que son fournisseur d'identité. */
private const val MOT_DE_PASSE_DESACTIVE = "password_sign_in_disabled"

private const val INATTENDU = "Le serveur a répondu de façon inattendue."

internal const val SESSION_NON_ENREGISTREE = "La session n'a pas pu être enregistrée sur l'appareil."

/** Le dernier geste n'est pas sur le disque : la demande attend toujours (C8 de `docs/connexion-navigateur.md`). */
internal const val DISQUE_EN_PANNE =
    "L'appareil n'a pas pu enregistrer ce changement. Annulez, puis recommencez."

/** Vrai si le serveur n'accepte aucun mot de passe : l'écran retire ce champ (A6). */
internal fun ServerException.refuseLesMotsDePasse(): Boolean =
    this is ServerException.Unauthorized && httpCode == HTTP_INTERDIT && code == MOT_DE_PASSE_DESACTIVE

/**
 * Ce que l'écran dit d'une connexion par mot de passe refusée (F1). Le texte
 * du serveur, en anglais et technique, n'y paraît que pour une requête qu'il
 * rejette.
 *
 * @param choix ceux qu'offrait l'écran, `null` s'il ne les connaît pas.
 */
internal fun ServerException.messageAuMotDePasse(choix: ChoixDeConnexion?): String = when {
    refuseLesMotsDePasse() ->
        "Ce serveur n'accepte pas de mot de passe. Connectez-vous avec " +
            "${choix?.fournisseur ?: ChoixDeConnexion.FOURNISSEUR_SANS_NOM}."
    // Le serveur ne rend pas d'autre `403` à cet appel.
    this is ServerException.Unauthorized && httpCode == HTTP_INTERDIT ->
        "L'accès au serveur est refusé, peut-être par un relais placé devant lui."
    this is ServerException.Unauthorized ->
        "Identifiant ou mot de passe refusé." +
            choix?.fournisseur?.let {
                " Si votre compte vient de $it, connectez-vous avec le bouton correspondant."
            }.orEmpty()
    else -> messageCommun()
}

/** Ce qui se dit de même au mot de passe, à la recherche du serveur et à l'échange. */
internal fun ServerException.messageCommun(): String = when (this) {
    is ServerException.Unauthorized -> "L'accès au serveur est refusé."
    is ServerException.Rejected -> message ?: "Requête refusée par le serveur."
    is ServerException.Unreachable -> "Serveur injoignable. Vérifiez l'adresse et le réseau."
    // Une redirection n'est pas suivie : c'est à l'utilisateur de corriger
    // l'adresse. Seule l'adresse saisie passée en HTTPS se propose ; celle
    // d'un autre hôte viendrait du relais.
    is ServerException.Redirected -> adresseHttps?.let { "Le serveur renvoie vers $it : saisissez cette adresse." }
        ?: "Le serveur renvoie vers une autre adresse. Vérifiez l'adresse saisie (https ?)."
    is ServerException.Unexpected -> INATTENDU
}

/** Ce que l'écran dit d'une connexion par le navigateur qui n'a rien ouvert (D5, F2). */
internal fun EchecDuNavigateur.message(): String = when (this) {
    EchecDuNavigateur.AnnuleeDansLeNavigateur -> "Connexion annulée dans le navigateur."
    EchecDuNavigateur.NonAboutie -> "La connexion n'a pas abouti."
    EchecDuNavigateur.Expiree -> "La demande a expiré."
    is EchecDuNavigateur.EmetteurNonConfirme ->
        "Rien ne confirme que la réponse vient de ${hoteAnnonce(serverUrl)}. Connexion arrêtée. " +
            // Recommencer tout de suite reprendrait la même annonce : seul ce
            // bouton la fait relire (D9). En HTTP, le navigateur a pu passer
            // seul en HTTPS ; tiré de l'adresse saisie, jamais du retour.
            if (serverUrl.trim().startsWith("http://", ignoreCase = true)) {
                "Si ce serveur est en https, touchez « Changer d'adresse » et saisissez-la avec https://."
            } else {
                "Touchez « Changer d'adresse », vérifiez-la, puis recommencez."
            }
    EchecDuNavigateur.AucunNavigateur -> "Aucun navigateur n'a pu s'ouvrir sur cet appareil."
    EchecDuNavigateur.DemandeNonEcrite -> "La demande n'a pas pu être enregistrée sur l'appareil."
    EchecDuNavigateur.AdresseImpropre ->
        "Cette adresse contient un identifiant ou des paramètres : le navigateur ne peut pas l'ouvrir. Retirez-les."
    EchecDuNavigateur.SessionNonEcrite -> SESSION_NON_ENREGISTREE
    is EchecDuNavigateur.Serveur -> erreur.messageALEchange()
}

/** Un refus de l'échange ne parle jamais de mot de passe : personne n'en a tapé (F2). */
private fun ServerException.messageALEchange(): String = when {
    this is ServerException.Unreachable || this is ServerException.Redirected -> messageCommun()
    this is ServerException.Unexpected && httpCode == null -> INATTENDU
    else -> "Le serveur n'a pas accepté cette connexion. Recommencez."
}
