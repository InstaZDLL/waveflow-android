package app.waveflow.data.remote

import kotlinx.serialization.Serializable

/**
 * Par quoi l'écran propose d'entrer sur un serveur
 * (`docs/connexion-navigateur.md`, A2).
 *
 * @property navigateur si la connexion par le navigateur s'offre.
 * @property fournisseur le nom à montrer du fournisseur d'identité
 *   ([nomDuFournisseur]), `null` quand le serveur n'en a pas annoncé : le
 *   navigateur s'offre alors sans nom.
 * @property emetteurAnnonce si ce serveur a annoncé que son retour nommerait
 *   son émetteur (D8). Gardé ici pour suivre la demande jusque sur le disque ;
 *   absent d'une demande écrite par une version antérieure, il vaut faux.
 */
@Serializable
data class ChoixDeConnexion(
    val motDePasse: Boolean,
    val navigateur: Boolean,
    val fournisseur: String? = null,
    val emetteurAnnonce: Boolean = false,
) {
    /** Les choix après un `403 password_sign_in_disabled` : le navigateur seul (A6). */
    fun sansMotDePasse() = copy(
        motDePasse = false,
        navigateur = true,
        fournisseur = fournisseur ?: FOURNISSEUR_SANS_NOM,
    )

    companion object {
        /** Le nom d'un fournisseur qui n'en donne pas (A5). */
        const val FOURNISSEUR_SANS_NOM = "votre fournisseur d'identité"
    }
}

/**
 * Demande au serveur ses connexions, et en tire les choix de l'écran (A2).
 *
 * Une réponse qui n'en dit rien laisse les deux voies : un relais a pu refuser
 * cette question sans que la connexion soit fermée.
 *
 * @throws ServerException si l'adresse est invalide, injoignable, ou renvoie
 *   ailleurs : l'écran reste à l'étape de l'adresse (A3).
 */
internal suspend fun ServerApi.choixDeConnexion(serverUrl: String): ChoixDeConnexion {
    val methodes = try {
        methodes(serverUrl)
    } catch (erreur: ServerException) {
        return erreur.choixQuandMeme() ?: throw erreur
    }
    return ChoixDeConnexion(
        motDePasse = methodes.motDePasse,
        navigateur = methodes.fournisseur != null,
        fournisseur = methodes.fournisseur?.let(::nomDuFournisseur),
        emetteurAnnonce = methodes.emetteurAnnonce,
    )
}

private fun ServerException.choixQuandMeme(): ChoixDeConnexion? = when (this) {
    is ServerException.Unreachable, is ServerException.Redirected -> null
    // Sans code, c'est l'adresse que le client refuse lui-même.
    is ServerException.Rejected -> httpCode?.let {
        val navigateur = it != HTTP_METHODES_INCONNUES
        ChoixDeConnexion(motDePasse = true, navigateur = navigateur)
    }
    is ServerException.Unauthorized, is ServerException.Unexpected ->
        ChoixDeConnexion(motDePasse = true, navigateur = true)
}

/** Un serveur antérieur à la v2.4.0 ne connaît pas la question, et n'a pas de fournisseur. */
private const val HTTP_METHODES_INCONNUES = 404

/** Un nom plus long ne tiendrait pas dans un bouton. */
private const val NOM_DU_FOURNISSEUR_MAX = 40

/**
 * Le nom d'un fournisseur, tel qu'il s'affiche : c'est un texte du serveur,
 * dont les caractères de contrôle et de mise en forme (un sens de lecture
 * retourné, par exemple) sont retirés, les blancs réunis, et la longueur
 * bornée à [NOM_DU_FOURNISSEUR_MAX] caractères (A5).
 */
internal fun nomDuFournisseur(brut: String): String {
    val propre = brut
        .replace(Regex("[\\s\\p{Z}]+"), " ")
        .replace(Regex("[\\p{Cc}\\p{Cf}]"), "")
        .trim()
    val fin = propre.offsetByCodePoints(0, minOf(NOM_DU_FOURNISSEUR_MAX, propre.codePointCount(0, propre.length)))
    return propre.substring(0, fin).trim().ifEmpty { ChoixDeConnexion.FOURNISSEUR_SANS_NOM }
}
