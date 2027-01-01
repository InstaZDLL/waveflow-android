package app.waveflow.horsligne

/**
 * Où en sont les téléchargements, pour la notification, le service et les
 * écrans (HO19 et HO20 de `docs/hors-ligne.md`).
 *
 * @property enCours quelque chose arrive du réseau, ou y est demandé.
 * @property finies les pistes gardées depuis que la file s'est remplie.
 * @property total les mêmes, plus celles qui restent.
 * @property octetsFinis ceux des pistes [finies].
 * @property octetsTotal `null` tant qu'une fiche manque.
 * @property causes ce qui retient la première piste qui attend.
 * @property suite ce qu'il reste à faire plus tard ; `null` s'il n'y a rien, ou
 *   rien que l'utilisateur ne doive d'abord décider.
 */
data class Activite(
    val enCours: Boolean = false,
    val finies: Int = 0,
    val total: Int = 0,
    val octetsFinis: Long = 0L,
    val octetsTotal: Long? = 0L,
    val causes: Set<CauseDAttente> = emptySet(),
    val suite: Suite? = null,
)

/** @property surMobiles une piste au moins peut partir sur un réseau facturé. */
data class Suite(val surMobiles: Boolean)

/** @param reste quelque chose repartira sans geste, une fois le réseau permis là. */
internal fun suiteDe(commandes: Commandes, accordees: Int, reste: Boolean): Suite? =
    if (reste && !commandes.pause) Suite(surMobiles = commandes.mobilesToujours || accordees > 0) else null
