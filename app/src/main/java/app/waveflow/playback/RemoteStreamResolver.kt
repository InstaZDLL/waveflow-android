package app.waveflow.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import app.waveflow.data.remote.CatalogRepository
import app.waveflow.data.remote.ServerException
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Échange le marqueur `waveflow://track/<id>` contre une URL de diffusion.
 *
 * Media3 appelle ce résolveur juste avant d'ouvrir une piste, sur son fil de
 * chargement. C'est exactement le moment voulu : le ticket obtenu ne vit qu'une
 * heure, et le demander à la constitution de la file périmerait celui des
 * derniers morceaux avant qu'on ne les atteigne. Un déplacement dans le morceau
 * rouvre la source et en redemande un, ce qui règle aussi l'expiration en cours
 * d'écoute.
 *
 * L'appel est bloquant parce que le contrat de [ResolvingDataSource.Resolver]
 * l'est ; il s'exécute hors du fil principal, sur le fil de chargement.
 *
 * Le rendu demandé est lu **sur le marqueur**, et non dans les préférences : la
 * clé de cache a été calculée depuis ce même marqueur, avant ce résolveur. Relire
 * le réglage ici laisserait un changement s'intercaler entre les deux, et une
 * version se rangerait sous le nom d'une autre. Voir [withRendering].
 *
 * Le décalage d'un segment se lit au même endroit, pour la même raison : c'est
 * sur ce marqueur que la chaîne a décidé de ne pas passer par le cache. Voir
 * [withStreamOffset].
 *
 * Le compte aussi : le ticket ne se demande que sous celui de la piste, haché
 * sur le marqueur. Une session qui a changé depuis l'entrée en file ne prête pas
 * la sienne (HO35 de `docs/hors-ligne.md`).
 *
 * @param sansReseau vrai si rien ne peut sortir du téléphone ([aucunReseauVers]).
 *   Aucune connexion ne se tente alors : l'échec est immédiat, et reste une panne
 *   du réseau, que Media3 retente comme les autres.
 */
class RemoteStreamResolver(
    private val catalogRepository: CatalogRepository,
    private val sansReseau: () -> Boolean = { false },
) : ResolvingDataSource.Resolver {

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val trackId = trackIdOfRemoteUri(dataSpec.uri) ?: return dataSpec
        val rendering = renderingOfRemoteUri(dataSpec.uri)
        val offsetMs = streamOffsetOfRemoteUri(dataSpec.uri)

        val url = try {
            if (sansReseau()) throw ServerException.Unreachable("Aucun réseau.")
            runBlocking { catalogRepository.streamUrl(trackId, rendering, offsetMs, compteOfRemoteUri(dataSpec.uri)) }
        } catch (error: Exception) {
            // Media3 n'attend que des IOException ici : toute autre remonterait
            // brute jusqu'au lecteur et ferait tomber le service au lieu de
            // signaler une piste illisible.
            throw IOException("Diffusion indisponible pour la piste $trackId", error)
        }

        return dataSpec.withUri(url.toUri())
    }
}

/**
 * [resolveur], qui rend le marqueur comme adresse de ce qu'il a ouvert : les
 * deux caches font de même, voir `SourceDesTelechargements`. Media3 le demande
 * par [resolveReportedUri], sans dire de quelle ouverture il s'agit : il en faut
 * donc un par source.
 */
internal class ResolveurAuMarqueur(
    private val resolveur: ResolvingDataSource.Resolver,
) : ResolvingDataSource.Resolver {

    private var marqueur: Uri? = null

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        marqueur = dataSpec.uri.takeIf { trackIdOfRemoteUri(it) != null }
        return resolveur.resolveDataSpec(dataSpec)
    }

    override fun resolveReportedUri(uri: Uri): Uri = marqueur ?: uri
}
