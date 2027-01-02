package app.waveflow.horsligne

import android.graphics.BitmapFactory
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.remote.ArtworkUrls
import app.waveflow.data.remote.AuthorizedCall
import app.waveflow.data.remote.ClientDuCatalogue
import app.waveflow.data.remote.FichesDemandees
import app.waveflow.data.remote.HttpCatalogApi
import app.waveflow.data.remote.Liaison
import app.waveflow.data.remote.MesureDeRequete
import app.waveflow.data.remote.PlaylistRelue
import app.waveflow.data.remote.ServerException
import app.waveflow.data.remote.ServerHttp
import app.waveflow.data.remote.ServerSessionRepository
import app.waveflow.data.remote.TitreRecu
import app.waveflow.data.remote.Transfert
import app.waveflow.model.Lyrics
import app.waveflow.model.StreamRendering
import java.io.IOException

/** Le fichier que le serveur rend à présent pour une piste, et sa fiche. */
internal data class VersionDuServeur(val empreinte: String, val taille: Long, val fiche: FicheGardee)

/**
 * Ce que le moteur demande au serveur, toujours sous le compte de
 * la piste (HO30 de `docs/hors-ligne.md`).
 *
 * Chaque échec sort en [PanneDeTelechargement] ou en [RefusDeTelechargement],
 * dont aucun ne nomme le serveur.
 */
internal class ServeurHorsLigne(http: ServerHttp, private val session: ServerSessionRepository) {

    private val client = ClientDuCatalogue(http)

    /** Une redirection n'est pas suivie : elle mènerait le jeton ailleurs. */
    private val sansRedirection = http.sansRedirection()

    private val catalogue = HttpCatalogApi(sansRedirection)

    /** Les versions de [pistes], par piste ; celles que le serveur ne rend pas y manquent. */
    suspend fun versions(compte: String, pistes: List<String>): Map<String, VersionDuServeur> =
        sousLeCompte(compte) { lire(it, pistes) }

    /**
     * Ce que le serveur dit de [lot], en une réponse entière. Il la lit dans une
     * seule transaction : ce qu'elle dit d'une piste et de son album vaut au
     * même instant (HO4).
     */
    suspend fun relire(compte: String, lot: LotDuSuivi): LotRelu = sousLeCompte(compte) { appel ->
        val recu = client.fichesEntieres(appel, FichesDemandees(titres = lot.titres, albums = lot.albums), mesure())
        LotRelu(
            demande = lot,
            titres = recu.titres.associate { titre ->
                titre.id to FicheDuSuivi(titre.albumId, titre.versionDe, titre.disc, titre.track, titre.version())
            },
            albums = recu.albums.associate { it.id to it.nombreDeTitres },
        )
    }

    /** Les pistes de l'album [id], dans l'ordre de sa page ; `null` s'il n'est plus au compte. */
    suspend fun album(compte: String, id: String): List<String>? =
        sousLeCompte(compte) { client.titresDeLAlbum(it, id, mesure()) }

    /** Les pistes que le serveur montre de la playlist [id] ; `null` si elle n'est plus au compte. */
    suspend fun playlist(compte: String, id: String): PlaylistRelue? =
        sousLeCompte(compte) { client.playlist(it, id, mesure()) }

    /**
     * L'adresse d'où lire l'original de [ligne], avec un ticket neuf.
     *
     * La version se relit et le ticket se demande par le **même** appel
     * autorisé : un compte qui change entre les deux ne peut pas donner le
     * ticket d'un autre que celui qu'on a vérifié.
     *
     * @param avantChaqueDemande ce qui précède a pu se faire attendre ; ce qu'il
     *   lève empêche la demande, second essai compris.
     * @throws RefusDeTelechargement si le fichier n'est plus celui dont les
     *   premiers octets sont déjà là (HO24).
     */
    suspend fun adresse(
        ligne: PisteGardeeEntity,
        avantChaqueDemande: () -> Unit,
    ): String = sousLeCompte(ligne.compte, avantChaqueDemande) { appel ->
        val version = lire(appel, listOf(ligne.pisteId))[ligne.pisteId]
            ?: throw RefusDeTelechargement(RaisonDEchec.INTROUVABLE)
        if (version.empreinte != ligne.empreinte) {
            throw RefusDeTelechargement(RaisonDEchec.VERSION_CHANGEE, version)
        }
        avantChaqueDemande()
        catalogue.streamTicket(
            appel.serverUrl,
            appel.accessToken,
            ligne.pisteId,
            StreamRendering.ORIGINAL,
            offsetMs = 0L,
        )
    }

    /**
     * La pochette [empreinte] ; `null` si le serveur n'en a pas. Une image que
     * le téléphone ne sait pas lire est un échec : gardée, elle passerait devant
     * la bonne et ne montrerait rien.
     */
    suspend fun pochette(compte: String, empreinte: String): ByteArray? = sousLeCompte(compte) { appel ->
        try {
            sansRedirection.image(
                appel.serverUrl,
                ArtworkUrls.PATH,
                pathSegment = empreinte,
                accessToken = appel.accessToken,
                auPlus = POCHETTE_AU_PLUS,
            ).also { if (!seLit(it)) throw ServerException.Unexpected("Image illisible.") }
        } catch (refus: ServerException.Rejected) {
            if (refus.httpCode != ABSENT) throw refus
            null
        }
    }

    /** Lit l'en-tête de l'image seulement, sans la décoder. */
    private fun seLit(image: ByteArray): Boolean {
        val mesure = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val _ = BitmapFactory.decodeByteArray(image, 0, image.size, mesure)
        return mesure.outWidth > 0 && mesure.outHeight > 0
    }

    /** Les paroles de [piste] ; `null` si le serveur n'en connaît pas. */
    suspend fun paroles(compte: String, piste: String): Lyrics? =
        sousLeCompte(compte) { catalogue.lyrics(it.serverUrl, it.accessToken, piste) }

    private suspend fun lire(appel: AuthorizedCall, pistes: List<String>): Map<String, VersionDuServeur> =
        client.fiches(appel, FichesDemandees(titres = pistes), mesure()).titres
            .mapNotNull { titre -> titre.version()?.let { titre.id to it } }
            .toMap()

    /**
     * Rien ici ne se compte ni ne se coupe : quelques fiches pèsent peu à côté
     * du morceau, et le droit de partir se décide avant.
     */
    private fun mesure() = MesureDeRequete(Transfert(), liaison = { Liaison.LIBRE })

    /**
     * Fait [requete] sous [compte], avec un second jeton si le premier est
     * refusé. Le compte est comparé aux deux : il a pu changer entre-temps.
     * Obtenir un jeton peut prendre du temps : [avant] se rappelle après.
     */
    private suspend fun <T> sousLeCompte(
        compte: String,
        avant: () -> Unit = {},
        requete: suspend (AuthorizedCall) -> T,
    ): T = try {
        val premier = autoriser(compte)
        avant()
        try {
            requete(premier)
        } catch (refus: ServerException.Unauthorized) {
            // Un `403` refuse la piste, pas le jeton : un neuf n'y changerait rien.
            if (refus.httpCode == INTERDIT) throw refus
            session.expireAccessToken(premier.accessToken)
            avant()
            val second = autoriser(compte)
            avant()
            requete(second)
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

    private companion object {
        /** Bien plus qu'une pochette ne pèse ; elle se lit d'un bloc en mémoire. */
        const val POCHETTE_AU_PLUS = 16L * 1024 * 1024
    }
}
