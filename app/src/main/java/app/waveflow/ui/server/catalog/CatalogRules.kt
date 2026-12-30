package app.waveflow.ui.server.catalog

import android.util.Log
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.ServerException
import app.waveflow.model.RemoteSong
import app.waveflow.ui.browse.CollectionKind
import app.waveflow.ui.components.CAROUSEL_SPACING
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.server.SessionStatus
import app.waveflow.ui.trackCountLabel

/*
 * Les règles du catalogue qui ne dessinent rien : ce que montre une page
 * distante, sa ligne, la trame des tuiles. Elles s'éprouvent sur la JVM sans
 * composer d'écran.
 */

/** Ce que montre la vue Serveur sous le sélecteur : les radios du compte, ou les podcasts du serveur. */
enum class VueDuServeur(val label: String) {
    Radios("Radios"),
    Podcasts("Podcasts"),
}

/**
 * Garde la vue ouverte par son nom, et relit sur les radios tout nom inconnu.
 *
 * Un nom, et non la constante : gardée elle-même, la constante part dans l'état
 * sauvé sous sa forme sérialisée, et retirer une vue ou renommer
 * l'énumération rend cet état illisible (voir [CatalogView]).
 */
internal val VueDuServeurSaver = Saver<VueDuServeur, Any>(
    save = { it.name },
    restore = { gardee ->
        VueDuServeur.entries.find { it.name == gardee.toString() } ?: VueDuServeur.Radios
    },
)

/**
 * Les vues d'avant que le catalogue quitte la vue Serveur pour la bibliothèque
 * (`docs/bibliotheque-unifiee.md`, U23). Plus rien ne les montre.
 *
 * L'énumération reste, à cette place et sous ces noms, pour les états qu'une
 * version précédente a écrits : la constante y est sérialisée, et Android relit
 * tout l'état d'un bloc. Sans elle, une application mise à jour pendant qu'elle
 * dort en arrière-plan échouerait à se rouvrir, où qu'on l'ait laissée.
 */
@Suppress("unused")
enum class CatalogView {
    Albums,
    Artistes,
    Radios,
    Podcasts,
}

/** Ce que dit l'écran d'un appel au catalogue qui a échoué. */
internal fun Exception.enMessage(): String = when (this) {
    is ServerException.Unauthorized -> "Session expirée. Reconnectez-vous."
    is ServerException.Unreachable -> "Serveur injoignable."
    is ServerException -> "Le serveur n'a pas pu répondre."
    else -> {
        // Un échec qui n'est pas de nature réseau : le journaliser, sinon
        // il ne resterait qu'un message générique sans trace.
        Log.w("Catalogue", "Échec inattendu du catalogue", this)
        "Une erreur inattendue est survenue."
    }
}

/** Ce que montre la page d'un album ou d'un artiste du serveur. */
sealed interface RemotePage<out T> {
    /** Le détail se charge, ou n'a pas encore été demandé pour cette page. */
    data object Waiting : RemotePage<Nothing>

    /**
     * Le serveur n'a pas pu le rendre : la page le dit, et propose de
     * réessayer si [canRetry]. Un détail fermé par un changement de serveur
     * ne le propose pas : réessayer demanderait son identifiant au nouveau.
     */
    data class Failed(val message: String, val canRetry: Boolean = true) : RemotePage<Nothing>

    data class Ready<T>(val value: T) : RemotePage<T>
}

/**
 * Ce que montre la page de [id], d'après l'unique détail que tient le
 * ViewModel pour sa sorte.
 *
 * L'état d'une autre page (l'album ouvert depuis celle-ci, puis quitté) ne
 * vaut pas pour elle : elle attend le sien, que son ouverture redemande. Sans
 * cette garde, revenir sur l'album A montrait un instant l'album B, et sa
 * file se lançait sur les pistes de B.
 *
 * @param session où en est la session, avant toute autre chose. Pendant sa
 *   relecture, la page attend : dire « Session fermée » composerait la liste
 *   sur la seule erreur, et la page restaurée perdrait sa position avant que
 *   la session arrive. Fermée, la page le dit : elle ne demande jamais son
 *   détail, et attendrait sinon pour toujours.
 */
fun <T> remotePageOf(state: DetailState<T>, id: String, session: SessionStatus): RemotePage<T> {
    val value = state.value
    return when {
        session == SessionStatus.Restoring -> RemotePage.Waiting
        session == SessionStatus.Closed -> RemotePage.Failed(SESSION_CLOSED)
        state.id != id -> RemotePage.Waiting
        value != null -> RemotePage.Ready(value)
        state.isLoading -> RemotePage.Waiting
        else -> RemotePage.Failed(
            message = state.errorMessage ?: "Introuvable sur le serveur.",
            canRetry = state.errorMessage != OTHER_SERVER,
        )
    }
}

/** « Album · 9 titres · 42 min », pour un album du serveur ; rien sans piste. */
fun remoteMetaLine(songs: List<RemoteSong>): String? =
    songs.takeIf { it.isNotEmpty() }?.let {
        listOf(CollectionKind.Album.label, trackCountLabel(it.size), formatTotal(it.sumOf { s -> s.durationMs }))
            .joinToString(" · ")
    }

/**
 * Le nombre de colonnes de tuiles d'album sur [width], gouttières [gutter]
 * déduites : deux sur un téléphone, davantage dès qu'une tuile de
 * [TILE_MIN_WIDTH] de plus y tient, comme la grille de la bibliothèque.
 */
fun albumColumnsFor(width: Dp, gutter: Dp): Int {
    val place = width - gutter * 2 + CAROUSEL_SPACING
    return maxOf(MIN_COLUMNS, (place / (TILE_MIN_WIDTH + CAROUSEL_SPACING)).toInt())
}

/** La largeur sous laquelle une tuile d'album fait perdre une colonne. */
val TILE_MIN_WIDTH = 150.dp

private const val MIN_COLUMNS = 2

/** Ce que dit une page de détail du serveur quand il n'y a pas de session. */
internal const val SESSION_CLOSED = "Session fermée. Reconnectez-vous depuis la vue Serveur."

/**
 * Ce que dit une page de détail ouverte avant que la session passe à un autre
 * serveur : son identifiant ne vaut plus rien sur le nouveau.
 */
internal const val OTHER_SERVER = "Cette page venait d'un autre serveur. Rouvrez-la depuis la bibliothèque."
