package app.waveflow.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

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
 * Choisit la fabrique d'un élément d'après ce qu'il est, et non d'après les
 * adresses qu'il charge ensuite : une station passe par [radios], et aussi
 * tout élément qui n'est ni une piste du serveur ni un fichier de l'appareil
 * (D6 et D24). Seuls ceux-là passent par [autres].
 *
 * L'application ne pose d'adresse `http` ou `https` que pour une station, et
 * aucun HLS ailleurs. Un tel élément sans identifiant de station vient donc
 * d'un autre contrôleur : il est lu comme une station, sans entrer dans le
 * cache des pistes ni en chasser les entrées, et sans que les adresses filles
 * d'un HLS atteignent les sources locales ou le résolveur. Un HLS désigné
 * par un autre schéma échoue : la source des radios ne l'ouvre pas.
 *
 * Une station ne touche ainsi jamais la chaîne des pistes du serveur — ni le
 * cache, qu'un flux sans fin remplirait (D6), ni le résolveur de tickets, ni
 * les sources locales —, même par une adresse que sa liste HLS lui donne
 * (D24) : [radios] ne lit que par [fluxDesRadios], et la source HTTP de Media3
 * n'ouvre rien d'autre qu'une adresse `http` ou `https`. Une liste qui
 * désigne un `file://` fait échouer la station en erreur d'entrée-sortie,
 * sans lire le fichier. Les deux réglages qu'exige l'interface valent pour
 * les deux ; l'ExoPlayer n'en pose aucun lui-même.
 */
internal class SourcesParElement(
    private val radios: MediaSource.Factory,
    private val donnees: DataSource.Factory,
) : MediaSource.Factory {

    private val autres = DefaultMediaSourceFactory(donnees)

    /** Celle de tous ; chaque piste en reçoit une à elle, voir [PatienceDUnePiste]. */
    private var politique: LoadErrorHandlingPolicy? = null

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider) = apply {
        radios.setDrmSessionManagerProvider(drmSessionManagerProvider)
        autres.setDrmSessionManagerProvider(drmSessionManagerProvider)
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy) = apply {
        radios.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        autres.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        politique = loadErrorHandlingPolicy
    }

    override fun getSupportedTypes(): IntArray = (autres.supportedTypes + radios.supportedTypes).distinct().toIntArray()

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        if (seLitCommeUneStation(mediaItem)) return radios.createMediaSource(mediaItem)
        politique?.let {
            val patience = PatienceDUnePiste(it)
            autres.setDataSourceFactory(patience.ecouter(donnees)).setLoadErrorHandlingPolicy(patience)
        }
        return autres.createMediaSource(mediaItem)
    }

    private fun seLitCommeUneStation(item: MediaItem): Boolean {
        val config = item.localConfiguration ?: return item.estUneRadio
        return item.estUneRadio ||
            estUnFluxDeRadio(config.uri) ||
            Util.inferContentTypeForUriAndMimeType(config.uri, config.mimeType) == C.CONTENT_TYPE_HLS
    }
}
