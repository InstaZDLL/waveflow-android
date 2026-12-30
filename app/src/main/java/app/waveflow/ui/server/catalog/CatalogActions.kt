package app.waveflow.ui.server.catalog

import app.waveflow.model.RadioStation
import app.waveflow.ui.navigation.LibraryTab

/**
 * Ce que touchent les éléments de la vue Serveur ; ceux des podcasts ont leurs
 * propres actions.
 *
 * @property onLoadRadios relit les radios : à l'ouverture de leur vue, et pour
 *   réessayer (`docs/radios.md`, D2).
 */
data class CatalogActions(
    val onSelectTab: (LibraryTab) -> Unit,
    val onOpenAccount: () -> Unit,
    val onPlayRadio: (RadioStation) -> Unit,
    val onLoadRadios: () -> Unit,
)
