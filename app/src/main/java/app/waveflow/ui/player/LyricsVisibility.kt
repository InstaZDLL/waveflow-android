package app.waveflow.ui.player

/**
 * Les paroles sont-elles à l'écran quelque part ? Le panneau de lecture d'une
 * tablette et le lecteur plein écran les montrent chacun ; le lecteur n'en
 * signale qu'une seule visibilité (P6 de `docs/paroles.md`).
 *
 * Sans ce compte, l'ordre des signaux déciderait : en ouvrant le lecteur, ses
 * paroles entrent à l'écran pendant que celles du panneau, qu'il recouvre, en
 * sortent ; si la sortie arrive la dernière, la recherche s'arrête alors que
 * des paroles sont affichées. Ici, chaque écran dit pour lui-même, et
 * [signal] ne reçoit que les passages de « nulle part » à « quelque part » et
 * retour.
 *
 * Tenu sur le fil principal, comme la composition qui l'appelle.
 */
class LyricsVisibility(private val signal: (Boolean) -> Unit) {
    private val visibles = mutableSetOf<String>()

    /** [owner] montre ses paroles ([visible]), ou ne les montre plus. */
    fun set(owner: String, visible: Boolean) {
        val avant = visibles.isNotEmpty()
        if (visible) visibles += owner else visibles -= owner
        val apres = visibles.isNotEmpty()
        if (avant != apres) signal(apres)
    }

    companion object {
        /** Le lecteur plein écran. */
        const val NOW_PLAYING = "lecteur"

        /** Le panneau de lecture d'une fenêtre étendue. */
        const val PANEL = "panneau"
    }
}
