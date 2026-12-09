package app.waveflow.data.remote

/**
 * Le suivi du retour du réseau, qui relance l'envoi des écoutes après un échec
 * (N12 de `docs/ecoutes-vers-le-serveur.md`).
 *
 * [ouvrir] inscrit le suivi avant de rendre la main : ce qui change après
 * l'ouverture est vu, même pendant une requête déjà partie. Un flux, inscrit
 * seulement une fois collecté, laisserait passer un réseau revenu entre-temps.
 */
fun interface SuiviDuReseau {

    /**
     * Commence à suivre le réseau : [retour] est appelé, depuis n'importe quel
     * fil, chaque fois que le réseau revient, jusqu'à la fermeture du suivi
     * rendu.
     */
    fun ouvrir(retour: () -> Unit): AutoCloseable
}
