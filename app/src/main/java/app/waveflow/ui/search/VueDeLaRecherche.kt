package app.waveflow.ui.search

import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.ui.library.ActionDuMessage
import app.waveflow.ui.library.EtatDeLaBibliotheque
import app.waveflow.ui.library.LectureDeLaCopie
import app.waveflow.ui.library.ListesMelees
import app.waveflow.ui.library.MessageDeListe
import app.waveflow.ui.library.filtreApplique
import app.waveflow.ui.library.messageDeLAppareil

/** La partie « Sur le serveur » : les bibliothèques sans copie (U21). */
internal sealed interface PartieDuServeur {
    /** Rien à y chercher : tout est copié, pas de session, ou le filtre « Appareil ». */
    data object Absente : PartieDuServeur

    /** Sous « Tout », le bouton « Chercher sur le serveur », qui fait partir [demande]. */
    data class Proposee(val demande: DemandeAuServeur) : PartieDuServeur

    /** @property message ce qu'elle dit quand elle n'a rien à montrer. */
    data class Montree(val reponse: ReponseDuServeur, val message: MessageDeListe?) : PartieDuServeur
}

/**
 * Ce que la recherche montre, décidé hors de tout dessin (U5, U6 et U19 à U21
 * de `docs/bibliotheque-unifiee.md`).
 *
 * @property session la session dont le filtre se propose ; `null` quand il ne se propose pas.
 * @property marques vrai si un élément du serveur porte son nuage (U16).
 * @property resultats ce que l'appareil et la copie ont trouvé ; ceux de la requête d'avant tant que
 * celle-ci se cherche.
 * @property message l'invite, ce qui se lit encore, ou l'absence de résultat ; `null` sinon.
 */
internal class VueDeLaRecherche(
    val session: SessionDesignee?,
    val filtre: FiltreDeSource,
    val resultats: ResultatsMeles,
    val message: MessageDeListe?,
    val serveur: PartieDuServeur,
) {
    val marques: Boolean = session != null && filtre == FiltreDeSource.Tout
}

/**
 * La source où cherchent l'appareil et la copie. Sous « Tout », un appareil en
 * échec ou qui se relit laisse le serveur seul, comme dans les listes (E7).
 */
internal fun sourceCherchee(etat: EtatDeLaBibliotheque, sansPermission: Boolean): FiltreDeSource {
    val filtre = filtreApplique(etat, sansPermission)
    val appareil = etat.listes.appareil
    val seRefuse = appareil.errorMessage != null || appareil.relecture
    return if (filtre == FiltreDeSource.Tout && seRefuse) FiltreDeSource.Serveur else filtre
}

/**
 * Ce que [requete] demande au serveur lui-même : les bibliothèques que [etat]
 * ne montre pas copiées. `null` s'il n'y en a pas, si le filtre ou l'absence de
 * session l'écarte, et tant qu'on ne sait pas lesquelles le sont.
 *
 * Une copie illisible ne montre rien : tout se demande alors au serveur.
 */
internal fun demandeAuServeur(
    etat: EtatDeLaBibliotheque,
    requete: String,
    sansPermission: Boolean,
): DemandeAuServeur? {
    val session = etat.session
    val catalogue = etat.catalogue
    val texte = requete.trim()
    val possible = texte.isNotEmpty() &&
        etat.copie != LectureDeLaCopie.EN_COURS &&
        filtreApplique(etat, sansPermission) != FiltreDeSource.Appareil
    if (session == null || catalogue == null || !possible) return null
    val copiees = etat.listes.copiees
    if (copiees.isEmpty()) return DemandeAuServeur(session, texte, bibliotheques = null)
    val sansCopie = catalogue.bibliotheques.map { it.id }.filterNot { it in copiees }.toSet()
    return if (sansCopie.isEmpty()) null else DemandeAuServeur(session, texte, sansCopie)
}

/**
 * La vue de [requete] sous [etat], qui vaut pour la session du moment.
 *
 * [trouvaille] et [reponse] arrivent chacune à son heure : ce qui répond à une
 * autre session, un autre filtre ou d'autres bibliothèques ne se montre pas.
 * D'une frappe à l'autre, les résultats d'avant restent le temps du calcul :
 * l'écran clignoterait sinon à chaque lettre.
 */
