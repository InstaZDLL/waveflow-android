package app.waveflow.horsligne

import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.remote.AuthorizedCall
import app.waveflow.data.remote.ClientDuCatalogue
import app.waveflow.data.remote.FichesDemandees
import app.waveflow.data.remote.HttpCatalogApi
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.MesureDeRequete
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.TitreRecu
import app.waveflow.data.remote.Transfert
import app.waveflow.model.StreamRendering
import java.io.IOException

/** Le fichier que le serveur rend à présent pour une piste, et sa fiche. */
internal data class VersionDuServeur(val empreinte: String, val taille: Long, val fiche: FicheGardee)

/**
 * Ce que les téléchargements demandent au serveur, toujours sous le compte de
 * la piste (HO30 de `docs/hors-ligne.md`).
 *
 * Chaque échec sort en [PanneDeTelechargement] ou en [RefusDeTelechargement],
 * dont aucun ne nomme le serveur.
 */
internal class ServeurHorsLigne(http: ServerHttp, private val session: ServerSessionRepository) {

    private val client = ClientDuCatalogue(http)

    /** Une redirection n'est pas suivie : elle mènerait le jeton ailleurs. */
    private val catalogue = HttpCatalogApi(http.sansRedirection())

    /** Les versions de [pistes], par piste ; celles que le serveur ne rend pas y manquent. */
    suspend fun versions(compte: String, pistes: List<String>): Map<String, VersionDuServeur> =
        sousLeCompte(compte) { lire(it, pistes) }

    /**
     * L'adresse d'où lire l'original de [ligne], avec un ticket neuf.
     *
     * La version se relit et le ticket se demande par le **même** appel
     * autorisé : un compte qui change entre les deux ne peut pas donner le
     * ticket d'un autre que celui qu'on a vérifié.
     *
     * @throws RefusDeTelechargement si le fichier n'est plus celui dont les
     *   premiers octets sont déjà là (HO24).
     */
    suspend fun adresse(ligne: PisteGardeeEntity): String = sousLeCompte(ligne.compte) { appel ->
        val version = lire(appel, listOf(ligne.pisteId))[ligne.pisteId]
            ?: throw RefusDeTelechargement(RaisonDEchec.INTROUVABLE)
        if (version.empreinte != ligne.empreinte) {
            throw RefusDeTelechargement(RaisonDEchec.VERSION_CHANGEE, version)
        }
        catalogue.streamTicket(
            appel.serverUrl,
            appel.accessToken,
            ligne.pisteId,
            StreamRendering.ORIGINAL,
            offsetMs = 0L,
        )
    }

    private suspend fun lire(appel: AuthorizedCall, pistes: List<String>): Map<String, VersionDuServeur> {
        // Rien ici ne se compte ni ne se coupe : quelques fiches pèsent peu à
        // côté du morceau, et le droit de partir se décide avant.
        val mesure = MesureDeRequete(Transfert(), liaison = { Liaison.LIBRE })
        return client.fiches(appel, FichesDemandees(titres = pistes), mesure).titres
            .mapNotNull { titre -> titre.version()?.let { titre.id to it } }
            .toMap()
    }

    /**
     * Fait [requete] sous [compte], avec un second jeton si le premier est
     * refusé. Le compte est comparé aux deux : il a pu changer entre-temps.
     */
    private suspend fun <T> sousLeCompte(compte: String, requete: suspend (AuthorizedCall) -> T): T = try {
        val premier = autoriser(compte)
        try {
            requete(premier)
        } catch (refus: ServerException.Unauthorized) {
            // Un `403` refuse la piste, pas le jeton : un neuf n'y changerait rien.
            if (refus.httpCode == INTERDIT) throw refus
            session.expireAccessToken(premier.accessToken)
            requete(autoriser(compte))
        }
    } catch (panne: ServerException) {
        throw panne.enPanneDeTelechargement()
    } catch (panne: PanneDeTelechargement) {
        throw panne
    } catch (_: IOException) {
        // Périmer le premier jeton n'a pas pu s'écrire.
        throw PanneDeTelechargement(RaisonDEchec.STOCKAGE)
    }

    private suspend fun autoriser(compte: String): AuthorizedCall =
        session.authorize()?.takeIf { it.compte == compte } ?: throw RefusDeTelechargement(RaisonDEchec.COMPTE)

    /**
     * `null` sans empreinte ou pour un fichier vide : la copie ne se nommerait
     * ou ne se contrôlerait pas. La piste passe alors pour introuvable, sans
     * coûter les autres du même lot.
     */
    private fun TitreRecu.version(): VersionDuServeur? {
        val empreinte = fullHash
        val taille = size
        if (empreinte.isNullOrEmpty() || taille == null || taille <= 0L) return null
        return VersionDuServeur(empreinte, taille, fiche())
    }

    private fun TitreRecu.fiche() = FicheGardee(
        titre = title,
        artiste = artist,
        artisteId = artistId,
        album = album,
        albumId = albumId,
        disque = disc,
        numero = track,
        dureeMs = durationMs,
        gainDePiste = gainDePiste,
        picDePiste = picDePiste,
        gainDAlbum = gainDAlbum,
        picDAlbum = picDAlbum,
        bibliotheque = bibliotheque,
        pochette = artworkHash,
    )
}
