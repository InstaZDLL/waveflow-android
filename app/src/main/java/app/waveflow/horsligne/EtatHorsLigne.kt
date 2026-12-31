package app.waveflow.horsligne

import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste

/** Ce qu'on demande de garder, avec de quoi le montrer sans réseau (HO1, HO2). */
data class Geste(
    val sorte: SorteDeGeste,
    val cible: String,
    val titre: String? = null,
    val artiste: String? = null,
    val pochette: String? = null,
)

/** Ce qu'est devenu un geste. */
enum class SuiteDuGeste {
    /** Retenu sur le disque. */
    FAIT,

    /** Le compte du geste n'est plus celui de la session : rien n'est retenu. */
    AUTRE_COMPTE,

    /** La musique gardée ne se lit ou ne s'écrit pas : le geste n'est pas fait. */
    INDISPONIBLE,
}

/** La musique gardée d'un compte, pour les écrans et la lecture. */
sealed interface EtatHorsLigne {
    /** Le contrôle du démarrage n'est pas fini : aucune piste ne se dit gardée (HO11). */
    data object Verification : EtatHorsLigne

    /** La base ou les fichiers ne s'ouvrent pas ; rien n'en a été effacé. */
    data object Indisponible : EtatHorsLigne

    data class Pret(val gestes: List<GesteGarde>, val pistes: List<PisteGardeeEntity>) : EtatHorsLigne
}

/** Un geste, et ses pistes dans l'ordre de l'album ou de la playlist. */
data class GesteGarde(val geste: GesteEntity, val pistes: List<String>)
