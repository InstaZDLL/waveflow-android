package app.waveflow.playback

import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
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
 * Choisit la fabrique d'un élément d'après ce qu'il est, et non d'après ses
 * adresses : une station passe par [radios], tout le reste par [autres].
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
    private val autres: MediaSource.Factory,
) : MediaSource.Factory {

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider) = apply {
        radios.setDrmSessionManagerProvider(drmSessionManagerProvider)
        autres.setDrmSessionManagerProvider(drmSessionManagerProvider)
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy) = apply {
        radios.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        autres.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
    }

    override fun getSupportedTypes(): IntArray = (autres.supportedTypes + radios.supportedTypes).distinct().toIntArray()

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        if (mediaItem.estUneRadio) radios.createMediaSource(mediaItem) else autres.createMediaSource(mediaItem)
}
