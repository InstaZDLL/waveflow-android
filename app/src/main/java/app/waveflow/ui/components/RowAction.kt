package app.waveflow.ui.components

/** Une action du menu d'une ligne ([TrackRow]) : son libellé et ce qu'elle fait. */
data class RowAction(val label: String, val onClick: () -> Unit)