internal fun vueDeLaRecherche(
    requete: String,
    etat: EtatDeLaBibliotheque,
    trouvaille: Trouvaille?,
    reponse: ReponseDuServeur?,
    sansPermission: Boolean,
): VueDeLaRecherche {
    val filtre = filtreApplique(etat, sansPermission)
    val texte = requete.trim()
    val montree = trouvaille?.takeIf { texte.isNotEmpty() && it.vautSous(etat, sansPermission) }
    val resultats = montree?.resultats ?: ResultatsMeles()
    val rien = montree?.takeIf { it.requete == texte }?.ditRien(etat.listes, filtre)
    val serveur =
        partieDuServeur(demandeAuServeur(etat, requete, sansPermission), reponse, rien, filtre, sansPermission)
    return VueDeLaRecherche(
        session = etat.session.takeUnless { sansPermission },
        filtre = filtre,
        resultats = resultats,
        message = when {
            texte.isEmpty() -> invite(etat, filtre)
            filtre != FiltreDeSource.Serveur && etat.appareilNonLu() -> messageDeLAppareil(etat.listes.appareil)
            !resultats.vide -> null
            filtre != FiltreDeSource.Appareil && etat.copieInconnue() -> COPIE_EN_LECTURE
            rien == null -> null
            serveur is PartieDuServeur.Montree && serveur.parlePour(filtre) -> null
            else -> aucunResultat(texte, etat, filtre, serveur, sansPermission)
        },
        serveur = serveur,
    )
}

/**
 * Vrai si cette partie suffit à dire où en est la recherche. Sous « Serveur »,
 * toujours ; sous « Tout », tant qu'elle cherche, a trouvé ou a échoué : « Aucun
 * résultat » ne vaut qu'une fois le serveur revenu les mains vides lui aussi.
 */
private fun PartieDuServeur.Montree.parlePour(filtre: FiltreDeSource): Boolean =
    filtre == FiltreDeSource.Serveur ||
        reponse.enCours ||
        reponse.erreur != null ||
        !reponse.trouve.resultats.isEmpty

/**
 * Vrai si rien n'a été trouvé, `null` si on ne le sait pas : d'autres listes
 * viennent d'arriver, ou, sous « Tout », il manque encore une source à celles-ci.
 */
private fun Trouvaille.ditRien(listes: ListesMelees, filtre: FiltreDeSource): Boolean? {
    val completes = filtre != FiltreDeSource.Tout || !listes.enMelange
    return resultats.vide.takeIf { !it || (completes && fonds.listes === listes) }
}

/** Vrai si cette trouvaille vaut pour la session et la source que montre [etat]. */
private fun Trouvaille.vautSous(etat: EtatDeLaBibliotheque, sansPermission: Boolean): Boolean {
    val source = sourceCherchee(etat, sansPermission)
    val laMeme = fonds.session == etat.session && fonds.source == source
    // Sous « Appareil », un appareil en échec ou qui se relit ne laisse rien à montrer.
    return laMeme && !(source == FiltreDeSource.Appareil && etat.appareilNonLu())
}

/** @param rien vrai si l'appareil et la copie n'ont rien trouvé, `null` si on ne le sait pas encore. */
private fun partieDuServeur(
    demande: DemandeAuServeur?,
    reponse: ReponseDuServeur?,
    rien: Boolean?,
    filtre: FiltreDeSource,
    sansPermission: Boolean,
): PartieDuServeur = when {
    demande == null -> PartieDuServeur.Absente
    reponse?.demande == demande ->
        PartieDuServeur.Montree(reponse, messageDuServeur(reponse, rien, filtre, sansPermission))
    // Elle part d'elle-même : on l'attend déjà.
    filtre == FiltreDeSource.Serveur -> ReponseDuServeur(demande, enCours = true).let {
        PartieDuServeur.Montree(it, messageDuServeur(it, rien, filtre, sansPermission))
    }
    else -> PartieDuServeur.Proposee(demande)
}

/** L'appareil ne dit encore rien : sa lecture court, ou elle a échoué. */
private fun EtatDeLaBibliotheque.appareilNonLu() = listes.appareil.isLoading || listes.appareil.errorMessage != null

