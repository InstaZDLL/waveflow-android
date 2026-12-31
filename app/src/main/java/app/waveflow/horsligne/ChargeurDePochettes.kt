package app.waveflow.horsligne

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Sert à Coil les pochettes gardées, avant le réseau et sans lui (HO27 de
 * `docs/hors-ligne.md`). Posé sur le chargeur de l'application, il vaut pour
 * les écrans comme pour la notification et l'écran verrouillé, qui passent par
 * lui (`CoilBitmapLoader`).
 *
 * @param gardee le fichier qui répond à cette adresse ; `null` laisse le tour
 *   au chargement ordinaire. Peut lire le disque.
 */
class ChargeurDePochettes(private val gardee: (Uri) -> File?) : Fetcher.Factory<Uri> {

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "http" && data.scheme != "https") return null
        return object : Fetcher {
            override suspend fun fetch(): FetchResult? = gardee(data)?.let { fichier ->
                SourceResult(ImageSource(file = fichier.toOkioPath()), mimeType = null, DataSource.DISK)
            }
        }
    }
}
