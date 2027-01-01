package app.waveflow.testing

import app.waveflow.data.remote.MusiqueGardee

/**
 * Note dans l'ordre ce que les relèves lui disent. [avant] passe d'abord : il
 * lit l'état du moment, ou lève la panne d'une base qui ne s'écrit pas.
 */
class FausseMusiqueGardee : MusiqueGardee {
    val dits: MutableList<String> = mutableListOf()
    var avant: suspend () -> Unit = {}
    var avantUneDisparition: suspend () -> Unit = {}

    private suspend fun noter(dit: String) {
        avant()
        dits += dit
    }

    override suspend fun effacerLeCompte(compte: String) = noter("effacer")

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) =
        noter("listes ${listes.joinToString(prefix = "{", postfix = "}") { "${it.first}=${it.second}" }}")

    override suspend fun rompreLeJournal(compte: String) = noter("trou du journal")

    override suspend fun noterLesDisparitions(compte: String, pistes: Set<String>) {
        avantUneDisparition()
        noter("disparues $pistes")
    }

    override suspend fun rompreLeFlux(compte: String, bibliotheque: String) = noter("trou du flux $bibliotheque")

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) = noter("bibliothèques $presentes, connues $noms")
}
