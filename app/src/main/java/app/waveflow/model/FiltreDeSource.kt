package app.waveflow.model

/**
 * Ce que montrent Albums, Artistes et Titres quand un compte est ouvert
 * (`docs/bibliotheque-unifiee.md`, U1). « Tout » par défaut.
 *
 * Le [name] de chaque valeur s'écrit dans les réglages : le renommer ramène à
 * « Tout » ceux qui l'avaient choisie.
 */
enum class FiltreDeSource(val label: String) {
    Tout("Tout"),
    Appareil("Appareil"),
    Serveur("Serveur"),
    ;

    companion object {
        /** La valeur gardée sous [nom] ; « Tout » devant une valeur absente ou inconnue (U2). */
        fun de(nom: String?): FiltreDeSource = entries.firstOrNull { it.name == nom } ?: Tout
    }
}