/** On ne sait pas encore ce que la copie contient, ni ce qui lui manque. */
private fun EtatDeLaBibliotheque.copieInconnue() = copie == LectureDeLaCopie.EN_COURS || catalogue == null

private val COPIE_EN_LECTURE =
    MessageDeListe("Lecture de la bibliothèque…", "Un instant : la copie du serveur s'ouvre.")

private const val AUTRE_MOT = "Essayez un autre mot, ou une partie du nom."

/** L'invite ne promet de se passer du réseau que si rien ne se demandera au serveur. */
private fun invite(etat: EtatDeLaBibliotheque, filtre: FiltreDeSource): MessageDeListe {
    val copiees = etat.listes.copiees
    val toutEstCopie = copiees.isNotEmpty() && etat.catalogue?.bibliotheques?.all { it.id in copiees } == true
    val sansReseau = filtre == FiltreDeSource.Appareil || toutEstCopie
    val ou = when (filtre) {
        FiltreDeSource.Appareil -> "Sur cet appareil"
        FiltreDeSource.Serveur -> if (toutEstCopie) "Dans la copie du serveur" else "Sur le serveur"
        FiltreDeSource.Tout ->
            if (toutEstCopie) "Sur cet appareil et dans la copie du serveur" else "Sur cet appareil et sur le serveur"
    }
    return MessageDeListe(
        "Cherchez un titre, un album ou un artiste.",
        if (sansReseau) "$ou : la recherche ne passe pas par le réseau." else "$ou.",
    )
}

private fun aucunResultat(
    texte: String,
    etat: EtatDeLaBibliotheque,
    filtre: FiltreDeSource,
    serveur: PartieDuServeur,
    sansPermission: Boolean,
): MessageDeListe = when {
    filtre == FiltreDeSource.Serveur -> rienSurLeServeur(texte, filtre, sansPermission)
    etat.session != null && filtre == FiltreDeSource.Appareil -> MessageDeListe(
        "Aucun résultat sur l'appareil pour « $texte ».",
        "Le filtre de source ne montre que l'appareil.",
        ActionDuMessage.TOUT_MONTRER,
    )
    else -> {
        val dansLaCopie = if (etat.listes.copiees.isEmpty()) "" else " ni dans la copie du serveur"
        val suite = if (serveur is PartieDuServeur.Proposee) "Le serveur l'a peut-être." else AUTRE_MOT
        MessageDeListe("Aucun résultat pour « $texte ».", "Rien de tel sur cet appareil$dansLaCopie. $suite")
    }
}

private fun rienSurLeServeur(texte: String, filtre: FiltreDeSource, sansPermission: Boolean): MessageDeListe {
    val titre = "Aucun résultat sur le serveur pour « $texte »."
    return if (filtre == FiltreDeSource.Serveur && !sansPermission) {
        MessageDeListe(titre, "Le filtre de source ne montre que le serveur.", ActionDuMessage.TOUT_MONTRER)
    } else {
        MessageDeListe(titre, AUTRE_MOT)
    }
}

/** Ce que dit la partie du serveur qui n'a rien à montrer. [rien] : l'appareil et la copie non plus. */
private fun messageDuServeur(
    reponse: ReponseDuServeur,
    rien: Boolean?,
    filtre: FiltreDeSource,
    sansPermission: Boolean,
): MessageDeListe? {
    val texte = reponse.demande.requete
    return when {
        !reponse.trouve.resultats.isEmpty -> null
        reponse.erreur != null -> MessageDeListe("La recherche sur le serveur n'a pas abouti.", reponse.erreur)
        reponse.enCours -> MessageDeListe("Recherche sur le serveur…", "« $texte »")
        rien == null -> null
        rien -> rienSurLeServeur(texte, filtre, sansPermission)
        reponse.demande.bibliotheques == null -> MessageDeListe("Aucun résultat sur le serveur.", AUTRE_MOT)
        else -> MessageDeListe("Rien d'autre sur le serveur.", AUTRE_MOT)
    }
}

/** Ce que fait la partie « Sur le serveur ». */
internal class ActionsDuServeurCherche(
    val onChercher: (DemandeAuServeur) -> Unit,
    val onSuite: () -> Unit,
)
