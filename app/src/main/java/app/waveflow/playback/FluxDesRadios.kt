package app.waveflow.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener

/**
 * La source HTTP du flux d'une radio (`docs/radios.md`, D5 et D7).
 *
 * Une source à elle, et non celle des pistes du serveur : la station est un
 * hôte tiers. Rien de WaveFlow n'y part — ni jeton, ni ticket, ni cookie, la
 * source n'en pose aucun et n'en reçoit d'aucun réglage — et elle suit une
 * redirection d'un protocole à l'autre, que Media3 refuse par défaut. Une
 * station en `http` se joue : `network_security_config.xml` autorise déjà le
 * clair.
 */
internal fun fluxDesRadios(): DataSource.Factory =
    DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)

/**
 * Envoie le flux d'une radio à sa propre source, et tout le reste à la chaîne
 * des pistes du serveur (D6).
 *
 * Le flux d'une radio ne passe ainsi ni par le cache, qu'un flux sans fin
 * remplirait en chassant les pistes déjà lues, ni par le résolveur de
 * tickets. L'aiguillage se décide à l'ouverture, sur le seul schéma de
 * l'adresse ([estUnFluxDeRadio]), comme celui d'un segment
 * ([SegmentCacheBypass]).
 */
internal class AiguillageDesRadios(
    private val radio: DataSource,
    private val serveur: DataSource,
) : DataSource {

    private var ouverte: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        radio.addTransferListener(transferListener)
        serveur.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (estUnFluxDeRadio(dataSpec.uri)) radio else serveur
        ouverte = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(ouverte) { "lecture d'une source fermée" }.read(buffer, offset, length)

    override fun getUri(): Uri? = ouverte?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = ouverte?.responseHeaders.orEmpty()

    override fun close() {
        try {
            ouverte?.close()
        } finally {
            ouverte = null
        }
    }
}
