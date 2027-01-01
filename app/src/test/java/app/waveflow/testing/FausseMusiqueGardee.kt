package app.waveflow.testing

import app.waveflow.data.remote.MusiqueGardee

/**
 * Note dans l'ordre ce que les relèves lui disent. [avant] passe d'abord : il
 * lit l'état du moment, ou lève la panne d'une base qui ne s'écrit pas.
 */
class FausseMusiqueGardee : MusiqueGardee {
    val dits: MutableList<String> = mutableListOf()

    /** Les comptes dont elles ont parlé. */
    val comptes: MutableSet<String> = mutableSetOf()
    var avant: suspend () -> Unit = {}
    var avantUneDisparition: suspend () -> Unit = {}

    private suspend fun noter(compte: String, dit: String) {
        avant()
        comptes += compte
        dits += dit
    }

    override suspend fun effacerLeCompte(compte: String) = noter(compte, "effacer")

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) =
        noter(compte, "listes ${listes.joinToString(prefix = "{", postfix = "}") { "${it.first}=${it.second}" }}")

    override suspend fun rompreLeJournal(compte: String) = noter(compte, "trou du journal")

    override suspend fun noterLesDisparitions(compte: String, pistes: Set<String>) {
        avantUneDisparition()
        noter(compte, "disparues $pistes")
    }

    override suspend fun rompreLeFlux(compte: String, bibliotheque: String) =
        noter(
            compte,
            "trou du flux $bibliotheque",
        )

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) = noter(compte, "bibliothèques $presentes, connues $noms")
}
