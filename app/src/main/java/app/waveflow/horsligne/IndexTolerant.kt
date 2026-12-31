package app.waveflow.horsligne

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.media3.database.DatabaseIOException
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadCursor
import androidx.media3.exoplayer.offline.WritableDownloadIndex

/**
 * L'index des téléchargements, qui saute une ligne illisible au lieu de lever.
 *
 * `DownloadManager` le lit sur son propre fil et n'y attrape que les
 * `IOException`. Or `DefaultDownloadIndex` rend une `IllegalStateException` ou
 * une `NullPointerException` devant une ligne abîmée : une seule ferait tomber
 * l'application à chaque démarrage, et avec elle toutes les autres copies.
 */
internal class IndexTolerant(private val index: WritableDownloadIndex) : WritableDownloadIndex by index {

    /** Une ligne illisible compte comme absente : la prochaine demande la remplace. */
    override fun getDownload(id: String): Download? = lisible { index.getDownload(id) }

    override fun getDownloads(vararg states: Int): DownloadCursor = try {
        index.getDownloads(*states).use { curseur ->
            val lus = mutableListOf<Download>()
            while (curseur.moveToNext()) lisible { curseur.download }?.let(lus::add)
            CurseurEnMemoire(lus)
        }
    } catch (panne: SQLiteException) {
        throw DatabaseIOException(panne)
    }

    private fun <T> lisible(lecture: () -> T?): T? = try {
        lecture()
    } catch (panne: RuntimeException) {
        // Sans l'exception : le message d'un analyseur cite ce qu'il lisait.
        Log.w(TAG, "Téléchargement illisible, ignoré : ${panne.javaClass.simpleName}")
        null
    }

    private companion object {
        const val TAG = "IndexTolerant"
    }
}

private class CurseurEnMemoire(private val lus: List<Download>) : DownloadCursor {
    private var rang = -1
    private var ferme = false

    override fun getDownload(): Download = lus[rang]

    override fun getCount(): Int = lus.size

    override fun getPosition(): Int = rang

    override fun moveToPosition(position: Int): Boolean {
        rang = position.coerceIn(-1, lus.size)
        return rang in lus.indices
    }

    override fun isClosed(): Boolean = ferme

    override fun close() {
        ferme = true
    }
}
