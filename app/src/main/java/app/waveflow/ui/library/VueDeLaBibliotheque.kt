package app.waveflow.ui.library

import app.waveflow.data.remote.SessionDesignee
import app.waveflow.model.FiltreDeSource
import app.waveflow.model.Library
import app.waveflow.ui.navigation.LibraryTab

/** Ce que propose un message à la place d'une liste, ou au-dessus d'elle. */
internal enum class ActionDuMessage { RELIRE_L_APPAREIL, TOUT_MONTRER }

/** Ce que dit une liste vide, ou l'appareil qui ne se lit pas. */
internal data class MessageDeListe(val titre: String, val detail: String, val action: ActionDuMessage? = null)

/**
 * Ce qu'une vue de la bibliothèque montre de [EtatDeLaBibliotheque], décidé
 * hors de tout dessin (U4 à U6, U13 et U16 de `docs/bibliotheque-unifiee.md`).
 *
 * @property session la session dont le filtre se propose ; `null` quand il ne se propose pas.
 * @property filtre la source que l'écran promet.
 * @property montre ce qui se montre de [liste] : [filtre], sans l'appareil s'il est en échec ou se relit.
 * @property attendue la source dont la lecture retient l'écran ; `null` quand rien ne le retient.
 * @property marques vrai si un élément du serveur porte son nuage (U16).
 * @property nombre le nombre d'éléments montrés.
 */
@Suppress("LongParameterList") // Tout ce que l'écran montre, décidé en un seul endroit.
internal class VueDeLaBibliotheque(
    val session: SessionDesignee?,
    val filtre: FiltreDeSource,
    val montre: FiltreDeSource,
    val attendue: FiltreDeSource?,
    val liste: LibraryView?,
    val avis: Avis?,
    val message: MessageDeListe?,
) {
    val marques: Boolean = session != null && filtre == FiltreDeSource.Tout

    val enLecture: Boolean = attendue != null

    val nombre: Int = if (enLecture) 0 else liste?.liste?.sous(montre)?.size ?: 0
}

/**
 * La vue de [tab] dans l'ordre [ordre].
 *
 * @param sansPermission la permission audio manque : seule la copie du serveur
 *   se montre, et le filtre gardé ne s'applique pas (U6).
 */
internal fun vueDe(
    etat: EtatDeLaBibliotheque,
    tab: LibraryTab,
    ordre: SortOrder?,
    sansPermission: Boolean,
): VueDeLaBibliotheque {
    val filtre = filtreApplique(etat, sansPermission)
    val appareil = etat.listes.appareil
    val enEchec = filtre != FiltreDeSource.Serveur && appareil.errorMessage != null
    val liste = libraryViewOf(etat.listes, tab, ordre)
        // L'appareil en échec, seul le serveur reste à montrer.
        .takeUnless { enEchec && filtre == FiltreDeSource.Appareil }
    val seRelit = appareil.seRelitSous(filtre)
    val montre = if (enEchec || seRelit) FiltreDeSource.Serveur else filtre
    val avis = avisDe(etat.catalogue, illisible = etat.copie == LectureDeLaCopie.ILLISIBLE)
    val vide = liste?.liste?.sous(montre).orEmpty().isEmpty()
    return VueDeLaBibliotheque(
        session = etat.session.takeUnless { sansPermission },
        filtre = filtre,
        montre = montre,
        attendue = attendueDe(etat, filtre),
        liste = liste,
        avis = avis,
        message = when {
            enEchec || seRelit -> messageDeLAppareil(appareil)
            !vide -> null
            // Rien n'est encore copié : l'avis tient lieu de liste (U13).
            filtre == FiltreDeSource.Serveur && avis != null && etat.rienNEstCopie() -> null
            else -> messageDeVide(etat, tab, filtre, sansPermission)
        },
    )
}

/** Le filtre gardé, s'il s'applique : pas sans permission (U6), ni sans session (U5). */
private fun filtreApplique(etat: EtatDeLaBibliotheque, sansPermission: Boolean): FiltreDeSource = when {
    sansPermission -> FiltreDeSource.Serveur
    etat.session == null -> FiltreDeSource.Appareil
    else -> etat.filtre
}

/** Vrai si l'appareil se relit pendant que [filtre] montre aussi le serveur. */
private fun Library.seRelitSous(filtre: FiltreDeSource) = relecture && filtre == FiltreDeSource.Tout

/** Ce que dit l'appareil au-dessus du serveur : son échec, puis la relecture que « Réessayer » a lancée. */
private fun messageDeLAppareil(appareil: Library): MessageDeListe =
    if (appareil.relecture) {
        MessageDeListe("Lecture de la bibliothèque…", APPAREIL_EN_LECTURE)
    } else {
        MessageDeListe(
            "La bibliothèque n'a pas pu être lue.",
            appareil.errorMessage.orEmpty(),
            ActionDuMessage.RELIRE_L_APPAREIL,
        )
    }

/** La source sans laquelle [filtre] n'a encore rien à montrer. */
private fun attendueDe(etat: EtatDeLaBibliotheque, filtre: FiltreDeSource): FiltreDeSource? {
    val appareil = etat.listes.appareil
    // Sous « Tout », un appareil sans musique ne se dit vide qu'une fois la copie lue.
    val attendLaCopie =
        filtre == FiltreDeSource.Serveur || (filtre == FiltreDeSource.Tout && appareil.isEmpty)
    return if (attendLaCopie) {
        FiltreDeSource.Serveur.takeIf { etat.copie == LectureDeLaCopie.EN_COURS }
    } else {
        // Une première lecture retient la grille : sa position restaurée attend l'appareil. Une
        // relecture, sous « Tout », laisse les lignes du serveur où elles étaient (E7).
        FiltreDeSource.Appareil.takeIf { appareil.isLoading && !appareil.seRelitSous(filtre) }
    }
}

/** Ce que l'écran dit pendant que l'appareil se lit, en pleine page ou au-dessus du serveur. */
internal const val APPAREIL_EN_LECTURE = "Un instant : l'appareil compte ses morceaux."

private fun EtatDeLaBibliotheque.rienNEstCopie() =
    copie == LectureDeLaCopie.ILLISIBLE || catalogue?.bibliotheques.orEmpty().none { it.copiee }

private fun messageDeVide(
    etat: EtatDeLaBibliotheque,
    tab: LibraryTab,
    filtre: FiltreDeSource,
    sansPermission: Boolean,
): MessageDeListe {
    val auFiltre = etat.session != null && !sansPermission && filtre != FiltreDeSource.Tout
    val source = if (filtre == FiltreDeSource.Serveur) "le serveur" else "l'appareil"
    return when {
        auFiltre -> MessageDeListe(
            listeVideDe(tab, filtre),
            "Le filtre de source ne montre que $source.",
            ActionDuMessage.TOUT_MONTRER,
        )
        sansPermission -> MessageDeListe(listeVideDe(tab, filtre), "Ce compte n'a rien à montrer ici.")
        etat.listes.appareil.isEmpty -> MessageDeListe(
            "Aucun morceau sur l'appareil.",
            "Copiez de la musique dans le dossier Musique du téléphone : WaveFlow la trouvera.",
        )
        else -> MessageDeListe(listeVideDe(tab, filtre), "Les autres vues ont peut-être de quoi écouter.")
    }
}
