package app.waveflow.horsligne

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.media3.common.C
import androidx.media3.database.DefaultDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import java.io.File
import java.io.IOException

/**
 * Les octets gardés et l'index de Media3 (HO6 et HO7 de `docs/hors-ligne.md`).
 *
 * Tout ici lit ou écrit le disque : jamais depuis le fil principal. Une seule
 * instance à la fois par processus, `SimpleCache` en refusant une seconde sur
 * le même dossier ; [MoteurHorsLigne] la porte.
 */
internal class MagasinHorsLigne private constructor(
    private val base: SQLiteOpenHelper,
    val cache: SimpleCache,
    val index: WritableDownloadIndex,
) {

    /**
     * Vrai si la copie [cle] fait exactement [taille] octets, sans trou.
     *
     * La longueur de chaque fichier se lit sur le disque : le cache s'en tient
     * à celle de son index, et ne verrait pas un fichier tronqué. La longueur
     * qu'il a consignée doit dire la même chose, sinon le lecteur s'arrêterait
     * avant la fin, ou chercherait la suite sur le réseau.
     */
    fun estEntiere(cle: String, taille: Long): Boolean {
        var fin = 0L
        for (morceau in cache.getCachedSpans(cle)) {
            if (morceau.position != fin || morceau.file?.length() != morceau.length) return false
            fin += morceau.length
        }
        return fin == taille && longueurConsignee(cle) == taille
    }

    /**
     * Retire d'une copie qui n'est pas entière ce qui empêcherait de la
     * reprendre : les fichiers dont la longueur ne dit plus vrai, ou tout si la
     * longueur consignée est fausse. Ce qui reste est bon, et se complète.
     */
    fun preparerLaReprise(cle: String, taille: Long) {
        val consignee = longueurConsignee(cle)
        if (consignee != C.LENGTH_UNSET.toLong() && consignee != taille) {
            cache.removeResource(cle)
            return
        }
        cache.getCachedSpans(cle).filter { it.file?.length() != it.length }.forEach(cache::removeSpan)
    }

    /**
     * Les octets qui manquent à la copie [cle] pour en faire [taille], d'après
     * l'index que le cache tient en mémoire. Un morceau en cours d'écriture y
     * manque encore, et compte donc comme à recevoir.
     */
    fun reste(cle: String, taille: Long): Long =
        (taille - cache.getCachedBytes(cle, /* position= */ 0, taille)).coerceAtLeast(0L)

    /** Ce que l'index de Media3 sait dire de chaque téléchargement lisible. */
    fun telechargements(): List<Download> = index.getDownloads().use { curseur ->
        buildList { while (curseur.moveToNext()) add(curseur.download) }
    }

    /** Écrit dans l'index de Media3 la copie de [demande], entière ou arrêtée en route. */
    fun consigner(demande: DemandeDeTelechargement, entiere: Boolean) {
        val maintenant = System.currentTimeMillis()
        index.putDownload(
            Download(
                demande.pourMedia3(),
                if (entiere) Download.STATE_COMPLETED else Download.STATE_STOPPED,
                /* startTimeMs = */ maintenant,
                /* updateTimeMs = */ maintenant,
                /* contentLength = */ demande.taille,
                if (entiere) Download.STOP_REASON_NONE else ARRETEE,
                Download.FAILURE_REASON_NONE,
            ),
        )
    }

    /** Efface les octets et l'entrée de [cle]. Pas pendant que Media3 y écrit. */
    fun effacer(cle: String) {
        cache.removeResource(cle)
        index.removeDownload(cle)
    }

    fun fermer() {
        cache.release()
        base.close()
    }

    private fun longueurConsignee(cle: String): Long =
        ContentMetadata.getContentLength(cache.getContentMetadata(cle))

    companion object {
        /** Le nom de l'index, que les règles de sauvegarde nomment aussi (HO8). */
        const val INDEX = "hors_ligne_media3.db"

        /** La raison d'arrêt donnée à Media3. Il n'en retient qu'une : les vraies sont chez nous (HO23). */
        const val ARRETEE = 1

        fun dossier(context: Context): File = File(context.noBackupFilesDir, "hors-ligne")

        /**
         * Ouvre le magasin.
         *
         * `SimpleCache` ne lève pas quand son index ne se lit pas : il se dit
         * vide. Tout ce qui se réconcilierait sur cette réponse effacerait la
         * musique gardée, d'où la vérification avant de rendre le magasin.
         *
         * @throws IOException si le cache ou son index ne s'ouvre pas ; rien
         *   n'est alors effacé.
         */
        fun ouvrir(context: Context): MagasinHorsLigne {
            val base = BaseDeMedia3(context.applicationContext)
            val fournisseur = DefaultDatabaseProvider(base)
            val cache = try {
                SimpleCache(dossier(context), NoOpCacheEvictor(), fournisseur)
            } catch (occupe: IllegalStateException) {
                base.close()
                throw IOException("Dossier hors ligne déjà ouvert", occupe)
            }
            return try {
                cache.checkInitialization()
                MagasinHorsLigne(base, cache, IndexTolerant(DefaultDownloadIndex(fournisseur)))
            } catch (panne: IOException) {
                cache.release()
                base.close()
                throw panne
            }
        }
    }
}

/**
 * Le fichier où Media3 range ses tables : il les crée et les versionne
 * lui-même. À part de `exoplayer_internal.db`, que le cache de lecture utilise
 * et dont la perte ne coûte rien (HO7). Une version inconnue ne vide rien.
 */
private class BaseDeMedia3(context: Context) : SQLiteOpenHelper(context, MagasinHorsLigne.INDEX, null, 1) {
    override fun onCreate(db: SQLiteDatabase) = Unit

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}
