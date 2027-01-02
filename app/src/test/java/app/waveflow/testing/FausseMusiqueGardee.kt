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

    private suspend fun noter(compte: String, dit: String) {
        avant()
        comptes += compte
        dits += dit
    }

    override suspend fun effacerLeCompte(compte: String) = noter(compte, "effacer")

    override suspend fun noterLesListes(compte: String, listes: List<Pair<String, List<String>?>>) =
        noter(compte, "listes ${listes.joinToString(prefix = "{", postfix = "}") { "${it.first}=${it.second}" }}")

    override suspend fun noterLInstantane(compte: String, playlists: Set<String>) =
        noter(compte, "instantané $playlists")

    override suspend fun noterLesPlaylists(compte: String, presentes: Set<String>, disparues: Set<String>) =
        noter(compte, "playlists $presentes, sans $disparues")

    /** Le début de chaque relève du journal, et ceux qui sont allés au bout, parmi [dits]. */
    val journal: MutableList<String> = mutableListOf()

    override fun journalCommence() {
        journal += "début"
    }

    override suspend fun noterLeBout(compte: String) {
        journal += "bout après ${dits.size}"
    }

    /** Ce que les relèves finies ont annoncé au suivi. */
    val releves: MutableList<String> = mutableListOf()

    override fun journalReleve(compte: String) {
        releves += "journal"
    }

    override fun catalogueReleve(compte: String, tetes: Map<String, Long>) {
        releves += "catalogue $tetes"
    }

    /** Ce que rend le suivi ; il note qu'on l'a attendu, parmi [releves]. */
    var suiviAbouti: Boolean = true

    override suspend fun suiviFini(): Boolean {
        releves += "suivi attendu"
        return suiviAbouti
    }

    override suspend fun garderLesBibliotheques(
        compte: String,
        presentes: Set<String>,
        noms: Map<String, String>,
    ) = noter(compte, "bibliothèques $presentes, connues $noms")
}
