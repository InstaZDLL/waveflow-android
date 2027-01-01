package app.waveflow.ui.components

/**
 * Une action du menu d'une ligne ([TrackRow]) : son libellé et ce qu'elle fait.
 *
 * @property detail une seconde ligne, quand le libellé seul ne dit pas pourquoi.
 */
data class RowAction(val label: String, val detail: String?, val onClick: () -> Unit) {
    constructor(label: String, onClick: () -> Unit) : this(label, detail = null, onClick)
}
